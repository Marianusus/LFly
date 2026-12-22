//! Firebase Auth REST client for LFly Social (`lfly-c6a50`).
//!
//! Signs in with Google via the `lfly-web firebase-login` helper, exchanges the Google OIDC
//! `id_token` at `identitytoolkit.googleapis.com/v1/accounts:signInWithIdp`, keeps the
//! resulting Firebase refresh token in the system keyring (`secret_store`), and refreshes the
//! short-lived `idToken` transparently via `securetoken.googleapis.com/v1/token`.

use std::path::PathBuf;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use super::{now_ms, FIREBASE_API_KEY, FIREBASE_AUTH_HANDLER_URL};

/// Persisted Firebase Auth credentials for the LFly Social account.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct SavedAccount {
    pub uid: String,
    pub email: String,
    pub display_name: String,
    pub photo_url: Option<String>,
    pub refresh_token: String,
    pub id_token: String,
    pub expires_at_ms: i64,
    pub friend_code: String,
}

impl SavedAccount {
    pub fn is_signed_in(&self) -> bool {
        !self.uid.is_empty() && !self.refresh_token.is_empty()
    }

    pub fn token_valid(&self, now: i64) -> bool {
        !self.id_token.is_empty() && self.expires_at_ms > now + 5 * 60 * 1000
    }
}

fn path() -> Option<PathBuf> {
    crate::config_dir().map(|d| d.join("lfly").join("social.json"))
}

/// The refresh token (the only long-lived secret) lives in the system keyring; the rest of the
/// account (name, photo, uid) stays in `social.json`, written `0600`, without any token.
const SECRET_NAME: &str = "social-refresh-token";

/// What was last written to the keyring, so routine saves do not call it again.
static LAST_SECRET: std::sync::Mutex<Option<String>> = std::sync::Mutex::new(None);

pub fn load() -> Option<SavedAccount> {
    let p = path()?;
    let bytes = std::fs::read(&p).ok()?;
    let mut saved: SavedAccount = serde_json::from_slice(&bytes).ok()?;
    if !saved.refresh_token.is_empty() {
        // An older social.json with the token in clear: move the token to the keyring.
        if saved.is_signed_in() {
            let _ = save(&saved);
        }
        return saved.is_signed_in().then_some(saved);
    }
    saved.refresh_token = super::secret_store::get(SECRET_NAME).ok().flatten()?;
    *LAST_SECRET.lock().unwrap() = Some(saved.refresh_token.clone());
    saved.id_token.clear();
    saved.expires_at_ms = 0;
    saved.is_signed_in().then_some(saved)
}

pub fn save(saved: &SavedAccount) -> Result<(), String> {
    let path = path().ok_or("Nessuna cartella di configurazione")?;
    {
        let mut last = LAST_SECRET.lock().unwrap();
        if last.as_deref() != Some(saved.refresh_token.as_str()) {
            super::secret_store::set(SECRET_NAME, &saved.refresh_token)?;
            *last = Some(saved.refresh_token.clone());
        }
    }
    let mut public = saved.clone();
    public.refresh_token.clear();
    public.id_token.clear();
    public.expires_at_ms = 0;
    let json = serde_json::to_string_pretty(&public).map_err(|e| e.to_string())?;
    super::secret_store::write_private(&path, &json)
}

pub fn forget() {
    super::secret_store::delete(SECRET_NAME);
    *LAST_SECRET.lock().unwrap() = None;
    if let Some(p) = path() {
        let _ = std::fs::remove_file(p);
    }
}

/// Launches `lfly-web firebase-login` and returns the Google OIDC `id_token`.
/// Returns `Ok(None)` if the user closed the login window before completing sign-in.
pub fn sign_in_with_helper() -> Result<Option<String>, String> {
    let helper = crate::spotify_account::helper().ok_or("lfly-web non trovato")?;
    let mut cmd = std::process::Command::new(helper);
    cmd.arg("firebase-login")
        .stdin(std::process::Stdio::null())
        .stderr(std::process::Stdio::inherit());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
    }
    let out = cmd.output().map_err(|e| e.to_string())?;
    // 1: the window was closed (or its time ran out). Anything else: it could not run.
    match out.status.code() {
        Some(0) => {}
        Some(1) => return Ok(None),
        _ => return Err(crate::spotify_account::helper_failed(out.status)),
    }
    let v: Value = serde_json::from_slice(&out.stdout).map_err(|e| e.to_string())?;
    let id_token = v
        .get("id_token")
        .and_then(|t| t.as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    Ok(id_token)
}

