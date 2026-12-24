//! Sync with the phone through the listener's Google Drive.
//!
//! Both apps keep one file, `lfly-library.json`, in Drive's hidden app folder (`appDataFolder`:
//! only LFly sees it, and it does not count as one of the listener's files). Whoever syncs
//! downloads it, merges it with its own library and uploads the result when it differs: the
//! phone and the computer meet there without being on at the same time.
//!
//! The merge is the three-way one of `library_merge.rs`, against what the file held when this
//! device last synced (the base). The phone's `DriveSync.kt` merges the same way. Two devices that
//! upload at the same moment write over each other: the file says which merges are in it, so the
//! one written over notices and brings its songs again.
//!
//! Sign-in is Google's flow for desktop apps (a browser tab, a code back on a loopback port, PKCE).
//! The OAuth client comes from the listener's own Google Cloud project, in
//! `~/.config/lfly/google-oauth.json` (the JSON the console downloads); the phone's Android client
//! must belong to the same project, or the two apps would see different app folders.
//!
//! Nothing here knows which window runs it: the app spawns [Drive::run] and [Drive::changed] on
//! its own tokio runtime and hears what happened through the listener it gave.

use std::collections::HashMap;
use std::future::Future;
use std::io::{ErrorKind, Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::Engine;
use rand::Rng;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tokio::sync::Mutex;

use crate::lang::{no_answer, pick};
use crate::library::{self, Stamp};
use crate::library_merge::{join, lacks, Agreed, Revs, Sent, Snapshot};
use crate::social::secret_store::write_private;

const SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";
const FILE_NAME: &str = "lfly-library.json";
/// How often the computer looks for the phone's changes while it is open.
const EVERY: Duration = Duration::from_secs(180);
/// The whole library up or down, on a slow line.
const TRANSFER: Duration = Duration::from_secs(180);

// --- files on this computer --------------------------------------------------------------------

fn config_dir() -> Option<PathBuf> {
    Some(crate::config_dir()?.join("lfly"))
}

#[derive(Clone, Deserialize)]
struct Client {
    client_id: String,
    client_secret: String,
}

/// Where a [Drive] keeps its files: the listener's own folders, or others in tests.
#[derive(Clone, Default)]
struct Places {
    /// `google-oauth.json` and `drive.json`; None: `~/.config/lfly`.
    config: Option<PathBuf>,
    /// The library files; None: [library::dir].
    library: Option<PathBuf>,
}

impl Places {
    fn config(&self) -> Option<PathBuf> {
        self.config.clone().or_else(config_dir)
    }

    fn library(&self) -> Result<PathBuf, String> {
        match &self.library {
            Some(dir) => Ok(dir.clone()),
            None => library::dir(),
        }
    }


    /// The OAuth client: Google's downloaded JSON (`{"installed": {...}}`) or the bare fields.
    fn client(&self) -> Option<Client> {
        let text = std::fs::read_to_string(self.config()?.join("google-oauth.json")).ok()?;
        let v: Value = serde_json::from_str(&text).ok()?;
        let inner = v.get("installed").cloned().unwrap_or(v);
        serde_json::from_value(inner).ok()
    }

    fn saved_path(&self) -> Option<PathBuf> {
        Some(self.config()?.join("drive.json"))
    }

    fn load_saved(&self) -> Saved {
        self.saved_path().and_then(|p| std::fs::read(p).ok()).and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()
    }

    fn store_saved(&self, s: &Saved) -> Result<(), String> {
        let path = self.saved_path().ok_or("Nessuna cartella di configurazione")?;
        write_private(&path, &serde_json::to_string(s).map_err(|e| e.to_string())?)
    }
}

#[derive(Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct Saved {
    refresh_token: String,
    email: Option<String>,
    enabled: bool,
    base: Agreed,
    last_sync: Option<u64>,
}

/// The file on Drive: which one, and when it was last written.
#[derive(Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct File {
    id: String,
    modified_time: String,
}

fn signed_out() -> String {
    pick("Google Drive chiede un nuovo accesso: collegalo di nuovo", "Google Drive needs a new sign-in: connect it again", "Google Drive cere o nouă conectare: conectează-l din nou").into()
}

fn now_s() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs())
}

// --- Google ------------------------------------------------------------------------------------

/// What a sync did, for the window.
#[derive(Clone)]
pub enum Event {
    /// The library files were rewritten: show them again.
    LibraryChanged,
    Status(Status),
}

