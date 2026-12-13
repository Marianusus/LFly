//! Library sync between devices of the same account over LFly Connect: a short link of its
//! own (not the remote-control one), opened by the device that wants to sync. It proves the
//! account like any link, offers its library and gets the merged one back, then closes.
//! Devices of another account are never asked: they would show the owner a pairing code.

use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use tokio_tungstenite::tungstenite;

use crate::discovery::ConnectDevice;
use crate::protocol::{self, Device, Message};

/// Offers `library` to `device` and returns what it merged, or why not.
pub async fn exchange(me: Device, account_secret: &str, device: &ConnectDevice, library: serde_json::Value) -> Result<serde_json::Value, String> {
    let host = if device.host.contains(':') { format!("[{}]", device.host) } else { device.host.clone() };
    let url = format!("ws://{host}:{}", device.port);
    let key = protocol::account_key(account_secret);
    let run = async {
        let (mut socket, _) = tokio_tungstenite::connect_async(&url).await.map_err(|e| e.to_string())?;
        let mine = protocol::Ephemeral::new();
        let hello = Message::Hello { device: me.clone(), protocol: protocol::VERSION, epk: Some(mine.public.clone()) };
        socket.send(tungstenite::Message::text(hello.encode())).await.map_err(|e| e.to_string())?;
        let mut offer = Some(library);
        let mut link: Option<(protocol::Sealer, protocol::Opener)> = None;
        let mut base: Option<[u8; 32]> = None;
        while let Some(frame) = socket.next().await {
            let tungstenite::Message::Text(text) = frame.map_err(|e| e.to_string())? else { continue };
            let message = match (Message::decode(text.as_str()), link.as_mut()) {
                (Some(Message::Sealed { c }), Some((_, o))) => {
                    match Message::decode(&o.open(&c).ok_or("messaggio alterato")?) {
                        Some(m) => m,
                        None => continue,
                    }
                }
                (_, Some(_)) => return Err("messaggio non cifrato".to_string()),
                (Some(m), None) => m,
                (None, None) => continue,
            };
            match message {
                Message::Challenge { device: host, epk, acct, .. } if base.is_none() => {
                    if host.id != device.id {
                        let _ = socket.close(None).await;
                        return Err("ha risposto un altro dispositivo".to_string());
                    }
                    let b = epk
                        .as_deref()
                        .and_then(|e| mine.agree(e, &host.id, &me.id, false))
                        .ok_or("versione di LFly Connect diversa")?;
                    // The library only goes to a device that proves the same account on this link.
                    if !protocol::verify_auth(&key, protocol::ROLE_HOST, &b, acct.as_deref()) {
                        let _ = socket.close(None).await;
                        return Err("non è dello stesso account".to_string());
                    }
                    base = Some(b);
                    let proof = Message::Proof { hmac: Some(protocol::auth(&key, protocol::ROLE_CLIENT, &b)), pair: None };
                    socket.send(tungstenite::Message::text(proof.encode())).await.map_err(|e| e.to_string())?;
                }
                Message::PairPending { .. } => {
                    let _ = socket.close(None).await;
                    return Err("non è dello stesso account".to_string());
                }
                Message::Welcome { accepted: false } => return Err("rifiutato".to_string()),
                Message::Welcome { accepted: true } if link.is_none() => {
                    let b = base.ok_or("collegamento non verificato")?;
                    let (mut sealer, opener) = protocol::channel(&b, false);
                    if let Some(library) = offer.take() {
                        let sealed = sealer.seal(&Message::Library { library, reply: false }.encode());
                        socket.send(tungstenite::Message::text(sealed)).await.map_err(|e| e.to_string())?;
                    }
                    link = Some((sealer, opener));
                }
                Message::Library { library, reply: true } if link.is_some() => {
                    let _ = socket.close(None).await;
                    return Ok(library);
                }
                _ => {}
            }
        }
        Err("collegamento chiuso".to_string())
    };
    tokio::time::timeout(Duration::from_secs(20), run).await.map_err(|_| "nessuna risposta".to_string())?
}
