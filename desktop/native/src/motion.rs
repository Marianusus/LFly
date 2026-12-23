//! How the lyrics move (Tauri: lyrics/motion.ts, ported line for line): every syllable lights
//! up with a soft edge sweeping across it, long notes glow while they are held, a line without
//! word timings fades in word after word, a finished line fades back, and when the song moves on
//! the lines glide up one after the other instead of as one block. No drawing here: lyrics.rs
//! paints what these say. Times are in ms, as f64 like the JavaScript numbers.

use lfly_core::pages::LyricLine;

/// One piece of a line that lights up on its own: a syllable or word, or the space between.
#[derive(Clone, Debug, PartialEq)]
pub struct Token {
    pub text: String,
    pub start: f64,
    pub dur: f64,
    pub space: bool,
}

/// A run of tokens that must not wrap apart (the syllables of one word).
#[derive(Clone, Debug, PartialEq)]
pub struct Group {
    pub tokens: Vec<Token>,
    pub space: bool,
}

#[derive(Clone, Debug)]
pub struct LineModel {
    pub start: f64,
    pub end: f64,
    /// When the line lets go of its light: the next line or its own end, whichever is later.
    pub exit: f64,
    #[allow(dead_code)]
    pub text: String,
    pub groups: Vec<Group>,
    pub bg: Option<String>,
    /// Lines without words but with a pause in the song.
    pub instrumental: bool,
    #[allow(dead_code)]
    pub timed: bool,
}

const STAGGER_MS: f64 = 50.;

/// CSS cubic-bezier(x1, y1, x2, y2) as a function of progress: Newton steps, then bisection
/// when the slope is too flat to trust.
#[derive(Clone, Copy)]
pub struct CubicBezier {
    ax: f64,
    bx: f64,
    cx: f64,
    ay: f64,
    by: f64,
    cy: f64,
}

impl CubicBezier {
    pub const fn new(x1: f64, y1: f64, x2: f64, y2: f64) -> Self {
        let cx = 3. * x1;
        let bx = 3. * (x2 - x1) - cx;
        let ax = 1. - cx - bx;
        let cy = 3. * y1;
        let by = 3. * (y2 - y1) - cy;
        let ay = 1. - cy - by;
        Self { ax, bx, cx, ay, by, cy }
    }

    fn x(&self, t: f64) -> f64 {
        ((self.ax * t + self.bx) * t + self.cx) * t
    }

    fn y(&self, t: f64) -> f64 {
        ((self.ay * t + self.by) * t + self.cy) * t
    }

    fn dx(&self, t: f64) -> f64 {
        (3. * self.ax * t + 2. * self.bx) * t + self.cx
    }

    pub fn at(&self, p: f64) -> f64 {
        if p <= 0. {
            return 0.;
        }
        if p >= 1. {
            return 1.;
        }
        let mut t = p;
        for _ in 0..6 {
            let e = self.x(t) - p;
            let d = self.dx(t);
            if e.abs() < 1e-5 {
                return self.y(t);
            }
            if d.abs() < 1e-6 {
                break;
            }
            t -= e / d;
        }
        let (mut lo, mut hi) = (0., 1.);
        t = p;
        for _ in 0..24 {
            if self.x(t) < p {
                lo = t;
            } else {
                hi = t;
            }
            t = (lo + hi) / 2.;
        }
        self.y(t)
    }
}

fn clamp01(v: f64) -> f64 {
    v.clamp(0., 1.)
}

/// JavaScript's Math.round: halves go up.
fn js_round(v: f64) -> f64 {
    (v + 0.5).floor()
}

/// JavaScript's String.length: UTF-16 units.
fn js_len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// Svelte's cubicOut.
pub const CUBIC_OUT: CubicBezier = CubicBezier::new(0.215, 0.61, 0.355, 1.);
const EASE: CubicBezier = CubicBezier::new(0.25, 0.1, 0.25, 1.);
/// Slow out, quick through the middle, soft landing: the glide of a line.
pub const GLIDE_EASE: CubicBezier = CubicBezier::new(0.86, 0., 0.2, 1.);

/// `text.match(/\s+|\S+/gu)`: runs of spaces and runs of the rest.
fn chunks(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut from = 0;
    let mut kind: Option<bool> = None;
    for (i, c) in text.char_indices() {
        let space = c.is_whitespace();
        if kind.is_some_and(|k| k != space) {
            out.push(&text[from..i]);
            from = i;
        }
        kind = Some(space);
    }
    if from < text.len() {
        out.push(&text[from..]);
    }
    out
}

fn is_space(c: &str) -> bool {
    !c.is_empty() && c.chars().all(char::is_whitespace)
}

/// A timed word cut at its spaces, its time shared by letters.
fn split(text: &str, start: f64, dur: f64) -> Vec<Token> {
    let parts = chunks(text);
    let letters = parts.iter().filter(|c| !is_space(c)).map(|c| js_len(c)).sum::<usize>().max(1) as f64;
    let mut seen = 0.;
    parts
        .into_iter()
        .map(|c| {
            if is_space(c) {
                return Token { text: c.into(), start: 0., dur: 0., space: true };
            }
            let from = start + js_round(dur * seen / letters);
            seen += js_len(c) as f64;
            Token { text: c.into(), start: from, dur: start + js_round(dur * seen / letters) - from, space: false }
        })
        .collect()
}

