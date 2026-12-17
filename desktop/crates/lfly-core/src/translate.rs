//! Lyrics translator matching Android's `TranslationManager.kt` (v1.10.2.3):
//! fast batched Google Translate (`client=gtx`, 1-to-1 line alignment) with an anti-poisoning
//! disk cache keyed by `track_id|fingerprint|target_lang`. Works for both synced and plain lyrics.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};

const MAX_BATCH_CHARS: usize = 1_400;
const DESKTOP_UA: &str = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TranslationStatus {
    Idle,
    Translating,
    Translated,
    SameLanguage,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TranslationOutcome {
    /// 1-to-1 with input lines; `None` when a line was blank or identical to the original.
    pub lines: Vec<Option<String>>,
    pub status: TranslationStatus,
}

/// All 59 target languages supported on mobile (`TranslateLanguage.getAllLanguages()`),
/// with the primary languages first followed by the rest alphabetically.
pub const LANGUAGES: &[(&str, &str)] = &[
    ("it", "Italiano"),
    ("en", "English"),
    ("ro", "Română"),
    ("es", "Español"),
    ("fr", "Français"),
    ("de", "Deutsch"),
    ("pt", "Português"),
    ("af", "Afrikaans"),
    ("sq", "Shqip"),
    ("ar", "العربية"),
    ("be", "Беларуская"),
    ("bn", "বাংলা"),
    ("bg", "Български"),
    ("ca", "Català"),
    ("zh", "中文"),
    ("hr", "Hrvatski"),
    ("cs", "Čeština"),
    ("da", "Dansk"),
    ("nl", "Nederlands"),
    ("eo", "Esperanto"),
    ("et", "Eesti"),
    ("fi", "Suomi"),
    ("gl", "Galego"),
    ("ka", "ქართული"),
    ("el", "Ελληνικά"),
    ("gu", "ગુજરાતી"),
    ("ht", "Kreyòl ayisyen"),
    ("he", "עברית"),
    ("hi", "हिन्दी"),
    ("hu", "Magyar"),
    ("is", "Íslenska"),
    ("id", "Bahasa Indonesia"),
    ("ga", "Gaeilge"),
    ("ja", "日本語"),
    ("kn", "ಕನ್ನಡ"),
    ("ko", "한국어"),
    ("lv", "Latviešu"),
    ("lt", "Lietuvių"),
    ("mk", "Македонски"),
    ("ms", "Bahasa Melayu"),
    ("mt", "Malti"),
    ("mr", "मराठी"),
    ("no", "Norsk"),
    ("fa", "فارسی"),
    ("pl", "Polski"),
    ("ru", "Русский"),
    ("sk", "Slovenčina"),
    ("sl", "Slovenščina"),
    ("sw", "Kiswahili"),
    ("sv", "Svenska"),
    ("tl", "Tagalog"),
    ("ta", "தமிழ்"),
    ("te", "తెలుగు"),
    ("th", "ไทย"),
    ("tr", "Türkçe"),
    ("uk", "Українська"),
    ("ur", "اردو"),
    ("vi", "Tiếng Việt"),
    ("cy", "Cymraeg"),
];

pub fn language_label(code: &str) -> &'static str {
    let norm = normalize_lang(code);
    LANGUAGES.iter().find(|(c, _)| *c == norm).map_or("Italiano", |(_, name)| *name)
}

pub fn normalize_lang(tag: &str) -> String {
    let trimmed = tag.trim().to_ascii_lowercase();
    trimmed.split(['-', '_']).next().unwrap_or_default().to_string()
}

pub fn should_translate(detected: &str, target: &str) -> bool {
    let d = normalize_lang(detected);
    let t = normalize_lang(target);
    !d.is_empty() && !t.is_empty() && d != "und" && d != t
}

/// Splits non-blank line indices into character-bounded batches to stay well within URL limits
/// while keeping exact 1-to-1 line alignment.
pub fn build_batches(lines: &[String], max_chars: usize) -> Vec<Vec<usize>> {
    let mut batches = Vec::new();
    let mut current = Vec::new();
    let mut chars = 0usize;
    for (i, line) in lines.iter().enumerate() {
        let t = line.trim();
        if t.is_empty() {
            continue;
        }
        let add = t.chars().count() + 1;
        if !current.is_empty() && chars + add > max_chars {
            batches.push(current);
            current = Vec::new();
            chars = 0;
        }
        current.push(i);
        chars += add;
    }
    if !current.is_empty() {
        batches.push(current);
    }
    batches
}