pub struct Drive {
    places: Places,
    listener: Box<dyn Fn(Event) + Send + Sync>,
    http: reqwest::Client,
    state: Mutex<Saved>,
    token: Mutex<Option<(String, SystemTime)>>,
    /// One sync at a time.
    running: Mutex<()>,
    /// Where Drive is (a server of their own in the tests).
    api: String,
    /// The latest [Drive::changed], so that only the last of a burst of edits syncs.
    pending: AtomicU64,
    /// How the last sync left the file there and the library here.
    settled: std::sync::Mutex<Option<(String, Stamp)>>,
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct Status {
    /// The OAuth client file is there.
    pub configured: bool,
    pub signed_in: bool,
    pub enabled: bool,
    pub email: Option<String>,
    pub last_sync: Option<u64>,
}

impl Drive {
    /// The listener's Drive sync, on their own files. [listener] hears what a sync did.
    pub fn new(listener: impl Fn(Event) + Send + Sync + 'static) -> Self {
        Self::with(Places::default(), listener)
    }

    /// One that keeps `google-oauth.json` and `drive.json` in [config] and syncs the library in
    /// [library]: for tests, which must never touch the listener's own.
    pub fn at(config: PathBuf, library: PathBuf, listener: impl Fn(Event) + Send + Sync + 'static) -> Self {
        Self::with(Places { config: Some(config), library: Some(library) }, listener)
    }

    fn with(places: Places, listener: impl Fn(Event) + Send + Sync + 'static) -> Self {
        Drive {
            http: reqwest::Client::builder().timeout(Duration::from_secs(30)).build().unwrap_or_default(),
            state: Mutex::new(places.load_saved()),
            places,
            listener: Box::new(listener),
            token: Mutex::new(None),
            running: Mutex::new(()),
            api: "https://www.googleapis.com".into(),
            pending: AtomicU64::new(0),
            settled: std::sync::Mutex::new(None),
        }
    }

    pub async fn status(&self) -> Status {
        let s = self.state.lock().await;
        Status {
            configured: self.places.client().is_some(),
            signed_in: !s.refresh_token.is_empty(),
            enabled: s.enabled && !s.refresh_token.is_empty(),
            email: s.email.clone(),
            last_sync: s.last_sync,
        }
    }

    async fn access_token(&self) -> Result<String, String> {
        if let Some((t, until)) = self.token.lock().await.clone() {
            if SystemTime::now() < until {
                return Ok(t);
            }
        }
        let c = self.places.client().ok_or("Manca il file google-oauth.json")?;
        let refresh = self.state.lock().await.refresh_token.clone();
        if refresh.is_empty() {
            return Err(signed_out());
        }
        let r: Value = self
            .http
            .post("https://oauth2.googleapis.com/token")
            .form(&[("client_id", c.client_id.as_str()), ("client_secret", &c.client_secret), ("refresh_token", &refresh), ("grant_type", "refresh_token")])
            .send()
            .await
            .map_err(no_answer)?
            .json()
            .await
            .map_err(no_answer)?;
        let Some(token) = r.get("access_token").and_then(Value::as_str) else {
            let error = r.get("error").and_then(Value::as_str).unwrap_or("no access token");
            if error != "invalid_grant" {
                return Err(no_answer(format_args!("Google token: {error}")));
            }
            // Revoked or expired: sign in again.
            let mut s = self.state.lock().await;
            s.refresh_token.clear();
            let _ = self.places.store_saved(&s);
            return Err(signed_out());
        };
        let secs = r.get("expires_in").and_then(Value::as_u64).unwrap_or(3600).saturating_sub(120);
        *self.token.lock().await = Some((token.to_string(), SystemTime::now() + Duration::from_secs(secs)));
        Ok(token.to_string())
    }

    async fn find(&self, token: &str) -> Result<Option<File>, String> {
        let r: Value = self
            .http
            .get(format!("{}/drive/v3/files", self.api))
            .bearer_auth(token)
            .query(&[("spaces", "appDataFolder"), ("q", &format!("name = '{FILE_NAME}' and trashed = false")), ("fields", "files(id,modifiedTime)"), ("orderBy", "modifiedTime desc")])
            .send()
            .await
            .map_err(no_answer)?
            .error_for_status()
            .map_err(no_answer)?
            .json()
            .await
            .map_err(no_answer)?;
        Ok(r.pointer("/files/0").and_then(|f| File::deserialize(f).ok()))
    }

    async fn download(&self, token: &str, id: &str) -> Result<Sent, String> {
        let text = self
            .http
            .get(format!("{}/drive/v3/files/{id}", self.api))
            .bearer_auth(token)
            .query(&[("alt", "media")])
            .timeout(TRANSFER)
            .send()
            .await
            .map_err(no_answer)?
            .error_for_status()
            .map_err(no_answer)?
            .text()
            .await
            .map_err(no_answer)?;
        serde_json::from_str(&text).map_err(|e| format!("{}: {e}", pick("Il file su Drive non si legge", "The file on Drive can't be read", "Fișierul de pe Drive nu poate fi citit")))
    }

