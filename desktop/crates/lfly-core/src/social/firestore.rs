//! Minimal Firestore REST v1 client for `lfly-c6a50`.
//!
//! Covers document GET/DELETE, atomic `documents:commit` writes with `REQUEST_TIME` /
//! `appendMissingElements` / `removeAllFromArray` / `updateMask`, and `documents:runQuery`.

use serde_json::{json, Map, Value};

use super::http::Http;

const BASE_DOC_PREFIX: &str = "projects/lfly-c6a50/databases/(default)/documents";

pub fn doc_name(rel_path: &str) -> String {
    let clean = rel_path.trim_start_matches('/');
    format!("{BASE_DOC_PREFIX}/{clean}")
}

/// Decoded Firestore document (`name` + raw `fields` map).
#[derive(Clone, Debug, Default)]
pub struct FsDoc {
    pub id: String,
    pub fields: Map<String, Value>,
}

impl FsDoc {
    pub fn from_value(v: &Value) -> Option<Self> {
        let name = v.get("name")?.as_str()?;
        let id = name.rsplit('/').next()?.to_string();
        let fields = v
            .get("fields")
            .and_then(|f| f.as_object())
            .cloned()
            .unwrap_or_default();
        Some(Self { id, fields })
    }

    pub fn get_str(&self, key: &str) -> Option<String> {
        val_str(self.fields.get(key)?)
    }

    pub fn get_bool(&self, key: &str) -> Option<bool> {
        self.fields.get(key)?.get("booleanValue")?.as_bool()
    }

    pub fn get_i64(&self, key: &str) -> Option<i64> {
        val_i64(self.fields.get(key)?)
    }

    pub fn get_timestamp_ms(&self, key: &str) -> Option<i64> {
        val_timestamp_ms(self.fields.get(key)?)
    }

    pub fn get_map(&self, key: &str) -> Option<&Map<String, Value>> {
        self.fields
            .get(key)?
            .get("mapValue")?
            .get("fields")?
            .as_object()
    }

    pub fn get_array(&self, key: &str) -> Option<&[Value]> {
        self.fields
            .get(key)?
            .get("arrayValue")?
            .get("values")?
            .as_array()
            .map(Vec::as_slice)
    }
}

// ── Value constructors ──────────────────────────────────────────────────────

pub fn fs_str(s: impl Into<String>) -> Value {
    json!({ "stringValue": s.into() })
}

pub fn fs_bool(b: bool) -> Value {
    json!({ "booleanValue": b })
}

pub fn fs_i64(n: i64) -> Value {
    json!({ "integerValue": n.to_string() })
}

pub fn fs_array(items: Vec<Value>) -> Value {
    json!({ "arrayValue": { "values": items } })
}

pub fn fs_map(fields: Map<String, Value>) -> Value {
    json!({ "mapValue": { "fields": fields } })
}

/// Plain JSON (as Android's Gson writes it) to a Firestore typed value.
pub fn plain_to_fs(v: &Value) -> Value {
    match v {
        Value::Null => json!({ "nullValue": null }),
        Value::Bool(b) => fs_bool(*b),
        Value::Number(n) => match n.as_i64() {
            Some(i) => fs_i64(i),
            None => json!({ "doubleValue": n.as_f64().unwrap_or(0.0) }),
        },
        Value::String(s) => fs_str(s.clone()),
        Value::Array(a) => fs_array(a.iter().map(plain_to_fs).collect()),
        Value::Object(o) => fs_map(o.iter().map(|(k, v)| (k.clone(), plain_to_fs(v))).collect()),
    }
}

/// A Firestore typed value to plain JSON.
pub fn fs_to_plain(v: &Value) -> Value {
    if let Some(s) = val_str(v) {
        return Value::String(s);
    }
    if let Some(b) = val_bool(v) {
        return Value::Bool(b);
    }
    if v.get("integerValue").is_some() {
        return val_i64(v).map(Value::from).unwrap_or(Value::Null);
    }
    if let Some(f) = v.get("doubleValue").and_then(Value::as_f64) {
        return serde_json::Number::from_f64(f).map(Value::Number).unwrap_or(Value::Null);
    }
    if let Some(m) = val_map(v) {
        return Value::Object(m.iter().map(|(k, v)| (k.clone(), fs_to_plain(v))).collect());
    }
    if v.get("mapValue").is_some() {
        return Value::Object(Map::new());
    }
    if let Some(a) = val_array(v) {
        return Value::Array(a.iter().map(fs_to_plain).collect());
    }
    if v.get("arrayValue").is_some() {
        return Value::Array(Vec::new());
    }
    Value::Null
}

