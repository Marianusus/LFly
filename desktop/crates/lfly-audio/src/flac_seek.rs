//! Seeking in a FLAC streamed over HTTP that has no SEEKTABLE (Monochrome's FLACs).
//!
//! symphonia bisects the whole file for such a seek: about a dozen dependent reads, each a new
//! Range request on a slow server, which took 10–15 s. Here the frame is found by interpolation
//! instead (FLAC's bitrate is nearly even, so two or three reads land within a second or two), and
//! the reader is opened on a spliced view: a minimal header (the marker and STREAMINFO) followed by
//! the file from that frame on. FLAC frames carry their own position, so the packets keep their
//! real timestamps and the decoder drops what precedes the target as after any seek.

use std::io::{self, Read, Seek, SeekFrom};

use symphonia::core::io::MediaSource;

use crate::http::HttpSource;

/// Bytes read at each guess: several frames even at high bit depths.
const WINDOW: usize = 32 * 1024;
/// Hi-res frames can be far larger; the window grows to two of STREAMINFO's largest, up to this.
const MAX_WINDOW: usize = 512 * 1024;
/// A frame this close before the target is good enough: decoding the rest is quicker than a read.
const CLOSE_ENOUGH_S: u64 = 3;
/// Interpolation aims this much before the target, so the first guess usually lands before it.
const MARGIN_S: f64 = 0.5;
const MAX_GUESSES: usize = 8;

/// What STREAMINFO says, plus where the audio frames begin.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct StreamInfo {
    /// The STREAMINFO block's 34 bytes, as in the file.
    raw: [u8; 34],
    pub min_block: u32,
    pub max_block: u32,
    /// Largest frame in bytes (0 when the encoder did not say).
    pub max_frame: u32,
    pub bits_per_sample: u32,
    pub sample_rate: u32,
    pub channels: u32,
    pub total_samples: u64,
    /// Offset of the first frame (after every metadata block).
    pub first_frame: u64,
    pub has_seektable: bool,
}

/// Reads the metadata blocks from the start of `src`. `None` when it is not a FLAC.
pub(crate) fn read_stream_info<R: Read + Seek>(src: &mut R) -> io::Result<Option<StreamInfo>> {
    src.seek(SeekFrom::Start(0))?;
    let mut marker = [0u8; 4];
    src.read_exact(&mut marker)?;
    if &marker != b"fLaC" {
        return Ok(None);
    }
    let mut at = 4u64;
    let mut info: Option<StreamInfo> = None;
    let mut has_seektable = false;
    loop {
        let mut hdr = [0u8; 4];
        src.seek(SeekFrom::Start(at))?;
        src.read_exact(&mut hdr)?;
        let last = hdr[0] & 0x80 != 0;
        let kind = hdr[0] & 0x7f;
        let len = u32::from_be_bytes([0, hdr[1], hdr[2], hdr[3]]) as u64;
        if kind == 0 && len == 34 {
            let mut raw = [0u8; 34];
            src.read_exact(&mut raw)?;
            let min_block = u16::from_be_bytes([raw[0], raw[1]]) as u32;
            let max_block = u16::from_be_bytes([raw[2], raw[3]]) as u32;
            let max_frame = u32::from_be_bytes([0, raw[7], raw[8], raw[9]]);
            let bits_per_sample = (((raw[12] & 0x01) << 4) | (raw[13] >> 4)) as u32 + 1;
            let sample_rate = (raw[10] as u32) << 12 | (raw[11] as u32) << 4 | (raw[12] as u32) >> 4;
            let channels = ((raw[12] >> 1) & 0x07) as u32 + 1;
            let total_samples = ((raw[13] & 0x0f) as u64) << 32 | u32::from_be_bytes([raw[14], raw[15], raw[16], raw[17]]) as u64;
            info = Some(StreamInfo {
                raw,
                min_block,
                max_block,
                max_frame,
                bits_per_sample,
                sample_rate,
                channels,
                total_samples,
                first_frame: 0,
                has_seektable: false,
            });
        } else if kind == 3 && len >= 18 {
            has_seektable = true;
        } else if kind == 127 {
            return Ok(None);
        }
        at += 4 + len;
        if last {
            break;
        }
    }
    Ok(info.map(|i| StreamInfo { first_frame: at, has_seektable, ..i }))
}