fn group(tokens: Vec<Token>) -> Vec<Group> {
    let mut out: Vec<Group> = Vec::new();
    let mut in_word = false;
    for t in tokens {
        if t.space {
            in_word = false;
            out.push(Group { tokens: vec![t], space: true });
        } else {
            if !in_word {
                out.push(Group { tokens: Vec::new(), space: false });
                in_word = true;
            }
            out.last_mut().expect("pushed").tokens.push(t);
        }
    }
    out
}

/// [whole_lines]: Settings → Testi asks for lines instead of word by word.
#[cfg(test)]
pub fn build_lines(lines: &[LyricLine], duration_ms: f64, whole_lines: bool) -> Vec<LineModel> {
    build_lines_with_cascade(lines, duration_ms, whole_lines, true)
}

/// Like [`build_lines`], with [cascade] controlling lines without word timings:
/// `false` lights the whole line at once (matching the phone), `true` staggers words by 50 ms.
pub fn build_lines_with_cascade(lines: &[LyricLine], duration_ms: f64, whole_lines: bool, cascade: bool) -> Vec<LineModel> {
    lines
        .iter()
        .enumerate()
        .map(|(i, l)| {
            let ms = l.ms as f64;
            let next = lines.get(i + 1).map(|n| n.ms as f64).unwrap_or(if duration_ms > ms { duration_ms } else { ms + 6000. });
            let end = match l.end_ms {
                Some(e) if e as f64 > ms => e as f64,
                _ => next,
            };
            let words = l.words.as_ref().filter(|w| !whole_lines && !w.is_empty());
            let stagger = if cascade { STAGGER_MS } else { 0. };
            let tokens: Vec<Token> = match words {
                Some(words) => words.iter().flat_map(|w| split(&w.text, w.ms as f64, (w.end_ms - w.ms).max(0) as f64)).collect(),
                None => {
                    // No word timings: either whole line at `ms` (phone) or 50 ms stagger per word.
                    let mut n = 0.;
                    chunks(&l.text)
                        .into_iter()
                        .map(|c| {
                            if is_space(c) {
                                Token { text: c.into(), start: 0., dur: 0., space: true }
                            } else {
                                let t = Token { text: c.into(), start: ms + n * stagger, dur: 0., space: false };
                                n += 1.;
                                t
                            }
                        })
                        .collect()
                }
            };
            LineModel {
                start: ms,
                end,
                exit: next.max(end + 50.),
                text: l.text.clone(),
                groups: group(tokens),
                bg: l.bg.clone(),
                instrumental: l.text.trim().is_empty(),
                timed: words.is_some(),
            }
        })
        .collect()
}

// --- one token's light ---------------------------------------------------------------------

const LEAD: f64 = 0.1;
const SWEEP: f64 = 1.6;
const FROM: f64 = -0.2;
const TO: f64 = 1.4;
/// The soft edge of the sweep, as a share of the token's width.
pub const EDGE_WIDTH: f64 = 0.1;
const FADE_IN_MS: f64 = 330.;
const FADE_OUT_MS: f64 = 500.;
const LONG_MS: f64 = 1500.;
const GLOW_MIN_MS: f64 = 1200.;

/// Lit share of a token: fully lit left of `solid`, unlit right of `solid + EDGE_WIDTH`; `glow` 0..1.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Light {
    pub alpha: f64,
    pub solid: f64,
    pub glow: f64,
}

pub const DARK: Light = Light { alpha: 0., solid: FROM, glow: 0. };

pub fn light_of(t: &Token, line: &LineModel, at: f64) -> Light {
    if at < t.start || t.start > line.exit {
        return DARK;
    }
    if at >= line.exit {
        let fade = 1. - EASE.at(clamp01((at - line.exit) / FADE_OUT_MS));
        return if fade <= 0. { DARK } else { Light { alpha: fade, solid: TO, glow: 0. } };
    }
    let since = at - t.start;
    if t.dur <= 0. {
        return Light { alpha: EASE.at(clamp01(since / FADE_IN_MS)), solid: TO, glow: 0. };
    }
    let sweep_ms = t.dur * SWEEP;
    let solid = FROM + ((TO - FROM) * (since + t.dur * LEAD).min(sweep_ms)) / sweep_ms;
    let mut glow = 0.;
    if t.dur > LONG_MS {
        let glow_ms = (t.dur * 1.2).max(GLOW_MIN_MS);
        if since < glow_ms {
            glow = 1. - EASE.at(since / glow_ms);
        }
    }
    Light { alpha: 1., solid, glow }
}

/// Whether a line needs painting every frame at `at`.
pub fn is_live(line: &LineModel, at: f64) -> bool {
    at + 2000. >= line.start && at < line.exit + FADE_OUT_MS + 50.
}

// --- following the song --------------------------------------------------------------------

pub const TARGET: f64 = 0.37;
const LOOK_AHEAD_MS: f64 = 500.;
const EARLY_MS: f64 = 540.;
const ENDING_MS: f64 = 500.;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LineBox {
    pub top: f64,
    pub height: f64,
}

pub struct Goal {
    pub top: f64,
    pub anchor: usize,
    pub active: Vec<usize>,
    pub overflows: bool,
}