/// Parses Google Translate `client=gtx` JSON payload:
/// `[ [ [translatedSegment, originalSegment, ...], ... ], null, "detectedLang", ... ]`.
pub fn parse_gtx_response(body: &str) -> Option<(String, Option<String>)> {
    let root: Value = serde_json::from_str(body).ok()?;
    let arr = root.as_array()?;
    let segments = arr.first()?.as_array()?;
    let mut out = String::new();
    for seg in segments {
        if let Some(s) = seg.as_array().and_then(|a| a.first()).and_then(Value::as_str) {
            out.push_str(s);
        }
    }
    let detected = arr.get(2).and_then(Value::as_str).map(str::to_string);
    Some((out, detected))
}

/// Parses `clients5.google.com/translate_a/t?client=dict-chrome-ex` JSON payload:
/// `[["translatedText", "detectedLang"]]` or `["translatedText"]`.
pub fn parse_clients5_response(body: &str) -> Option<(String, Option<String>)> {
    let root: Value = serde_json::from_str(body).ok()?;
    let arr = root.as_array()?;
    let first = arr.first()?;
    if let Some(pair) = first.as_array() {
        let text = pair.first()?.as_str()?.to_string();
        let detected = pair.get(1).and_then(Value::as_str).map(str::to_string);
        Some((text, detected))
    } else if let Some(text) = first.as_str() {
        Some((text.to_string(), None))
    } else {
        None
    }
}

fn sha256_hex(input: &str) -> String {
    let digest = Sha256::digest(input.as_bytes());
    let mut hex = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut hex, "{b:02x}");
    }
    hex
}

fn content_fingerprint(lines: &[String]) -> String {
    let mut hasher = Sha256::new();
    for line in lines {
        hasher.update(line.trim().as_bytes());
        hasher.update(b"\n");
    }
    let digest = hasher.finalize();
    let mut hex = String::with_capacity(16);
    for b in &digest[..8] {
        use std::fmt::Write;
        let _ = write!(&mut hex, "{b:02x}");
    }
    hex
}

#[derive(Serialize, Deserialize)]
struct CachedEntry {
    lines: Vec<Option<String>>,
}

/// Disk cache for translated lyrics with anti-poisoning checks.
pub struct TranslationCache {
    dir: Option<PathBuf>,
}

impl TranslationCache {
    pub fn default_dir() -> Self {
        let dir = crate::cache_dir().map(|d| d.join("lfly").join("translations"));
        Self { dir }
    }

    pub fn in_dir(dir: PathBuf) -> Self {
        Self { dir: Some(dir) }
    }

    fn file_for(&self, key: &str) -> Option<PathBuf> {
        let dir = self.dir.as_ref()?;
        std::fs::create_dir_all(dir).ok()?;
        Some(dir.join(format!("{}.json", sha256_hex(key))))
    }

    pub fn read(&self, key: &str, expected_len: usize) -> Option<Vec<Option<String>>> {
        let path = self.file_for(key)?;
        if !path.exists() {
            return None;
        }
        let text = std::fs::read_to_string(&path).ok()?;
        let parsed: CachedEntry = serde_json::from_str(&text).ok()?;
        let has_any = parsed.lines.iter().any(|l| l.as_deref().is_some_and(|s| !s.trim().is_empty()));
        if parsed.lines.len() != expected_len || !has_any {
            // Auto-clean poisoned or mismatched cache entries.
            let _ = std::fs::remove_file(&path);
            return None;
        }
        Some(parsed.lines)
    }

    pub fn write(&self, key: &str, lines: &[Option<String>]) {
        // Never persist an all-empty translation result.
        if !lines.iter().any(|l| l.as_deref().is_some_and(|s| !s.trim().is_empty())) {
            return;
        }
        let Some(path) = self.file_for(key) else { return };
        let tmp = path.with_extension("json.tmp");
        if let Ok(bytes) = serde_json::to_vec(&CachedEntry { lines: lines.to_vec() }) {
            if std::fs::write(&tmp, bytes).is_ok() {
                let _ = std::fs::rename(&tmp, &path);
            }
        }
    }
}