    async fn upload(&self, token: &str, id: Option<&str>, library: &Sent) -> Result<File, String> {
        let mut body = serde_json::to_value(library).map_err(|e| e.to_string())?;
        body["format"] = json!(1);
        body["updatedAt"] = json!(now_s() * 1000);
        body["device"] = json!("desktop");
        let bytes = serde_json::to_vec(&body).map_err(|e| e.to_string())?;
        let req = match id {
            Some(id) => self
                .http
                .patch(format!("{}/upload/drive/v3/files/{id}", self.api))
                .query(&[("uploadType", "media"), ("fields", "id,modifiedTime")])
                .header("Content-Type", "application/json")
                .body(bytes),
            None => {
                let boundary = format!("lfly{}", rand::thread_rng().gen::<u64>());
                let meta = json!({ "name": FILE_NAME, "parents": ["appDataFolder"], "mimeType": "application/json" });
                let mut multipart = format!("--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{meta}\r\n--{boundary}\r\nContent-Type: application/json\r\n\r\n").into_bytes();
                multipart.extend_from_slice(&bytes);
                multipart.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
                self.http
                    .post(format!("{}/upload/drive/v3/files", self.api))
                    .query(&[("uploadType", "multipart"), ("fields", "id,modifiedTime")])
                    .header("Content-Type", format!("multipart/related; boundary={boundary}"))
                    .body(multipart)
            }
        };
        req.bearer_auth(token).timeout(TRANSFER).send().await.map_err(no_answer)?.error_for_status().map_err(no_answer)?.json().await.map_err(no_answer)
    }

    /// Downloads, merges, writes here what changed and uploads what the file lacks.
    pub async fn sync(&self) -> Result<bool, String> {
        let _one = self.running.lock().await;
        let token = self.access_token().await?;
        let dir = self.places.library()?;
        let file = self.find(&token).await?;
        let mut changed_here = false;
        // Nothing new there or here since the last sync: no need to fetch the whole library.
        let same = file.as_ref().is_some_and(|f| *self.settled.lock().unwrap() == Some((f.modified_time.clone(), library::stamp(&dir))));
        if !same {
            // No file: nothing agreed with anyone, this library starts it.
            let Sent { library: theirs, revs: known } = match &file {
                Some(f) => self.download(&token, &f.id).await?,
                None => Sent { library: Snapshot::default(), revs: Some(Revs::new()) },
            };
            let agreed = self.state.lock().await.base.clone();
            let joined = join(&dir, &theirs, |library| Some(agreed.ancestor(library, known.as_ref(), &theirs)))?.ok_or("Libreria non disponibile")?;
            changed_here = joined.changed;
            if changed_here {
                (self.listener)(Event::LibraryChanged);
            }
            let (left, agreed) = match file {
                Some(f) if !lacks(&theirs, &joined.merged) => (f, agreed.both(&joined.library, &theirs, known)),
                f => {
                    let agreed = agreed.sending(&joined.library, known.as_ref(), &theirs, &joined.merged);
                    let sent = Sent { library: joined.merged, revs: Some(agreed.last.revs.clone()) };
                    (self.upload(&token, f.as_ref().map(|f| f.id.as_str()), &sent).await?, agreed)
                }
            };
            self.state.lock().await.base = agreed;
            *self.settled.lock().unwrap() = Some((left.modified_time, joined.stamp));
        }
        let mut s = self.state.lock().await;
        s.last_sync = Some(now_s());
        self.places.store_saved(&s)?;
        (self.listener)(Event::Status(Status { configured: true, signed_in: true, enabled: s.enabled, email: s.email.clone(), last_sync: s.last_sync }));
        Ok(changed_here)
    }

