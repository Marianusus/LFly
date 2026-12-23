//! Anonymous active-install heartbeat, matching Android's `InstallPing.kt`.
//!
//! Writes a single document `telemetry/{uuid}` (`v`, `p = "desktop"`, `at = REQUEST_TIME`)
//! to Firestore via REST `documents:commit`, at most once every 12 hours or when the version changes.
//! Skipped during test runs (`LFLY_MUTE`, `LFLY_AUTOPLAY`, `cfg!(test)`).

use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use serde_json::json;

const STORE_KEY: &str = "install-ping";
const MIN_INTERVAL_MS: u64 = 12 * 60 * 60 * 1000;
const COMMIT_URL: &str = "https://firestore.googleapis.com/v1/projects/lfly-c6a50/databases/(default)/documents:commit";
const DOC_PREFIX: &str = "projects/lfly-c6a50/databases/(default)/documents/telemetry";

#[derive(Default, Serialize, Deserialize)]
struct Saved {
    id: String,
    #[serde(default)]
    last_at: u64,
    #[serde(default)]
    last_version: String,
}

fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

fn valid_uuid(s: &str) -> bool {
    if s.len() != 36 {
        return false;
    }
    let bytes = s.as_bytes();
    for (i, &b) in bytes.iter().enumerate() {
        let dash = matches!(i, 8 | 13 | 18 | 23);
        if dash {
            if b != b'-' {
                return false;
            }
        } else if !(b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
            return false;
        }
    }
    true
}

fn build_commit_body(id: &str, version: &str) -> serde_json::Value {
    let v: String = version.chars().take(24).collect();
    json!({
        "writes": [
            {
                "update": {
                    "name": format!("{DOC_PREFIX}/{id}"),
                    "fields": {
                        "v": { "stringValue": v },
                        "p": { "stringValue": "desktop" }
                    }
                },
                "updateTransforms": [
                    {
                        "fieldPath": "at",
                        "setToServerValue": "REQUEST_TIME"
                    }
                ]
            }
        ]
    })
}

/// Sends a silent heartbeat if at least 12 hours have elapsed or the version changed.
pub async fn ping_if_due(version: &str) {
    if cfg!(test)
        || std::env::var_os("LFLY_MUTE").is_some()
        || std::env::var_os("LFLY_AUTOPLAY").is_some()
    {
        return;
    }
    let mut saved: Saved = crate::store::get(STORE_KEY)
        .ok()
        .flatten()
        .and_then(|v| serde_json::from_value(v).ok())
        .unwrap_or_default();
    if !valid_uuid(&saved.id) {
        saved.id = uuid::Uuid::new_v4().to_string().to_ascii_lowercase();
        if let Ok(val) = serde_json::to_value(&saved) {
            let _ = crate::store::set(STORE_KEY, &val);
        }
    }
    let version: String = version.chars().take(24).collect();
    let now = now_ms();
    if saved.last_version == version && now >= saved.last_at && now - saved.last_at < MIN_INTERVAL_MS {
        return;
    }
    let Ok(client) = reqwest::Client::builder().timeout(Duration::from_secs(10)).build() else {
        return;
    };
    let body = build_commit_body(&saved.id, &version);
    if let Ok(resp) = client.post(COMMIT_URL).json(&body).send().await {
        if resp.status().is_success() {
            saved.last_at = now_ms();
            saved.last_version = version;
            if let Ok(val) = serde_json::to_value(&saved) {
                let _ = crate::store::set(STORE_KEY, &val);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn uuid_and_payload_match_firestore_rules() {
        let id = uuid::Uuid::new_v4().to_string().to_ascii_lowercase();
        assert!(valid_uuid(&id));
        assert!(!valid_uuid("not-a-uuid"));
        assert!(!valid_uuid(&id.to_ascii_uppercase()));
        let body = build_commit_body(&id, "0.3.0");
        let write = &body["writes"][0];
        assert_eq!(write["update"]["name"], format!("{DOC_PREFIX}/{id}"));
        assert_eq!(write["update"]["fields"]["v"]["stringValue"], "0.3.0");
        assert_eq!(write["update"]["fields"]["p"]["stringValue"], "desktop");
        assert_eq!(write["updateTransforms"][0]["fieldPath"], "at");
        assert_eq!(write["updateTransforms"][0]["setToServerValue"], "REQUEST_TIME");
    }
}
