//! Windows without Microsoft's WebView2 runtime: lfly-web cannot open the sign-in pages (YouTube
//! Music, Spotify, LFly). The window says what is missing and opens Microsoft's page to get it.

use gpui_kit::*;

use lfly_core::spotify_account::{NO_PAGE, NO_RUNTIME};

use crate::i18n::tr;
use crate::theme::Scheme;

/// Microsoft's own page for the runtime (the site sends each visitor to their language).
const PAGE: &str = "https://developer.microsoft.com/microsoft-edge/webview2/";

/// Set while the dialog is open.
struct Missing;
impl Global for Missing {}

/// What to say of an [error] (lfly-core) that is this computer's, not the account's.
pub fn reason(error: &str) -> Option<&'static str> {
    match error {
        NO_RUNTIME => Some(tr("Manca WebView2 di Microsoft")),
        NO_PAGE => Some(tr("La pagina di accesso non si è aperta su questo computer")),
        _ => None,
    }
}

/// A sign-in ended with [error] (lfly-core): the dialog when the runtime is missing, else a toast
/// with the reason, or [otherwise].
pub fn sign_in_failed(error: &str, otherwise: &str, cx: &mut App) {
    if error == NO_RUNTIME {
        cx.set_global(Missing);
        cx.refresh_windows();
    } else {
        crate::toast::Toasts::say(reason(error).unwrap_or(otherwise).to_string(), cx);
    }
}

/// Closes the dialog; false when it was not open.
pub fn close(cx: &mut App) -> bool {
    let open = cx.has_global::<Missing>();
    if open {
        cx.remove_global::<Missing>();
        cx.refresh_windows();
    }
    open
}

/// The dialog, while open (drawn like the LFly Connect ones in main.rs).
pub fn dialog(s: &Scheme, cx: &App) -> Option<AnyElement> {
    if !cx.has_global::<Missing>() {
        return None;
    }
    let (accent, on) = (s.accent.hsla(1.), s.on_accent.hsla(1.));
    let btn = |id: &'static str, label: &str| {
        div()
            .id(id)
            .flex_1()
            .min_h(px(40.))
            .px(px(12.))
            .flex()
            .items_center()
            .justify_center()
            .rounded_full()
            .text_size(px(13.))
            .font_weight(FontWeight::SEMIBOLD)
            .cursor_pointer()
            .child(label.to_string())
    };
    let later = btn("webview2-close", tr("Chiudi"))
        .bg(s.text.opacity(0.08))
        .text_color(s.text)
        .border_1()
        .border_color(s.glass_border)
        .hover(|d| d.bg(s.text.opacity(0.14)))
        .active(|d| d.bg(s.text.opacity(0.25)))
        .on_click(|_, _, cx| {
            close(cx);
        });
    let get = btn("webview2-get", tr("Apri il sito di Microsoft")).bg(accent).text_color(on).on_click(|_, _, cx| {
        cx.open_url(PAGE);
        close(cx);
    });
    let card = div()
        .w(px(430.))
        .pt(px(28.))
        .px(px(26.))
        .pb(px(22.))
        .rounded(px(30.))
        .bg(s.surface.hsla(0.94))
        .border_1()
        .border_color(s.glass_border)
        .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(24.)), blur_radius: px(60.), spread_radius: px(0.), inset: false }])
        .flex()
        .flex_col()
        .items_center()
        .text_center()
        .child(
            div()
                .size(px(52.))
                .mb(px(14.))
                .rounded_full()
                .flex()
                .items_center()
                .justify_center()
                .bg(accent)
                .child(crate::icons::icon("download", 22., on)),
        )
        .child(div().mb(px(8.)).text_size(px(19.)).line_height(px(23.75)).font_weight(FontWeight::BOLD).text_color(s.text).child(tr("Manca WebView2 di Microsoft").to_string()))
        .child(div().mb(px(22.)).w_full().line_height(px(19.5)).text_color(s.text2).child(
            tr("LFly apre le pagine di accesso con Microsoft Edge WebView2, che su questo computer non è installato. Scaricalo gratis dal sito di Microsoft, installalo e riprova l'accesso.").to_string(),
        ))
        .child(div().flex().gap(px(10.)).w_full().child(later).child(get));
    let scrim = div()
        .id("webview2-scrim")
        .absolute()
        .inset_0()
        .occlude()
        .bg(black().opacity(0.42))
        .flex()
        .items_center()
        .justify_center()
        .p(px(16.))
        .child(crate::motion::card_in(card, "webview2-card"));
    Some(crate::motion::scrim_in(scrim, "webview2-in").into_any_element())
}

#[cfg(test)]
mod tests {
    use gpui::{div, point, px, Context, IntoElement, Modifiers, ParentElement, Render, Styled, TestAppContext, Window};

    struct Page;
    impl Render for Page {
        fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
            let scheme = crate::theme::build_scheme(crate::theme::Mode::PureWhite, None, None);
            div().size_full().relative().children(super::dialog(&scheme, cx))
        }
    }

    #[gpui::test]
    fn a_missing_runtime_opens_microsofts_page(cx: &mut TestAppContext) {
        let (_, cx) = cx.add_window_view(|_, _| Page);
        // Any other failure stays a short message.
        assert_eq!(super::reason("lfly-web: exit status: 4"), None);
        assert!(super::reason(lfly_core::spotify_account::NO_PAGE).is_some());
        cx.update(|_, cx| super::sign_in_failed(lfly_core::spotify_account::NO_PAGE, "no", cx));
        assert!(!cx.update(|_, cx| super::close(cx)));

        cx.update(|_, cx| super::sign_in_failed(lfly_core::spotify_account::NO_RUNTIME, "no", cx));
        cx.run_until_parked();
        // Down the right half of the card, whatever the height of its text: the button is the
        // only thing there that answers.
        let size = cx.update(|w, _| w.viewport_size());
        for step in 0..60 {
            let at = point(size.width / 2. + px(97.), size.height / 2. + px(step as f32 * 4.));
            cx.simulate_click(at, Modifiers::default());
            if cx.opened_url().is_some() {
                break;
            }
        }
        assert_eq!(cx.opened_url().as_deref(), Some(super::PAGE));
        assert!(!cx.update(|_, cx| super::close(cx)), "closed with the click");
    }
}