    /// Opens Google's sign-in in the browser and waits for its answer on a loopback port.
    pub async fn sign_in(&self) -> Result<(), String> {
        let c = self.places.client().ok_or("Manca il file google-oauth.json: guarda le istruzioni nelle Impostazioni")?;
        let listener = TcpListener::bind("127.0.0.1:0").map_err(|e| e.to_string())?;
        let redirect = format!("http://127.0.0.1:{}", listener.local_addr().map_err(|e| e.to_string())?.port());
        let b64 = base64::engine::general_purpose::URL_SAFE_NO_PAD;
        let verifier: String = {
            let mut rng = rand::thread_rng();
            (0..64).map(|_| rng.sample(rand::distributions::Alphanumeric) as char).collect()
        };
        let challenge = b64.encode(Sha256::digest(verifier.as_bytes()));
        let state: String = {
            let mut rng = rand::thread_rng();
            (0..24).map(|_| rng.sample(rand::distributions::Alphanumeric) as char).collect()
        };
        let url = reqwest::Url::parse_with_params(
            "https://accounts.google.com/o/oauth2/v2/auth",
            &[
                ("client_id", c.client_id.as_str()),
                ("redirect_uri", &redirect),
                ("response_type", "code"),
                ("scope", &format!("{SCOPE} openid email")),
                ("code_challenge", &challenge),
                ("code_challenge_method", "S256"),
                ("access_type", "offline"),
                ("prompt", "consent"),
                ("state", &state),
            ],
        )
        .map_err(|e| e.to_string())?;
        open_browser(url.as_str());

        let code = tokio::task::spawn_blocking(move || -> Result<String, String> {
            // Waking up now and then: the browser tab may be closed, and nothing ever comes.
            listener.set_nonblocking(true).map_err(|e| e.to_string())?;
            let started = std::time::Instant::now();
            loop {
                if started.elapsed() > Duration::from_secs(300) {
                    return Err(pick("Accesso non completato in tempo", "The sign-in was not completed in time", "Conectarea nu a fost finalizată la timp").into());
                }
                let mut stream = match listener.accept() {
                    Ok((stream, _)) => stream,
                    Err(e) if e.kind() == ErrorKind::WouldBlock => {
                        std::thread::sleep(Duration::from_millis(100));
                        continue;
                    }
                    Err(e) => return Err(e.to_string()),
                };
                // Browsers also open links they send nothing on: those do not keep the real one waiting.
                let _ = stream.set_nonblocking(false);
                let _ = stream.set_read_timeout(Some(Duration::from_secs(2)));
                let mut buf = [0u8; 4096];
                let n = stream.read(&mut buf).unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let path = req.split_whitespace().nth(1).unwrap_or("/");
                let Ok(u) = reqwest::Url::parse(&format!("http://127.0.0.1{path}")) else { continue };
                let q: HashMap<_, _> = u.query_pairs().into_owned().collect();
                if q.is_empty() {
                    // The browser asking for a favicon.
                    let _ = stream.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n");
                    continue;
                }
                let ok = q.get("state") == Some(&state) && q.contains_key("code");
                let cancelled = pick("Accesso annullato", "Sign-in cancelled", "Conectare anulată");
                let page = if ok {
                    pick(
                        "LFly è collegato a Google Drive. Puoi chiudere questa scheda.",
                        "LFly is connected to Google Drive. You can close this tab.",
                        "LFly este conectat la Google Drive. Poți închide această filă.",
                    )
                } else {
                    cancelled
                };
                let page = format!("<h2 style='font-family:sans-serif'>{page}</h2>");
                let _ = stream.write_all(format!("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{page}", page.len()).as_bytes());
                if ok {
                    return Ok(q["code"].clone());
                }
                log::warn!("Google Drive sign-in: {:?}", q.get("error"));
                return Err(cancelled.into());
            }
        })
        .await
        .map_err(|e| e.to_string())??;

        let r: Value = self
            .http
            .post("https://oauth2.googleapis.com/token")
            .form(&[
                ("client_id", c.client_id.as_str()),
                ("client_secret", &c.client_secret),
                ("code", &code),
                ("code_verifier", &verifier),
                ("redirect_uri", &redirect),
                ("grant_type", "authorization_code"),
            ])
            .send()
            .await
            .map_err(no_answer)?
            .json()
            .await
            .map_err(no_answer)?;
        // Only the error's name: the answer may hold a token.
        let refresh = r
            .get("refresh_token")
            .and_then(Value::as_str)
            .ok_or_else(|| no_answer(format_args!("Google Drive sign-in: {}", r.get("error").and_then(Value::as_str).unwrap_or("no refresh token"))))?;
        // The address, from the ID token's payload (no signature check needed: it came over TLS from Google).
        let email = r
            .get("id_token")
            .and_then(Value::as_str)
            .and_then(|t| t.split('.').nth(1))
            .and_then(|p| b64.decode(p.trim_end_matches('=')).ok())
            .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
            .and_then(|v| v.get("email").and_then(Value::as_str).map(str::to_string));
        if let Some(t) = r.get("access_token").and_then(Value::as_str) {
            let secs = r.get("expires_in").and_then(Value::as_u64).unwrap_or(3600).saturating_sub(120);
            *self.token.lock().await = Some((t.to_string(), SystemTime::now() + Duration::from_secs(secs)));
        }
        // After the sync under way, or it would write down what it agreed with the account before.
        let _one = self.running.lock().await;
        let mut s = self.state.lock().await;
        // Another account has a file of its own, which this library never met.
        if s.email != email {
            s.base = Agreed::default();
            *self.settled.lock().unwrap() = None;
        }
        s.refresh_token = refresh.to_string();
        s.email = email;
        s.enabled = true;
        self.places.store_saved(&s)
    }

    /// Turns the sync on or off (the saved choice only: the caller syncs when it turns on).
    pub async fn set_enabled(&self, enabled: bool) -> Result<(), String> {
        let mut s = self.state.lock().await;
        s.enabled = enabled;
        self.places.store_saved(&s)
    }

    /// Takes the access back from Google and forgets the account here.
    pub async fn sign_out(&self) -> Result<(), String> {
        // After the sync under way, or it would write down what it agreed with that account.
        let _one = self.running.lock().await;
        self.forget().await
    }

