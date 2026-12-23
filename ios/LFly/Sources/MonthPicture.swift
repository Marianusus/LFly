import UIKit

/// The month as a picture to share, tall as a story. On the main actor, as UIKit's drawing asks.
@MainActor
enum MonthPicture {
    private static let size = CGSize(width: 1080, height: 1920)
    private static let margin: CGFloat = 84

    static func draw(_ recap: MonthRecap) async -> UIImage {
        var covers: [UIImage?] = []
        for song in recap.topSongs {
            if let url = song.track.coverUrl, let u = URL(string: url) {
                covers.append(await ArtworkCache.shared.image(url, u))
            } else {
                covers.append(nil)
            }
        }
        return render(recap, covers: covers)
    }

    /// A JPEG small enough for a Moment (the server takes 400,000 characters of data URI).
    static func momentJpeg(_ image: UIImage) -> Data? {
        var quality: CGFloat = 0.85
        var data = image.jpegData(compressionQuality: quality)
        while let bytes = data?.count, bytes > 250_000, quality > 0.3 {
            quality -= 0.1
            data = image.jpegData(compressionQuality: quality)
        }
        return data
    }

    private static func render(_ recap: MonthRecap, covers: [UIImage?]) -> UIImage {
        let locale = L10n.locale
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            background(context.cgContext)

            // Clear of the top band where story apps draw the author's name.
            text("\(recap.month.name(locale)) \(recap.month.year)", x: margin, baseline: 300, size: 50, .medium, alpha: 210)
            text(recap.minutes.formatted(.number.locale(locale)), x: margin, baseline: 455, size: 160, .bold)
            text(L10n.t("minuti di musica"), x: margin, baseline: 520, size: 44, .medium)

            let hero = CGRect(x: margin, y: 580, width: 470, height: 470)
            cover(covers.first ?? nil, in: hero, corner: 36)
            let side = hero.maxX + 44
            text(L10n.t("I tuoi artisti"), x: side, baseline: 625, size: 36, .medium, alpha: 190)
            for (i, artist) in recap.topArtists.enumerated() {
                text(artist.name, x: side, baseline: 700 + CGFloat(i) * 76, size: 46, .bold)
            }

            for (i, song) in recap.topSongs.enumerated() {
                let top = 1110 + CGFloat(i) * 128
                text("\(i + 1)", x: margin, baseline: top + 66, size: 44, .bold, alpha: 200)
                cover(covers[i], in: CGRect(x: margin + 62, y: top, width: 104, height: 104), corner: 14)
                text(song.track.title, x: margin + 196, baseline: top + 46, size: 42, .bold)
                text(song.track.artist, x: margin + 196, baseline: top + 92, size: 34, .medium, alpha: 190)
            }
            text("LFly", x: margin, baseline: 1830, size: 46, .bold)
        }
    }

    private static func background(_ context: CGContext) {
        let colors = [RGB(0x7A, 0x45, 0xD9), RGB(0xB8, 0x47, 0x7A), RGB(0x17, 0x12, 0x1C)]
            .map { UIColor(red: $0.r, green: $0.g, blue: $0.b, alpha: 1).cgColor } as CFArray
        guard let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 0.42, 0.85]) else { return }
        context.drawLinearGradient(
            gradient,
            start: .zero,
            end: CGPoint(x: size.width * 0.4, y: size.height),
            options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
        )
    }

    /// One line, cut with "…" at the right margin.
    private static func text(_ value: String, x: CGFloat, baseline: CGFloat, size textSize: CGFloat, _ weight: UIFont.Weight, alpha: CGFloat = 255) {
        let font = UIFont.systemFont(ofSize: textSize, weight: weight)
        let line = NSMutableParagraphStyle()
        line.lineBreakMode = .byTruncatingTail
        let box = CGRect(x: x, y: baseline - font.ascender, width: size.width - x - margin, height: font.lineHeight.rounded(.up))
        (value as NSString).draw(in: box, withAttributes: [
            .font: font,
            .foregroundColor: UIColor.white.withAlphaComponent(alpha / 255),
            .paragraphStyle: line,
        ])
    }

    private static func cover(_ image: UIImage?, in box: CGRect, corner: CGFloat) {
        let shape = UIBezierPath(roundedRect: box, cornerRadius: corner)
        guard let image, image.size.width > 0, image.size.height > 0 else {
            UIColor.white.withAlphaComponent(0.2).setFill()
            shape.fill()
            return
        }
        // Fills the square, cropping what is wider (a video's still) from the middle.
        let scale = max(box.width / image.size.width, box.height / image.size.height)
        let width = image.size.width * scale, height = image.size.height * scale
        guard let context = UIGraphicsGetCurrentContext() else { return }
        context.saveGState()
        shape.addClip()
        image.draw(in: CGRect(x: box.midX - width / 2, y: box.midY - height / 2, width: width, height: height))
        context.restoreGState()
    }
}
