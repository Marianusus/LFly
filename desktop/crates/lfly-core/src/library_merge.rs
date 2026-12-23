//! The three-way merge of the library that every sync uses (over LFly Connect and through Google
//! Drive), the same as the phone's `LibraryMerge.kt`.
//!
//! Each device remembers what it and the other side both held after a sync (the [Base]), so it can
//! tell a song deleted on the other side (in the base, gone there: delete it here too) from a song
//! added here (not in the base: keep it). Playlists edited on both sides keep the most recently
//! changed one (`updatedAt`). History is joined.
//!
//! That only works against something both sides really held. An answer can get lost on the way, and
//! two devices can write over each other on Drive: then what this device added last never reached
//! the other side, and was not deleted there. So the merges are counted ([Revs]), and each side
//! remembers two of them ([Agreed]).

use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::library::{self, Stamp};

/// Plays kept in all: this window's own limit. The phone shows its newest 100.
const HISTORY_MAX: usize = 500;
/// A list this short did not lose its last songs to a limit (the phone's is 100).
const HISTORY_CUT: usize = 100;
/// A list with this many songs or more that is suddenly empty was lost, not emptied by hand.
const LOST: usize = 5;
/// The phone's own downloads, a playlist of files that are only there.
const DOWNLOADED: &str = "playlist_downloaded_ytdlp";

/// The library as the sync file and the phone hold it.
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct Snapshot {
    pub favorites: Vec<Value>,
    pub playlists: Vec<Value>,
    pub history: Vec<Value>,
}

/// Which merges are in a library: by the library they were made in ([library::Lists::id]), how many
/// of its own. Of two libraries, one comes from the other when it has all its merges.
pub type Revs = BTreeMap<String, u64>;

/// A library as it travels, with the merges it holds; None: from a version that did not count them.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Sent {
    #[serde(flatten)]
    pub library: Snapshot,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub revs: Option<Revs>,
}

/// A library as it was after a merge: ids only.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Base {
    pub favorites: Vec<String>,
    pub playlists: Vec<String>,
    pub history: Vec<String>,
    pub revs: Revs,
}

/// What this device remembers of its syncs with another one, or with the file on Drive.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Agreed {
    /// The last merge, which the other side may never have got.
    #[serde(flatten)]
    pub last: Base,
    /// One before it: what the other side had when it was made.
    pub sure: Base,
    /// Some of what only this device had in the last merge: a version that does not count them and
    /// has none of it never got that one.
    pub gave: Vec<String>,
    /// The library here that this is about; empty: the one found without an id ([library::FOUND]).
    pub library: String,
}

fn id_of(v: &Value) -> Option<&str> {
    v.get("id").and_then(Value::as_str)
}

fn updated_at(v: &Value) -> i64 {
    v.get("updatedAt").and_then(Value::as_i64).unwrap_or(0)
}

fn ids(list: &[Value]) -> HashSet<&str> {
    list.iter().filter_map(id_of).collect()
}

/// Three-way merge of one list by id: the local order, and what only the other side has where it
/// has it, after the same song (a list that shares nothing goes to the end).
fn merge_list(base: &[String], local: &[Value], remote: &[Value], newer: impl Fn(&Value, &Value) -> bool) -> Vec<Value> {
    let base: HashSet<&str> = base.iter().map(String::as_str).collect();
    let theirs: HashMap<&str, &Value> = remote.iter().filter_map(|v| Some((id_of(v)?, v))).collect();
    let mine = ids(local);
    let mut kept: Vec<(&str, &Value)> = Vec::new();
    let mut seen = HashSet::new();
    for v in local {
        let Some(id) = id_of(v) else { continue };
        if !seen.insert(id) {
            continue;
        }
        match theirs.get(id) {
            Some(r) => kept.push((id, if newer(r, v) { r } else { v })),
            // In the base but gone there: the other side deleted it.
            None if base.contains(id) => {}
            None => kept.push((id, v)),
        }
    }
    let places: HashSet<&str> = kept.iter().map(|(id, _)| *id).collect();
    // What to put after each song kept, and what comes before the first one both have.
    let mut after: HashMap<&str, Vec<&Value>> = HashMap::new();
    let mut first: Vec<&Value> = Vec::new();
    let mut start = None;
    let mut place = None;
    for v in remote {
        let Some(id) = id_of(v) else { continue };
        if places.contains(id) {
            start = start.or(Some(id));
            place = Some(id);
        // In the base but gone here: deleted here.
        } else if !mine.contains(id) && !base.contains(id) && seen.insert(id) {
            match place {
                Some(p) => after.entry(p).or_default().push(v),
                None => first.push(v),
            }
        }
    }
    let mut out = Vec::with_capacity(kept.len() + remote.len());
    for (id, v) in kept {
        if start == Some(id) {
            out.extend(first.drain(..).cloned());
        }
        out.push(v.clone());
        out.extend(after.remove(id).into_iter().flatten().cloned());
    }
    out.extend(first.into_iter().cloned());
    out
}