    async fn forget(&self) -> Result<(), String> {
        {
            let mut s = self.state.lock().await;
            if !s.refresh_token.is_empty() {
                let _ = self.http.post("https://oauth2.googleapis.com/revoke").form(&[("token", s.refresh_token.as_str())]).send().await;
            }
            *s = Saved::default();
            self.places.store_saved(&s)?;
        }
        *self.token.lock().await = None;
        *self.settled.lock().unwrap() = None;
        Ok(())
    }

    /// Deletes the library kept on Drive (the one on this computer stays) and disconnects, or the
    /// next sync would upload it again. After an error it is still connected: ask again.
    pub async fn delete_backup(&self) -> Result<(), String> {
        {
            // Held to the end: a sync waiting for its turn then finds no account.
            let _one = self.running.lock().await;
            let token = self.access_token().await?;
            // More than one, when two devices made theirs at the same moment.
            while let Some(File { id, .. }) = self.find(&token).await? {
                let r = self.http.delete(format!("{}/drive/v3/files/{id}", self.api)).bearer_auth(&token).send().await.map_err(|e| e.to_string())?;
                if r.status().as_u16() != 404 {
                    r.error_for_status().map_err(|e| e.to_string())?;
                }
            }
            self.forget().await?;
        }
        (self.listener)(Event::Status(self.status().await));
        Ok(())
    }

    /// Syncs at start, every few minutes, while it is on. Never returns: spawn it.
    pub async fn run(self: Arc<Self>) {
        tokio::time::sleep(Duration::from_secs(4)).await;
        loop {
            if self.status().await.enabled {
                if let Err(e) = self.sync().await {
                    log::warn!("drive sync: {e}");
                }
            }
            tokio::time::sleep(EVERY).await;
        }
    }

    /// The library was saved here: sync a little later, once the edits settle. Spawn what it
    /// returns; the call itself marks the edit, so that an older one still waiting gives way.
    pub fn changed(self: &Arc<Self>) -> impl Future<Output = ()> + Send + 'static {
        let ticket = self.pending.fetch_add(1, Ordering::SeqCst) + 1;
        let drive = self.clone();
        async move {
            tokio::time::sleep(Duration::from_secs(8)).await;
            if drive.pending.load(Ordering::SeqCst) != ticket {
                return;
            }
            if drive.status().await.enabled {
                if let Err(e) = drive.sync().await {
                    log::warn!("drive sync: {e}");
                }
            }
        }
    }
}

