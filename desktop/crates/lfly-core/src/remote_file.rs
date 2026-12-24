//! A published file downloaded whole: a connection that drops goes on from the bytes already here,
//! one that goes quiet is given up, and only the file its publisher describes is taken.

use std::fs::File;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::time::Duration;

use sha2::{Digest, Sha256};

use crate::lang::{no_answer, pick};

/// Failures in a row before a download gives up.
const ATTEMPTS: u32 = 5;

pub(crate) struct RemoteFile<'a> {
    pub url: &'a str,
    /// 0: its publisher does not say.
    pub size: u64,
    /// Empty: its publisher does not say.
    pub sha256: &'a str,
}

impl RemoteFile<'_> {
    /// Into [dest], hearing the share done `0.0..=1.0`.
    pub async fn download(&self, dest: &Path, on_progress: &(impl Fn(f32) + Send + Sync)) -> Result<(), String> {
        let client = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(15))
            // A connection that goes quiet would keep the download waiting for ever.
            .read_timeout(Duration::from_secs(30))
            .user_agent("LFly-Desktop")
            .build()
            .map_err(|e| e.to_string())?;
        fetch(&client, self, dest, Duration::from_secs(2), on_progress).await
    }

    /// As its publisher describes it, as far as they do.
    fn is(&self, file: &Path) -> bool {
        (self.size == 0 || size_of(file) == self.size) && (self.sha256.is_empty() || sha256(file).is_ok_and(|h| h.eq_ignore_ascii_case(self.sha256)))
    }
}

/// What has arrived of [dest] so far.
pub(crate) fn part_of(dest: &Path) -> PathBuf {
    dest.with_extension("part")
}

fn size_of(path: &Path) -> u64 {
    std::fs::metadata(path).map_or(0, |m| m.len())
}

enum Failed {
    /// Asking again gives the same answer.
    ForGood(String),
    /// The connection, which may come back.
    ForNow(String),
}

/// A connection that drops goes on from the bytes already here (`.part`), now and at the next
/// attempt, instead of starting over.
async fn fetch(client: &reqwest::Client, file: &RemoteFile<'_>, dest: &Path, pause: Duration, on_progress: &(impl Fn(f32) + Send + Sync)) -> Result<(), String> {
    // Whole from an earlier attempt.
    if dest.exists() && file.is(dest) {
        return Ok(());
    }
    let part = part_of(dest);
    let (mut reached, mut failed) = (size_of(&part), 0);
    loop {
        let why = match fetch_rest(client, file, &part, on_progress).await {
            Ok(()) => return std::fs::rename(&part, dest).map_err(|e| e.to_string()),
            Err(Failed::ForGood(e)) => return Err(e),
            Err(Failed::ForNow(e)) => e,
        };
        // One that brought the download further is no failure, however often the connection drops.
        if size_of(&part) > reached {
            reached = size_of(&part);
            failed = 0;
        }
        failed += 1;
        if failed >= ATTEMPTS {
            return Err(why);
        }
        tokio::time::sleep(pause * failed).await;
    }
}

async fn fetch_rest(client: &reqwest::Client, remote: &RemoteFile<'_>, part: &Path, on_progress: &(impl Fn(f32) + Send + Sync)) -> Result<(), Failed> {
    let dropped = |e: reqwest::Error| Failed::ForNow(no_answer(e));
    let disk = |e: std::io::Error| Failed::ForGood(format!("{}: {e}", pick("Non riesco a scrivere il file", "Can't write the file", "Nu pot scrie fișierul")));
    let have = size_of(part);
    let mut request = client.get(remote.url);
    if have > 0 {
        request = request.header("Range", format!("bytes={have}-"));
    }
    let mut answer = request.send().await.map_err(dropped)?;
    let status = answer.status().as_u16();
    // 416: nothing after what is here, which is looked at below.
    if status != 416 {
        if !answer.status().is_success() {
            let why = no_answer(format_args!("Download HTTP {status}"));
            return Err(if (400..500).contains(&status) && ![408, 429].contains(&status) { Failed::ForGood(why) } else { Failed::ForNow(why) });
        }
        // A server that ignores the range sends everything again.
        let mut done = if status == 206 { have } else { 0 };
        let total = if remote.size > 0 { remote.size } else { done + answer.content_length().unwrap_or(0) };
        let mut file = File::options().create(true).write(true).append(done > 0).truncate(done == 0).open(part).map_err(disk)?;
        while let Some(bytes) = answer.chunk().await.map_err(dropped)? {
            file.write_all(&bytes).map_err(disk)?;
            done += bytes.len() as u64;
            if total > 0 {
                on_progress((done as f32 / total as f32).clamp(0.0, 1.0));
            }
        }
        file.sync_all().map_err(disk)?;
    }
    if remote.is(part) {
        return Ok(());
    }
    let why = no_answer("Incomplete download");
    if size_of(part) >= remote.size {
        // Not the file it should be, or its beginning was another's.
        let _ = std::fs::remove_file(part);
        if have == 0 {
            return Err(Failed::ForGood(why));
        }
    }
    Err(Failed::ForNow(why))
}