/// What the base says was deleted; a list that is suddenly empty was lost, and deletes nothing.
fn deletions<'a>(base: &'a [String], local: &[Value], remote: &[Value]) -> &'a [String] {
    if base.len() >= LOST && (local.is_empty() || remote.is_empty()) {
        &[]
    } else {
        base
    }
}

/// The history has no deletions worth keeping, except when it is cleared: nothing is left of what
/// both sides held.
fn merge_history(base: &[String], local: &[Value], remote: &[Value]) -> Vec<Value> {
    let (mine, theirs) = (ids(local), ids(remote));
    let cleared = |l: &HashSet<&str>| !base.is_empty() && l.len() < HISTORY_CUT && !base.iter().any(|id| l.contains(id.as_str()));
    let mut out = if cleared(&mine) || cleared(&theirs) {
        merge_list(base, local, remote, |_, _| false)
    } else if mine.is_disjoint(&theirs) {
        // Nothing says which plays came first: one from each, so the newest of both are on top.
        let mut out = Vec::new();
        for i in 0..local.len().max(remote.len()) {
            out.extend(local.get(i).into_iter().chain(remote.get(i)).cloned());
        }
        merge_list(&[], &out, &[], |_, _| false)
    } else {
        merge_list(&[], local, remote, |_, _| false)
    };
    out.truncate(HISTORY_MAX);
    out
}

/// The playlists that travel: not a phone's downloads (from versions that sent them).
fn shared(playlists: &[Value]) -> Vec<Value> {
    playlists.iter().filter(|p| id_of(p) != Some(DOWNLOADED)).cloned().collect()
}

pub fn merge(base: &Base, local: &Snapshot, remote: &Snapshot) -> Snapshot {
    let (mine, theirs) = (shared(&local.playlists), shared(&remote.playlists));
    Snapshot {
        favorites: merge_list(deletions(&base.favorites, &local.favorites, &remote.favorites), &local.favorites, &remote.favorites, |_, _| false),
        playlists: merge_list(deletions(&base.playlists, &mine, &theirs), &mine, &theirs, |r, l| updated_at(r) > updated_at(l)),
        history: merge_history(&base.history, &local.history, &remote.history),
    }
}

/// Whether [theirs] is missing something of [merged], or holds what is no longer there. The order,
/// and the details of a song, are each device's own: not worth sending the whole library again.
pub fn lacks(theirs: &Snapshot, merged: &Snapshot) -> bool {
    let edits = |l: &[Value]| -> HashMap<String, i64> { shared(l).iter().filter_map(|p| Some((id_of(p)?.to_string(), updated_at(p)))).collect() };
    let (there, here) = (ids(&theirs.history), ids(&merged.history));
    ids(&theirs.favorites) != ids(&merged.favorites)
        || edits(&theirs.playlists) != edits(&merged.playlists)
        || !here.is_subset(&there)
        || (here.len() < HISTORY_MAX && !there.is_subset(&here))
}

pub fn base_of(s: &Snapshot, revs: Revs) -> Base {
    let ids = |l: &[Value]| l.iter().filter_map(id_of).map(str::to_string).collect();
    Base { favorites: ids(&s.favorites), playlists: ids(&s.playlists), history: ids(&s.history), revs }
}

impl Agreed {
    fn is_about(&self, library: &str) -> bool {
        self.library == library || (self.library.is_empty() && library.starts_with(library::FOUND))
    }

