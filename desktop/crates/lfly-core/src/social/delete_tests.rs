//! The account's deletion against a fake Firebase on 127.0.0.1, which refuses what
//! `firebase/firestore.rules` would refuse.

use std::collections::{BTreeMap, BTreeSet};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::{Arc, Mutex};

use serde_json::{json, Map, Value};

use super::auth::SavedAccount;
use super::chat::SocialClient;
use super::delete::{DeleteError, Step};
use super::firestore::{doc_name, plain_to_fs, val_timestamp_ms};
use super::http::Http;
use super::{now_ms, ACCOUNT_GONE};

pub(super) const ME: &str = "1me";
pub(super) const FRIEND: &str = "9friend";
pub(super) const CHAT: &str = "chats/1me_9friend";

#[derive(Default)]
pub(super) struct Cloud {
    pub docs: BTreeMap<String, Map<String, Value>>,
    /// Every document read, as Firestore counts them: also those that are not there, and one for a
    /// query that finds nothing.
    pub reads: Vec<String>,
    /// The server's clock, as [at].
    pub clock: usize,
    /// Google accounts with a Firebase one: Google token -> uid.
    accounts: BTreeMap<String, String>,
    /// What was deleted or cleared, in order ("auth" for the sign-in).
    log: Vec<String>,
    /// Answers 409 to the next writes (another writer on the same document).
    contended: usize,
    /// Answers 500 to every write from this one on.
    writes_left: Option<usize>,
    /// Answers 500 to the next writes.
    pub fail_next: usize,
    /// What accounts:delete answers instead of deleting.
    refuse_auth: Option<&'static str>,
    /// Deletes the sign-in, then hangs up without an answer.
    lose_answer: bool,
    /// Does the next write, then hangs up without an answer.
    pub lose_write: bool,
    /// The paths (of a collection: its queries) that answer 500.
    pub broken: BTreeSet<String>,
    /// The collections whose queries the rules refuse.
    pub refused: BTreeSet<String>,
}

impl Cloud {
    pub fn put(&mut self, path: &str, fields: Value) {
        let Value::Object(o) = fields else { panic!() };
        self.docs.insert(path.into(), o.iter().map(|(k, v)| (k.clone(), if v.get("timestampValue").is_some() { v.clone() } else { plain_to_fs(v) })).collect());
    }

    fn uid_exists(&self, uid: &str) -> bool {
        self.accounts.values().any(|u| u == uid)
    }

    /// `firestore.rules`, for a delete by [ME].
    fn may_delete(&self, path: &str) -> bool {
        let p: Vec<&str> = path.split('/').collect();
        let is = |field: &str| self.docs.get(path).is_some_and(|d| d.get(field) == Some(&json!({ "stringValue": ME })));
        match p.as_slice() {
            ["users", u] => *u == ME,
            ["users", u, "shared", d] => *u == ME && ["now", "card", "friends", "note", "presence"].contains(d),
            ["users", u, "private" | "devices" | "moments", _] => *u == ME,
            ["codes" | "usernames", _] => is("uid"),
            ["chats", _, "messages", _] => is("from"),
            ["chats", _, "live", "jam" | "jam_cmd" | "call"] => true,
            ["chats", _, "live", "call", "callerCandidates" | "calleeCandidates", _] => true,
            _ => false,
        }
    }