async fn request_gtx(client: &reqwest::Client, text: &str, target: &str) -> Option<(String, Option<String>)> {
    if let Ok(resp) = client
        .get("https://translate.googleapis.com/translate_a/single")
        .query(&[("client", "gtx"), ("sl", "auto"), ("tl", target), ("dt", "t"), ("q", text)])
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(body) = resp.text().await {
                if let Some(parsed) = parse_gtx_response(&body) {
                    return Some(parsed);
                }
                log::warn!("translate gtx parse failed: {}", &body[..body.len().min(200)]);
            }
        } else {
            log::warn!("translate gtx HTTP {}, falling back to clients5", resp.status());
        }
    }
    // Fallback endpoint: clients5.google.com/translate_a/t
    let resp = match client
        .get("https://clients5.google.com/translate_a/t")
        .query(&[("client", "dict-chrome-ex"), ("sl", "auto"), ("tl", target), ("q", text)])
        .send()
        .await
    {
        Ok(r) => r,
        Err(e) => {
            log::warn!("translate clients5 request error: {e}");
            return None;
        }
    };
    if !resp.status().is_success() {
        log::warn!("translate clients5 HTTP {}", resp.status());
        return None;
    }
    let body = match resp.text().await {
        Ok(b) => b,
        Err(e) => {
            log::warn!("translate clients5 body error: {e}");
            return None;
        }
    };
    let parsed = parse_clients5_response(&body);
    if parsed.is_none() {
        log::warn!("translate clients5 parse failed: {}", &body[..body.len().min(200)]);
    }
    parsed
}

/// Translates [lines] (synced or plain) into [target_lang], using the disk cache when available.
pub async fn translate_lines(lyrics_id: &str, lines: &[String], target_lang: &str) -> TranslationOutcome {
    translate_lines_with_cache(&TranslationCache::default_dir(), lyrics_id, lines, target_lang).await
}

pub async fn translate_lines_with_cache(
    cache: &TranslationCache,
    lyrics_id: &str,
    lines: &[String],
    target_lang: &str,
) -> TranslationOutcome {
    let empty = || vec![None; lines.len()];
    if lines.is_empty() || target_lang.trim().is_empty() {
        return TranslationOutcome { lines: empty(), status: TranslationStatus::Idle };
    }
    let target = normalize_lang(target_lang);
    let key = format!("{lyrics_id}|{}|{target}", content_fingerprint(lines));
    if let Some(cached) = cache.read(&key, lines.len()) {
        return TranslationOutcome { lines: cached, status: TranslationStatus::Translated };
    }
    let batches = build_batches(lines, MAX_BATCH_CHARS);
    if batches.is_empty() {
        return TranslationOutcome { lines: empty(), status: TranslationStatus::Idle };
    }

    // Google's `translate.googleapis.com` returns 429 on hyper's HTTP/2 fingerprint, while
    // HTTP/1.1 succeeds cleanly.
    let client = match reqwest::Client::builder()
        .http1_only()
        .connect_timeout(Duration::from_secs(8))
        .timeout(Duration::from_secs(14))
        .user_agent(DESKTOP_UA)
        .build()
    {
        Ok(c) => c,
        Err(e) => {
            log::warn!("translate http client error: {e}");
            return TranslationOutcome { lines: empty(), status: TranslationStatus::Failed };
        }
    };

    let mut out: Vec<Option<String>> = vec![None; lines.len()];
    let mut detected_counts: HashMap<String, usize> = HashMap::new();
    let mut translated_count = 0usize;

    for batch in batches {
        let joined: String = batch
            .iter()
            .map(|&idx| lines[idx].trim().replace('\n', " "))
            .collect::<Vec<_>>()
            .join("\n");
        let Some((translated_block, detected)) = request_gtx(&client, &joined, &target).await else {
            return TranslationOutcome { lines: empty(), status: TranslationStatus::Failed };
        };
        if let Some(d) = detected.as_deref().filter(|s| !s.trim().is_empty()) {
            *detected_counts.entry(normalize_lang(d)).or_insert(0) += 1;
        }
        let split: Vec<&str> = translated_block.split('\n').collect();
        if split.len() == batch.len() {
            for (j, &idx) in batch.iter().enumerate() {
                let tr = split[j].trim();
                let orig = lines[idx].trim();
                if !tr.is_empty() && !tr.eq_ignore_ascii_case(orig) {
                    out[idx] = Some(tr.to_string());
                    translated_count += 1;
                }
            }
        } else {
            // Translator merged/split a newline: fall back per-line for this batch only.
            for idx in batch {
                let orig = lines[idx].trim();
                if let Some((single, _)) = request_gtx(&client, orig, &target).await {
                    let tr = single.trim();
                    if !tr.is_empty() && !tr.eq_ignore_ascii_case(orig) {
                        out[idx] = Some(tr.to_string());
                        translated_count += 1;
                    }
                }
            }
        }
    }

    if translated_count > 0 {
        cache.write(&key, &out);
        TranslationOutcome { lines: out, status: TranslationStatus::Translated }
    } else if !detected_counts.is_empty() && detected_counts.keys().all(|d| !should_translate(d, &target)) {
        TranslationOutcome { lines: empty(), status: TranslationStatus::SameLanguage }
    } else {
        TranslationOutcome { lines: empty(), status: TranslationStatus::Failed }
    }
}

