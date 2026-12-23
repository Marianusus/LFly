//! "Elimina account" (Settings, Account LFly): what goes and what stays, a word to type, then
//! Google's sign-in and how far the deletion is. social.rs does the work.

use gpui_kit::component::input::{Input, InputEvent, InputState};
use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;

use lfly_core::social::delete::{DeleteError, Step};

use crate::i18n::{tr, trf};
use crate::look::Look;
use crate::settings_page::{switch, Ink};
use crate::social::{Deletion, SocialModel};
use crate::sync::SyncModel;

pub struct DeleteAccount {
    look: Entity<Look>,
    word: Entity<InputState>,
    with_drive: bool,
    _subs: Vec<Subscription>,
}

struct Open(Entity<DeleteAccount>);
impl Global for Open {}

/// Opens the dialog.
pub fn open(look: Entity<Look>, window: &mut Window, cx: &mut App) {
    let social = SocialModel::entity(cx);
    social.update(cx, |s, _| {
        if !s.deletion.busy() {
            s.deletion = Deletion::Idle;
        }
    });
    let view = cx.new(|cx| {
        let word = cx.new(|cx| InputState::new(window, cx));
        let focus = word.read(cx).focus_handle(cx);
        crate::ui::register_field(&focus, cx);
        focus.focus(window, cx);
        DeleteAccount {
            look,
            _subs: vec![
                cx.subscribe(&word, |_, _, _: &InputEvent, cx| cx.notify()),
                cx.observe(&SyncModel::entity(cx), |_, _, cx| cx.notify()),
                cx.observe(&social, |_, s, cx| {
                    // Done, or signed out elsewhere: nothing left to ask.
                    if s.read(cx).user.is_none() {
                        close(cx);
                    }
                    cx.notify();
                }),
            ],
            word,
            with_drive: false,
        }
    });
    cx.set_global(Open(view));
    cx.refresh_windows();
}

/// Closes the dialog, unless the deletion is running; false when it was not open.
pub fn close(cx: &mut App) -> bool {
    let open = cx.has_global::<Open>();
    if open && !SocialModel::entity(cx).read(cx).deletion.busy() {
        cx.remove_global::<Open>();
        cx.refresh_windows();
    }
    open
}

/// The dialog, while open.
pub fn view(cx: &App) -> Option<Entity<DeleteAccount>> {
    cx.try_global::<Open>().map(|o| o.0.clone())
}

/// Whether [typed] is the [word] asked for (without minding the case, or the Romanian comma).
fn confirms(typed: &str, word: &str) -> bool {
    let plain = |s: &str| s.trim().to_uppercase().replace(['Ș', 'Ş'], "S").replace(['Ț', 'Ţ'], "T");
    plain(typed) == plain(word)
}

/// What to say of [state], and whether it is something that went wrong.
fn status(state: &Deletion, pending: bool, email: &str) -> Option<(String, bool)> {
    Some(match state {
        Deletion::Idle if pending => (tr("L'eliminazione è rimasta a metà: continua per finirla.").into(), true),
        Deletion::Idle => return None,
        Deletion::SigningIn => (tr("Accedi nella finestra di Google…").into(), false),
        Deletion::Drive => (tr("Elimino il backup su Google Drive…").into(), false),
        Deletion::Working(Step::Chats { done, of }) if *of > 0 => (trf("Elimino i tuoi messaggi: chat {0} di {1}", &[&(done + 1), of]), false),
        Deletion::Working(Step::Chats { .. }) => (tr("Elimino i tuoi messaggi…").into(), false),
        Deletion::Working(Step::Profile) => (tr("Elimino il profilo…").into(), false),
        Deletion::Working(Step::SignIn) => (tr("Elimino l'accesso…").into(), false),
        Deletion::Cancelled if pending => (tr("Accesso a Google non completato: l'eliminazione è ancora a metà.").into(), true),
        Deletion::Cancelled => (tr("Accesso a Google non completato: non è cambiato nulla.").into(), false),
        Deletion::DriveFailed => (tr("Google Drive non ha risposto: il backup non è stato eliminato e mi sono fermato prima dell'account. Riprova, o togli l'opzione.").into(), true),
        Deletion::Failed(DeleteError::OtherAccount) => (trf("L'account Google scelto non è quello del tuo account LFly ({0}). Accedi con quello.", &[&email]), true),
        Deletion::Failed(DeleteError::Offline) => (tr("Il server non ha risposto: l'account non è ancora eliminato. Controlla la connessione e continua.").into(), true),
        Deletion::Failed(DeleteError::TooOld) => (tr("L'accesso a Google è scaduto prima della fine: l'account non è ancora eliminato. Accedi di nuovo per continuare.").into(), true),
        Deletion::Failed(DeleteError::Refused(code)) => (trf("Il server ha rifiutato un passaggio ({0}): l'account non è ancora eliminato. Riprova più tardi.", &[code]), true),
    })
}