    fn commit(&mut self, body: &Value) -> (u16, Value) {
        let writes = body["writes"].as_array().unwrap();
        if self.contended > 0 {
            self.contended -= 1;
            return (409, json!({}));
        }
        if self.fail_next > 0 {
            self.fail_next -= 1;
            return (500, json!({}));
        }
        if let Some(n) = self.writes_left.as_mut() {
            if *n == 0 {
                return (500, json!({}));
            }
            *n -= 1;
        }
        let rel = |v: &Value| v.as_str().unwrap().strip_prefix(&doc_name("")).unwrap().to_string();
        let lookups = writes.iter().filter(|w| w["delete"].as_str().is_some_and(|d| d.contains("/chats/"))).count();
        if lookups > 20 || writes.iter().any(|w| w.get("delete").is_some_and(|d| !self.may_delete(&rel(d)))) {
            return (403, json!({}));
        }
        for w in writes {
            if let Some(d) = w.get("delete") {
                if self.docs.remove(&rel(d)).is_some() {
                    self.log.push(rel(d));
                }
                continue;
            }
            let path = rel(&w["update"]["name"]);
            let must = w["currentDocument"]["exists"].as_bool();
            if must == Some(true) && !self.docs.contains_key(&path) {
                return (404, json!({}));
            }
            if must == Some(false) && self.docs.contains_key(&path) {
                return (409, json!({ "error": { "status": "ALREADY_EXISTS" } }));
            }
            self.clock += 1;
            let now = at(self.clock);
            let doc = self.docs.entry(path.clone()).or_default();
            let new = w["update"]["fields"].as_object().cloned().unwrap_or_default();
            match w["updateMask"]["fieldPaths"].as_array() {
                None => *doc = new,
                Some(mask) => {
                    for f in mask {
                        let f = f.as_str().unwrap();
                        match f.split_once('.') {
                            Some((map, key)) => {
                                // As Firestore: a name that starts with a digit must be quoted.
                                assert!(key.starts_with('`') || !key.starts_with(|c: char| c.is_ascii_digit()), "{f}");
                                let key = key.trim_matches('`');
                                match new.get(map).and_then(|m| m["mapValue"]["fields"].get(key)) {
                                    Some(v) => set_in(doc, map, key, v.clone()),
                                    None => {
                                        if let Some(m) = doc.get_mut(map).and_then(|m| m.pointer_mut("/mapValue/fields")).and_then(Value::as_object_mut) {
                                            m.remove(key);
                                        }
                                    }
                                }
                            }
                            None => match new.get(f) {
                                Some(v) => drop(doc.insert(f.into(), v.clone())),
                                None => drop(doc.remove(f)),
                            },
                        }
                    }
                }
            }
            for t in w["updateTransforms"].as_array().into_iter().flatten().filter(|t| t["setToServerValue"] == "REQUEST_TIME") {
                match t["fieldPath"].as_str().unwrap().split_once('.') {
                    Some((map, key)) => set_in(doc, map, key.trim_matches('`'), now.clone()),
                    None => drop(doc.insert(t["fieldPath"].as_str().unwrap().into(), now.clone())),
                }
            }
            self.log.push(format!("write {path}"));
        }
        (200, json!({}))
    }

    fn query(&mut self, parent: &str, q: &Value) -> (u16, Value) {
        let prefix = format!("{}{}/", if parent.is_empty() { String::new() } else { format!("{parent}/") }, q["from"][0]["collectionId"].as_str().unwrap());
        let of = prefix.trim_end_matches('/');
        if self.broken.contains(of) {
            return (500, json!({}));
        }
        if self.refused.contains(of) {
            return (403, json!({}));
        }
        let filter = &q["where"]["fieldFilter"];
        let mut found: Vec<_> = self
            .docs
            .iter()
            .filter(|(p, _)| p.strip_prefix(&prefix).is_some_and(|rest| !rest.contains('/')))
            .filter(|(_, d)| {
                let Some(op) = filter["op"].as_str() else { return true };
                let has = d.get(filter["field"]["fieldPath"].as_str().unwrap());
                match op {
                    "EQUAL" => has == Some(&filter["value"]),
                    "ARRAY_CONTAINS" => has.is_some_and(|a| a["arrayValue"]["values"].as_array().unwrap().contains(&filter["value"])),
                    "LESS_THAN_OR_EQUAL" => has.is_some_and(|t| t["timestampValue"].as_str() <= filter["value"]["timestampValue"].as_str()),
                    "GREATER_THAN" => has.is_some_and(|t| val_timestamp_ms(t) > val_timestamp_ms(&filter["value"])),
                    _ => panic!("{op}"),
                }
            })
            .collect();
        if q.get("orderBy").is_some() {
            found.sort_by_key(|(_, d)| std::cmp::Reverse(d["sentAt"]["timestampValue"].as_str().unwrap().to_string()));
        }
        let limit = q["limit"].as_u64().unwrap_or(u64::MAX) as usize;
        found.truncate(limit);
        let mut rows: Vec<Value> = found.iter().map(|(p, d)| json!({ "document": { "name": doc_name(p), "fields": d } })).collect();
        let mut read: Vec<String> = found.iter().map(|(p, _)| p.to_string()).collect();
        if rows.is_empty() {
            rows.push(json!({ "readTime": "2026-01-01T00:00:00Z" }));
            read.push(of.into());
        }
        self.reads.extend(read);
        (200, rows.into())
    }

