//! Checks on media received from other listeners (chat photos, profile photos, Moments, voice
//! notes, cover addresses) before anything decodes, stores or fetches them. Same rules as
//! Android `chat/MediaGuard.kt`. End-to-end messages cannot be inspected by the server, so the
//! receiving app is the only filter.

/// Largest JPEG accepted from someone else (bytes) and its largest side / pixel count.
pub const MAX_JPEG_BYTES: usize = 600_000;
pub const MAX_SIDE: u32 = 4096;
pub const MAX_PIXELS: u64 = 16_000_000;
/// Largest voice note accepted (a 60 s compact AAC is well under this).
pub const MAX_VOICE_BYTES: usize = 400_000;

/// Width and height read from the JPEG frame header, without decoding anything.
pub fn jpeg_dimensions(b: &[u8]) -> Option<(u32, u32)> {
    if b.len() < 4 || b[0] != 0xFF || b[1] != 0xD8 || b[2] != 0xFF {
        return None;
    }
    let mut i = 2;
    while i + 4 <= b.len() {
        if b[i] != 0xFF {
            return None;
        }
        let marker = b[i + 1];
        if marker == 0xFF {
            i += 1;
            continue;
        }
        if marker == 0xD8 || (0xD0..=0xD7).contains(&marker) || marker == 0x01 {
            i += 2;
            continue;
        }
        if marker == 0xD9 || marker == 0xDA {
            return None; // end or scan data before any frame header
        }
        let len = u16::from_be_bytes([b[i + 2], b[i + 3]]) as usize;
        if len < 2 {
            return None;
        }
        let is_sof = matches!(marker, 0xC0..=0xC3 | 0xC5..=0xC7 | 0xC9..=0xCB | 0xCD..=0xCF);
        if is_sof {
            if i + 9 > b.len() {
                return None;
            }
            let h = u16::from_be_bytes([b[i + 5], b[i + 6]]) as u32;
            let w = u16::from_be_bytes([b[i + 7], b[i + 8]]) as u32;
            return Some((w, h));
        }
        i += 2 + len;
    }
    None
}

/// A real, reasonably sized JPEG: the only image format accepted from other listeners.
pub fn is_safe_jpeg(b: &[u8]) -> bool {
    if b.len() > MAX_JPEG_BYTES {
        return false;
    }
    match jpeg_dimensions(b) {
        Some((w, h)) => w >= 1 && h >= 1 && w <= MAX_SIDE && h <= MAX_SIDE && (w as u64) * (h as u64) <= MAX_PIXELS,
        None => false,
    }
}

/// The bytes of a `data:image/jpeg;base64,` URI when they pass [`is_safe_jpeg`].
pub fn safe_jpeg_from_data_uri(uri: &str) -> Option<Vec<u8>> {
    if !uri.starts_with("data:image/jpeg;base64,") || uri.len() > MAX_JPEG_BYTES * 4 / 3 + 64 {
        return None;
    }
    let bytes = super::decode_data_uri(uri)?;
    is_safe_jpeg(&bytes).then_some(bytes)
}

/// An MP4/M4A container (`ftyp` box first), small enough for a voice note.
pub fn is_safe_voice(b: &[u8]) -> bool {
    b.len() >= 12 && b.len() <= MAX_VOICE_BYTES && &b[4..8] == b"ftyp"
}

/// A file name from an id chosen by someone else: only `[A-Za-z0-9_-]`, else a hash of it.
pub fn safe_file_stem(id: &str) -> String {
    if !id.is_empty() && id.len() <= 64 && id.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-') {
        return id.to_string();
    }
    use sha2::Digest;
    let h = sha2::Sha256::digest(id.as_bytes());
    h[..16].iter().map(|b| format!("{b:02x}")).collect()
}