fn sha256(file: &Path) -> std::io::Result<String> {
    let mut file = File::open(file)?;
    let mut hash = Sha256::new();
    let mut buf = vec![0; 1 << 16];
    loop {
        match file.read(&mut buf)? {
            0 => return Ok(hex::encode(hash.finalize())),
            n => hash.update(&buf[..n]),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// What the server does with one request.
    #[derive(Clone, Copy)]
    enum Reply {
        /// Sends what is asked for, but at most this many bytes, then hangs up.
        Hangs(usize),
        /// The same, then goes quiet.
        Stalls(usize),
        /// Everything, whatever part was asked for.
        IgnoresRange,
        Says(u16),
    }

    /// The server's address and, for each request, the byte it was asked to start from.
    fn serve(content: Vec<u8>, replies: Vec<Reply>) -> (String, std::sync::Arc<std::sync::Mutex<Vec<usize>>>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/LFly", listener.local_addr().unwrap());
        let asked = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
        let seen = asked.clone();
        std::thread::spawn(move || {
            let mut quiet = Vec::new();
            for (mut s, reply) in listener.incoming().flatten().zip(replies) {
                let mut head = Vec::new();
                let mut byte = [0u8; 1];
                while !head.ends_with(b"\r\n\r\n") && s.read(&mut byte).unwrap_or(0) == 1 {
                    head.push(byte[0]);
                }
                let head = String::from_utf8_lossy(&head).to_lowercase();
                let from = head.lines().find_map(|l| l.strip_prefix("range: bytes=")?.strip_suffix('-')?.parse::<usize>().ok()).unwrap_or(0);
                seen.lock().unwrap().push(from);
                let (from, most) = match reply {
                    Reply::Hangs(n) | Reply::Stalls(n) => (from, n),
                    Reply::IgnoresRange => (0, usize::MAX),
                    Reply::Says(code) => {
                        let _ = write!(s, "HTTP/1.1 {code} X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                        continue;
                    }
                };
                if from > 0 && from >= content.len() {
                    let _ = write!(s, "HTTP/1.1 416 X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    continue;
                }
                let rest = &content[from..];
                let _ = write!(s, "HTTP/1.1 {} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", if from > 0 { 206 } else { 200 }, rest.len());
                let _ = s.write_all(&rest[..rest.len().min(most)]);
                if let Reply::Stalls(_) = reply {
                    quiet.push(s);
                }
            }
        });
        (url, asked)
    }

    struct Published {
        url: String,
        size: u64,
        sha256: String,
    }

    fn published(url: String, content: &[u8]) -> Published {
        Published { url, size: content.len() as u64, sha256: hex::encode(Sha256::digest(content)) }
    }

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lfly-remote-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    async fn get(update: &Published, dest: &Path) -> Result<(), String> {
        let client = reqwest::Client::builder().no_proxy().read_timeout(Duration::from_millis(300)).build().unwrap();
        let file = RemoteFile { url: &update.url, size: update.size, sha256: &update.sha256 };
        fetch(&client, &file, dest, Duration::from_millis(1), &|_| {}).await
    }

    #[tokio::test]
    async fn a_download_goes_on_from_where_the_connection_dropped_or_went_quiet() {
        let dir = folder("resume");
        let dest = dir.join("LFly.AppImage");
        let content: Vec<u8> = (0..200_000u32).map(|i| (i % 251) as u8).collect();
        let (url, asked) = serve(content.clone(), vec![Reply::Hangs(50_000), Reply::Says(503), Reply::Stalls(70_000), Reply::Hangs(usize::MAX)]);
        let update = published(url, &content);
        get(&update, &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        assert!(!part_of(&dest).exists());
        let asked = asked.lock().unwrap().clone();
        assert_eq!((asked[0], asked.len()), (0, 4));
        assert!(asked[1] > 0 && asked[2] == asked[1] && asked[3] > asked[2], "{asked:?}");
        // Whole already: nothing is asked for again.
        get(&update, &dest).await.unwrap();
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn what_is_not_the_published_file_is_never_taken() {
        let dir = folder("wrong");
        let dest = dir.join("LFly.AppImage");
        let content = vec![7u8; 10_000];
        // Another file of the same size.
        let (url, _) = serve(vec![8u8; 10_000], vec![Reply::Hangs(usize::MAX)]);
        assert!(get(&published(url, &content), &dest).await.is_err());
        assert!(!dest.exists() && !part_of(&dest).exists());
        // The beginning of another file here: it starts over.
        std::fs::write(part_of(&dest), [9u8; 4_000]).unwrap();
        let (url, asked) = serve(content.clone(), vec![Reply::Hangs(usize::MAX), Reply::Hangs(usize::MAX)]);
        get(&published(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        assert_eq!(*asked.lock().unwrap(), [4_000, 0]);
        // A server that sends everything again, and one that has nothing after a whole file.
        std::fs::remove_file(&dest).unwrap();
        std::fs::write(part_of(&dest), &content[..4_000]).unwrap();
        let (url, _) = serve(content.clone(), vec![Reply::IgnoresRange]);
        get(&published(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        std::fs::rename(&dest, part_of(&dest)).unwrap();
        let (url, _) = serve(content.clone(), vec![Reply::Hangs(usize::MAX)]);
        get(&published(url, &content), &dest).await.unwrap();
        assert_eq!(std::fs::read(&dest).unwrap(), content);
        // Taken down: no point in asking again.
        std::fs::remove_file(&dest).unwrap();
        let (url, asked) = serve(content.clone(), vec![Reply::Says(404), Reply::Hangs(usize::MAX)]);
        assert!(get(&published(url, &content), &dest).await.is_err());
        assert_eq!(asked.lock().unwrap().len(), 1);
        std::fs::remove_dir_all(&dir).ok();
    }
}