/// Exchanges a Google OIDC `id_token` for a Firebase Auth session.
pub async fn exchange_google_id_token(
    http: &reqwest::Client,
    google_id_token: &str,
) -> Result<SavedAccount, String> {
    let url = format!(
        "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key={FIREBASE_API_KEY}"
    );
    let body = json!({
        "postBody": format!("id_token={google_id_token}&providerId=google.com"),
        "requestUri": FIREBASE_AUTH_HANDLER_URL,
        "returnIdpCredential": true,
        "returnSecureToken": true,
    });
    let resp = http
        .post(&url)
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("Firebase Auth: {e}"))?;
    let status = resp.status();
    let v: Value = resp
        .json()
        .await
        .map_err(|e| format!("Firebase Auth risposta non valida: {e}"))?;
    if !status.is_success() {
        let msg = v
            .pointer("/error/message")
            .and_then(|m| m.as_str())
            .unwrap_or("errore autenticazione");
        return Err(format!("Firebase Auth ({status}): {msg}"));
    }
    let uid = v
        .get("localId")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or("Firebase Auth: localId mancante")?
        .to_string();
    let id_token = v
        .get("idToken")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or("Firebase Auth: idToken mancante")?
        .to_string();
    let refresh_token = v
        .get("refreshToken")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or("Firebase Auth: refreshToken mancante")?
        .to_string();
    let expires_in_s: i64 = v
        .get("expiresIn")
        .and_then(|x| x.as_str())
        .and_then(|s| s.parse().ok())
        .unwrap_or(3600);
    let email = v
        .get("email")
        .and_then(|x| x.as_str())
        .unwrap_or_default()
        .to_string();
    let display_name = v
        .get("displayName")
        .or_else(|| v.get("fullName"))
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| {
            email
                .split('@')
                .next()
                .filter(|s| !s.is_empty())
                .unwrap_or("Utente LFly")
                .to_string()
        });
    let photo_url = v
        .get("photoUrl")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    Ok(SavedAccount {
        uid,
        email,
        display_name,
        photo_url,
        refresh_token,
        id_token,
        expires_at_ms: now_ms() + expires_in_s * 1000,
        friend_code: String::new(),
    })
}

/// Refreshes the Firebase `id_token` using the persisted `refresh_token`.
pub async fn refresh_id_token(
    http: &reqwest::Client,
    saved: &mut SavedAccount,
) -> Result<String, String> {
    let url = format!("https://securetoken.googleapis.com/v1/token?key={FIREBASE_API_KEY}");
    let resp = http
        .post(&url)
        .form(&[
            ("grant_type", "refresh_token"),
            ("refresh_token", saved.refresh_token.as_str()),
        ])
        .send()
        .await
        .map_err(|e| format!("Firebase refresh: {e}"))?;
    let status = resp.status();
    let v: Value = resp
        .json()
        .await
        .map_err(|e| format!("Firebase refresh risposta: {e}"))?;
    if !status.is_success() {
        let msg = v
            .pointer("/error/message")
            .and_then(|m| m.as_str())
            .unwrap_or("refresh fallito");
        return Err(format!("Firebase refresh ({status}): {msg}"));
    }
    let id_token = v
        .get("id_token")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or("Firebase refresh: id_token mancante")?
        .to_string();
    if let Some(rt) = v.get("refresh_token").and_then(|x| x.as_str()).filter(|s| !s.is_empty()) {
        saved.refresh_token = rt.to_string();
    }
    let expires_in_s: i64 = v
        .get("expires_in")
        .and_then(|x| x.as_str())
        .and_then(|s| s.parse().ok())
        .unwrap_or(3600);
    saved.id_token = id_token.clone();
    saved.expires_at_ms = now_ms() + expires_in_s * 1000;
    let _ = save(saved);
    Ok(id_token)
}
