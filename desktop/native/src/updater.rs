//! Desktop in-app updater model (mirrors Android's `AppUpdates.kt`).
//!
//! Checks GitHub Releases (`desktop-v*`) quietly on launch (throttled every 5 min, skipped in
//! test runs), lets Settings › Informazioni trigger a manual check, downloads the package with live
//! progress, and launches it or restarts as the new version.

use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::Arc;
use std::time::Duration;

use gpui_kit::*;
use lfly_core::updater::{self, AppUpdate, ApplyOutcome};

use crate::core::runtime;
use crate::i18n::{tr, trf};
use crate::toast::Toasts;

#[derive(Clone, Debug)]
pub enum UpdateState {
    Idle,
    Checking,
    UpToDate,
    Available(AppUpdate),
    Downloading(AppUpdate, f32),
    Opened(AppUpdate),
    Failed(String, Option<AppUpdate>),
}

pub struct UpdaterModel {
    pub state: UpdateState,
    /// Shows the launch modal when a newer desktop release was found and not deferred.
    pub prompt_open: bool,
    put_off_version: Option<String>,
    busy: bool,
    /// Asked for from the settings while the quiet check of the launch was under way.
    asked: bool,
}

struct UpdaterGlobal(Entity<UpdaterModel>);
impl Global for UpdaterGlobal {}

fn test_run() -> bool {
    cfg!(test)
        || std::env::var_os("LFLY_MUTE").is_some()
        || std::env::var_os("LFLY_AUTOPLAY").is_some()
}

impl UpdaterModel {
    pub fn start(cx: &mut App) -> Entity<Self> {
        let e = cx.new(|_| Self {
            state: UpdateState::Idle,
            prompt_open: false,
            put_off_version: None,
            busy: false,
            asked: false,
        });
        cx.set_global(UpdaterGlobal(e.clone()));
        if !test_run() && updater::check_is_due() {
            e.update(cx, |m, cx| m.check(false, cx));
        }
        e
    }

    pub fn entity(cx: &App) -> Entity<Self> {
        cx.global::<UpdaterGlobal>().0.clone()
    }

    pub fn try_entity(cx: &App) -> Option<Entity<Self>> {
        cx.try_global::<UpdaterGlobal>().map(|g| g.0.clone())
    }

    pub fn check(&mut self, manual: bool, cx: &mut Context<Self>) {
        if manual {
            self.asked = true;
            self.state = UpdateState::Checking;
            cx.notify();
        }
        if self.busy {
            return;
        }
        self.busy = true;
        let current = env!("CARGO_PKG_VERSION").to_string();
        cx.spawn(async move |this, cx| {
            let res = runtime().spawn(async move { updater::check(&current).await }).await;
            let res = match res {
                Ok(r) => r,
                Err(e) => Err(e.to_string()),
            };
            let _ = this.update(cx, |this, cx| {
                this.busy = false;
                let manual = std::mem::take(&mut this.asked);
                match res {
                    Ok(Some(u)) => {
                        updater::mark_checked();
                        let show = manual || this.put_off_version.as_deref() != Some(u.version.as_str());
                        this.prompt_open = show;
                        this.state = UpdateState::Available(u);
                    }
                    Ok(None) => {
                        updater::mark_checked();
                        this.state = if manual { UpdateState::UpToDate } else { UpdateState::Idle };
                    }
                    Err(e) => {
                        log::warn!("Update check failed: {e}");
                        this.state = if manual { UpdateState::Failed(e, None) } else { UpdateState::Idle };
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    pub fn put_off(&mut self, cx: &mut Context<Self>) {
        if let UpdateState::Available(u) | UpdateState::Failed(_, Some(u)) = &self.state {
            self.put_off_version = Some(u.version.clone());
        }
        self.prompt_open = false;
        cx.notify();
    }

    pub fn install(&mut self, cx: &mut Context<Self>) {
        let update = match &self.state {
            UpdateState::Available(u) | UpdateState::Failed(_, Some(u)) => u.clone(),
            _ => return,
        };
        if self.busy {
            return;
        }
        self.busy = true;
        self.state = UpdateState::Downloading(update.clone(), 0.0);
        cx.notify();

        let pct = Arc::new(AtomicU32::new(0));
        let pct_cb = pct.clone();
        let u_dl = update.clone();
        let task = runtime().spawn(async move {
            let path = updater::download(&u_dl, move |p| {
                pct_cb.store((p * 1000.0).round() as u32, Ordering::Relaxed);
            })
            .await?;
            let outcome = updater::apply(&u_dl, &path)?;
            Ok::<_, String>(outcome)
        });

        cx.spawn(async move |this, cx| {
            while !task.is_finished() {
                cx.background_executor().timer(Duration::from_millis(120)).await;
                let p = (pct.load(Ordering::Relaxed) as f32 / 1000.0).clamp(0.0, 1.0);
                let _ = this.update(cx, |this, cx| {
                    if let UpdateState::Downloading(u, cur) = &mut this.state {
                        if (p - *cur).abs() >= 0.005 {
                            *cur = p;
                            cx.notify();
                        }
                        let _ = u;
                    }
                });
            }
            let res = match task.await {
                Ok(r) => r,
                Err(e) => Err(e.to_string()),
            };
            let _ = this.update(cx, |this, cx| {
                this.busy = false;
                match res {
                    Ok(ApplyOutcome::QuitNow) => {
                        this.prompt_open = false;
                        cx.quit();
                    }
                    Ok(ApplyOutcome::Restart(path)) => {
                        this.prompt_open = false;
                        this.state = UpdateState::Opened(update);
                        // The new one waits for this one to be closed: both at once would write the
                        // same files, and the phones would not see the one that finds the port taken.
                        cx.set_restart_path(path);
                        cx.restart();
                    }
                    Ok(ApplyOutcome::Opened(path)) => {
                        this.prompt_open = false;
                        Toasts::say(trf("Aggiornamento scaricato in {0}", &[&path.display()]), cx);
                        this.state = UpdateState::Opened(update);
                    }
                    Err(e) => {
                        log::warn!("Update install failed: {e}");
                        Toasts::say(tr("Aggiornamento non riuscito"), cx);
                        this.state = UpdateState::Failed(e, Some(update));
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }
}
