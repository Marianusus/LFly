//! A short message at the bottom of the window (Tauri: App.svelte `.toast`, connect.say): a glass
//! pill with an accent dot that rises in (320 ms), stays five seconds and fades (160 ms).

use std::time::{Duration, Instant};

use gpui_kit::*;

use crate::glass;
use crate::look::Look;

const SHOW: f32 = 5.;
const IN: f32 = 0.32;
const OUT: f32 = 0.16;

pub struct Toasts {
    look: Entity<Look>,
    notice: Option<(SharedString, Instant)>,
    /// The message a new one replaced while it was showing, and when: the two crossfade in
    /// place (the pill does not rise again) and the dot pulses.
    replaced: Option<(SharedString, Instant)>,
    /// The notice replaced one in place: it is already up (no rise), and still shows [SHOW] s.
    in_place: bool,
    /// Over the full player it sits lower (no player bar there).
    pub raised: bool,
}

struct ToastsGlobal(Entity<Toasts>);
impl Global for ToastsGlobal {}

impl Toasts {
    pub fn new(look: Entity<Look>, cx: &mut App) -> Entity<Self> {
        let e = cx.new(|_| Self { look, notice: None, replaced: None, in_place: false, raised: true });
        cx.set_global(ToastsGlobal(e.clone()));
        e
    }

    /// Shows [text] (connect.say).
    pub fn say(text: impl Into<SharedString>, cx: &mut App) {
        let Some(e) = cx.try_global::<ToastsGlobal>().map(|g| g.0.clone()) else { return };
        let text = text.into();
        e.update(cx, |t, cx| {
            let now = Instant::now();
            // One already up (not fading yet): it stays where it is and its words change.
            let showing = t.notice.as_ref().filter(|(_, at)| at.elapsed().as_secs_f32() < SHOW).map(|(old, _)| old.clone());
            t.in_place = showing.is_some();
            t.replaced = showing.map(|old| (old, now));
            t.notice = Some((text, now));
            cx.notify();
            // Wake when it should fade, and once more when it is gone.
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(Duration::from_secs_f32(SHOW)).await;
                let _ = this.update(cx, |_, cx| cx.notify());
            })
            .detach();
        });
    }
}

impl Render for Toasts {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let Some((text, at)) = self.notice.clone() else { return div().into_any_element() };
        let t = at.elapsed().as_secs_f32();
        if t >= SHOW + OUT {
            self.notice = None;
            return div().into_any_element();
        }
        // In: up from 16 px below (cubicOut), only a fade with reduced motion; out: a fade.
        let travel = if crate::prefs::Prefs::reduce_motion(cx) { 0. } else { 1. };
        let rising = t < IN && !self.in_place;
        let (dy, alpha) = if rising {
            let e = crate::motion::CUBIC_OUT.at((t / IN) as f64) as f32;
            (16. * (1. - e) * travel, e)
        } else if t > SHOW {
            (0., 1. - (t - SHOW) / OUT)
        } else {
            (0., 1.)
        };
        // A replaced message fades out over the new one fading in; the dot pulses once.
        let swap = self.replaced.as_ref().map(|(old, at)| (old.clone(), (at.elapsed().as_secs_f32() * 1000. / crate::motion::CROSSFADE_MS as f32).min(1.)));
        if swap.as_ref().is_some_and(|(_, p)| *p >= 1.) {
            self.replaced = None;
        }
        let swap = swap.filter(|(_, p)| *p < 1.);
        if rising || t > SHOW || swap.is_some() {
            window.request_animation_frame();
        }
        let (old_text, new_a) = match &swap {
            Some((old, p)) => (Some(old.clone()), crate::motion::enter(*p)),
            None => (None, 1.),
        };
        let pulse = swap.as_ref().map_or(0., |(_, p)| (p * std::f32::consts::PI).sin());
        let (s, mut look) = {
            let l = self.look.read(cx);
            (l.scheme.clone(), l.glass())
        };
        // App.svelte `solid`: the surface at 80% for the tint.
        look.tint = s.surface.hsla(0.8);
        let accent = s.accent.hsla(1.);
        div()
            .absolute()
            .left_0()
            .right_0()
            .bottom(px(if self.raised { 112. } else { 28. } - dy))
            .flex()
            .justify_center()
            .opacity(alpha)
            .child(
                div()
                    .relative()
                    .rounded_full()
                    .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(18.)), blur_radius: px(48.), spread_radius: px(0.), inset: false }])
                    .child(glass::glass_layer(look, px(20.), glass::Pointer::default()))
                    .child(
                        div()
                            .relative()
                            .flex()
                            .items_center()
                            .gap(px(10.))
                            .py(px(11.))
                            .pl(px(14.))
                            .pr(px(20.))
                            .text_size(px(13.))
                            .font_weight(FontWeight::SEMIBOLD)
                            .text_color(s.text)
                            .child(
                                div()
                                    .size(px(8.))
                                    .flex_none()
                                    .rounded_full()
                                    .bg(accent)
                                    .shadow(vec![BoxShadow { color: accent, offset: point(px(0.), px(0.)), blur_radius: px(10. + 8. * pulse), spread_radius: px(3. * pulse), inset: false }]),
                            )
                            .child(
                                div()
                                    .relative()
                                    .child(div().opacity(new_a).child(text))
                                    .children(old_text.map(|o| div().absolute().top_0().left_0().whitespace_nowrap().opacity(1. - new_a).child(o))),
                            ),
                    ),
            )
            .into_any_element()
    }
}