    /// The answer; None hangs up.
    fn answer(&mut self, method: &str, url: &str, body: &[u8]) -> Option<(u16, Value)> {
        let v: Value = serde_json::from_slice(body).unwrap_or_default();
        let refused = |code: &str| (400, json!({ "error": { "message": code } }));
        // An id token is "id-<uid>", a refresh token "refresh-<uid>".
        let of = |v: &Value| v["idToken"].as_str().unwrap().trim_start_matches("id-").to_string();
        if url.starts_with("/v1/accounts:signInWithIdp") {
            let google = v["postBody"].as_str().unwrap().split(['=', '&']).nth(1).unwrap().to_string();
            if !self.accounts.contains_key(&google) {
                if v["autoCreate"] == json!(false) {
                    return Some(refused("USER_NOT_FOUND"));
                }
                self.accounts.insert(google.clone(), google.clone());
            }
            let uid = &self.accounts[&google];
            return Some((200, json!({ "localId": uid, "idToken": format!("id-{uid}"), "refreshToken": format!("refresh-{uid}"), "expiresIn": "3600" })));
        }
        if url.starts_with("/v1/accounts:lookup") {
            return Some(if self.uid_exists(&of(&v)) { (200, json!({ "users": [{}] })) } else { refused("USER_NOT_FOUND") });
        }
        if url.starts_with("/v1/accounts:delete") {
            if let Some(code) = self.refuse_auth {
                return Some(refused(code));
            }
            let uid = of(&v);
            self.accounts.retain(|_, u| *u != uid);
            self.log.push("auth".into());
            return (!self.lose_answer).then(|| (200, json!({})));
        }
        if url.starts_with("/v1/token") {
            let form = String::from_utf8_lossy(body).to_string();
            let uid = form.rsplit("refresh-").next().unwrap().to_string();
            return Some(if self.uid_exists(&uid) { (200, json!({ "id_token": format!("id-{uid}"), "expires_in": "3600" })) } else { refused("USER_NOT_FOUND") });
        }
        let path = url.split_once("/documents").unwrap().1.trim_start_matches('/');
        if path == ":commit" {
            let answer = self.commit(&v);
            return (!std::mem::take(&mut self.lose_write)).then_some(answer);
        }
        if let Some(parent) = path.strip_suffix(":runQuery") {
            return Some(self.query(parent, &v["structuredQuery"]));
        }
        if self.broken.contains(path) {
            return Some((500, json!({})));
        }
        if method == "DELETE" {
            return Some(self.commit(&json!({ "writes": [{ "delete": doc_name(path) }] })));
        }
        self.reads.push(path.into());
        Some(match self.docs.get(path) {
            Some(d) => (200, json!({ "name": doc_name(path), "fields": d })),
            None => (404, json!({})),
        })
    }
}

fn serve(stream: TcpStream, cloud: &Mutex<Cloud>) -> std::io::Result<()> {
    let mut r = BufReader::new(stream.try_clone()?);
    let mut first = String::new();
    // A connection given up before its request (one of several sent together had failed).
    if r.read_line(&mut first)? == 0 {
        return Ok(());
    }
    let mut length = 0;
    loop {
        let mut h = String::new();
        if r.read_line(&mut h)? == 0 {
            return Ok(());
        }
        if h.trim().is_empty() {
            break;
        }
        if let Some(n) = h.to_ascii_lowercase().strip_prefix("content-length:") {
            length = n.trim().parse().unwrap();
        }
    }
    let mut body = vec![0; length];
    r.read_exact(&mut body)?;
    let mut words = first.split_whitespace();
    let (method, url) = (words.next().unwrap_or_default(), words.next().unwrap_or_default().replace("%60", "`"));
    let answer = cloud.lock().unwrap().answer(method, &url, &body);
    let Some((status, v)) = answer else { return Ok(()) };
    let text = v.to_string();
    let mut stream = stream;
    write!(stream, "HTTP/1.1 {status} X\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{text}", text.len())
}

