//! The conversations against the fake Firebase of the deletion's tests, which also counts what is
//! read: that is what LFly's users share, and what ends first.

use std::time::{Duration, Instant};

use serde_json::json;

use super::chat::SocialClient;
use super::delete_tests::{at, cloud, Cloud, World, CHAT, FRIEND, ME};
use super::ChatThread;

const CHAT_ID: &str = "1me_9friend";

/// A friend writes: from a phone (`last.at`) or from a computer (`lastAt`).
fn they_write(c: &mut Cloud, id: &str, second: usize, phone: bool) {
    c.put(&format!("{CHAT}/messages/{id}"), json!({ "from": FRIEND, "text": id, "sentAt": at(second) }));
    let (field, value) = if phone {
        ("last", json!({ "mapValue": { "fields": { "text": { "stringValue": "🔒" }, "at": at(second) } } }))
    } else {
        ("lastAt", at(second))
    };
    c.docs.get_mut(CHAT).unwrap().insert(field.into(), value);
}

struct Looker {
    client: SocialClient,
    world: World,
    start: Instant,
}

impl Looker {
    fn new(c: Cloud) -> Self {
        let world = World::new(c);
        Self { client: world.device(), world, start: Instant::now() }
    }

    /// The conversation [secs] after the start, and what looking at it cost.
    async fn look(&self, secs: f32, open: bool, on_screen: bool) -> (ChatThread, Vec<String>) {
        self.cloud(|c| c.reads.clear());
        let at = self.start + Duration::from_secs_f32(secs);
        let t = self.client.look(open.then_some(CHAT_ID), on_screen, at).await.unwrap();
        // Asked together: they arrive in any order.
        let mut reads = self.cloud(|c| std::mem::take(&mut c.reads));
        reads.sort();
        (t.into_iter().find(|t| t.friend.uid == FRIEND).unwrap(), reads)
    }

    fn cloud<T>(&self, f: impl FnOnce(&mut Cloud) -> T) -> T {
        f(&mut self.world.cloud.lock().unwrap())
    }
}

fn texts(t: &ChatThread) -> Vec<&str> {
    t.messages.iter().map(|m| m.text.as_str()).collect()
}

#[tokio::test]
async fn a_conversation_on_screen_is_read_whole_only_once() {
    let l = Looker::new(cloud(200));
    let (t, cost) = l.look(0., true, true).await;
    assert_eq!((t.messages.len(), t.last_message.unwrap().id.as_str()), (150, "mine00199"));
    assert_eq!(cost.len(), 156, "the chat, five pages and its messages");

    // Ten minutes, a look every two seconds or so.
    let mut reads = 0;
    for i in 1..=272 {
        let (t, cost) = l.look(i as f32 * 2.2, true, true).await;
        assert_eq!(t.messages.len(), 150);
        reads += cost.len();
    }
    // (272 × 156 = 42,432 when everything was read each time.)
    assert!(reads < 1_200, "{reads}");
}

#[tokio::test]
async fn away_from_the_chats_only_what_is_new_is_read() {
    let l = Looker::new(cloud(200));
    let (t, cost) = l.look(0., true, false).await;
    assert_eq!((t.messages.len(), t.last_message.unwrap().id.as_str()), (0, "mine00199"));
    assert_eq!(t.friend.name, "Pal");
    assert_eq!(cost, [CHAT, "chats/1me_9friend/messages/mine00199", "users/9friend"]);
    for i in 1..20 {
        assert_eq!(l.look(i as f32 * 20., true, false).await.1, [CHAT]);
    }
    // One message: one more.
    l.cloud(|c| they_write(c, "new", 5_000, true));
    let (t, cost) = l.look(400., true, false).await;
    assert_eq!((t.unread(), cost.len()), (true, 2));
    assert_eq!(l.look(420., true, false).await.1, [CHAT]);
}

#[tokio::test]
async fn a_new_message_shows_at_the_next_look() {
    let l = Looker::new(cloud(20));
    l.look(0., true, true).await;
    l.cloud(|c| they_write(c, "from a phone", 5_000, true));
    let (t, cost) = l.look(2., true, true).await;
    assert_eq!((t.messages.len(), texts(&t)[23]), (24, "from a phone"));
    assert!(cost.len() <= 4, "{cost:?}");
    l.cloud(|c| they_write(c, "from a computer", 5_001, false));
    let (t, _) = l.look(4., true, true).await;
    assert_eq!(texts(&t)[23..], ["from a phone", "from a computer"]);
    assert_eq!(t.last_message.unwrap().text, "from a computer");
}

#[tokio::test]
async fn an_answer_that_does_not_come_empties_nothing() {
    let l = Looker::new(cloud(20));
    let (before, _) = l.look(0., true, true).await;
    let messages = format!("{CHAT}/messages");
    l.cloud(|c| {
        they_write(c, "later", 5_000, true);
        c.broken.extend([messages.clone(), format!("users/{FRIEND}"), format!("users/{FRIEND}/shared/presence")]);
    });
    for secs in [2., 40., 2_000.] {
        let (t, _) = l.look(secs, true, true).await;
        assert_eq!(t.messages, before.messages);
        assert_eq!((&t.friend.name, &t.friend.username, &t.presence), (&before.friend.name, &before.friend.username, &before.presence));
        assert!(!t.friend.deleted);
    }
    l.cloud(|c| c.broken.clear());
    assert_eq!(texts(&l.look(2_002., true, true).await.0).last(), Some(&"later"));
}