    /// The latest library that both sides come from: what one of them lacks of it was deleted
    /// there. [known]: the merges the other side holds; None: it does not count them.
    pub fn ancestor(&self, library: &str, known: Option<&Revs>, theirs: &Snapshot) -> Base {
        if !self.is_about(library) {
            return Base::default();
        }
        let Some(known) = known else {
            let there: HashSet<&str> = theirs.favorites.iter().chain(&theirs.playlists).filter_map(id_of).collect();
            let arrived = self.gave.is_empty() || self.gave.iter().any(|id| there.contains(id.as_str()));
            return if arrived { self.last.clone() } else { self.sure.clone() };
        };
        let holds = |b: &&Base| !b.revs.is_empty() && b.revs.iter().all(|(made_in, n)| known.get(made_in).is_some_and(|k| k >= n));
        [&self.last, &self.sure].into_iter().find(holds).cloned().unwrap_or_default()
    }

    /// The merges this device holds, to say with an offer; None: its last sync was with a version
    /// that does not count them.
    pub fn revs(&self, library: &str) -> Option<Revs> {
        let mut revs = Revs::new();
        if self.is_about(library) && self.last != Base::default() {
            if self.last.revs.is_empty() {
                return None;
            }
            revs = self.last.revs.clone();
        }
        // The library itself, even with no merge of its own: another one in its place shows.
        revs.entry(library.to_string()).or_insert(0);
        Some(revs)
    }

    /// After a merge of [theirs] (with the merges [known]) that goes to the other side.
    pub fn sending(&self, library: &str, known: Option<&Revs>, theirs: &Snapshot, merged: &Snapshot) -> Agreed {
        let before = known.cloned().unwrap_or_default();
        let made = [&before, &self.last.revs, &self.sure.revs].into_iter().filter_map(|r| r.get(library)).max().copied().unwrap_or(0);
        let mut revs = before.clone();
        revs.insert(library.to_string(), made + 1);
        let there: HashSet<&str> = theirs.favorites.iter().chain(&theirs.playlists).filter_map(id_of).collect();
        let gave = merged.favorites.iter().chain(&merged.playlists).filter_map(id_of).filter(|id| !there.contains(id)).take(50).map(str::to_string).collect();
        Agreed { last: base_of(merged, revs), sure: base_of(theirs, before), gave, library: library.to_string() }
    }

    /// After a merge that came from the other side, or that changed nothing there: both have [held].
    pub fn both(&self, library: &str, held: &Snapshot, revs: Option<Revs>) -> Agreed {
        let last = base_of(held, revs.unwrap_or_default());
        let sure = match self.is_about(library) {
            true if self.last.revs == last.revs => self.sure.clone(),
            true => self.last.clone(),
            false => Base::default(),
        };
        Agreed { last, sure, gave: Vec::new(), library: library.to_string() }
    }
}

/// A merge done into the library files.
pub struct Joined {
    pub merged: Snapshot,
    /// The files here changed.
    pub changed: bool,
    /// Which library it was, and how its files were left.
    pub library: String,
    pub stamp: Stamp,
}

/// Merges [theirs] into the library in [dir], as it is at this moment: what is edited here while a
/// sync waits for the network is in it. [ancestor] gives the base for that library; None: not a
/// library this can be merged into any more, and nothing is done.
pub fn join(dir: &Path, theirs: &Snapshot, ancestor: impl FnOnce(&str) -> Option<Base>) -> Result<Option<Joined>, String> {
    let (done, changed, stamp) = library::edit_all(dir, |lists| {
        let ancestor = ancestor(&lists.id)?;
        let local = Snapshot { favorites: std::mem::take(&mut lists.favorites), playlists: std::mem::take(&mut lists.playlists), history: std::mem::take(&mut lists.history) };
        let merged = merge(&ancestor, &local, theirs);
        (lists.favorites, lists.playlists, lists.history) = (merged.favorites.clone(), merged.playlists.clone(), merged.history.clone());
        Some((merged, lists.id.clone()))
    })?;
    Ok(done.map(|(merged, library)| Joined { merged, changed, library, stamp }))
}