fn set_in(doc: &mut Map<String, Value>, map: &str, key: &str, value: Value) {
    let m = doc.entry(map).or_insert_with(|| json!({ "mapValue": { "fields": {} } }));
    m["mapValue"]["fields"][key] = value;
}

/// A time of the server's, of a day long gone.
pub(super) fn at(second: usize) -> Value {
    json!({ "timestampValue": format!("2026-03-01T{:02}:{:02}:{:02}Z", second / 3600, second / 60 % 60, second % 60) })
}

/// An account with a friend and [mine] messages, and its friend's.
pub(super) fn cloud(mine: usize) -> Cloud {
    let mut c = Cloud { clock: 40_000, ..Default::default() };
    c.accounts = [("google-me".to_string(), ME.to_string()), ("google-friend".to_string(), FRIEND.to_string())].into();
    c.put(&format!("users/{ME}"), json!({ "name": "Me", "username": "me.me", "photoCustom": "x" }));
    c.put(&format!("users/{ME}/private/meta"), json!({ "code": "AAAA-2222" }));
    c.put(&format!("users/{ME}/private/card"), json!({ "hours": 3 }));
    for d in ["now", "card", "friends", "note", "presence"] {
        c.put(&format!("users/{ME}/shared/{d}"), json!({ "a": 1 }));
    }
    for n in 0..3 {
        c.put(&format!("users/{ME}/moments/m{n}"), json!({ "image": "x" }));
        c.put(&format!("users/{ME}/devices/d{n}"), json!({ "x25519": "x" }));
    }
    c.put("codes/AAAA-2222", json!({ "uid": ME }));
    c.put("usernames/me.me", json!({ "uid": ME }));
    c.put(&format!("users/{FRIEND}"), json!({ "name": "Friend", "username": "friend" }));
    c.put(&format!("users/{FRIEND}/shared/presence"), json!({ "state": "app" }));
    c.put("codes/BBBB-3333", json!({ "uid": FRIEND }));
    c.put("usernames/friend", json!({ "uid": FRIEND }));
    c.put(CHAT, json!({ "members": [ME, FRIEND], "inviteCode": "AAAA-2222", "names": { ME: "Me", FRIEND: "Pal" }, "read": { ME: 1, FRIEND: 2 }, "typing": { ME: 1 } }));
    for n in 0..mine {
        c.put(&format!("{CHAT}/messages/mine{n:05}"), json!({ "from": ME, "text": "mine", "sentAt": at(10 + n) }));
    }
    for n in 0..3 {
        c.put(&format!("{CHAT}/messages/theirs{n}"), json!({ "from": FRIEND, "text": "theirs", "sentAt": at(n) }));
    }
    preview(&mut c, 10 + mine);
    c.put(&format!("{CHAT}/live/jam"), json!({ "active": true }));
    c.put(&format!("{CHAT}/live/call"), json!({ "callerUid": ME }));
    c.put(&format!("{CHAT}/live/call/callerCandidates/c1"), json!({ "sdp": "x" }));
    c.put("chats/9friend_other", json!({ "members": [FRIEND, "other"] }));
    c.put("chats/9friend_other/messages/x", json!({ "from": FRIEND, "text": "x", "sentAt": at(1) }));
    c
}

fn preview(c: &mut Cloud, second: usize) {
    c.docs.get_mut(CHAT).unwrap().insert("last".into(), json!({ "mapValue": { "fields": { "text": { "stringValue": "🔒" }, "at": at(second) } } }));
}

pub(super) struct World {
    pub cloud: Arc<Mutex<Cloud>>,
    http: String,
}