/// Where the list should stand for the lines being sung at `at` (scroll top), and its anchor.
pub fn target(lines: &[LineModel], boxes: &[LineBox], at: f64, view: f64) -> Goal {
    let t = at + LOOK_AHEAD_MS;
    let mut active: Vec<usize> =
        (0..lines.len()).filter(|&i| t >= lines[i].start - EARLY_MS && (t < lines[i].exit - 50. || t < lines[i].end)).collect();
    if active.is_empty() {
        // Between lines: the last one that started, or the first.
        let last = (0..lines.len()).filter(|&i| lines[i].start <= t).last().unwrap_or(0);
        active = vec![last];
    }
    let n = active.len();
    let sung: Vec<usize> = active.iter().enumerate().filter(|&(k, &i)| t < lines[i].end - ENDING_MS || k == n - 1).map(|(_, &i)| i).collect();
    let running = sung.iter().copied().filter(|&i| lines[i].start <= t && t < lines[i].end).last();
    let started = sung.iter().copied().filter(|&i| lines[i].start <= t).last();
    let anchor = running.or(started).unwrap_or(sung[0]);
    let (first, last, a) = (boxes[sung[0]], boxes[sung[sung.len() - 1]], boxes[anchor]);
    let centre = sung.iter().map(|&i| boxes[i].top + boxes[i].height / 2.).sum::<f64>() / sung.len() as f64;
    let mut top = centre - view * TARGET;
    top = top.max(last.top + last.height - view);
    top = top.min(last.top).min(first.top);
    top = top.max(a.top + a.height - view);
    top = top.min(a.top);
    Goal { top, anchor: active[active.len() - 1], overflows: last.top + last.height - first.top > view, active }
}

/// How far the list can scroll: enough for the last line to reach the target height.
pub fn max_scroll(boxes: &[LineBox], view: f64) -> f64 {
    let Some(last) = boxes.last() else { return 0. };
    let content = last.top + last.height;
    let tail = 1. - TARGET;
    let extra = (last.top + last.height / 2. + view * tail - content).max(view - content).max(0.);
    (content + extra.ceil() - view).max(0.)
}

struct Glide {
    delta: f64,
    at: f64,
    anchor: usize,
}

/// The list's scroll: glides to where the song is, each line on its own delay. `now` is in ms.
#[derive(Default)]
pub struct Scroll {
    pub pos: f64,
    pub max: f64,
    glides: Vec<Glide>,
    wheel_to: Option<f64>,
}

impl Scroll {
    pub fn limit(&mut self, max: f64) {
        self.max = max.max(0.);
        self.pos = self.clamp(self.pos);
        self.wheel_to = self.wheel_to.map(|w| self.clamp(w));
    }

    pub fn jump(&mut self, to: f64) {
        self.pos = self.clamp(to);
        self.glides.clear();
        self.wheel_to = None;
    }

    pub fn glide(&mut self, to: f64, anchor: usize, now: f64) {
        let to = self.clamp(to);
        self.wheel_to = None;
        let delta = to - self.pos;
        if delta.abs() <= 2. {
            self.pos = to;
            return;
        }
        self.glides.push(Glide { delta, at: now, anchor });
        self.pos = to;
    }

    pub fn wheel(&mut self, dy: f64) {
        self.wheel_to = Some(self.clamp(self.wheel_to.unwrap_or(self.pos) + dy));
    }

    pub fn step(&mut self, now: f64, dt: f64) {
        self.glides.retain(|g| now - g.at < 1900.);
        let Some(to) = self.wheel_to else { return };
        let left = to - self.pos;
        if left.abs() < 0.5 {
            self.pos = to;
            self.wheel_to = None;
            return;
        }
        self.pos += left * (1. - (-dt / 70.).exp());
    }

    /// How far line `i` still lags behind the scroll (it catches up on its own delay).
    pub fn lag(&self, i: usize, now: f64) -> f64 {
        let mut off = 0.;
        for g in &self.glides {
            let d = i.abs_diff(g.anchor) as f64;
            let above = (i < g.anchor && g.delta >= 0.) || (i > g.anchor && g.delta < 0.);
            let ms = if above { 750. + d.min(6.) * 20. } else { 750. + (d + 2.).ln() * 80. + (d + 1.) * 20. };
            off += g.delta * (1. - GLIDE_EASE.at(clamp01((now - g.at) / ms)));
        }
        off
    }

    pub fn moving(&self) -> bool {
        !self.glides.is_empty() || self.wheel_to.is_some()
    }

    fn clamp(&self, v: f64) -> f64 {
        v.max(0.).min(self.max)
    }
}

pub struct Decision {
    pub top: f64,
    pub anchor: usize,
    #[allow(dead_code)]
    pub jump: bool,
}

/// Decides when the list moves: when a new line comes in, the song jumps, or a held line ends.
pub struct Follower {
    committed: Vec<usize>,
    pinned: Option<usize>,
    last: f64,
    forced: bool,
}

impl Default for Follower {
    fn default() -> Self {
        Self { committed: Vec::new(), pinned: None, last: f64::NAN, forced: true }
    }
}

impl Follower {
    pub fn reset(&mut self) {
        self.committed.clear();
        self.pinned = None;
        self.forced = true;
    }

    pub fn decide(&mut self, lines: &[LineModel], boxes: &[LineBox], at: f64, view: f64) -> Option<Decision> {
        if lines.is_empty() || boxes.len() != lines.len() {
            return None;
        }
        let t = at + LOOK_AHEAD_MS;
        let jumped = self.last.is_nan() || (at - self.last).abs() > 500.;
        self.last = at;
        let goal = target(lines, boxes, at, view);
        let entered = goal.active.iter().any(|&i| !self.committed.contains(&i) && t >= lines[i].start);
        let pinned_ended = self.pinned.is_some_and(|p| p != goal.anchor && (!goal.active.contains(&p) || t >= lines[p].end));
        if !self.forced && !jumped && !entered && !pinned_ended {
            return None;
        }
        let forced = self.forced;
        self.forced = false;
        self.pinned = goal.overflows.then_some(goal.anchor);
        self.committed = goal.active;
        Some(Decision { top: goal.top, anchor: goal.anchor, jump: forced })
    }
}

