//! Covers: the downloaded bytes as GPUI images.

use std::sync::Arc;

use gpui_kit::{Image, ImageFormat};

/// Largest side accepted for any downloaded or received image (a "decompression bomb" guard:
/// only the header is read to know it, nothing is decoded).
const MAX_SIDE: u32 = 4096;

fn small_enough(bytes: &[u8]) -> bool {
    image::ImageReader::new(std::io::Cursor::new(bytes))
        .with_guessed_format()
        .ok()
        .and_then(|r| r.into_dimensions().ok())
        .is_some_and(|(w, h)| w >= 1 && h >= 1 && w <= MAX_SIDE && h <= MAX_SIDE)
}

/// Decodes with tight limits (side and memory), for the blurred/cropped variants.
fn load_limited(bytes: &[u8]) -> Option<image::DynamicImage> {
    let mut reader = image::ImageReader::new(std::io::Cursor::new(bytes)).with_guessed_format().ok()?;
    let mut limits = image::Limits::default();
    limits.max_image_width = Some(MAX_SIDE);
    limits.max_image_height = Some(MAX_SIDE);
    limits.max_alloc = Some(96 * 1024 * 1024);
    reader.limits(limits);
    reader.decode().ok()
}

pub fn image(bytes: Vec<u8>) -> Option<Arc<Image>> {
    if bytes.len() > 8 * 1024 * 1024 || !small_enough(&bytes) {
        return None;
    }
    let format = match image::guess_format(&bytes).ok()? {
        image::ImageFormat::Jpeg => ImageFormat::Jpeg,
        image::ImageFormat::Png => ImageFormat::Png,
        image::ImageFormat::WebP => ImageFormat::Webp,
        _ => return None,
    };
    Some(Arc::new(Image::from_bytes(format, bytes)))
}

/// Hero.svelte's glow: the cover blurred (90 px on a 240 px hero) and saturated 1.8 at 55%,
/// fading out from 35% of its height down, as its mask-image. Baked into a small PNG.
pub fn glow(bytes: &[u8]) -> Option<Arc<Image>> {
    let img = load_limited(bytes)?;
    let small = img.resize_to_fill(48, 48, image::imageops::FilterType::Triangle).to_rgba8();
    let mut b = image::imageops::blur(&small, 5.0);
    let h = b.height() as f32;
    for (_, y, p) in b.enumerate_pixels_mut() {
        let [r, g, bl, _] = p.0;
        let (r, g, bl) = (r as f32, g as f32, bl as f32);
        let l = 0.213 * r + 0.715 * g + 0.072 * bl;
        let sat = |c: f32| (l + (c - l) * 1.8).clamp(0., 255.) as u8;
        let t = y as f32 / h;
        let fade = if t < 0.35 { 1. } else { (1. - (t - 0.35) / 0.65).max(0.) };
        p.0 = [sat(r), sat(g), sat(bl), (0.55 * fade * 255.) as u8];
    }
    let mut out = Vec::new();
    b.write_to(&mut std::io::Cursor::new(&mut out), image::ImageFormat::Png).ok()?;
    Some(Arc::new(Image::from_bytes(ImageFormat::Png, out)))
}

/// Artist.svelte's banner: the picture cropped to the banner (object-position: center 28%), the
/// two dark veils over it, and its bottom fading out (mask-image 55% -> 100%). Baked into a PNG.
pub fn banner(bytes: &[u8], aspect: f32) -> Option<Arc<Image>> {
    let img = load_limited(bytes)?.to_rgba8();
    let (w, h) = (img.width() as f32, img.height() as f32);
    // Cover-fit crop to [aspect] (width / height), 28% from the top.
    let (cw, ch) = if w / h > aspect { (h * aspect, h) } else { (w, w / aspect) };
    let x = ((w - cw) / 2.).max(0.) as u32;
    let y = ((h - ch) * 0.28).max(0.) as u32;
    let mut out = image::imageops::crop_imm(&img, x, y, cw as u32, ch as u32).to_image();
    let (ow, oh) = (out.width() as f32, out.height() as f32);
    for (px_, py, p) in out.enumerate_pixels_mut() {
        let (fx, fy) = (px_ as f32 / ow, py as f32 / oh);
        // linear-gradient(to top, rgba(0,0,0,.55), transparent 55%) and (to right, .35 -> 60%).
        let up = 0.55 * ((fy - 0.45) / 0.55).clamp(0., 1.);
        let left = 0.35 * (1. - fx / 0.6).clamp(0., 1.);
        let dark = 1. - (1. - up) * (1. - left);
        let fade = if fy < 0.55 { 1. } else { 1. - (fy - 0.55) / 0.45 };
        let [r, g, b, a] = p.0;
        let k = 1. - dark;
        p.0 = [(r as f32 * k) as u8, (g as f32 * k) as u8, (b as f32 * k) as u8, (a as f32 * fade.max(0.)) as u8];
    }
    let mut png = Vec::new();
    out.write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).ok()?;
    Some(Arc::new(Image::from_bytes(ImageFormat::Png, png)))
}

/// Encodes a local image file as a square 320x320 JPEG data URI under 60 KB (mirrors
/// Android `ChatParts.encodeProfilePhoto`), ready for `users/{uid}.photoCustom`.
pub fn encode_profile_photo(path: &std::path::Path) -> Result<String, String> {
    let img = image::open(path).map_err(|e| format!("Immagine non leggibile: {e}"))?;
    let small = img.resize_to_fill(320, 320, image::imageops::FilterType::Lanczos3);
    encode_jpeg_bounded(&small, 60_000)
}

/// Encodes a local image file as an upright JPEG data URI (max 1080 px long edge, under 250 KB),
/// matching Android `ChatParts.encodeMomentPhoto` for chat photos and profile moments.
pub fn encode_chat_photo(path: &std::path::Path) -> Result<String, String> {
    let img = image::open(path).map_err(|e| format!("Immagine non leggibile: {e}"))?;
    let (w, h) = (img.width(), img.height());
    let resized = if w.max(h) > 1080 {
        img.resize(1080, 1080, image::imageops::FilterType::Lanczos3)
    } else {
        img
    };
    encode_jpeg_bounded(&resized, 250_000)
}

fn encode_jpeg_bounded(img: &image::DynamicImage, max_bytes: usize) -> Result<String, String> {
    let rgb = img.to_rgb8();
    let mut quality: u8 = 84;
    let mut buf = Vec::new();
    loop {
        buf.clear();
        let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut buf, quality);
        enc.encode_image(&rgb).map_err(|e| e.to_string())?;
        if buf.len() <= max_bytes || quality <= 30 {
            break;
        }
        quality = quality.saturating_sub(10);
    }
    Ok(lfly_core::social::encode_jpeg_data_uri(&buf))
}
