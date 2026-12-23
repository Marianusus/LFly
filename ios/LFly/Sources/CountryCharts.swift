import Foundation

/// The charts of Home. YouTube Music's charts page now lists playlists instead of songs, so the core
/// comes back with none: each country's songs are then read from its own "top videos" playlist.
enum CountryCharts {
    private static let europe = [("IT", "Italia", "🇮🇹"), ("GB", "Regno Unito", "🇬🇧"), ("FR", "Francia", "🇫🇷"),
                                 ("DE", "Germania", "🇩🇪"), ("ES", "Spagna", "🇪🇸"), ("RO", "Romania", "🇷🇴")]

    static func load(_ core: Core, country: String) async -> ChartsData? {
        let own = try? await core.charts(country: country)
        if let own, !own.songs.isEmpty { return own }
        let home = country.uppercased()
        let codes = Set(europe.map(\.0) + [home])
        let songs = await withTaskGroup(of: (String, [Song]).self) { group in
            for code in codes { group.addTask { (code, await top(core, code)) } }
            return await group.reduce(into: [String: [Song]]()) { $0[$1.0] = $1.1 }
        }
        let charts = europe.compactMap { code, name, flag in
            (songs[code] ?? []).isEmpty ? nil : EuropeChart(code: code, name: L10n.t(name), flag: flag, songs: Array(songs[code]!.prefix(15)))
        }
        let mine = Array((songs[home] ?? []).prefix(30))
        return mine.isEmpty && charts.isEmpty ? nil : ChartsData(songs: mine, artists: own?.artists ?? [], europe: charts)
    }

    /// The songs of a country's weekly top 100: the last chart playlist of its page, after the daily one and,
    /// in some countries, the one of live performances.
    private static func top(_ core: Core, _ code: String) async -> [Song] {
        var r = URLRequest(url: URL(string: "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")!, timeoutInterval: 15)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("https://music.youtube.com", forHTTPHeaderField: "Origin")
        let client = ["clientName": "WEB_REMIX", "clientVersion": "1.20240722.01.00", "hl": "en", "gl": code]
        // The country counts only in formData: with "gl" alone the page is the one of the caller's address.
        r.httpBody = try? JSONSerialization.data(withJSONObject: ["context": ["client": client], "browseId": "FEmusic_charts",
                                                                  "formData": ["selectedValues": [code]]])
        guard let (data, response) = try? await URLSession.shared.data(for: r), (response as? HTTPURLResponse)?.statusCode == 200,
              let page = String(data: data, encoding: .utf8),
              let id = page.matches(of: /"browseId":\s*"(VLPL[^"]+)"/).last?.1 else { return [] }
        return (try? await core.playlist(id: String(id)))?.songs ?? []
    }
}