/// A value easing from `from` to `to` since `at`.
#[derive(Clone, Copy)]
pub struct Tween {
    pub from: f32,
    pub to: f32,
    pub at: std::time::Instant,
    pub ms: f32,
}

impl Tween {
    pub fn still(v: f32) -> Self {
        Self { from: v, to: v, at: std::time::Instant::now() - std::time::Duration::from_secs(10), ms: 1. }
    }

    pub fn progress(&self) -> f32 {
        (self.at.elapsed().as_secs_f32() * 1000. / self.ms).min(1.)
    }

    pub fn value(&self, curve: &CubicBezier) -> f32 {
        self.from + (self.to - self.from) * curve.at(self.progress() as f64) as f32
    }

    pub fn running(&self) -> bool {
        self.progress() < 1.
    }

    pub fn retarget(&mut self, to: f32, ms: f32, curve: &CubicBezier) {
        if (to - self.to).abs() < f32::EPSILON {
            return;
        }
        *self = Self { from: self.value(curve), to, at: std::time::Instant::now(), ms };
    }
}

// --- word by word (the springs are in spicy.rs) -------------------------------------------

/// When each word of a timed line is the one sung: (group index, from, until). Words are the
/// groups that are not spaces; one is sung from its first syllable until the next word starts
/// (the last one until the line lets go), as `activeWordIndex` keeps it.
pub fn word_spans(line: &LineModel) -> Vec<(usize, f64, f64)> {
    if !line.timed {
        return Vec::new();
    }
    let starts: Vec<(usize, f64)> = line.groups.iter().enumerate().filter(|(_, g)| !g.space && !g.tokens.is_empty()).map(|(i, g)| (i, g.tokens[0].start)).collect();
    starts.iter().enumerate().map(|(k, &(i, from))| (i, from, starts.get(k + 1).map_or(line.exit, |n| n.1))).collect()
}

/// The blur of a line [distance] lines from the one sung, as a Gaussian's sigma for
/// lyrics 30 px tall, after Spicy Lyrics (the phone's SpicyLyrics.kt blurs alike).
pub fn line_blur(distance: usize) -> f64 {
    if distance == 0 {
        return 0.;
    }
    // Spicy Lyrics' depth: 1.25 px of shadow blur a line (a sigma of half that), up to 6.8 px.
    (0.5 + 0.625 * distance as f64).min(3.9)
}

#[cfg(test)]
mod tests {
    use super::*;
    use lfly_core::pages::LyricWord;

    fn line(ms: i64, text: &str) -> LyricLine {
        LyricLine { ms, end_ms: None, text: text.into(), words: None, bg: None }
    }

    #[test]
    fn bezier_matches_css() {
        // Values from the JavaScript implementation.
        assert!((EASE.at(0.5) - 0.8024033876954126).abs() < 1e-9);
        assert!((GLIDE_EASE.at(0.25) - 0.04010411796919536).abs() < 1e-9);
        assert_eq!(EASE.at(0.), 0.);
        assert_eq!(EASE.at(1.), 1.);
    }

    #[test]
    fn split_shares_time_by_utf16_letters() {
        let t = split("ciao mondo", 1000., 900.);
        assert_eq!(t.len(), 3);
        // 9 letters: "ciao" 4/9 of 900 = 400, "mondo" the rest.
        assert_eq!((t[0].start, t[0].dur), (1000., 400.));
        assert!(t[1].space);
        assert_eq!((t[2].start, t[2].dur), (1400., 500.));
        // An astral character counts two units, as in JavaScript.
        let e = split("a😀", 0., 300.);
        assert_eq!(e[0].dur, 300.);
    }

    #[test]
    fn lines_without_words_stagger() {
        let m = build_lines(&[line(1000, "uno due"), line(3000, "")], 10_000., false);
        assert_eq!(m[0].groups.len(), 3);
        assert_eq!(m[0].groups[2].tokens[0].start, 1050.);
        assert_eq!(m[0].end, 3000.);
        let whole = build_lines_with_cascade(&[line(1000, "uno due")], 10_000., false, false);
        assert_eq!(whole[0].groups[0].tokens[0].start, 1000.);
        assert_eq!(whole[0].groups[2].tokens[0].start, 1000.);
        assert_eq!(m[0].exit, 3050.);
        assert!(m[1].instrumental);
        assert_eq!(m[1].end, 10_000.);
    }

    #[test]
    fn words_become_tokens_unless_whole_lines() {
        let l = LyricLine {
            ms: 0,
            end_ms: Some(2000),
            text: "la la".into(),
            words: Some(vec![LyricWord { ms: 0, end_ms: 500, text: "la ".into() }, LyricWord { ms: 600, end_ms: 1200, text: "la".into() }]),
            bg: None,
        };
        let m = build_lines(std::slice::from_ref(&l), 5000., false);
        assert!(m[0].timed);
        assert_eq!(m[0].groups.iter().filter(|g| !g.space).count(), 2);
        let whole = build_lines(&[l], 5000., true);
        assert!(!whole[0].timed);
    }

    #[test]
    fn light_sweeps_then_fades() {
        let m = build_lines(&[line(0, "x"), line(2000, "y")], 5000., false);
        let tok = &m[0].groups[0].tokens[0];
        assert_eq!(light_of(tok, &m[0], -1.), DARK);
        assert!((light_of(tok, &m[0], 165.).alpha - EASE.at(0.5)).abs() < 1e-9);
        assert_eq!(light_of(tok, &m[0], 1000.).alpha, 1.);
        assert!((light_of(tok, &m[0], 2300.).alpha - 0.19759661230458736).abs() < 1e-9);
        assert_eq!(light_of(tok, &m[0], 2600.), DARK);
    }