/// Image hosts of the music and account services LFly uses. Addresses from other listeners
/// (shared songs, playlists, profiles, calls) are loaded only from these, over HTTPS, so a
/// friend cannot learn your IP or reach your home network through a cover.
const IMAGE_HOSTS: &[&str] = &[
    "googleusercontent.com",
    "ggpht.com",
    "ytimg.com",
    "dzcdn.net",
    "resources.tidal.com",
    "scdn.co",
    "spotifycdn.com",
    "saavncdn.com",
    "mzstatic.com",
    "sndcdn.com",
    "coverartarchive.org",
    "archive.org",
    "lastfm.freetls.fastly.net",
];

pub fn is_allowed_image_url(url: &str) -> bool {
    let Some(rest) = url.strip_prefix("https://") else { return false };
    // A backslash or a space is read as a separator by some parsers and not by others: the
    // host checked here would not be the one contacted.
    if rest.chars().any(|c| c == '\\' || c <= ' ') || rest.split('/').next().unwrap_or("").contains('%') {
        return false;
    }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    if authority.contains('@') {
        return false;
    }
    let host = authority.split(':').next().unwrap_or("").to_ascii_lowercase();
    IMAGE_HOSTS.iter().any(|h| host == *h || host.ends_with(&format!(".{h}")))
}

/// A photo from someone else that may be shown: a JPEG data URI (fully checked again before
/// decoding) or an allowed HTTPS address.
pub fn is_acceptable_photo(s: &str) -> bool {
    s.starts_with("data:image/jpeg;base64,") || is_allowed_image_url(s)
}

/// A cover/photo address from someone else: kept only when [`is_allowed_image_url`].
pub fn filter_image_url(url: Option<String>) -> Option<String> {
    url.filter(|u| is_allowed_image_url(u))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn jpeg(w: u16, h: u16) -> Vec<u8> {
        let mut v = vec![0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10];
        v.extend_from_slice(&[0u8; 14]);
        v.extend_from_slice(&[0xFF, 0xC0, 0x00, 0x11, 0x08]);
        v.extend_from_slice(&h.to_be_bytes());
        v.extend_from_slice(&w.to_be_bytes());
        v.extend_from_slice(&[0u8; 10]);
        v.extend_from_slice(&[0xFF, 0xD9]);
        v
    }

    #[test]
    fn jpeg_checks() {
        assert_eq!(jpeg_dimensions(&jpeg(640, 480)), Some((640, 480)));
        assert!(is_safe_jpeg(&jpeg(640, 480)));
        assert!(!is_safe_jpeg(&jpeg(60000, 60000)));
        assert!(!is_safe_jpeg(b"RIFF....WEBPVP8 "));
        assert!(!is_safe_jpeg(b"\x89PNG\r\n\x1a\n"));
        assert!(!is_safe_jpeg(&[0xFF, 0xD8, 0xFF]));
    }

    #[test]
    fn voice_and_names() {
        assert!(is_safe_voice(b"\0\0\0\x18ftypM4A \0\0\0\0"));
        assert!(!is_safe_voice(b"#EXTM3U\nhttp://x"));
        assert_eq!(safe_file_stem("abc_D-9"), "abc_D-9");
        let s = safe_file_stem("..\\..\\evil");
        assert!(s.len() == 32 && s.bytes().all(|c| c.is_ascii_hexdigit()));
    }

    #[test]
    fn urls() {
        assert!(is_allowed_image_url("https://i.ytimg.com/vi/x/hq.jpg"));
        assert!(is_allowed_image_url("https://lh3.googleusercontent.com/a/b"));
        assert!(!is_allowed_image_url("http://i.ytimg.com/x"));
        assert!(!is_allowed_image_url("https://evil.com/i.ytimg.com"));
        assert!(!is_allowed_image_url("https://evil.com\\.ytimg.com/x"));
        assert!(!is_allowed_image_url("https://evil.com%2f.ytimg.com/x"));
        assert!(!is_allowed_image_url("https://evil.com .ytimg.com/x"));
        assert!(!is_allowed_image_url("https://i.ytimg.com@evil.com/x"));
        assert!(!is_allowed_image_url("https://192.168.0.1/x"));
        assert!(!is_allowed_image_url("https://notytimg.com/x"));
        assert!(!is_allowed_image_url("file:///etc/passwd"));
    }
}