impl World {
    pub fn new(c: Cloud) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let http = format!("http://{}", listener.local_addr().unwrap());
        let cloud = Arc::new(Mutex::new(c));
        let shared = cloud.clone();
        std::thread::spawn(move || {
            for s in listener.incoming().flatten() {
                let c = shared.clone();
                std::thread::spawn(move || serve(s, &c));
            }
        });
        Self { cloud, http }
    }

    pub fn device(&self) -> SocialClient {
        self.device_of(ME, "AAAA-2222")
    }

    pub fn device_of(&self, uid: &str, code: &str) -> SocialClient {
        let account = SavedAccount {
            uid: uid.into(),
            display_name: "Me".into(),
            refresh_token: format!("refresh-{uid}"),
            id_token: format!("id-{uid}"),
            expires_at_ms: now_ms() + 3_600_000,
            friend_code: code.into(),
            profile_seen: true,
            ..Default::default()
        };
        SocialClient::with(Http::at(&self.http, &self.http, &self.http), Some(account), false)
    }

    fn log(&self) -> Vec<String> {
        self.cloud.lock().unwrap().log.clone()
    }

    fn left(&self) -> Vec<String> {
        self.cloud.lock().unwrap().docs.keys().cloned().collect()
    }

    /// Only what belongs to others is still there, and nothing names the account but the chat.
    fn assert_gone(&self) {
        let c = self.cloud.lock().unwrap();
        assert!(!c.uid_exists(ME));
        assert!(c.uid_exists(FRIEND));
        let left: Vec<&str> = c.docs.keys().map(String::as_str).collect();
        assert_eq!(
            left,
            [
                CHAT,
                "chats/1me_9friend/messages/theirs0",
                "chats/1me_9friend/messages/theirs1",
                "chats/1me_9friend/messages/theirs2",
                "chats/9friend_other",
                "chats/9friend_other/messages/x",
                "codes/BBBB-3333",
                "usernames/friend",
                "users/9friend",
                "users/9friend/shared/presence",
            ]
        );
        let chat = &c.docs[CHAT];
        assert!(!chat.contains_key("last") && !chat.contains_key("inviteCode"));
        for map in ["names", "read", "typing"] {
            assert!(chat[map]["mapValue"]["fields"].get(ME).is_none(), "{map}");
        }
        assert!(chat["names"]["mapValue"]["fields"].get(FRIEND).is_some());
    }
}

async fn delete(device: &SocialClient) -> Result<(), DeleteError> {
    let fresh = device.reauthenticate("google-me").await?;
    device.delete_account(fresh, |_| {}).await
}

#[tokio::test]
async fn everything_goes_in_an_order_the_rules_allow() {
    let w = World::new(cloud(450));
    let device = w.device();
    let steps = Mutex::new(Vec::new());
    let fresh = device.reauthenticate("google-me").await.unwrap();
    assert!(w.log().is_empty(), "the sign-in alone changes nothing");
    device.delete_account(fresh, |s| steps.lock().unwrap().push(s)).await.unwrap();
    w.assert_gone();
    assert!(device.current_user().await.is_none(), "forgotten here");
    assert_eq!(*steps.lock().unwrap(), [Step::Chats { done: 0, of: 1 }, Step::Profile, Step::SignIn]);

    let log = w.log();
    let first = |p: &str| log.iter().position(|l| l.starts_with(p)).unwrap_or_else(|| panic!("{p}"));
    let last = |p: &str| log.iter().rposition(|l| l.starts_with(p)).unwrap();
    assert!(last(&format!("{CHAT}/messages/mine")) < first(&format!("users/{ME}/")));
    assert!(first("codes/AAAA-2222") < first(&format!("users/{ME}/private")));
    assert!(first("usernames/me.me") < last(&format!("users/{ME}")));
    assert!(last(&format!("users/{ME}/")) < log.iter().position(|l| *l == format!("users/{ME}")).unwrap());
    assert_eq!(log.last().unwrap(), "auth");
}