    #[test]
    fn follower_moves_on_new_lines() {
        let m = build_lines(&[line(0, "a"), line(2000, "b"), line(4000, "c")], 6000., false);
        let boxes: Vec<LineBox> = (0..3).map(|i| LineBox { top: i as f64 * 50., height: 50. }).collect();
        let mut f = Follower::default();
        // Reference: {"top":-123,"anchor":0,"jump":true} null {"top":-73,"anchor":1}, maxScroll 0.
        let d = f.decide(&m, &boxes, 0., 400.).expect("first");
        assert_eq!((d.top, d.anchor, d.jump), (-123., 0, true));
        assert!(f.decide(&m, &boxes, 100., 400.).is_none());
        let d = f.decide(&m, &boxes, 1600., 400.).expect("line b comes in");
        assert_eq!((d.top, d.anchor, d.jump), (-73., 1, false));
        assert_eq!(max_scroll(&boxes, 400.), 0.);
    }

    #[test]
    fn words_are_sung_one_after_another() {
        let w = |ms: i64, end_ms: i64, text: &str| LyricWord { ms, end_ms, text: text.into() };
        let l = || LyricLine { ms: 1000, end_ms: Some(3000), text: "ciao a te".into(), words: Some(vec![w(1000, 1400, "ciao "), w(1500, 1700, "a "), w(1800, 2600, "te")]), bg: None };
        let m = &build_lines(&[l()], 10_000., false)[0];
        let spans: Vec<(f64, f64)> = word_spans(m).iter().map(|&(_, a, b)| (a, b)).collect();
        assert_eq!(spans, vec![(1000., 1500.), (1500., 1800.), (1800., m.exit)]);
        // Whole lines: nothing pops.
        assert!(word_spans(&build_lines(&[l()], 10_000., true)[0]).is_empty());
    }

    #[test]
    fn far_lines_blur_more_up_to_the_phones_limit() {
        assert_eq!(line_blur(0), 0.);
        assert!(line_blur(1) > 1. && line_blur(1) < line_blur(2));
        assert_eq!(line_blur(6), line_blur(20));
    }
}

// --- LFly motion tokens --------------------------------------------------------------------
//
// The one place for the app's durations, curves and springs (the motion language shared with
// the phone and iPhone apps): presses spring, things enter easing out from a little lower and
// fainter, on-screen moves ease in and out, exits take ~70% of the enter. GPUI's own
// `with_animation`/`with_spring` go static under Settings › Animazioni "Ridotte"
// (`cx.reduce_motion()`); hand-rolled timers check `reduce(cx)` and fade only or snap.

use gpui_kit::{
    px, size, Animation, AnimationElement, AnimationExt, App, ElementId, EntityId, InteractiveElement, IntoElement, MouseButton,
    SpringAnimation, SpringAnimationElement, SpringConfig, Styled, Svg, Transformation,
};

/// Press feedback: down and back (the press springs settle in about this).
#[allow(dead_code)]
pub const PRESS_MS: u64 = 160;
/// Small state changes: a colour, a glyph, a counter.
pub const MICRO_MS: u64 = 140;
/// Most enters and content swaps.
pub const STANDARD_MS: u64 = 240;
/// Navigation and large surfaces (sheets, the full player).
pub const EMPHASIZED_MS: u64 = 400;
/// A crossfade of changing content (title, artwork, headers).
pub const CROSSFADE_MS: u64 = 200;
/// A page coming in (navigation).
pub const NAV_MS: u64 = 360;
/// How far a page slides in from the side it comes from.
pub const NAV_SHIFT: f32 = 20.;
/// How far a tab's content slides in from the side of its tab.
pub const TAB_SHIFT: f32 = 16.;
/// A second line (an artist under its title) follows the first this much later.
pub const FOLLOW_MS: u64 = 60;
/// A new cover settles from this much smaller on each side (a fraction of its width).
pub const ART_SETTLE: f32 = 0.03;

/// An exit takes about 70% of its enter.
pub const fn exit_ms(enter: u64) -> u64 {
    enter * 7 / 10
}

pub const fn ms(v: u64) -> std::time::Duration {
    std::time::Duration::from_millis(v)
}

/// How far down pressed things go.
pub const PRESS_SCALE: f32 = 0.96;
/// Where entering things start: a little smaller, a little lower. (GPUI scales only SVGs, so
/// the desktop mostly uses the rise.)
#[allow(dead_code)]
pub const ENTER_SCALE: f32 = 0.95;
pub const ENTER_RISE: f32 = 8.;
/// List stagger: only the first few items, a short step apart.
pub const STAGGER_STEP_MS: u64 = 35;
pub const STAGGER_MAX: usize = 8;

/// Enter: ease-out cubic-bezier(0.23, 1, 0.32, 1).
pub const ENTER: CubicBezier = CubicBezier::new(0.23, 1., 0.32, 1.);
/// A move or morph on screen: ease-in-out cubic-bezier(0.77, 0, 0.175, 1).
#[allow(dead_code)]
pub const MOVE: CubicBezier = CubicBezier::new(0.77, 0., 0.175, 1.);

/// [ENTER] for GPUI's `with_easing`.
pub fn enter(t: f32) -> f32 {
    ENTER.at(t as f64) as f32
}

/// [MOVE] for GPUI's `with_easing`.
#[allow(dead_code)]
pub fn morph(t: f32) -> f32 {
    MOVE.at(t as f64) as f32
}