/// The first valid frame header in `buf`: its offset in `buf` and the sample it starts at.
#[cfg(test)]
pub(crate) fn find_frame(buf: &[u8], info: &StreamInfo) -> Option<(usize, u64)> {
    frames(buf, info).next()
}

/// Parses a frame header at the start of `b` (sync code included) and checks its CRC-8.
fn frame_sample(b: &[u8], info: &StreamInfo) -> Option<u64> {
    if b.len() < 6 {
        return None;
    }
    let variable = b[1] & 0x01 != 0;
    let bs_code = b[2] >> 4;
    let sr_code = b[2] & 0x0f;
    let ch_code = b[3] >> 4;
    let ss_code = (b[3] >> 1) & 0x07;
    if bs_code == 0 || sr_code == 15 || b[3] & 0x01 != 0 || ss_code == 3 {
        return None;
    }
    // A fixed-blocksize stream numbers frames, a variable one numbers samples: they never mix.
    if variable == (info.min_block == info.max_block) && info.min_block != 0 {
        return None;
    }
    let bits = match ss_code {
        0 => info.bits_per_sample,
        1 => 8,
        2 => 12,
        4 => 16,
        5 => 20,
        6 => 24,
        _ => 32,
    };
    if bits != info.bits_per_sample {
        return None;
    }
    let fixed_rate = match sr_code {
        1 => Some(88_200),
        2 => Some(176_400),
        3 => Some(192_000),
        4 => Some(8_000),
        5 => Some(16_000),
        6 => Some(22_050),
        7 => Some(24_000),
        8 => Some(32_000),
        9 => Some(44_100),
        10 => Some(48_000),
        11 => Some(96_000),
        _ => None,
    };
    if fixed_rate.is_some_and(|r| r != info.sample_rate) {
        return None;
    }
    let channels = match ch_code {
        0..=7 => ch_code as u32 + 1,
        8..=10 => 2,
        _ => return None,
    };
    if channels != info.channels {
        return None;
    }
    // The UTF-8-like coded frame or sample number.
    let first = b[4];
    let extra = match first {
        0x00..=0x7F => 0,
        0xC0..=0xDF => 1,
        0xE0..=0xEF => 2,
        0xF0..=0xF7 => 3,
        0xF8..=0xFB => 4,
        0xFC..=0xFD => 5,
        0xFE => 6,
        _ => return None,
    };
    // Frame numbers fit 31 bits (up to 6 bytes), sample numbers 36 bits (7).
    if !variable && extra > 5 {
        return None;
    }
    let mut number: u64 = if extra == 0 { first as u64 } else { (first & (0x7F >> (extra + 1))) as u64 };
    let mut at = 5;
    for _ in 0..extra {
        let c = *b.get(at)?;
        if c & 0xC0 != 0x80 {
            return None;
        }
        number = number << 6 | (c & 0x3F) as u64;
        at += 1;
    }
    let block = match bs_code {
        1 => 192,
        2..=5 => 576 << (bs_code - 2),
        6 => *b.get(at)? as u32 + 1,
        7 => u16::from_be_bytes([*b.get(at)?, *b.get(at + 1)?]) as u32 + 1,
        _ => 256 << (bs_code - 8),
    };
    at += match bs_code {
        6 => 1,
        7 => 2,
        _ => 0,
    };
    if info.max_block != 0 && block > info.max_block {
        return None;
    }
    let explicit_rate = match sr_code {
        12 => Some(*b.get(at)? as u32 * 1000),
        13 => Some(u16::from_be_bytes([*b.get(at)?, *b.get(at + 1)?]) as u32),
        14 => Some(u16::from_be_bytes([*b.get(at)?, *b.get(at + 1)?]) as u32 * 10),
        _ => None,
    };
    if explicit_rate.is_some_and(|r| r != info.sample_rate) {
        return None;
    }
    at += match sr_code {
        12 => 1,
        13 | 14 => 2,
        _ => 0,
    };
    let crc = *b.get(at)?;
    if crc8(&b[..at]) != crc {
        return None;
    }
    let sample = if variable { number } else { number * info.max_block as u64 };
    (sample < info.total_samples.max(1)).then_some(sample)
}