#[tokio::test]
async fn a_run_that_stops_anywhere_can_be_repeated() {
    let mut stops = 0;
    loop {
        let w = World::new(cloud(25));
        w.cloud.lock().unwrap().writes_left = Some(stops);
        let device = w.device();
        let done = delete(&device).await;
        if done.is_ok() {
            assert!(stops > 8, "it stopped at each write before");
            w.assert_gone();
            break;
        }
        assert_eq!(done, Err(DeleteError::Offline));
        assert!(w.cloud.lock().unwrap().uid_exists(ME), "the sign-in is the last to go");
        assert!(device.current_user().await.is_some(), "still signed in");
        // The server is back, and this device must still not write anything new. (A deletion that
        // was on its way when the server stopped can still arrive.)
        w.cloud.lock().unwrap().writes_left = None;
        let before = w.left();
        assert!(device.publish_presence("app").await.is_err());
        let _ = device.ensure_profile().await;
        assert_eq!(w.left().iter().filter(|p| !before.contains(p)).count(), 0);
        assert!(!w.log().iter().any(|l| l.starts_with("write users/")), "{:?}", w.log());
        delete(&device).await.unwrap();
        w.assert_gone();
        stops += 1;
    }
}

#[tokio::test]
async fn another_google_account_changes_nothing() {
    let w = World::new(cloud(2));
    let device = w.device();
    let before = w.left();
    for google in ["google-friend", "google-nobody"] {
        assert_eq!(device.reauthenticate(google).await.err(), Some(DeleteError::OtherAccount));
    }
    assert!(w.log().is_empty() && w.left() == before);
    assert_eq!(w.cloud.lock().unwrap().accounts.len(), 2, "and makes no account for it");
    device.publish_presence("app").await.expect("this device goes on as before");
}

#[tokio::test]
async fn success_only_when_the_sign_in_is_gone() {
    let w = World::new(cloud(2));
    w.cloud.lock().unwrap().refuse_auth = Some("CREDENTIAL_TOO_OLD_LOGIN_AGAIN");
    let device = w.device();
    assert_eq!(delete(&device).await, Err(DeleteError::TooOld));
    assert!(device.current_user().await.is_some());
    w.cloud.lock().unwrap().refuse_auth = Some("OPERATION_NOT_ALLOWED : no");
    assert!(matches!(delete(&device).await, Err(DeleteError::Refused(_))));
    w.cloud.lock().unwrap().refuse_auth = None;
    // Deleted, but the answer never came: asked, Google says so.
    w.cloud.lock().unwrap().lose_answer = true;
    delete(&device).await.unwrap();
    w.assert_gone();
    assert!(device.current_user().await.is_none());
}

#[tokio::test]
async fn an_account_already_gone_is_only_forgotten() {
    let w = World::new(cloud(0));
    let device = w.device();
    w.cloud.lock().unwrap().accounts.remove("google-me");
    delete(&device).await.unwrap();
    assert!(device.current_user().await.is_none());
    assert!(w.log().is_empty());
}

#[tokio::test]
async fn a_new_account_made_since_is_not_touched() {
    let w = World::new(cloud(0));
    let device = w.device();
    // The deletion did finish, and the person signed in anew on the phone: another uid.
    w.cloud.lock().unwrap().accounts.insert("google-me".into(), "new".into());
    delete(&device).await.unwrap();
    assert!(device.current_user().await.is_none());
    assert!(w.log().is_empty() && w.cloud.lock().unwrap().uid_exists("new"));
}

#[tokio::test]
async fn it_goes_on_after_a_restart() {
    let w = World::new(cloud(25));
    w.cloud.lock().unwrap().writes_left = Some(3);
    assert_eq!(delete(&w.device()).await, Err(DeleteError::Offline));
    w.cloud.lock().unwrap().writes_left = None;
    // What is on disk after the app was killed: the mark, and no short-lived token.
    let saved = SavedAccount { uid: ME.into(), refresh_token: format!("refresh-{ME}"), profile_seen: true, deletion_pending: true, ..Default::default() };
    let saved: SavedAccount = serde_json::from_str(&serde_json::to_string(&saved).unwrap()).unwrap();
    let device = SocialClient::with(Http::at(&w.http, &w.http, &w.http), Some(saved), false);
    let before = w.log();
    assert!(device.publish_presence("app").await.is_err());
    let _ = device.ensure_profile().await;
    assert_eq!(w.log(), before, "nothing published before it goes on");
    delete(&device).await.unwrap();
    w.assert_gone();
}