impl Snapshot {
    /// The library in `dir` as the files hold it now, and which one it is ([library::Lists::id]).
    pub fn load(dir: &Path) -> Result<(Snapshot, String), String> {
        let l = library::lists(dir)?;
        Ok((Snapshot { favorites: l.favorites, playlists: l.playlists, history: l.history }, l.id))
    }
}

/// The same cases as the phone's `LibraryMergeTest.kt`: both sides must merge alike.
#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn t(id: &str) -> Value {
        json!({ "id": id, "title": id })
    }
    fn list(ids: &str) -> Vec<Value> {
        ids.split_whitespace().map(t).collect()
    }
    fn words(ids: &str) -> Vec<String> {
        ids.split_whitespace().map(str::to_string).collect()
    }
    fn p(id: &str, name: &str, at: i64) -> Value {
        json!({ "id": id, "name": name, "updatedAt": at, "tracks": [] })
    }
    fn said(l: &[Value]) -> String {
        l.iter().filter_map(id_of).collect::<Vec<_>>().join(" ")
    }
    fn hearts(ids: &str) -> Snapshot {
        Snapshot { favorites: list(ids), ..Default::default() }
    }
    fn hearts_base(ids: &str) -> Base {
        Base { favorites: words(ids), ..Default::default() }
    }
    fn revs(of: &[(&str, u64)]) -> Revs {
        of.iter().map(|(d, n)| (d.to_string(), *n)).collect()
    }

    #[test]
    fn the_first_sync_joins_both_libraries() {
        assert_eq!(said(&merge(&Base::default(), &hearts("a b"), &hearts("b c")).favorites), "a b c");
        assert_eq!(said(&merge(&Base::default(), &hearts("a b"), &hearts("c d")).favorites), "a b c d");
    }

    #[test]
    fn a_deletion_on_either_side_wins_over_the_base() {
        // The phone removed b; the computer removed c and added d.
        assert_eq!(said(&merge(&hearts_base("a b c"), &hearts("a b d"), &hearts("a c")).favorites), "a d");
    }

    #[test]
    fn a_new_song_goes_where_the_other_side_has_it() {
        let both = |local, remote| said(&merge(&hearts_base("a b c"), &hearts(local), &hearts(remote)).favorites);
        assert_eq!(both("a b c", "n a b c"), "n a b c", "a heart is on top there, and here");
        assert_eq!(both("m a b c", "n1 n2 a b c"), "m n1 n2 a b c", "two new ones keep their order");
        assert_eq!(both("a b c", "a x y b c z"), "a x y b c z");
        assert_eq!(both("c b a", "a x b c"), "c b a x", "in this side's order");
        assert_eq!(both("a c", "n b x c"), "n x c", "after the last one that is still here");
    }

    #[test]
    fn an_empty_list_was_lost_not_emptied() {
        assert_eq!(said(&merge(&hearts_base("a b c d e"), &hearts("a b c d e"), &hearts("")).favorites), "a b c d e");
        assert_eq!(said(&merge(&hearts_base("a b c d e"), &hearts(""), &hearts("a b c d e")).favorites), "a b c d e");
        // A few songs can be removed one by one.
        assert_eq!(said(&merge(&hearts_base("a b"), &hearts("a b"), &hearts("")).favorites), "");
    }

    #[test]
    fn the_newer_edit_of_a_playlist_wins() {
        let base = Base { playlists: words("p"), ..Default::default() };
        let local = Snapshot { playlists: vec![p("p", "Old", 10)], ..Default::default() };
        let remote = Snapshot { playlists: vec![p("p", "Renamed on the phone", 20)], ..Default::default() };
        assert_eq!(merge(&base, &local, &remote).playlists[0]["name"], "Renamed on the phone");
        assert_eq!(merge(&base, &remote, &local).playlists[0]["name"], "Renamed on the phone");
    }

    #[test]
    fn the_downloads_of_a_phone_stay_on_it() {
        let here = Snapshot { playlists: vec![p("p", "P", 1)], ..Default::default() };
        let there = Snapshot { playlists: vec![p(DOWNLOADED, "Downloads", 9), p("p", "P", 1)], ..Default::default() };
        assert_eq!(said(&merge(&Base::default(), &here, &there).playlists), "p");
        assert_eq!(said(&merge(&Base::default(), &there, &here).playlists), "p");
        assert!(!lacks(&there, &here), "nor are they a reason to write the file");
    }

    fn plays(base: &str, local: &str, remote: &str) -> String {
        said(&merge_history(&words(base), &list(local), &list(remote)))
    }

    #[test]
    fn history_joins_without_repeats() {
        assert_eq!(plays("", "x y", "y z"), "x y z");
        assert_eq!(plays("x y z", "x y z", "n x y z"), "n x y z", "a play elsewhere is recent here too");
        // An older entry only one side still has is no deletion: its list is longer.
        assert_eq!(plays("x y z", "x y", "x y z"), "x y z");
        assert_eq!(plays("", "a b c", "x y"), "a x b y c", "nothing in common: the newest of both first");
    }

    #[test]
    fn a_cleared_history_stays_cleared() {
        assert_eq!(plays("x y z", "", "x y z"), "");
        assert_eq!(plays("x y z", "n", "x y z"), "n", "with what was played since");
        assert_eq!(plays("x y z", "x y z", "n"), "n", "and on the other side");
        assert_eq!(plays("", "", "x y z"), "x y z", "a new device is not a cleared one");
    }

    #[test]
    fn a_full_history_takes_the_recent_plays_of_the_other_side() {
        let long = |c: char, n: usize| (0..n).map(|i| format!("{c}{i}")).collect::<Vec<_>>().join(" ");
        let merged = plays("", &long('l', 500), &long('r', 5));
        assert_eq!(merged.split(' ').count(), 500);
        assert!(merged.starts_with("l0 r0 l1 r1 l2 r2 l3 r3 l4 r4 l5 "), "{merged}");
        // The phone's 100 newest say nothing about the older ones here.
        let (here, there) = (long('l', 500), long('l', 100));
        assert_eq!(plays(&here, &here, &there), here);
        // And a hundred new plays there pushed the old ones out of its list: not a clearing.
        assert_eq!(plays(&here, &here, &long('n', 100)).split(' ').count(), 500);
        assert!(plays(&here, &here, &long('n', 100)).contains("l100"));
    }

    #[test]
    fn merging_again_changes_nothing() {
        let local = Snapshot { favorites: list("a"), playlists: vec![p("p", "P", 1)], history: list("h") };
        let m = merge(&Base::default(), &local, &hearts("b"));
        assert_eq!(merge(&base_of(&m, Revs::new()), &m, &m), m);
        assert!(!lacks(&m, &m));
    }

    #[test]
    fn the_file_is_written_only_when_it_lacks_something() {
        let file = Snapshot { favorites: list("a b"), playlists: vec![p("p", "P", 5)], history: list("x y") };
        let with = |f: &dyn Fn(&mut Snapshot)| {
            let mut s = file.clone();
            f(&mut s);
            lacks(&file, &s)
        };
        assert!(!with(&|s| s.favorites.reverse()), "each device has its own order");
        assert!(!with(&|s| s.history.reverse()));
        assert!(with(&|s| s.favorites.push(t("c"))));
        assert!(with(&|s| s.favorites.truncate(1)));
        assert!(with(&|s| s.playlists[0]["updatedAt"] = json!(6)));
        assert!(with(&|s| s.playlists.clear()));
        assert!(with(&|s| s.history.insert(0, t("n"))));
        assert!(with(&|s| s.history.clear()), "cleared");
    }

    /// What A remembers after answering B (which held [known]) with the merge of [mine] and [theirs].
    fn answered(before: &Agreed, known: Option<&Revs>, mine: &str, theirs: &str) -> (Agreed, String) {
        let (mine, theirs) = (hearts(mine), hearts(theirs));
        let merged = merge(&before.ancestor("A", known, &theirs), &mine, &theirs);
        (before.sending("A", known, &theirs, &merged), said(&merged.favorites))
    }

    #[test]
    fn a_lost_answer_deletes_nothing() {
        // The first sync: the phone (A) has songs of its own, and its answer never arrives.
        let new = revs(&[("B", 0)]);
        let (agreed, merged) = answered(&Agreed::default(), Some(&new), "p1 p2", "c1");
        assert_eq!(merged, "p1 p2 c1");
        assert_eq!(answered(&agreed, Some(&new), &merged, "c1").1, "p1 p2 c1");
        // c1, which came with the lost one, is deleted on the phone; c2 on the computer.
        let (agreed, merged) = answered(&agreed, Some(&new), &merged, "c1 c2");
        assert_eq!(merged, "p1 p2 c1 c2");
        assert_eq!(answered(&agreed, Some(&new), "p1 p2 c2", "c1").1, "p1 p2");

        // Later: agreed on a b c, then b is deleted here, n is added, and that answer is lost.
        let (one, _) = answered(&Agreed::default(), Some(&new), "a b c", "a b c");
        let (two, merged) = answered(&one, Some(&one.last.revs), "n a c", "a b c");
        assert_eq!(merged, "n a c");
        let (three, merged) = answered(&two, Some(&one.last.revs), &merged, "a b c x");
        assert_eq!(merged, "n a c x", "n stays, b stays deleted");
        // Lost again, and then one arrives.
        let (four, merged) = answered(&three, Some(&one.last.revs), &merged, "a b c x");
        assert_eq!(merged, "n a c x");
        let (_, merged) = answered(&four, Some(&four.last.revs), &merged, "a c x");
        assert_eq!(merged, "a c x", "now n was there, and was deleted there");
    }

    #[test]
    fn a_computer_that_starts_over_deletes_nothing() {
        let (agreed, merged) = answered(&Agreed::default(), Some(&revs(&[("B", 0)])), "a b", "b c");
        // The answer arrives; then a new library takes the place of the one on the computer.
        assert_eq!(answered(&agreed, Some(&agreed.last.revs), &merged, "a b").1, "a b", "c was deleted there");
        assert_eq!(answered(&agreed, Some(&revs(&[("B2", 0)])), &merged, "b").1, "a b c");
        // The same before any answer arrived.
        assert_eq!(answered(&agreed, Some(&revs(&[("B2", 0)])), &merged, "").1, "a b c");
    }

    #[test]
    fn a_version_that_does_not_count_its_merges_is_told_by_its_songs() {
        let (agreed, merged) = answered(&Agreed::default(), None, "p1 p2", "c1");
        assert_eq!(answered(&agreed, None, &merged, "c1").1, "p1 p2 c1", "it has none of ours: the answer was lost");
        assert_eq!(answered(&agreed, None, &merged, "p1 c1").1, "p1 c1", "it got them, and deleted p2");
        // Then it is updated: it still does not know which merge it holds.
        let (agreed, merged) = answered(&agreed, None, "p1 p2 c1", "p1 c1");
        assert_eq!(merged, "p1 c1");
        assert_eq!(answered(&agreed, None, &merged, "c1").1, "c1");
    }

    #[test]
    fn what_an_older_version_had_agreed_still_counts() {
        let old: Agreed = serde_json::from_value(json!({ "favorites": ["a", "b"], "playlists": [] })).unwrap();
        let gone = |library: &str, known: Option<&Revs>| said(&merge(&old.ancestor(library, known, &hearts("a")), &hearts("a b"), &hearts("a")).favorites);
        assert_eq!(gone("found-x", None), "a");
        assert_eq!(gone("restored", None), "a b", "about the library that was here");
        assert_eq!(gone("found-x", Some(&revs(&[("B", 0)]))), "a b", "and with the one that was there");
        assert_eq!(old.revs("found-x"), None);
        assert_eq!(old.revs("restored"), Some(revs(&[("restored", 0)])));
    }

    #[test]
    fn nothing_agreed_about_another_library_counts() {
        let (agreed, _) = answered(&Agreed::default(), Some(&revs(&[("B", 0)])), "a b", "a b");
        let known = agreed.last.revs.clone();
        assert_eq!(known, revs(&[("A", 1), ("B", 0)]));
        assert_eq!(agreed.ancestor("A", Some(&known), &hearts("a b")).favorites, ["a", "b"]);
        assert_eq!(agreed.ancestor("restored", Some(&known), &hearts("a b")), Base::default());
        assert_eq!(agreed.revs("restored"), Some(revs(&[("restored", 0)])));
        assert_eq!(agreed.revs("A"), Some(known));
    }
}