fn open_browser(url: &str) {
    #[cfg(target_os = "linux")]
    let r = std::process::Command::new("xdg-open").arg(url).spawn();
    #[cfg(target_os = "macos")]
    let r = std::process::Command::new("open").arg(url).spawn();
    #[cfg(target_os = "windows")]
    let r = std::process::Command::new("rundll32").args(["url.dll,FileProtocolHandler", url]).spawn();
    if let Err(e) = r {
        log::warn!("browser: {e}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn the_choice_is_kept_in_its_own_folder_and_signed_out_means_off() {
        let tmp = std::env::temp_dir().join(format!("lfly-drive-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let drive = Drive::at(tmp.clone(), tmp.clone(), |_| {});
        let s = drive.status().await;
        assert!(!s.configured && !s.signed_in && !s.enabled);
        // On, but nobody is signed in: still off for the loop, and no sync without an account.
        drive.set_enabled(true).await.unwrap();
        assert!(tmp.join("drive.json").exists());
        assert!(!drive.status().await.enabled);
        assert!(drive.sync().await.is_err());
        // The JSON as the console downloads it.
        std::fs::write(tmp.join("google-oauth.json"), r#"{"installed":{"client_id":"x","client_secret":"y"}}"#).unwrap();
        assert!(drive.status().await.configured);
        std::fs::remove_dir_all(&tmp).ok();
    }

    type Then = std::sync::Mutex<Option<Box<dyn FnOnce() + Send>>>;

    /// Google Drive on 127.0.0.1: the files, and what to do while a request waits.
    #[derive(Default)]
    struct Cloud {
        /// Id, content and when it was written (a counter), in the order they were made.
        files: std::sync::Mutex<Vec<(String, String, u64)>>,
        clock: AtomicU64,
        asked: std::sync::Mutex<Vec<&'static str>>,
        while_downloading: Then,
        before_upload: Then,
        down: bool,
    }

    impl Cloud {
        fn start(self) -> (String, Arc<Cloud>) {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let api = format!("http://{}", listener.local_addr().unwrap());
            let cloud = Arc::new(self);
            let shared = cloud.clone();
            std::thread::spawn(move || {
                for mut s in listener.incoming().flatten() {
                    let cloud = shared.clone();
                    std::thread::spawn(move || {
                        let mut request = Vec::new();
                        let mut buf = [0u8; 65536];
                        let (head, size) = loop {
                            let n = s.read(&mut buf).unwrap_or(0);
                            if n == 0 {
                                return;
                            }
                            request.extend_from_slice(&buf[..n]);
                            if let Some(end) = request.windows(4).position(|w| w == b"\r\n\r\n") {
                                let head = String::from_utf8_lossy(&request[..end]).to_string();
                                let size = head.lines().find_map(|l| l.to_lowercase().strip_prefix("content-length:").map(|v| v.trim().parse::<usize>().unwrap()));
                                break (head, end + 4 + size.unwrap_or(0));
                            }
                        };
                        while request.len() < size {
                            let n = s.read(&mut buf).unwrap_or(0);
                            if n == 0 {
                                return;
                            }
                            request.extend_from_slice(&buf[..n]);
                        }
                        let body = String::from_utf8_lossy(&request[head.len() + 4..]).to_string();
                        let (status, body) = cloud.answer(head.lines().next().unwrap(), &body);
                        let _ = write!(s, "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len());
                    });
                }
            });
            (api, cloud)
        }

        fn answer(&self, request: &str, body: &str) -> (&'static str, String) {
            if self.down {
                return ("503 X", String::new());
            }
            let mut words = request.split(' ');
            let (method, url) = (words.next().unwrap(), words.next().unwrap());
            let path = url.split('?').next().unwrap();
            let id = path.strip_prefix("/upload").unwrap_or(path).strip_prefix("/drive/v3/files/").map(str::to_string);
            let then = |t: &Then| {
                let t = t.lock().unwrap().take();
                if let Some(t) = t {
                    t()
                }
            };
            let said = |f: &(String, String, u64)| json!({ "id": f.0, "modifiedTime": format!("t{}", f.2) });
            self.asked.lock().unwrap().push(match (method, &id) {
                ("GET", None) => "find",
                ("GET", Some(_)) => "download",
                ("DELETE", _) => "delete",
                _ => "upload",
            });
            match (method, id) {
                ("GET", None) => {
                    let mut files = self.files.lock().unwrap().clone();
                    files.sort_by_key(|f| std::cmp::Reverse(f.2));
                    ("200 OK", json!({ "files": files.iter().map(said).collect::<Vec<_>>() }).to_string())
                }
                ("GET", Some(id)) => {
                    let content = self.files.lock().unwrap().iter().find(|f| f.0 == id).unwrap().1.clone();
                    then(&self.while_downloading);
                    ("200 OK", content)
                }
                ("DELETE", id) => {
                    self.files.lock().unwrap().retain(|f| Some(&f.0) != id.as_ref());
                    ("204 X", String::new())
                }
                (_, id) => {
                    then(&self.before_upload);
                    let now = self.clock.fetch_add(1, Ordering::SeqCst) + 1;
                    let mut files = self.files.lock().unwrap();
                    let content = body[body.find("{\"").unwrap()..].to_string();
                    let at = match id {
                        Some(id) => files.iter().position(|f| f.0 == id).unwrap(),
                        None => {
                            // The library is the second part.
                            let part = body.split("\r\n\r\n").nth(2).unwrap();
                            files.push((format!("f{now}"), part[..part.rfind('}').unwrap() + 1].to_string(), now));
                            return ("200 OK", said(files.last().unwrap()).to_string());
                        }
                    };
                    files[at].1 = content;
                    files[at].2 = now;
                    ("200 OK", said(&files[at]).to_string())
                }
            }
        }

        fn put(&self, content: Value) {
            let now = self.clock.fetch_add(1, Ordering::SeqCst) + 1;
            *self.files.lock().unwrap() = vec![("f".into(), content.to_string(), now)];
        }

        fn content(&self) -> Value {
            serde_json::from_str(&self.files.lock().unwrap().last().unwrap().1).unwrap()
        }

        /// What was asked since the last time.
        fn asked(&self) -> Vec<&'static str> {
            std::mem::take(&mut *self.asked.lock().unwrap())
        }
    }

    /// A computer connected to [api], with a library folder of its own.
    fn computer(name: &str, api: &str, favorites: &str) -> (Arc<Drive>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("lfly-drive-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        library::save(&dir, library::FAVORITES, &songs(favorites)).unwrap();
        let mut d = Drive::at(dir.clone(), dir.clone(), |_| {});
        d.api = api.to_string();
        // Access without a refresh token: nothing here can ask Google.
        d.token = Mutex::new(Some(("t".into(), SystemTime::now() + Duration::from_secs(60))));
        d.state = Mutex::new(Saved { enabled: true, ..Default::default() });
        (Arc::new(d), dir)
    }

    fn songs(ids: &str) -> Value {
        ids.split_whitespace().map(|id| json!({ "id": id })).collect()
    }

    fn said(list: &Value) -> String {
        list.as_array().unwrap().iter().map(|t| t["id"].as_str().unwrap()).collect::<Vec<_>>().join(" ")
    }

    fn here(dir: &std::path::Path) -> String {
        said(&library::load(dir).favorites)
    }

    #[tokio::test]
    async fn the_backup_is_deleted_or_the_error_said() {
        let (api, _) = Cloud { down: true, ..Default::default() }.start();
        let (d, _) = computer("delete-down", &api, "a");
        assert!(d.delete_backup().await.is_err());
        assert!(d.state.lock().await.enabled, "still connected");

        let (api, cloud) = Cloud::default().start();
        *cloud.files.lock().unwrap() = vec![("a".into(), "{}".into(), 1), ("b".into(), "{}".into(), 2)];
        let (d, dir) = computer("delete", &api, "a");
        d.delete_backup().await.unwrap();
        assert!(cloud.files.lock().unwrap().is_empty());
        assert!(!d.state.lock().await.enabled);
        assert!(d.sync().await.is_err(), "disconnected");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn two_devices_meet_in_the_file() {
        let (api, cloud) = Cloud::default().start();
        let ((a, a_dir), (b, b_dir)) = (computer("meet-a", &api, "a1 both"), computer("meet-b", &api, "b1 both"));
        assert!(!a.sync().await.unwrap());
        assert!(b.sync().await.unwrap());
        assert!(a.sync().await.unwrap());
        assert_eq!((here(&a_dir), here(&b_dir)), ("b1 a1 both".into(), "b1 a1 both".into()));
        // A deletion travels, and so does what the next start reads of it.
        library::save(&a_dir, library::FAVORITES, &songs("b1 both")).unwrap();
        a.sync().await.unwrap();
        let mut again = Drive::at(b_dir.clone(), b_dir.clone(), |_| {});
        again.api = api;
        again.token = Mutex::new(Some(("t".into(), SystemTime::now() + Duration::from_secs(60))));
        again.sync().await.unwrap();
        assert_eq!(here(&b_dir), "b1 both");
        assert_eq!(cloud.content()["device"], "desktop");
        for d in [a_dir, b_dir] {
            std::fs::remove_dir_all(&d).ok();
        }
    }

    #[tokio::test]
    async fn nothing_new_is_neither_fetched_nor_sent() {
        let (api, cloud) = Cloud::default().start();
        let ((a, a_dir), (b, b_dir)) = (computer("idle-a", &api, "a1 both"), computer("idle-b", &api, "b1 both"));
        for d in [&a, &b, &a, &b] {
            d.sync().await.unwrap();
        }
        cloud.asked();
        for d in [&a, &b, &a, &b] {
            assert!(!d.sync().await.unwrap());
        }
        assert_eq!(cloud.asked(), ["find"; 4]);
        // Another order is each device's own: read here, not sent.
        library::save(&a_dir, library::FAVORITES, &songs("both a1 b1")).unwrap();
        a.sync().await.unwrap();
        assert_eq!(cloud.asked(), ["find", "download"]);
        // The first sync after a start reads the file once.
        library::edit(&b_dir, library::FAVORITES, |l| l.insert(0, json!({ "id": "n" }))).unwrap();
        b.sync().await.unwrap();
        assert_eq!(cloud.asked(), ["find", "download", "upload"]);
        a.sync().await.unwrap();
        assert_eq!(cloud.asked(), ["find", "download"]);
        assert_eq!(here(&a_dir), "both a1 n b1");
        for d in [a_dir, b_dir] {
            std::fs::remove_dir_all(&d).ok();
        }
    }

    #[tokio::test]
    async fn a_song_hearted_during_the_download_stays() {
        let (api, cloud) = Cloud::default().start();
        cloud.put(json!({ "favorites": songs("phone") }));
        let (d, dir) = computer("meanwhile", &api, "a");
        let there = dir.clone();
        *cloud.while_downloading.lock().unwrap() = Some(Box::new(move || {
            library::edit(&there, library::FAVORITES, |l| l.insert(0, json!({ "id": "new" }))).unwrap();
        }));
        d.sync().await.unwrap();
        assert_eq!(here(&dir), "new a phone");
        assert_eq!(said(&cloud.content()["favorites"]), "new a phone");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn devices_that_write_over_each_other_lose_nothing() {
        let (api, cloud) = Cloud::default().start();
        let ((a, a_dir), (b, b_dir)) = (computer("race-a", &api, "x y"), computer("race-b", &api, "x y"));
        for d in [&a, &b] {
            d.sync().await.unwrap();
        }
        // Both add a song, and A deletes y. A reads the file and, before it writes its own, B does.
        library::save(&a_dir, library::FAVORITES, &songs("a1 x")).unwrap();
        library::save(&b_dir, library::FAVORITES, &songs("b1 x y")).unwrap();
        let other = b.clone();
        *cloud.before_upload.lock().unwrap() = Some(Box::new(move || {
            tokio::runtime::Runtime::new().unwrap().block_on(other.sync()).unwrap();
        }));
        a.sync().await.unwrap();
        assert_eq!(said(&cloud.content()["favorites"]), "a1 x", "B's song is not in the file");
        b.sync().await.unwrap();
        assert_eq!(here(&b_dir), "b1 a1 x", "but it is still on B, and y is not");
        a.sync().await.unwrap();
        assert_eq!(here(&a_dir), "b1 a1 x");
        for d in [a_dir, b_dir] {
            std::fs::remove_dir_all(&d).ok();
        }
    }

    #[tokio::test]
    async fn an_older_version_that_wrote_over_the_file_deletes_nothing() {
        let (api, cloud) = Cloud::default().start();
        cloud.put(json!({ "favorites": songs("x y") }));
        let (d, dir) = computer("older", &api, "x y");
        d.sync().await.unwrap();
        library::save(&dir, library::FAVORITES, &songs("a1 x y")).unwrap();
        d.sync().await.unwrap();
        assert_eq!(said(&cloud.content()["favorites"]), "a1 x y");
        // An older LFly had read the file before a1 was in it.
        cloud.put(json!({ "favorites": songs("old x") }));
        d.sync().await.unwrap();
        assert_eq!(here(&dir), "a1 old x", "a1 stays; y was deleted there");
        // One that had read it: what it lacks now, it deleted.
        cloud.put(json!({ "favorites": songs("old x") }));
        library::save(&dir, library::FAVORITES, &songs("a2 a1 old x")).unwrap();
        d.sync().await.unwrap();
        cloud.put(json!({ "favorites": songs("a2 x") }));
        d.sync().await.unwrap();
        assert_eq!(here(&dir), "a2 x");
        std::fs::remove_dir_all(&dir).ok();
    }

    /// Three devices that edit at random and often write over each other: no song disappears that
    /// nobody deleted, none comes back that somebody did, and in the end they are all the same.
    #[tokio::test]
    async fn whatever_overlaps_no_song_disappears() {
        use rand::{rngs::StdRng, SeedableRng};
        use std::collections::BTreeSet;
        for seed in 0..6 {
            let mut rng = StdRng::seed_from_u64(seed);
            let (api, cloud) = Cloud::default().start();
            let all: Vec<_> = (0..3).map(|i| computer(&format!("random{seed}-{i}"), &api, &format!("k{i} l{i}"))).collect();
            let mut alive: BTreeSet<String> = (0..3).flat_map(|i| [format!("k{i}"), format!("l{i}")]).collect();
            for n in 0..40 {
                let (_, dir) = &all[rng.gen_range(0..3)];
                let (id, removes, at) = (format!("s{n}"), rng.gen_bool(0.3), rng.gen_range(0..1000usize));
                library::edit(dir, library::FAVORITES, |l| {
                    if removes {
                        let some: Vec<usize> = (0..l.len()).filter(|i| l[*i]["id"].as_str().unwrap().starts_with('s')).collect();
                        if !some.is_empty() {
                            alive.remove(l.remove(some[at % some.len()])["id"].as_str().unwrap());
                        }
                    } else {
                        l.insert(at % (l.len() + 1), json!({ "id": id }));
                        alive.insert(id);
                    }
                })
                .unwrap();
                let one = rng.gen_range(0..3);
                if rng.gen_bool(0.5) {
                    let other = all[(one + rng.gen_range(1..3)) % 3].0.clone();
                    *cloud.before_upload.lock().unwrap() = Some(Box::new(move || {
                        tokio::runtime::Runtime::new().unwrap().block_on(other.sync()).unwrap();
                    }));
                }
                all[one].0.sync().await.unwrap();
                *cloud.before_upload.lock().unwrap() = None;
            }
            for _ in 0..3 {
                for (d, _) in &all {
                    d.sync().await.unwrap();
                }
            }
            let set = |s: String| s.split(' ').map(String::from).collect::<BTreeSet<_>>();
            let file = set(said(&cloud.content()["favorites"]));
            assert_eq!(file, alive, "seed {seed}");
            for (_, dir) in &all {
                assert_eq!(set(here(dir)), file, "seed {seed}");
                std::fs::remove_dir_all(dir).ok();
            }
        }
    }

    #[test]
    fn another_accounts_file_was_never_met() {
        // What an older version kept: still read, and nothing said about which merge it was.
        let old: Saved = serde_json::from_value(json!({ "refreshToken": "r", "email": "x", "enabled": true, "base": { "favorites": ["a"], "playlists": ["p"] }, "lastSync": 5 })).unwrap();
        assert_eq!((old.base.last.favorites.len(), old.base.last.playlists.len()), (1, 1));
        assert!(old.base.last.revs.is_empty());
    }
}