fn crc8(data: &[u8]) -> u8 {
    let mut crc = 0u8;
    for &byte in data {
        crc ^= byte;
        for _ in 0..8 {
            crc = if crc & 0x80 != 0 { crc << 1 ^ 0x07 } else { crc << 1 };
        }
    }
    crc
}

/// Finds the offset of a frame starting at most a few seconds before `target_ms`. `None` when the
/// search did not get anywhere useful (symphonia's own seek then runs).
pub(crate) fn locate<R: Read + Seek>(src: &mut R, len: u64, info: &StreamInfo, target_ms: u64) -> io::Result<Option<u64>> {
    let rate = info.sample_rate.max(1) as u64;
    if info.total_samples == 0 {
        return Ok(None);
    }
    let target = (target_ms * rate / 1000).min(info.total_samples - 1);
    let aim = target.saturating_sub((MARGIN_S * rate as f64) as u64);
    let (mut lo_b, mut lo_s) = (info.first_frame, 0u64);
    let (mut hi_b, mut hi_s) = (len, info.total_samples);
    // Room for two whole frames, so a full window always holds the start of one.
    let window = (2 * info.max_frame as usize).clamp(WINDOW, MAX_WINDOW);
    let mut buf = vec![0u8; window];
    for _ in 0..MAX_GUESSES {
        if hi_b <= lo_b + window as u64 || hi_s <= lo_s {
            break;
        }
        let span = (hi_b - lo_b) as u128;
        let guess = lo_b + (aim.saturating_sub(lo_s) as u128 * span / (hi_s - lo_s) as u128) as u64;
        let guess = guess.clamp(lo_b + 1, hi_b - 1);
        src.seek(SeekFrom::Start(guess))?;
        let n = read_up_to(src, &mut buf)?;
        // A frame outside what is already known about the range is a false match.
        let found = frames(&buf[..n], info).find(|&(_, s)| s >= lo_s && s < hi_s);
        let Some((off, sample)) = found else {
            if n < buf.len() {
                // The file ended with no frame after `guess`: the target lies before it.
                hi_b = guess;
                continue;
            }
            // No frame in a whole window: not a stream this search understands.
            return Ok(None);
        };
        let at = guess + off as u64;
        if sample > target {
            // A frame past the current end of the range only says the target is before `guess`.
            if at >= hi_b {
                hi_b = guess;
            } else {
                (hi_b, hi_s) = (at, sample);
            }
        } else if target - sample <= CLOSE_ENOUGH_S * rate {
            return Ok(Some(at));
        } else {
            (lo_b, lo_s) = (at, sample);
        }
    }
    // The range is down to a window (a quiet stretch compresses to little): scan all of it for
    // the last frame that starts at or before the target.
    if hi_b > lo_b && hi_b - lo_b <= window as u64 {
        src.seek(SeekFrom::Start(lo_b))?;
        let n = read_up_to(src, &mut buf)?;
        let last = frames(&buf[..n], info).filter(|&(off, s)| lo_b + off as u64 <= hi_b && s >= lo_s && s <= target).last();
        if let Some((off, s)) = last {
            if target - s <= 4 * CLOSE_ENOUGH_S * rate && (off > 0 || lo_b > info.first_frame) {
                return Ok(Some(lo_b + off as u64));
            }
        }
    }
    Ok((lo_b > info.first_frame && target - lo_s <= 4 * CLOSE_ENOUGH_S * rate).then_some(lo_b))
}

/// Every valid frame header in `buf`: offset and first sample.
fn frames<'a>(buf: &'a [u8], info: &'a StreamInfo) -> impl Iterator<Item = (usize, u64)> + 'a {
    (0..buf.len().saturating_sub(1)).filter_map(move |i| {
        (buf[i] == 0xFF && buf[i + 1] & 0xFE == 0xF8).then(|| frame_sample(&buf[i..], info).map(|s| (i, s))).flatten()
    })
}

fn read_up_to<R: Read>(src: &mut R, buf: &mut [u8]) -> io::Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        match src.read(&mut buf[n..])? {
            0 => break,
            k => n += k,
        }
    }
    Ok(n)
}

/// A FLAC header (marker + STREAMINFO, flagged last) followed by the file from `base` on.
pub(crate) struct Spliced {
    head: Vec<u8>,
    src: HttpSource,
    base: u64,
    len: u64,
    pos: u64,
}

