//! The HTTP client of LFly Social: the addresses it asks (Google's; a server of their own in the
//! tests) and the gate that stops every write while the account is being deleted.

use std::ops::Deref;
use std::sync::Arc;
use std::time::Duration;

use tokio::sync::{RwLock, RwLockReadGuard};

use super::{FIREBASE_API_KEY, FIREBASE_PROJECT_ID};

#[derive(Clone)]
pub struct Http {
    client: reqwest::Client,
    firestore: String,
    identity: String,
    token: String,
    /// True: closed. A write holds it for reading until the server answers.
    gate: Arc<RwLock<bool>>,
}

impl Default for Http {
    fn default() -> Self {
        Self::at("https://firestore.googleapis.com", "https://identitytoolkit.googleapis.com", "https://securetoken.googleapis.com")
    }
}

impl Deref for Http {
    type Target = reqwest::Client;
    fn deref(&self) -> &reqwest::Client {
        &self.client
    }
}

impl Http {
    pub(super) fn at(firestore: &str, identity: &str, token: &str) -> Self {
        Self {
            client: reqwest::Client::builder().timeout(Duration::from_secs(20)).build().unwrap_or_default(),
            firestore: firestore.into(),
            identity: identity.into(),
            token: token.into(),
            gate: Arc::new(RwLock::new(false)),
        }
    }

    /// Closed from the start.
    pub(super) fn shut(self) -> Self {
        Self { gate: Arc::new(RwLock::new(true)), ..self }
    }

    /// Where the documents are.
    pub(super) fn documents(&self) -> String {
        format!("{}/v1/projects/{FIREBASE_PROJECT_ID}/databases/(default)/documents", self.firestore)
    }

    /// An Identity Toolkit method on accounts ("lookup", "delete"…).
    pub(super) fn accounts(&self, method: &str) -> String {
        format!("{}/v1/accounts:{method}?key={FIREBASE_API_KEY}", self.identity)
    }

    pub(super) fn refresh(&self) -> String {
        format!("{}/v1/token?key={FIREBASE_API_KEY}", self.token)
    }

    /// Held while something is written; refused when the gate is closed.
    pub(super) async fn writing(&self) -> Result<RwLockReadGuard<'_, bool>, String> {
        let gate = self.gate.read().await;
        if *gate {
            return Err(crate::lang::pick("L'account è in eliminazione", "The account is being deleted", "Contul este în curs de ștergere").into());
        }
        Ok(gate)
    }

    /// Waits for the writes on their way, then refuses the next ones until [Http::open].
    pub(super) async fn close(&self) {
        *self.gate.write().await = true;
    }

    pub(super) async fn open(&self) {
        *self.gate.write().await = false;
    }

    pub(super) async fn closed(&self) -> bool {
        *self.gate.read().await
    }
}