/// Removes all cached translations on disk (used when clearing caches).
pub fn clear_cache_in(dir: &Path) {
    if let Ok(entries) = std::fs::read_dir(dir) {
        for e in entries.flatten() {
            let _ = std::fs::remove_file(e.path());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_language_tags() {
        assert_eq!(normalize_lang("it-IT"), "it");
        assert_eq!(normalize_lang(" EN_US "), "en");
        assert!(!should_translate("it-IT", "it"));
        assert!(!should_translate("und", "it"));
        assert!(should_translate("en", "it"));
    }

    #[test]
    fn builds_character_bounded_batches_skipping_blanks() {
        let lines = vec!["hello".into(), "   ".into(), "world".into(), "third line".into()];
        let batches = build_batches(&lines, 12);
        assert_eq!(batches, vec![vec![0, 2], vec![3]]);
    }

    #[test]
    fn parses_gtx_payload_and_detected_language() {
        let raw = r#"[[["Ciao mondo\n","Hello world\n",null,null,10],["Come stai","How are you",null,null,10]],null,"en"]"#;
        let (text, lang) = parse_gtx_response(raw).unwrap();
        assert_eq!(text, "Ciao mondo\nCome stai");
        assert_eq!(lang.as_deref(), Some("en"));
    }

    #[test]
    fn cache_rejects_and_cleans_poisoned_entries() {
        let dir = std::env::temp_dir().join(format!("lfly-tr-cache-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let cache = TranslationCache::in_dir(dir.clone());

        // Writing all-None must be a no-op.
        cache.write("k1", &[None, None]);
        assert!(cache.read("k1", 2).is_none());

        // Manually drop a poisoned file and confirm read() removes it.
        let path = cache.file_for("k1").unwrap();
        std::fs::write(&path, r#"{"lines":[null,null]}"#).unwrap();
        assert!(path.exists());
        assert!(cache.read("k1", 2).is_none());
        assert!(!path.exists());

        // Valid write round-trips.
        let valid = vec![Some("Ciao".into()), None];
        cache.write("k1", &valid);
        assert_eq!(cache.read("k1", 2), Some(valid));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_clients5_payload_and_detected_language() {
        let (text, lang) = parse_clients5_response(r#"[["Ciao mondo\nColpo di dopamina","en"]]"#).unwrap();
        assert_eq!(text, "Ciao mondo\nColpo di dopamina");
        assert_eq!(lang.as_deref(), Some("en"));
        let (plain, lang2) = parse_clients5_response(r#"["Ciao"]"#).unwrap();
        assert_eq!(plain, "Ciao");
        assert_eq!(lang2, None);
    }

    #[tokio::test]
    #[ignore = "live network check"]
    async fn live_gtx_translates_english_to_italian() {
        let dir = std::env::temp_dir().join(format!("lfly-tr-live-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let cache = TranslationCache::in_dir(dir.clone());
        let lines = vec!["Ooh, I'm exhausted".into(), "I think I need a dopamine hit".into()];
        let out = translate_lines_with_cache(&cache, "live-test", &lines, "it").await;
        println!("LIVE OUT: {out:?}");
        let _ = std::fs::remove_dir_all(&dir);
        assert_eq!(out.status, TranslationStatus::Translated);
        assert!(out.lines.iter().all(|l| l.is_some()));
    }
}