// ── Value readers ───────────────────────────────────────────────────────────

pub fn val_str(v: &Value) -> Option<String> {
    v.get("stringValue")?.as_str().map(str::to_string)
}

pub fn val_bool(v: &Value) -> Option<bool> {
    v.get("booleanValue")?.as_bool()
}

pub fn val_i64(v: &Value) -> Option<i64> {
    if let Some(s) = v.get("integerValue").and_then(|x| x.as_str()) {
        return s.parse::<i64>().ok();
    }
    if let Some(n) = v.get("integerValue").and_then(|x| x.as_i64()) {
        return Some(n);
    }
    if let Some(f) = v.get("doubleValue").and_then(|x| x.as_f64()) {
        return Some(f as i64);
    }
    None
}

pub fn val_timestamp_ms(v: &Value) -> Option<i64> {
    let ts = v.get("timestampValue")?.as_str()?;
    parse_rfc3339_ms(ts)
}

pub fn val_map(v: &Value) -> Option<&Map<String, Value>> {
    v.get("mapValue")?.get("fields")?.as_object()
}

pub fn val_array(v: &Value) -> Option<&[Value]> {
    v.get("arrayValue")?.get("values")?.as_array().map(Vec::as_slice)
}

/// Parses an RFC 3339 UTC timestamp (`2026-12-09T18:46:09.123456Z`) into Unix epoch milliseconds.
pub fn parse_rfc3339_ms(s: &str) -> Option<i64> {
    let s = s.trim();
    let s = s.strip_suffix('Z').or_else(|| s.strip_suffix('z'))?;
    let (date, time) = s.split_once('T').or_else(|| s.split_once('t'))?;
    let mut dp = date.split('-');
    let year: i64 = dp.next()?.parse().ok()?;
    let month: u32 = dp.next()?.parse().ok()?;
    let day: u32 = dp.next()?.parse().ok()?;
    let (hms, frac) = match time.split_once('.') {
        Some((a, b)) => (a, b),
        None => (time, ""),
    };
    let mut tp = hms.split(':');
    let hour: i64 = tp.next()?.parse().ok()?;
    let min: i64 = tp.next()?.parse().ok()?;
    let sec: i64 = tp.next()?.parse().ok()?;
    let millis: i64 = if frac.is_empty() {
        0
    } else {
        let mut padded = frac.chars().take(3).collect::<String>();
        while padded.len() < 3 {
            padded.push('0');
        }
        padded.parse().ok()?
    };
    let days = days_from_civil(year, month, day)?;
    Some((days * 86_400 + hour * 3600 + min * 60 + sec) * 1000 + millis)
}

/// Howard Hinnant's civil-to-days algorithm (days since 1970-01-01).
fn days_from_civil(y: i64, m: u32, d: u32) -> Option<i64> {
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = (y - era * 400) as u64;
    let m_adj = if m > 2 { m - 3 } else { m + 9 } as u64;
    let doy = (153 * m_adj + 2) / 5 + (d as u64) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    Some(era * 146_097 + (doe as i64) - 719_468)
}

/// Unix epoch milliseconds as Firestore wants a time in a query.
pub fn fs_timestamp(ms: i64) -> Value {
    let (days, rest) = (ms.div_euclid(86_400_000), ms.rem_euclid(86_400_000));
    // The inverse of days_from_civil (also Howard Hinnant's).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let (day, month) = (doy - (153 * mp + 2) / 5 + 1, if mp < 10 { mp + 3 } else { mp - 9 });
    let year = yoe + era * 400 + i64::from(month <= 2);
    let (h, m, s) = (rest / 3_600_000, rest / 60_000 % 60, rest / 1_000 % 60);
    json!({ "timestampValue": format!("{year:04}-{month:02}-{day:02}T{h:02}:{m:02}:{s:02}.{:03}Z", rest % 1_000) })
}

