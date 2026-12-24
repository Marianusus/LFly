//! What was last read of each conversation, so that a look asks the server only for what may have
//! changed: Firestore counts every document read, for all of LFly's users together, and stops
//! answering everybody once the day's share is used up.
//!
//! The chat's document is what tells: whoever sends a message also sets its `last.at` (phones) or
//! `lastAt` (computers, iPhones).

use std::collections::HashSet;
use std::sync::Arc;
use std::time::{Duration, Instant};

use super::firestore::{val_timestamp_ms, FsDoc};
use super::{ChatMessage, FriendNote, FriendPresence, NowListening, RemoteJamPreview};

/// How much of a conversation is read when it is opened.
pub(super) const HISTORY: usize = 150;
/// The newest messages, read again now and then while they are on screen: a reaction or a deletion
/// leaves no other trace.
pub(super) const RECENT: usize = 30;
const HISTORY_EVERY: Duration = Duration::from_secs(15 * 60);
const RECENT_EVERY: Duration = Duration::from_secs(30);
/// A message that could not be read yet (its keys were not there), or a chat without a time.
const UNSURE_EVERY: Duration = Duration::from_secs(60);
/// The rest of what is shown of a friend, each as often as it matters.
pub(super) const FRIEND_EVERY: Duration = Duration::from_secs(10 * 60);
pub(super) const LISTENING_EVERY: Duration = Duration::from_secs(15);
pub(super) const PRESENCE_EVERY: Duration = Duration::from_secs(30);
pub(super) const NOTE_EVERY: Duration = Duration::from_secs(60);
pub(super) const JAM_EVERY: Duration = Duration::from_secs(15);
/// An invitation to a Jam in the conversation on screen.
pub(super) const OPEN_JAM_EVERY: Duration = Duration::from_secs(4);
/// Messages sent together can arrive a little out of order.
const OVERLAP_MS: i64 = 2_000;
/// What stays in memory of a conversation that goes on.
const MOST: usize = 2 * HISTORY;

/// The messages one look asks for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Ask {
    Nothing,
    /// The newest one alone, for the list and the count of what is new.
    Newest,
    /// Those sent after this time.
    Since(i64),
    Recent,
    History,
}

/// Something read together with when.
pub(super) struct Kept<T> {
    at: Option<Instant>,
    pub value: T,
}

impl<T: Default> Default for Kept<T> {
    fn default() -> Self {
        Self { at: None, value: T::default() }
    }
}

impl<T> Kept<T> {
    pub fn due(&self, now: Instant, every: Duration) -> bool {
        self.at.is_none_or(|at| now.saturating_duration_since(at) >= every)
    }

    pub fn never(&self) -> bool {
        self.at.is_none()
    }

    pub fn put(&mut self, value: T, now: Instant) {
        self.value = value;
        self.at = Some(now);
    }
}

/// The friend's own page.
#[derive(Clone, Debug, Default, PartialEq)]
pub(super) enum Friend {
    /// No answer yet.
    #[default]
    Unknown,
    /// The account was deleted.
    Gone,
    There { name: Option<String>, photo: Option<String>, username: Option<String> },
}

/// The messages of one conversation as last read.
#[derive(Default)]
pub(super) struct Messages {
    /// The chat's own time of its last message when [Messages::list] was read.
    mark: Option<i64>,
    /// Oldest first.
    list: Arc<Vec<ChatMessage>>,
    /// Some: they are its history, else only the newest one.
    history: Option<Instant>,
    /// When the newest were last read.
    recent: Option<Instant>,
    /// One of them could not be opened, and may be later.
    locked: bool,
}

/// One conversation as last seen.
#[derive(Default)]
pub(super) struct Seen {
    pub messages: Messages,
    pub friend: Kept<Friend>,
    pub listening: Kept<Option<NowListening>>,
    pub presence: Kept<Option<FriendPresence>>,
    pub note: Kept<Option<FriendNote>>,
    pub jam: Kept<Option<RemoteJamPreview>>,
}

/// When the chat's document says its last message was sent.
pub(super) fn mark_of(chat: &FsDoc) -> Option<i64> {
    let phones = chat.get_map("last").and_then(|m| m.get("at")).and_then(val_timestamp_ms);
    phones.max(chat.get_timestamp_ms("lastAt"))
}