/// Presses and toggles: damping ratio 0.9, stiffness 700 (Compose `spring(0.9f, 700f)`).
pub const SNAPPY: SpringConfig = SpringConfig::new(700., 47.6, 1.);
/// Panels and larger moves: damping ratio 0.86, stiffness 380.
pub const SMOOTH: SpringConfig = SpringConfig::new(380., 33.5, 1.);
/// Celebratory pops only (a like): damping ratio 0.6.
#[allow(dead_code)]
pub const BOUNCY: SpringConfig = SpringConfig::new(420., 24.6, 1.);

/// Settings › Animazioni "Ridotte" (mirrored into GPUI by prefs.rs).
pub fn reduce(cx: &App) -> bool {
    cx.reduce_motion()
}

/// A one-shot animation of [ms] easing with [ENTER].
pub fn entering(ms_: u64) -> Animation {
    Animation::new(ms(ms_)).with_easing(enter)
}

/// The stagger delay of the [index]th item of a list (none past [STAGGER_MAX]).
pub fn stagger(index: usize) -> u64 {
    index.min(STAGGER_MAX) as u64 * STAGGER_STEP_MS
}

/// Fades [el] in while it rises [ENTER_RISE] px, after [delay_ms]. Keyed by [id]: it plays once
/// per id (key it by what should restart it). For in-flow elements: it sets `relative()`.
pub fn appear<E>(el: E, id: impl Into<ElementId>, delay_ms: u64) -> AnimationElement<E>
where
    E: IntoElement + Styled + 'static,
{
    let stages = if delay_ms == 0 {
        vec![entering(STANDARD_MS)]
    } else {
        vec![Animation::new(ms(delay_ms)), entering(STANDARD_MS)]
    };
    let last = stages.len() - 1;
    el.with_animations(id, stages, move |d, ix, t| {
        let t = if ix < last { 0. } else { t };
        d.opacity(t).relative().top(px(ENTER_RISE * (1. - t)))
    })
}

/// Fades [el] in (no movement: for absolutely placed or reflow-sensitive elements).
pub fn fade_in<E>(el: E, id: impl Into<ElementId>, ms_: u64) -> AnimationElement<E>
where
    E: IntoElement + Styled + 'static,
{
    el.with_animation(id, entering(ms_), |d, t| d.opacity(t))
}

/// An icon that can be scaled when drawn (GPUI scales only SVGs; divs and images have no
/// transform, and sizes must not animate: every size is rasterised anew).
pub trait Scalable: IntoElement + 'static {
    fn scaled(self, k: f32) -> Self;
}

impl Scalable for Svg {
    fn scaled(self, k: f32) -> Self {
        self.with_transformation(Transformation::scale(size(k, k)))
    }
}

impl Scalable for gpui_kit::Stateful<Svg> {
    fn scaled(self, k: f32) -> Self {
        self.with_transformation(Transformation::scale(size(k, k)))
    }
}

/// A scale for an icon by a spring (velocity kept across retargets), times [extra].
pub fn spring_scale<E: Scalable>(icon: E, id: impl Into<ElementId>, to: f32, extra: f32, config: SpringConfig) -> SpringAnimationElement<E> {
    icon.with_spring(id, SpringAnimation::new(config).to(to), move |s, k| s.scaled(k * extra))
}

thread_local! {
    /// The control held down (its press key), for the press springs.
    static PRESSED: std::cell::RefCell<Option<gpui_kit::SharedString>> = const { std::cell::RefCell::new(None) };
}

/// Whether the control [key] is held down.
pub fn pressed(key: &str) -> bool {
    PRESSED.with(|p| p.borrow().as_deref() == Some(key))
}

/// Makes [el] report its press under [key] to [pressed], redrawing [view] (the view that draws
/// it) on press and release.
pub fn pressable<E>(el: E, key: impl Into<gpui_kit::SharedString>, view: EntityId) -> E
where
    E: InteractiveElement,
{
    let key = key.into();
    let release = move |_: &gpui_kit::MouseUpEvent, _: &mut gpui_kit::Window, cx: &mut App| {
        if PRESSED.with(|p| p.borrow_mut().take()).is_some() {
            cx.notify(view);
        }
    };
    el.on_mouse_down(MouseButton::Left, move |_, _, cx| {
        PRESSED.with(|p| *p.borrow_mut() = Some(key.clone()));
        cx.notify(view);
    })
    .on_mouse_up(MouseButton::Left, release)
    .on_mouse_up_out(MouseButton::Left, release)
}

/// An icon that dips to [PRESS_SCALE] while [key] is held and springs back ([SNAPPY]); [extra]
/// scales it on top (a glyph swapping in).
pub fn press_icon<E: Scalable>(icon: E, key: &str, extra: f32) -> SpringAnimationElement<E> {
    let to = if pressed(key) { PRESS_SCALE } else { 1. };
    spring_scale(icon, ElementId::Name(format!("press-{key}").into()), to, extra, SNAPPY)
}

/// How far a glyph swapping in (play ⇄ pause) has grown: [ENTER_SCALE]-ish → 1 over
/// [STANDARD_MS] from [since]; 1 when done or under reduce motion.
pub fn swap_scale(since: Option<std::time::Instant>, reduce: bool) -> (f32, bool) {
    let Some(at) = since.filter(|_| !reduce) else { return (1., false) };
    let p = (at.elapsed().as_secs_f32() * 1000. / STANDARD_MS as f32).min(1.);
    (GLYPH_FROM + (1. - GLYPH_FROM) * enter(p), p < 1.)
}