fn points(title: &str, texts: &[&str], i: &Ink) -> Div {
    div()
        .mt(px(14.))
        .child(div().mb(px(4.)).font_weight(FontWeight::SEMIBOLD).child(title.to_string()))
        .children(texts.iter().map(|t| {
            div().flex().gap(px(8.)).line_height(px(19.5)).text_color(i.text2).child(div().flex_none().child("•")).child(div().flex_1().min_w_0().child(t.to_string()))
        }))
}

impl Render for DeleteAccount {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let s = self.look.read(cx).scheme.clone();
        let i = Ink::of(&s);
        let social = SocialModel::entity(cx);
        let (state, pending, email) = {
            let m = social.read(cx);
            (m.deletion.clone(), m.deletion_pending, m.user.as_ref().map(|u| u.email.clone()).unwrap_or_default())
        };
        let drive = {
            let m = SyncModel::entity(cx).read(cx);
            m.connected_drive().map(|_| m.drive.email.clone().unwrap_or_else(|| tr("Account Google").into()))
        };
        self.with_drive &= drive.is_some();
        let (busy, with_drive) = (state.busy(), self.with_drive);
        let word = tr("ELIMINA");
        let ready = !busy && confirms(&self.word.read(cx).value(), word);
        let red: Hsla = rgb(0xe5383b).into();
        let button = |id: &'static str, label: &str| {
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
                .child(label.to_string())
        };
        let me = cx.entity().downgrade();
        let caption = match &drive {
            Some(email) => trf("Quello di {0}. Se un altro dispositivo si sincronizza ancora con Drive, spegni lì la sincronizzazione o lo ricreerà.", &[email]),
            None => tr("Google Drive non è collegato su questo computer: un backup fatto da un altro dispositivo resta dov'è.").into(),
        };
        let text = div()
            .id("delete-account-text")
            .flex_1()
            .min_h_0()
            .overflow_y_scroll()
            .child(div().text_size(px(19.)).line_height(px(23.75)).font_weight(FontWeight::BOLD).child(tr("Eliminare l'account LFly?").to_string()))
            .child(div().mt(px(6.)).line_height(px(19.5)).text_color(i.text2).child(
                tr("Non si può annullare. Prima si apre Google per un nuovo accesso: finché non lo completi non cambia nulla.").to_string(),
            ))
            .child(points(
                tr("Viene eliminato"),
                &[
                    tr("Il profilo, la foto, lo @username e il codice amico"),
                    tr("La nota, i momenti e cosa stai ascoltando"),
                    tr("I messaggi che hai inviato"),
                    tr("Le chiavi di cifratura di tutti i tuoi dispositivi"),
                    tr("L'accesso a LFly con Google (il tuo account Google resta)"),
                ],
                &i,
            ))
            .child(points(
                tr("Resta"),
                &[
                    tr("La libreria, le playlist e i download su questo dispositivo"),
                    tr("I messaggi che ti hanno inviato gli amici, che restano a loro"),
                    tr("Il conteggio anonimo delle installazioni, che non è legato all'account"),
                ],
                &i,
            ))
            .child(
                div()
                    .mt(px(16.))
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(div().font_weight(FontWeight::SEMIBOLD).child(tr("Elimina anche il backup su Google Drive").to_string()))
                            .child(div().mt(px(2.)).text_size(px(12.)).line_height(px(16.2)).text_color(i.text2).child(caption)),
                    )
                    .child(switch("sw-delete-drive", with_drive, busy || drive.is_none(), &i, move |cx| {
                        let _ = me.update(cx, |this, cx| {
                            this.with_drive = !with_drive;
                            cx.notify();
                        });
                    })),
            );
        // Always in sight, however low the window is.
        let confirm = div()
            .child(div().mt(px(16.)).mb(px(6.)).child(trf("Per confermare scrivi {0}", &[&word])))
            .child(
                div()
                    .h(px(36.))
                    .px(px(12.))
                    .flex()
                    .items_center()
                    .rounded_full()
                    .bg(i.fill)
                    .border_1()
                    .border_color(i.border.opacity(0.5))
                    .child(Input::new(&self.word).appearance(false).disabled(busy)),
            );
        let status = status(&state, pending, &email)
            .map(|(text, wrong)| div().mt(px(12.)).line_height(px(18.)).text_color(if wrong { rgb(0xff6b6b).into() } else { i.text2 }).child(text));
        let cancel = button("delete-account-close", if pending { tr("Chiudi") } else { tr("Annulla") })
            .bg(s.text.opacity(0.08))
            .text_color(s.text)
            .border_1()
            .border_color(s.glass_border)
            .when(busy, |d| d.opacity(0.45))
            .when(!busy, |d| {
                d.cursor_pointer().hover(|d| d.bg(s.text.opacity(0.14))).on_click(|_, _, cx| {
                    close(cx);
                })
            });
        let go = button("delete-account-go", if pending { tr("Continua") } else { tr("Elimina account") })
            .bg(red)
            .text_color(white())
            .when(!ready, |d| d.opacity(0.45))
            .when(ready, |d| d.cursor_pointer().on_click(move |_, _, cx| social.update(cx, |s, cx| s.delete_account(with_drive, cx))));
        let card = div()
            .w(px(470.))
            .max_h_full()
            .pt(px(26.))
            .px(px(26.))
            .pb(px(22.))
            .rounded(px(30.))
            .bg(s.surface.hsla(0.96))
            .border_1()
            .border_color(s.glass_border)
            .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(24.)), blur_radius: px(60.), spread_radius: px(0.), inset: false }])
            .text_size(px(13.5))
            .text_color(s.text)
            .flex()
            .flex_col()
            .child(text)
            .child(confirm)
            .children(status)
            .child(div().mt(px(18.)).flex().gap(px(10.)).w_full().child(cancel).child(go));
        let scrim = div()
            .id("delete-account-scrim")
            .absolute()
            .inset_0()
            .occlude()
            .bg(black().opacity(0.42))
            .flex()
            .items_center()
            .justify_center()
            .p(px(16.))
            .child(crate::motion::card_in(card, "delete-account-card"));
        crate::motion::scrim_in(scrim, "delete-account-in")
    }
}

#[cfg(test)]
mod tests {
    use super::{confirms, status, DeleteError, Deletion, Step};

    #[test]
    fn only_the_word_confirms() {
        assert!(confirms(" elimina ", "ELIMINA") && confirms("sterge", "ȘTERGE") && confirms("ștergE", "ȘTERGE"));
        assert!(!confirms("", "ELIMINA") && !confirms("elimin", "ELIMINA") && !confirms("DELETE", "ELIMINA"));
    }

    #[test]
    fn a_stop_never_reads_as_done() {
        assert_eq!(status(&Deletion::Idle, false, ""), None);
        for e in [DeleteError::Offline, DeleteError::TooOld, DeleteError::Refused("403".into()), DeleteError::OtherAccount] {
            assert!(status(&Deletion::Failed(e), true, "a").unwrap().1);
        }
        assert!(status(&Deletion::Idle, true, "").unwrap().1);
        assert_eq!(status(&Deletion::Working(Step::Chats { done: 0, of: 3 }), true, "").unwrap().0, "Elimino i tuoi messaggi: chat 1 di 3");
    }
}