impl Messages {
    /// What to ask of a conversation whose document says [mark]. [on_screen]: the chats are looked
    /// at; [open]: this one is.
    pub fn ask(&self, mark: Option<i64>, open: bool, on_screen: bool, now: Instant) -> Ask {
        let older = |at: Option<Instant>, than: Duration| at.is_none_or(|at| now.saturating_duration_since(at) >= than);
        if open && older(self.history, HISTORY_EVERY) {
            return Ask::History;
        }
        let unsure = on_screen && (self.locked || mark.is_none()) && older(self.recent, UNSURE_EVERY);
        let changed = self.recent.is_none() || self.mark != mark || unsure;
        match self.list.last() {
            _ if self.history.is_none() => if changed { Ask::Newest } else { Ask::Nothing },
            Some(newest) if changed && !unsure => Ask::Since(newest.sent_at_ms - OVERLAP_MS),
            _ if changed || (open && older(self.recent, RECENT_EVERY)) => Ask::Recent,
            _ => Ask::Nothing,
        }
    }

    /// Takes the answer to [ask]: [fresh] in order, oldest first. False: the newest one known is no
    /// longer there, so what else changed must be asked with [Ask::Recent].
    pub fn take(&mut self, ask: Ask, fresh: Vec<ChatMessage>, locked: bool, mark: Option<i64>, now: Instant) -> bool {
        // Everything after this time is in the answer.
        let from = match ask {
            Ask::Nothing => return true,
            Ask::Newest | Ask::History => None,
            Ask::Since(_) if fresh.is_empty() => return false,
            Ask::Since(at) => (fresh.len() < HISTORY).then_some(at),
            Ask::Recent => fresh.first().filter(|_| fresh.len() >= RECENT).map(|m| m.sent_at_ms),
        };
        self.list = Arc::new(match from {
            None => fresh,
            Some(from) => {
                let ids: HashSet<&str> = fresh.iter().map(|m| m.id.as_str()).collect();
                let mut all: Vec<ChatMessage> =
                    self.list.iter().filter(|m| m.sent_at_ms <= from && !ids.contains(m.id.as_str())).cloned().collect();
                all.extend(fresh);
                all.drain(..all.len().saturating_sub(MOST));
                all
            }
        });
        self.mark = mark;
        if matches!(ask, Ask::Since(_)) {
            self.locked |= locked;
        } else {
            self.locked = locked;
            self.recent = Some(now);
        }
        match ask {
            Ask::History => self.history = Some(now),
            Ask::Newest => self.history = None,
            _ => {}
        }
        true
    }

    /// A change made here, shown at once.
    pub fn edit(&mut self, message: &str, change: impl FnOnce(&mut ChatMessage)) {
        if let Some(m) = Arc::make_mut(&mut self.list).iter_mut().find(|m| m.id == message) {
            change(m);
        }
    }

    pub fn remove(&mut self, message: &str) {
        if self.list.iter().any(|m| m.id == message) {
            Arc::make_mut(&mut self.list).retain(|m| m.id != message);
            // The one before is the newest now: asked, where it is all there is to show.
            if self.list.is_empty() && self.history.is_none() {
                self.recent = None;
            }
        }
    }

    /// The whole conversation, when it was read: it shows at once when opened again.
    pub fn history(&self) -> Option<&Arc<Vec<ChatMessage>>> {
        self.history.map(|_| &self.list)
    }