/// Where a swapped glyph starts.
pub const GLYPH_FROM: f32 = 0.6;

/// A like's pop (0.6 → 1.25 → 0.94 → 1.03 → 1 over the keyframes), or 1 when not liked.
pub fn like_pop(t: f32) -> f32 {
    const POP: [(f32, f32); 5] = [(0., 0.6), (0.35, 1.25), (0.6, 0.94), (0.8, 1.03), (1., 1.)];
    for w in POP.windows(2) {
        let ((a, va), (b, vb)) = (w[0], w[1]);
        if t <= b {
            let k = ((t - a) / (b - a)).clamp(0., 1.);
            let k = 0.5 - 0.5 * (k * std::f32::consts::PI).cos();
            return va + (vb - va) * k;
        }
    }
    1.
}

/// How long [like_pop] runs.
pub const LIKE_MS: u64 = 450;

thread_local! {
    /// Each changing thing drawn (its key → its state, when that last changed): a heart, a
    /// reaction's count. It moves once on the change wherever it is drawn, and is still when a
    /// page is merely drawn again.
    static CHANGES: std::cell::RefCell<std::collections::HashMap<u64, (u64, Option<std::time::Instant>)>> = Default::default();
}

/// When [key]'s [state] last changed, if within [within_ms] (None the first time it is seen).
pub fn changed_since(key: u64, state: u64, within_ms: u64) -> Option<std::time::Instant> {
    CHANGES.with(|m| {
        let mut m = m.borrow_mut();
        match m.get(&key).copied() {
            Some((was, at)) if was == state => at.filter(|a| a.elapsed() < ms(within_ms)),
            Some(_) => {
                let now = std::time::Instant::now();
                m.insert(key, (state, Some(now)));
                Some(now)
            }
            None => {
                m.insert(key, (state, None));
                None
            }
        }
    })
}

/// The heart icon of the track [key]: pops when [liked] turns on and settles when it turns off,
/// on the change only (a page drawn again shows still hearts). Also any glyph that turns on (a
/// download's tick).
pub fn heart<E: Scalable>(icon: E, key: u64, liked: bool) -> gpui_kit::AnyElement {
    let since = changed_since(key, liked as u64, LIKE_MS);
    let Some(at) = since else { return icon.into_any_element() };
    let id = ElementId::NamedInteger("heart".into(), key ^ liked as u64);
    let total = if liked { LIKE_MS } else { MICRO_MS };
    // GPUI's delta is 1 under reduce motion (one frame, no more): then draw the end state.
    icon.with_animation(id, Animation::new(ms(total)), move |s, delta| {
        let t = delta.max((at.elapsed().as_secs_f32() * 1000. / total as f32).min(1.));
        s.scaled(if liked { like_pop(t) } else { UNLIKE_FROM + (1. - UNLIKE_FROM) * enter(t) })
    })
    .into_any_element()
}

/// Where an unliked heart settles from.
pub const UNLIKE_FROM: f32 = 0.85;

/// A stable small hash for animation keys (a track id, a title).
pub fn key_of(s: &str) -> u64 {
    use std::hash::{Hash, Hasher};
    let mut h = std::collections::hash_map::DefaultHasher::new();
    s.hash(&mut h);
    h.finish()
}

#[cfg(test)]
mod token_tests {
    use super::*;

    #[test]
    fn curves_and_pop_end_where_they_should() {
        assert!((enter(1.) - 1.).abs() < 1e-4 && enter(0.) == 0.);
        assert!(enter(0.3) > 0.3, "enter eases out");
        assert!(morph(0.) == 0. && (morph(1.) - 1.).abs() < 1e-4);
        assert!(morph(0.2) < 0.2 && morph(0.8) > 0.8, "a move eases in and out");
        assert!((like_pop(0.) - 0.6).abs() < 1e-4 && (like_pop(1.) - 1.).abs() < 1e-4);
        assert!(like_pop(0.35) > 1.2);
        assert_eq!(exit_ms(200), 140);
        assert_eq!(stagger(20), stagger(STAGGER_MAX));
    }
}

/// What a slot (a cover, a title) showed before its key changed, kept in the view for a
/// crossfade: the new content fades in over the old for [CROSSFADE_MS]-ish.
pub struct Swap<T> {
    key: Option<u64>,
    last: Option<T>,
    prev: Option<T>,
    at: Option<std::time::Instant>,
}

impl<T> Default for Swap<T> {
    fn default() -> Self {
        Self { key: None, last: None, prev: None, at: None }
    }
}

impl<T: Clone> Swap<T> {
    /// Call on each draw with the slot's [key] and what it shows. While a change runs: its
    /// progress (0 → 1, linear; ease it at the call site) and what was shown before. The first
    /// key seen does not animate.
    pub fn track(&mut self, key: u64, value: Option<T>, ms_: u64) -> Option<(f32, Option<T>)> {
        if self.key != Some(key) {
            if self.key.is_some() {
                self.prev = self.last.take();
                self.at = Some(std::time::Instant::now());
            }
            self.key = Some(key);
        }
        self.last = value;
        let at = self.at?;
        let p = at.elapsed().as_secs_f32() * 1000. / ms_ as f32;
        if p >= 1. {
            self.at = None;
            self.prev = None;
            return None;
        }
        Some((p, self.prev.clone()))
    }
}

/// How far a dialog's card rises into place.
pub const DIALOG_RISE: f32 = 16.;
/// How far a side drawer slides in.
pub const DRAWER_SHIFT: f32 = 40.;