impl Spliced {
    pub(crate) fn new(src: HttpSource, info: &StreamInfo, base: u64) -> io::Result<Self> {
        let file_len = src.len().ok_or_else(|| io::Error::other("length unknown"))?;
        let mut head = Vec::with_capacity(42);
        head.extend_from_slice(b"fLaC");
        head.extend_from_slice(&[0x80, 0, 0, 34]);
        head.extend_from_slice(&info.raw);
        let len = head.len() as u64 + file_len.saturating_sub(base);
        Ok(Spliced { head, src, base, len, pos: 0 })
    }
}

impl Read for Spliced {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        let head = self.head.len() as u64;
        if self.pos >= self.len {
            return Ok(0);
        }
        if self.pos < head {
            let off = self.pos as usize;
            let n = out.len().min(self.head.len() - off);
            out[..n].copy_from_slice(&self.head[off..off + n]);
            self.pos += n as u64;
            return Ok(n);
        }
        self.src.seek(SeekFrom::Start(self.base + self.pos - head))?;
        let n = self.src.read(out)?;
        self.pos += n as u64;
        Ok(n)
    }
}

impl Seek for Spliced {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let target = match to {
            SeekFrom::Start(p) => p as i128,
            SeekFrom::Current(d) => self.pos as i128 + d as i128,
            SeekFrom::End(d) => self.len as i128 + d as i128,
        };
        if target < 0 {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "seek before start"));
        }
        self.pos = target as u64;
        Ok(self.pos)
    }
}

impl MediaSource for Spliced {
    fn is_seekable(&self) -> bool {
        true
    }

    fn byte_len(&self) -> Option<u64> {
        Some(self.len)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn crc8_matches_the_flac_polynomial() {
        // CRC-8/SMBUS (poly 0x07, init 0) of "123456789" is 0xF4.
        assert_eq!(crc8(b"123456789"), 0xF4);
    }

    #[test]
    fn reads_the_fixture_header_and_its_frames() {
        let data = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/sine.flac")).unwrap();
        let mut cur = io::Cursor::new(&data);
        let info = read_stream_info(&mut cur).unwrap().expect("a FLAC");
        assert_eq!((info.sample_rate, info.channels, info.max_block, info.total_samples), (44_100, 1, 1024, 132_300));
        assert!(!info.has_seektable);
        let (off, sample) = find_frame(&data[info.first_frame as usize..], &info).unwrap();
        assert_eq!((off, sample), (0, 0));
        // Frames further in: their samples step by the block size.
        let mid = data.len() / 2;
        let (_, s) = find_frame(&data[mid..], &info).unwrap();
        assert_eq!(s % 1024, 0);
        assert!(s > 0 && s < 132_300);
    }

    #[test]
    fn locates_frames_in_a_long_file() {
        let data = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/long_noseek.flac")).unwrap();
        let mut cur = io::Cursor::new(&data);
        let info = read_stream_info(&mut cur).unwrap().unwrap();
        for ms in [3_000u64, 9_250, 17_000, 22_500, 23_900] {
            let target = ms * info.sample_rate as u64 / 1000;
            let at = locate(&mut cur, data.len() as u64, &info, ms).unwrap();
            let at = at.unwrap_or_else(|| panic!("{ms}: no frame found"));
            let (off, sample) = find_frame(&data[at as usize..], &info).unwrap();
            assert_eq!(off, 0);
            assert!(sample <= target && target - sample <= 3 * info.sample_rate as u64, "{ms}: {sample} vs {target}");
        }
    }

    #[test]
    fn locates_a_frame_just_before_the_target() {
        let data = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/sine.flac")).unwrap();
        let mut cur = io::Cursor::new(&data);
        let info = read_stream_info(&mut cur).unwrap().unwrap();
        // The fixture is 3 s: everything is within CLOSE_ENOUGH_S, so ask the search for the frame.
        if let Some(at) = locate(&mut cur, data.len() as u64, &info, 2_000).unwrap() {
            let (off, sample) = find_frame(&data[at as usize..], &info).unwrap();
            assert_eq!(off, 0);
            assert!(sample <= 88_200, "frame at sample {sample} is past the target");
        }
    }
}