#[tokio::test]
async fn a_friend_writing_meanwhile_does_not_stop_it() {
    let w = World::new(cloud(2));
    w.cloud.lock().unwrap().contended = 2;
    delete(&w.device()).await.unwrap();
    w.assert_gone();
}

#[tokio::test]
async fn another_device_of_the_account_leaves_without_writing() {
    let w = World::new(cloud(2));
    let (here, there) = (w.device(), w.device());
    here.check_profile().await.unwrap();
    delete(&there).await.unwrap();
    let log = w.log();
    // Its token is still good for a while, but the profile is gone: nothing is made again.
    assert_eq!(here.check_profile().await, Err(ACCOUNT_GONE.into()));
    assert_eq!(here.ensure_profile().await.err().as_deref(), Some(ACCOUNT_GONE));
    assert!(here.left_elsewhere().await, "deleted for good");
    assert!(here.current_user().await.is_none());
    assert!(here.publish_presence("app").await.is_err());
    assert_eq!(w.log(), log);

    // One that was off: its token cannot be refreshed.
    let mut late = SavedAccount { uid: ME.into(), refresh_token: format!("refresh-{ME}"), friend_code: "AAAA-2222".into(), profile_seen: true, ..Default::default() };
    late.expires_at_ms = 0;
    let late = SocialClient::with(Http::at(&w.http, &w.http, &w.http), Some(late), false);
    assert_eq!(late.ensure_profile().await.err().as_deref(), Some(ACCOUNT_GONE));
    assert_eq!(w.log(), log);
}

#[tokio::test]
async fn a_new_sign_in_makes_a_new_profile() {
    let w = World::new(cloud(2));
    let device = w.device();
    delete(&device).await.unwrap();
    assert!(device.publish_presence("app").await.is_err());
    // The same person comes back, with the same Google account: a new, empty account.
    device.sign_in_with_google_token("google-me").await.unwrap();
    assert!(w.left().contains(&"users/google-me".to_string()));
    device.check_profile().await.unwrap();
    device.publish_presence("app").await.expect("it publishes again");
}

#[tokio::test]
async fn a_profile_that_does_not_answer_is_not_a_deleted_account() {
    let w = World::new(cloud(2));
    let device = w.device();
    w.cloud.lock().unwrap().broken.extend([format!("users/{ME}"), format!("users/{FRIEND}")]);
    assert_ne!(device.check_profile().await, Err(ACCOUNT_GONE.into()));
    let t = device.fetch_threads(None, true).await.unwrap();
    assert!(!t[0].friend.deleted);
    assert_eq!(t[0].friend.name, "Pal");
}

#[tokio::test]
async fn the_friend_keeps_the_chat_with_a_deleted_account() {
    let w = World::new(cloud(2));
    delete(&w.device()).await.unwrap();
    let friend = SavedAccount { uid: FRIEND.into(), refresh_token: format!("refresh-{FRIEND}"), friend_code: "BBBB-3333".into(), ..Default::default() };
    let friend = SocialClient::with(Http::at(&w.http, &w.http, &w.http), Some(friend), false);
    let t = friend.fetch_threads(Some("1me_9friend"), true).await.unwrap();
    let t = t.iter().find(|t| t.friend.uid == ME).unwrap();
    assert!(t.friend.deleted);
    assert_eq!(t.friend.name, "Account eliminato");
    assert_eq!(t.messages.iter().map(|m| m.text.as_str()).collect::<Vec<_>>(), ["theirs"; 3]);
}

#[tokio::test]
async fn the_preview_of_a_friends_message_stays() {
    let mut c = cloud(3);
    c.put(&format!("{CHAT}/messages/theirs9"), json!({ "from": FRIEND, "text": "theirs", "sentAt": at(50) }));
    preview(&mut c, 50);
    let w = World::new(c);
    delete(&w.device()).await.unwrap();
    assert!(w.cloud.lock().unwrap().docs[CHAT].contains_key("last"));
}