// ── REST operations ─────────────────────────────────────────────────────────

/// Fetches a document by relative path (e.g. `users/{uid}`).
/// Returns `Ok(None)` for 404 Not Found or 403 Permission Denied (e.g. friend hasn't shared `now`).
pub async fn get_doc(
    http: &Http,
    id_token: &str,
    rel_path: &str,
) -> Result<Option<FsDoc>, String> {
    Ok(get_or_refused(http, id_token, rel_path).await?.unwrap_or_default())
}

/// As [get_doc], but `None` only when the document does not exist: a refusal is an error.
pub async fn find_doc(
    http: &Http,
    id_token: &str,
    rel_path: &str,
) -> Result<Option<FsDoc>, String> {
    get_or_refused(http, id_token, rel_path)
        .await?
        .ok_or_else(|| format!("Firestore GET {rel_path}: 403"))
}

/// The document (`Some(None)`: it does not exist), or `None` when the rules refuse it.
async fn get_or_refused(
    http: &Http,
    id_token: &str,
    rel_path: &str,
) -> Result<Option<Option<FsDoc>>, String> {
    let url = format!("{}/{}", http.documents(), rel_path.trim_start_matches('/'));
    let resp = http
        .get(&url)
        .bearer_auth(id_token)
        .send()
        .await
        .map_err(|e| format!("Firestore GET {rel_path}: {e}"))?;
    let status = resp.status();
    match status.as_u16() {
        404 => return Ok(Some(None)),
        403 => return Ok(None),
        _ => {}
    }
    let v: Value = resp
        .json()
        .await
        .map_err(|e| format!("Firestore GET {rel_path} json: {e}"))?;
    if !status.is_success() {
        return Err(format!("Firestore GET {rel_path} ({status}): {v}"));
    }
    Ok(Some(FsDoc::from_value(&v)))
}

/// Deletes a document by relative path. 404 is treated as success.
pub async fn delete_doc(
    http: &Http,
    id_token: &str,
    rel_path: &str,
) -> Result<(), String> {
    let _open = http.writing().await?;
    let url = format!("{}/{}", http.documents(), rel_path.trim_start_matches('/'));
    let resp = http
        .delete(&url)
        .bearer_auth(id_token)
        .send()
        .await
        .map_err(|e| format!("Firestore DELETE {rel_path}: {e}"))?;
    let status = resp.status();
    if status.is_success() || status.as_u16() == 404 {
        Ok(())
    } else {
        let text = resp.text().await.unwrap_or_default();
        Err(format!("Firestore DELETE {rel_path} ({status}): {text}"))
    }
}

/// Commits one or more Firestore `Write` objects atomically via `documents:commit`.
pub async fn commit(
    http: &Http,
    id_token: &str,
    writes: Vec<Value>,
) -> Result<(), String> {
    if writes.is_empty() {
        return Ok(());
    }
    let _open = http.writing().await?;
    let url = format!("{}:commit", http.documents());
    let resp = http
        .post(&url)
        .bearer_auth(id_token)
        .json(&json!({ "writes": writes }))
        .send()
        .await
        .map_err(|e| format!("Firestore commit: {e}"))?;
    let status = resp.status();
    if status.is_success() {
        Ok(())
    } else {
        let text = resp.text().await.unwrap_or_default();
        Err(format!("Firestore commit ({status}): {text}"))
    }
}

/// The path of one person's entry in a map field, as `read.`uid``. The quotes are needed: without
/// them Firestore refuses the whole write when the uid starts with a digit, as one in six does.
pub fn field_of(map: &str, uid: &str) -> String {
    format!("{map}.`{uid}`")
}

