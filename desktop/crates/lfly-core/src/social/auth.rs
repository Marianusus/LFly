//! Firebase Auth REST client for LFly Social (`lfly-c6a50`).
//!
//! Signs in with Google via the `lfly-web firebase-login` helper, exchanges the Google OIDC
//! `id_token` at `identitytoolkit.googleapis.com/v1/accounts:signInWithIdp`, keeps the
//! resulting Firebase refresh token in the system keyring (`secret_store`), and refreshes the
//! short-lived `idToken` transparently via `securetoken.googleapis.com/v1/token`.

use std::path::PathBuf;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use super::http::Http;
use super::{now_ms, FIREBASE_AUTH_HANDLER_URL};

/// Why Google's sign-in service did not do what was asked.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum AuthError {
    /// No (readable) answer.
    Offline(String),
    /// Its own code (`USER_NOT_FOUND`, `CREDENTIAL_TOO_OLD_LOGIN_AGAIN`…).
    Refused(String),
}

impl AuthError {
    pub(super) fn is(&self, codes: &[&str]) -> bool {
        // Google may add words after the code ("CODE : why").
        matches!(self, AuthError::Refused(c) if codes.contains(&c.split([' ', ':']).next().unwrap_or_default()))
    }
}

impl From<AuthError> for String {
    fn from(e: AuthError) -> String {
        match e {
            AuthError::Offline(why) | AuthError::Refused(why) => format!("Firebase Auth: {why}"),
        }
    }
}

/// Posts [body] and reads the JSON answer, or Google's error code.
async fn post(http: &Http, url: String, body: &Value) -> Result<Value, AuthError> {
    let resp = http.post(url).json(body).send().await.map_err(|e| AuthError::Offline(e.without_url().to_string()))?;
    answer(resp).await
}

async fn answer(resp: reqwest::Response) -> Result<Value, AuthError> {
    let status = resp.status();
    let v: Value = resp.json().await.map_err(|e| AuthError::Offline(format!("{status}, {}", e.without_url())))?;
    if status.is_success() {
        return Ok(v);
    }
    let code = v.pointer("/error/message").and_then(|m| m.as_str()).map_or_else(|| status.to_string(), str::to_string);
    Err(if status.is_server_error() { AuthError::Offline(code) } else { AuthError::Refused(code) })
}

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
    /// The profile on the server has been seen or made: if it is missing later, it was deleted.
    pub profile_seen: bool,
    /// The deletion of this account started here and has not finished: nothing may be published.
    pub deletion_pending: bool,
    /// Friends seen with device keys: they are never written to in clear again.
    pub e2e_friends: std::collections::BTreeSet<String>,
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

/// Exchanges a Google OIDC `id_token` for a Firebase Auth session. Without [create], a Google
/// account that has no LFly account is refused instead of getting one.
pub async fn exchange_google_id_token(
    http: &Http,
    google_id_token: &str,
    create: bool,
) -> Result<SavedAccount, AuthError> {
    let mut body = json!({
        "postBody": format!("id_token={google_id_token}&providerId=google.com"),
        "requestUri": FIREBASE_AUTH_HANDLER_URL,
        "returnIdpCredential": true,
        "returnSecureToken": true,
    });
    if !create {
        body["autoCreate"] = json!(false);
    }
    let v = post(http, http.accounts("signInWithIdp"), &body).await?;
    let missing = |what: &str| AuthError::Offline(format!("{what} mancante"));
    let uid = v
        .get("localId")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| missing("localId"))?
        .to_string();
    let id_token = v
        .get("idToken")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| missing("idToken"))?
        .to_string();
    let refresh_token = v
        .get("refreshToken")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| missing("refreshToken"))?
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
        profile_seen: false,
        deletion_pending: false,
        e2e_friends: Default::default(),
    })
}

/// Refreshes the Firebase `id_token` using the persisted `refresh_token` (the caller saves it).
pub async fn refresh_id_token(
    http: &Http,
    saved: &mut SavedAccount,
) -> Result<String, AuthError> {
    let resp = http
        .post(http.refresh())
        .form(&[
            ("grant_type", "refresh_token"),
            ("refresh_token", saved.refresh_token.as_str()),
        ])
        .send()
        .await
        .map_err(|e| AuthError::Offline(e.without_url().to_string()))?;
    let v = answer(resp).await?;
    let id_token = v
        .get("id_token")
        .and_then(|x| x.as_str())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| AuthError::Offline("id_token mancante".into()))?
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
    Ok(id_token)
}

/// Whether the account behind [id_token] is gone (a token lasts up to an hour longer than it).
pub(super) async fn is_deleted(http: &Http, id_token: &str) -> Result<bool, AuthError> {
    match post(http, http.accounts("lookup"), &json!({ "idToken": id_token })).await {
        Ok(_) => Ok(false),
        Err(e) if e.is(&["USER_NOT_FOUND"]) => Ok(true),
        Err(e) => Err(e),
    }
}

/// Deletes the sign-in account itself. Google wants a sign-in of the last few minutes.
pub(super) async fn delete(http: &Http, id_token: &str) -> Result<(), AuthError> {
    match post(http, http.accounts("delete"), &json!({ "idToken": id_token })).await {
        Ok(_) => Ok(()),
        Err(e) if e.is(&["USER_NOT_FOUND"]) => Ok(()),
        // The answer may have been lost after the account went.
        Err(e) if matches!(is_deleted(http, id_token).await, Ok(true)) => {
            log::info!("account deleted, although: {e:?}");
            Ok(())
        }
        Err(e) => Err(e),
    }
}