#[tokio::test]
async fn reactions_and_deletions_arrive() {
    let l = Looker::new(cloud(20));
    l.look(0., true, true).await;
    // Made here: at once, and nothing is read for them.
    l.client.set_reaction(CHAT_ID, "theirs1", Some("❤️")).await.unwrap();
    l.client.delete_message(CHAT_ID, "mine00019").await.unwrap();
    let (t, cost) = l.look(2., true, true).await;
    assert!(t.messages[1].heart_by_me && t.messages[1].my_reaction.as_deref() == Some("❤️"));
    assert_eq!((t.messages.len(), cost.len()), (22, 1));
    // Made by the friend: they leave no trace in the chat, and come within half a minute.
    l.cloud(|c| {
        c.docs.remove(&format!("{CHAT}/messages/theirs0"));
        c.docs.get_mut(&format!("{CHAT}/messages/mine00018")).unwrap().insert("reactions".into(), json!({ "mapValue": { "fields": { FRIEND: { "stringValue": "🔥" } } } }));
    });
    let (t, _) = l.look(31., true, true).await;
    assert_eq!((t.messages.len(), t.messages[20].friend_reaction.as_deref()), (21, Some("🔥")));
}

#[tokio::test]
async fn a_conversation_opened_before_shows_at_once() {
    let l = Looker::new(cloud(20));
    l.look(0., true, true).await;
    // Another one is on screen; then the server does not answer when this one is opened again.
    assert_eq!(l.look(5., false, true).await.0.messages.len(), 23);
    l.cloud(|c| c.broken.extend([format!("{CHAT}/messages")]));
    assert_eq!(l.look(1_000., true, true).await.0.messages.len(), 23);
}

// ── Sending ─────────────────────────────────────────────────────────────

async fn say(client: &SocialClient, text: &str) -> Result<String, String> {
    client.send_message(CHAT_ID, text, None, None, None, None).await
}

/// The words of every message of ours on the server, and whether they are encrypted.
fn sent(w: &World) -> Vec<(String, bool)> {
    let c = w.cloud.lock().unwrap();
    let mine = c.docs.iter().filter(|(p, d)| p.starts_with(&format!("{CHAT}/messages/")) && d["from"] == json!({ "stringValue": ME }));
    mine.map(|(_, d)| (d["text"]["stringValue"].as_str().unwrap().to_string(), d.contains_key("e2e"))).collect()
}

#[tokio::test]
async fn an_encrypted_message_reaches_the_friend() {
    let w = World::new(cloud(0));
    let (me, friend) = (w.device(), w.device_of(FRIEND, "BBBB-3333"));
    // Each publishes its keys.
    me.ensure_profile().await.unwrap();
    friend.ensure_profile().await.unwrap();
    say(&me, "ciao").await.unwrap();
    assert!(matches!(&sent(&w)[..], [(text, true)] if !text.contains("ciao")));
    let t = friend.fetch_threads(Some(CHAT_ID), true).await.unwrap();
    let t = t.iter().find(|t| t.friend.uid == ME).unwrap();
    assert_eq!(texts(t).last(), Some(&"ciao"));
    // And is read back here.
    let t = me.fetch_threads(Some(CHAT_ID), true).await.unwrap();
    assert_eq!(texts(&t[0]).last(), Some(&"ciao"));
}

#[tokio::test]
async fn no_answer_about_the_keys_never_sends_in_clear() {
    let w = World::new(cloud(0));
    let devices = format!("users/{FRIEND}/devices");
    w.cloud.lock().unwrap().broken.insert(devices.clone());
    assert!(say(&w.device(), "private").await.is_err());
    assert!(sent(&w).is_empty(), "{:?}", sent(&w));

    // A friend who has none (an older LFly), or a server that does not know them.
    w.cloud.lock().unwrap().broken.clear();
    say(&w.device(), "no keys").await.unwrap();
    w.cloud.lock().unwrap().refused.insert(devices.clone());
    say(&w.device(), "old rules").await.unwrap();
    let mut words = sent(&w);
    words.sort();
    assert_eq!(words, [("no keys".to_string(), false), ("old rules".to_string(), false)]);

    // One seen with keys is not written to in clear when they are not there.
    w.cloud.lock().unwrap().refused.clear();
    let me = w.device();
    w.device_of(FRIEND, "BBBB-3333").ensure_profile().await.unwrap();
    say(&me, "locked").await.unwrap();
    assert!(sent(&w).iter().any(|m| m.1));
    w.cloud.lock().unwrap().docs.retain(|p, _| !p.starts_with(&devices));
    me.forget_devices().await;
    assert!(say(&me, "again").await.is_err());
    assert_eq!(sent(&w).len(), 3);
}

#[tokio::test]
async fn a_message_nobody_could_read_is_not_sent() {
    let w = World::new(cloud(0));
    w.device_of(FRIEND, "BBBB-3333").ensure_profile().await.unwrap();
    // The keys it is signed with did not get to the server.
    let me = w.device();
    w.cloud.lock().unwrap().fail_next = 1;
    assert!(say(&me, "signed").await.is_err());
    assert!(sent(&w).is_empty());
    say(&me, "signed").await.unwrap();
    assert_eq!(sent(&w).len(), 1);
}

#[tokio::test]
async fn a_lost_answer_is_neither_an_error_nor_a_second_message() {
    let w = World::new(cloud(0));
    let me = w.device();
    w.cloud.lock().unwrap().lose_write = true;
    say(&me, "once").await.expect("it arrived");
    assert_eq!(sent(&w), [("once".to_string(), false)]);
}

#[tokio::test]
async fn another_account_does_not_find_these_conversations() {
    let w = World::new(cloud(5));
    let me = w.device();
    me.fetch_threads(Some(CHAT_ID), true).await.unwrap();
    me.sign_out().await;
    assert!(me.fetch_threads(Some(CHAT_ID), true).await.is_err());
    me.sign_in_with_google_token("google-other").await.unwrap();
    assert_eq!(me.fetch_threads(Some(CHAT_ID), true).await.unwrap(), []);
}