    pub fn newest(&self) -> Option<&ChatMessage> {
        self.list.last()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m(id: usize, at: i64) -> ChatMessage {
        ChatMessage {
            id: format!("m{id}"),
            chat_id: "a_b".into(),
            from_me: false,
            text: format!("{id}"),
            track: None,
            playlist: None,
            image: None,
            audio: None,
            audio_duration_ms: 0,
            reply_to: None,
            sent_at_ms: at,
            my_reaction: None,
            friend_reaction: None,
            heart_by_me: false,
            heart_by_friend: false,
        }
    }

    fn ids(s: &Messages) -> Vec<String> {
        s.list.iter().map(|m| m.id.clone()).collect()
    }

    fn secs(n: u64) -> Duration {
        Duration::from_secs(n)
    }

    #[test]
    fn a_conversation_not_on_screen_costs_its_newest_message_once() {
        let t = Instant::now();
        let mut s = Messages::default();
        assert_eq!(s.ask(Some(1), false, false, t), Ask::Newest);
        s.take(Ask::Newest, vec![m(1, 1_000)], false, Some(1), t);
        assert_eq!(s.ask(Some(1), false, true, t + secs(3600)), Ask::Nothing);
        assert_eq!(s.ask(Some(2), false, false, t + secs(3600)), Ask::Newest);
        assert!(s.history().is_none());
        // Without a time in the chat, or with one that could not be opened, now and then: only
        // while the list is looked at.
        for (mark, locked) in [(None, false), (Some(1), true)] {
            s.take(Ask::Newest, vec![m(1, 1_000)], locked, mark, t);
            assert_eq!(s.ask(mark, false, true, t + secs(5)), Ask::Nothing);
            assert_eq!(s.ask(mark, false, true, t + secs(60)), Ask::Newest);
            assert_eq!(s.ask(mark, false, false, t + secs(3600)), Ask::Nothing);
        }
    }

    #[test]
    fn an_open_conversation_is_read_whole_once_then_only_what_is_new() {
        let t = Instant::now();
        let mut s = Messages::default();
        s.take(Ask::Newest, vec![m(100, 100_000)], false, Some(1), t);
        assert_eq!(s.ask(Some(1), true, true, t), Ask::History);
        s.take(Ask::History, (1..=100).map(|i| m(i, i as i64 * 1_000)).collect(), false, Some(1), t);
        assert_eq!(s.ask(Some(1), true, true, t + secs(3)), Ask::Nothing);

        // A new one: only what came after the newest known, with a little before it.
        assert_eq!(s.ask(Some(2), true, true, t + secs(3)), Ask::Since(98_000));
        assert!(s.take(Ask::Since(98_000), vec![m(99, 99_000), m(100, 100_000), m(101, 101_000)], false, Some(2), t + secs(3)));
        assert_eq!(s.list.len(), 101);
        assert_eq!(ids(&s)[97..], ["m98", "m99", "m100", "m101"]);
        // It goes on so when another one is on screen.
        assert_eq!(s.ask(Some(3), false, true, t + secs(4)), Ask::Since(99_000));

        // Now and then the newest again, for what leaves no trace: one of them was deleted.
        assert_eq!(s.ask(Some(2), true, true, t + secs(29)), Ask::Nothing);
        assert_eq!(s.ask(Some(2), true, true, t + secs(30)), Ask::Recent);
        assert_eq!(s.ask(Some(2), false, true, t + secs(30)), Ask::Nothing);
        let recent: Vec<_> = (71..=101).filter(|i| *i != 80).map(|i| m(i, i as i64 * 1_000)).collect();
        assert_eq!(recent.len(), RECENT);
        assert!(s.take(Ask::Recent, recent, false, Some(2), t + secs(30)));
        assert_eq!(s.list.len(), 100);
        assert!(!ids(&s).contains(&"m80".to_string()) && ids(&s).contains(&"m70".to_string()));

        // The history once more after a while.
        assert_eq!(s.ask(Some(2), true, true, t + secs(900)), Ask::History);
    }

    #[test]
    fn a_newest_message_that_went_is_asked_about() {
        let t = Instant::now();
        let mut s = Messages::default();
        s.take(Ask::History, vec![m(1, 1_000), m(2, 9_000)], false, Some(1), t);
        assert!(!s.take(Ask::Since(7_000), vec![], false, Some(2), t));
        assert_eq!(ids(&s), ["m1", "m2"], "until the next answer");
        // Fewer than asked: that is all there is.
        assert!(s.take(Ask::Recent, vec![m(1, 1_000)], false, Some(2), t));
        assert_eq!(ids(&s), ["m1"]);
        assert!(s.take(Ask::Recent, vec![], false, Some(2), t));
        assert_eq!(s.ask(Some(3), true, true, t), Ask::Recent, "one emptied, then written in");
    }

    #[test]
    fn a_long_absence_leaves_no_hole() {
        let t = Instant::now();
        let mut s = Messages::default();
        s.take(Ask::History, (1..=10).map(|i| m(i, i as i64)).collect(), false, Some(1), t);
        // As many as one answer holds: there may be others before them.
        s.take(Ask::Since(0), (1_000..1_000 + HISTORY).map(|i| m(i, i as i64)).collect(), false, Some(2), t);
        assert_eq!((s.list.len(), ids(&s)[0].as_str()), (HISTORY, "m1000"));
        // And a conversation that goes on does not grow forever.
        for i in 2_001..2_400 {
            s.take(Ask::Since(i as i64 - 2), vec![m(i - 1, i as i64 - 1), m(i, i as i64)], false, Some(i as i64), t);
        }
        assert_eq!((s.list.len(), s.list.last().unwrap().id.as_str()), (MOST, "m2399"));
    }

    #[test]
    fn changes_made_here_show_at_once() {
        let t = Instant::now();
        let mut s = Messages::default();
        s.take(Ask::History, vec![m(1, 1), m(2, 2)], false, Some(1), t);
        let shown = s.list.clone();
        s.edit("m1", |m| m.heart_by_me = true);
        s.remove("m2");
        assert_eq!(ids(&s), ["m1"]);
        assert!(s.list[0].heart_by_me && !shown[0].heart_by_me && shown.len() == 2);
        // The only one known of a conversation in the list: the one before it is asked.
        let mut s = Messages::default();
        s.take(Ask::Newest, vec![m(2, 2)], false, Some(1), t);
        s.remove("m2");
        assert_eq!(s.ask(Some(1), false, false, t), Ask::Newest);
    }
}