/// Builds a `Write` that replaces (if `mask` is None) or merges/patches (if `mask` is Some)
/// a document, optionally attaching `REQUEST_TIME` transforms and preconditions.
pub fn write_update(
    rel_path: &str,
    fields: Map<String, Value>,
    mask: Option<&[&str]>,
    server_timestamps: &[&str],
    precondition_exists: Option<bool>,
) -> Value {
    let mut w = Map::new();
    w.insert(
        "update".into(),
        json!({
            "name": doc_name(rel_path),
            "fields": fields,
        }),
    );
    if let Some(paths) = mask {
        w.insert("updateMask".into(), json!({ "fieldPaths": paths }));
    }
    if !server_timestamps.is_empty() {
        let transforms: Vec<Value> = server_timestamps
            .iter()
            .map(|fp| {
                json!({
                    "fieldPath": fp,
                    "setToServerValue": "REQUEST_TIME",
                })
            })
            .collect();
        w.insert("updateTransforms".into(), Value::Array(transforms));
    }
    if let Some(exists) = precondition_exists {
        w.insert("currentDocument".into(), json!({ "exists": exists }));
    }
    Value::Object(w)
}

/// Runs a `structuredQuery` under `parent_rel_path` (empty string for root `documents`).
pub async fn run_query(
    http: &Http,
    id_token: &str,
    parent_rel_path: &str,
    structured_query: Value,
) -> Result<Vec<FsDoc>, String> {
    let url = if parent_rel_path.is_empty() {
        format!("{}:runQuery", http.documents())
    } else {
        format!(
            "{}/{}:runQuery",
            http.documents(),
            parent_rel_path.trim_start_matches('/')
        )
    };
    let resp = http
        .post(&url)
        .bearer_auth(id_token)
        .json(&json!({ "structuredQuery": structured_query }))
        .send()
        .await
        .map_err(|e| format!("Firestore runQuery: {e}"))?;
    let status = resp.status();
    let v: Value = resp
        .json()
        .await
        .map_err(|e| format!("Firestore runQuery json: {e}"))?;
    if !status.is_success() {
        return Err(format!("Firestore runQuery ({status}): {v}"));
    }
    let Some(rows) = v.as_array() else {
        return Ok(Vec::new());
    };
    let mut docs = Vec::new();
    for row in rows {
        if let Some(doc) = row.get("document").and_then(FsDoc::from_value) {
            docs.push(doc);
        }
    }
    Ok(docs)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_persons_entry_is_quoted_whatever_the_uid_starts_with() {
        assert_eq!(field_of("read", "3abcDEF"), "read.`3abcDEF`");
        let me = field_of("typing", "3abcDEF");
        let w = write_update("chats/a_b", Map::new(), Some(&[me.as_str()]), &[me.as_str()], Some(true));
        assert_eq!(w["updateMask"]["fieldPaths"][0], "typing.`3abcDEF`");
        assert_eq!(w["updateTransforms"][0]["fieldPath"], "typing.`3abcDEF`");
    }

    #[test]
    fn rfc3339_parses_epoch_and_modern_dates() {
        assert_eq!(parse_rfc3339_ms("1970-01-01T00:00:00Z"), Some(0));
        assert_eq!(parse_rfc3339_ms("1970-01-01T00:00:01.25Z"), Some(1250));
        assert_eq!(
            parse_rfc3339_ms("2024-02-29T12:30:45.678901Z"),
            Some(1_709_209_845_678)
        );
        // And back.
        assert_eq!(fs_timestamp(1_709_209_845_678), json!({ "timestampValue": "2024-02-29T12:30:45.678Z" }));
        for ms in [0, 999, 951_782_400_000, 951_868_799_999, 1_735_689_599_999, 1_798_761_600_000, 4_107_542_400_000] {
            assert_eq!(val_timestamp_ms(&fs_timestamp(ms)), Some(ms));
        }
    }
}

#[cfg(test)]
mod plain_tests {
    use super::*;

    #[test]
    fn android_payload_roundtrip() {
        let android = json!({"text":"ciao","audioMs":1234,"track":{"id":"x","title":"T","durationMs":200000,"isVideo":false},"replyTo":{"id":"m1","text":"hey","from":"u1"}});
        let fs = plain_to_fs(&android);
        assert_eq!(val_i64(val_map(&fs).unwrap().get("audioMs").unwrap()), Some(1234));
        assert_eq!(fs_to_plain(&fs), android);
    }
}
