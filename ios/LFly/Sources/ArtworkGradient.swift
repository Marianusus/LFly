import SwiftUI
import UIKit

/// Two colours sampled from the top and bottom of the artwork, shaded so white controls stay
/// legible: the phone's ArtworkGradient.kt, line by line.
struct ArtworkGradient: Equatable {
    var top: Color
    var bottom: Color

    static let fallback = ArtworkGradient(
        top: Color(rgb: shade(0x3A, 0x3A, 0x40, maxValue: 0.34, scale: 0.75)),
        bottom: Color(rgb: shade(0x0B, 0x0B, 0x0F, maxValue: 0.10, scale: 1))
    )

    /// The top and bottom 15% of a 64×64 copy, averaged, then shaded.
    static func from(_ image: UIImage) -> ArtworkGradient {
        let side = 64
        guard let cg = image.cgImage,
              let ctx = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side * 4,
                                  space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return .fallback }
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: side, height: side))
        guard let data = ctx.data?.assumingMemoryBound(to: UInt8.self) else { return .fallback }
        func band(_ from: Int, _ to: Int) -> (Int, Int, Int) {
            var r = 0, g = 0, b = 0, n = 0
            for y in from..<to {
                for x in 0..<side {
                    let p = (y * side + x) * 4
                    if data[p + 3] < 32 { continue }
                    r += Int(data[p]); g += Int(data[p + 1]); b += Int(data[p + 2]); n += 1
                }
            }
            return n == 0 ? (0x20, 0x20, 0x24) : (r / n, g / n, b / n)
        }
        let h = max(Int(Double(side) * 0.15), 1)
        let t = band(0, h)
        let bt = band(side - h, side)
        return ArtworkGradient(
            top: Color(rgb: shade(t.0, t.1, t.2, maxValue: 0.47, scale: 0.80)),
            bottom: Color(rgb: shade(bt.0, bt.1, bt.2, maxValue: 0.28, scale: 0.50))
        )
    }

    /// Keeps saturated artwork colourful while capping luminance (shadeRgb).
    static func shade(_ r0: Int, _ g0: Int, _ b0: Int, maxValue: Double, scale: Double) -> (Int, Int, Int) {
        let high = Double(max(r0, g0, b0)), low = Double(min(r0, g0, b0))
        let saturation = high <= 0 ? 0 : min((high - low) / high * 1.15, 1)
        let value = min(high * scale, maxValue * 255)
        func channel(_ c: Int) -> Int {
            let hue = high == low ? 0 : (Double(c) - low) / (high - low)
            return max(0, min(255, Int((value * (1 - saturation + saturation * hue)).rounded())))
        }
        var r = channel(r0), g = channel(g0), b = channel(b0)
        func linear(_ c: Int) -> Double {
            let n = Double(c) / 255
            return n <= 0.04045 ? n / 12.92 : pow((n + 0.055) / 1.055, 2.4)
        }
        while 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b) > 0.183 {
            r = Int((Double(r) * 0.98).rounded()); g = Int((Double(g) * 0.98).rounded()); b = Int((Double(b) * 0.98).rounded())
        }
        return (r, g, b)
    }
}

extension Color {
    init(rgb: (Int, Int, Int)) {
        self.init(red: Double(rgb.0) / 255, green: Double(rgb.1) / 255, blue: Double(rgb.2) / 255)
    }

    /// Relative WCAG luminance in 0...1.
    var relativeLuminance: Double {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(self).getRed(&r, green: &g, blue: &b, alpha: &a)
        func lin(_ v: CGFloat) -> Double {
            let d = Double(v)
            return d <= 0.04045 ? d / 12.92 : pow((d + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    /// HSV components (h in 0...360, s in 0...1, v in 0...1).
    var hsvComponents: (h: Double, s: Double, v: Double) {
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(self).getHue(&h, saturation: &s, brightness: &b, alpha: &a)
        return (Double(h) * 360, Double(s), Double(b))
    }

    /// Linear blend between self and `other`.
    func mixed(with other: Color, _ t: Double) -> Color {
        let f = min(max(t, 0), 1)
        var r1: CGFloat = 0, g1: CGFloat = 0, b1: CGFloat = 0, a1: CGFloat = 0
        var r2: CGFloat = 0, g2: CGFloat = 0, b2: CGFloat = 0, a2: CGFloat = 0
        UIColor(self).getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        UIColor(other).getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return Color(
            red: Double(r1) + Double(r2 - r1) * f,
            green: Double(g1) + Double(g2 - g1) * f,
            blue: Double(b1) + Double(b2 - b1) * f,
            opacity: Double(a1) + Double(a2 - a1) * f
        )
    }
}

/// Covers' gradients and images, by URL, deduplicating in-flight requests so covers load once.
@MainActor
final class ArtworkCache {
    static let shared = ArtworkCache()
    private var gradients: [String: ArtworkGradient] = [:]
    private let images = NSCache<NSString, UIImage>()
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    private init() {
        images.countLimit = 120
    }

    func cachedImage(_ url: String?) -> UIImage? {
        guard let url, !url.isEmpty else { return nil }
        return images.object(forKey: url as NSString)
    }

    func gradient(_ url: String?) async -> ArtworkGradient {
        guard let url, let u = URL(string: url) else { return .fallback }
        if let g = gradients[url] { return g }
        guard let image = await image(url, u) else { return .fallback }
        let g = ArtworkGradient.from(image)
        if gradients.count > 120 { gradients.removeAll() }
        gradients[url] = g
        return g
    }

    func clear() {
        gradients.removeAll()
        images.removeAllObjects()
    }

    func image(_ url: String, _ u: URL) async -> UIImage? {
        if let i = images.object(forKey: url as NSString) { return i }
        if let task = inFlight[url] { return await task.value }
        let task = Task<UIImage?, Never> {
            guard let (data, _) = try? await URLSession.shared.data(from: u),
                  let img = UIImage(data: data) else { return nil }
            return img
        }
        inFlight[url] = task
        let img = await task.value
        inFlight.removeValue(forKey: url)
        if let img { images.setObject(img, forKey: url as NSString) }
        return img
    }
}