/// A dialog's scrim fading in (with its card).
pub fn scrim_in<E>(el: E, id: impl Into<ElementId>) -> AnimationElement<E>
where
    E: IntoElement + Styled + 'static,
{
    fade_in(el, id, STANDARD_MS)
}

/// A dialog's card rising into place from the centre (its scrim fades it in). In-flow only.
pub fn card_in<E>(el: E, id: impl Into<ElementId>) -> AnimationElement<E>
where
    E: IntoElement + Styled + 'static,
{
    el.with_animation(id, entering(EMPHASIZED_MS), |d, t| d.relative().top(px(DIALOG_RISE * (1. - t))))
}

/// How long after data lands its first items still come in (a later redraw shows them still).
pub const LANDED_MS: u64 = 600;

/// When a list's data landed and which load it was, for the first-load stagger: items come in
/// only right after a load, not on every redraw or when the page is opened again.
#[derive(Default)]
pub struct Landed {
    at: Option<std::time::Instant>,
    pub generation: u64,
}

impl Landed {
    /// Data just landed (from nothing or a placeholder).
    pub fn now(&mut self) {
        self.at = Some(std::time::Instant::now());
        self.generation += 1;
    }

    /// Whether the [index]th item should come in now.
    pub fn fresh(&self, index: usize) -> bool {
        index < STAGGER_MAX && self.at.is_some_and(|a| a.elapsed() < ms(LANDED_MS))
    }
}

/// [el] coming in as the [index]th item of a list that just landed (see [Landed]); as it is
/// otherwise.
pub fn landed<E>(el: E, landed: &Landed, name: &'static str, index: usize) -> gpui_kit::AnyElement
where
    E: IntoElement + Styled + 'static,
{
    if !landed.fresh(index) {
        return el.into_any_element();
    }
    let id = ElementId::NamedInteger(name.into(), (landed.generation << 8) | index as u64);
    appear(el, id, stagger(index)).into_any_element()
}

/// A sidebar label as the column unfolds: it waits for some room, then fades in sliding a few
/// px from the icon. (Folding, it goes at once: the column clips it anyway.)
/// Only while [unfolding] (the column just widened): a sidebar drawn again is simply there.
pub fn fold_label<E>(el: E, id: impl Into<ElementId>, unfolding: bool) -> gpui_kit::AnyElement
where
    E: IntoElement + Styled + 'static,
{
    if !unfolding {
        return el.into_any_element();
    }
    el.with_animations(id, vec![Animation::new(ms(MICRO_MS)), entering(STANDARD_MS)], |d, ix, t| {
        let t = if ix == 0 { 0. } else { t };
        d.opacity(t).relative().left(px(-ENTER_RISE * 0.75 * (1. - t)))
    })
    .into_any_element()
}

thread_local! {
    /// When computed images (a banner, a glow) arrived, by image id: they fade in once, when
    /// they arrive, and are simply there when a page is drawn again.
    static ARRIVALS: std::cell::RefCell<std::collections::HashMap<u64, std::time::Instant>> = Default::default();
}

/// How long an arriving picture (a banner, the cover's glow) takes to fade in.
pub const ARRIVE_MS: u64 = 500;

/// The image [id] has just arrived.
pub fn arrived_now(id: u64) {
    ARRIVALS.with(|a| a.borrow_mut().insert(id, std::time::Instant::now()));
}

/// [el], showing the image [id]: fading in if it has just arrived ([arrived_now]).
pub fn fade_on_arrival<E>(el: E, id: u64) -> gpui_kit::AnyElement
where
    E: IntoElement + Styled + 'static,
{
    let at = ARRIVALS.with(|a| {
        let mut a = a.borrow_mut();
        let at = a.get(&id).copied().filter(|t| t.elapsed() < ms(ARRIVE_MS + 80));
        if at.is_none() {
            a.remove(&id);
        }
        at
    });
    let Some(at) = at else { return el.into_any_element() };
    el.with_animation(ElementId::NamedInteger("arrive".into(), id), Animation::new(ms(ARRIVE_MS)), move |d, delta| {
        d.opacity(enter(delta.max((at.elapsed().as_secs_f32() * 1000. / ARRIVE_MS as f32).min(1.))))
    })
    .into_any_element()
}

/// [el] fading in (opacity only) from [since] (a [changed_since]), over [ms_]; as it is when
/// None. Under reduce motion it is drawn whole at once.
pub fn fade_since<E>(el: E, id: impl Into<ElementId>, since: Option<std::time::Instant>, ms_: u64) -> gpui_kit::AnyElement
where
    E: IntoElement + Styled + 'static,
{
    let Some(at) = since else { return el.into_any_element() };
    el.with_animation(id, Animation::new(ms(ms_)), move |d, delta| {
        d.opacity(enter(delta.max((at.elapsed().as_secs_f32() * 1000. / ms_ as f32).min(1.))))
    })
    .into_any_element()
}

/// [el] (a badge, a count) fading up into place when [key]'s [state] changes; still otherwise.
pub fn on_change<E>(el: E, key: u64, state: u64) -> gpui_kit::AnyElement
where
    E: IntoElement + Styled + 'static,
{
    let Some(at) = changed_since(key, state, STANDARD_MS) else { return el.into_any_element() };
    el.with_animation(ElementId::NamedInteger("changed".into(), key ^ state.rotate_left(17)), Animation::new(ms(STANDARD_MS)), move |d, delta| {
        let t = enter(delta.max((at.elapsed().as_secs_f32() * 1000. / STANDARD_MS as f32).min(1.)));
        d.opacity(t).relative().top(px(ENTER_RISE * 0.5 * (1. - t)))
    })
    .into_any_element()
}
