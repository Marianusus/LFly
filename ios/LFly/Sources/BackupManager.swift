import Foundation
import Observation

/// Exports and imports LFly library backups (favorites, playlists, history, followed artists)
/// as portable `.lfly` JSON bundle files.
@MainActor
@Observable
final class BackupManager {
    enum BackupError: LocalizedError {
        case invalidFormat
        case writeFailed

        var errorDescription: String? {
            switch self {
            case .invalidFormat: "Il file selezionato non è un backup LFly valido."
            case .writeFailed: "Impossibile scrivere il file di backup."
            }
        }
    }

    func exportBackup(library: Library) throws -> URL {
        let followedData = (try? JSONEncoder().encode(library.followedArtists)) ?? Data("[]".utf8)
        let followedJSON = (try? JSONSerialization.jsonObject(with: followedData)) as? [[String: Any]] ?? []

        let playlistsJSON: [[String: Any]] = library.playlists.map { pl in
            [
                "id": pl.id,
                "name": pl.name,
                "tracks": pl.songs.map(Library.json),
            ]
        }

        let payload: [String: Any] = [
            "format": 1,
            "app": "lfly-ios",
            "exportedAtMs": Int64(Date().timeIntervalSince1970 * 1000),
            "favorites": library.favorites.map(Library.json),
            "playlists": playlistsJSON,
            "history": library.history.map(Library.json),
            "followedArtists": followedJSON,
        ]

        guard JSONSerialization.isValidJSONObject(payload) else {
            throw BackupError.writeFailed
        }
        let data = try JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])

        let formatter = DateFormatter()
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        let stamp = formatter.string(from: Date())
        let dest = FileManager.default.temporaryDirectory.appending(path: "LFly-Backup-\(stamp).lfly")
        try data.write(to: dest, options: .atomic)
        return dest
    }

    func importBackup(from url: URL, into library: Library) throws -> String {
        let accessing = url.startAccessingSecurityScopedResource()
        defer {
            if accessing { url.stopAccessingSecurityScopedResource() }
        }

        let data = try Data(contentsOf: url)
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw BackupError.invalidFormat
        }

        let favRaw = root["favorites"] as? [[String: Any]]
        let plRaw = root["playlists"] as? [[String: Any]]
        let histRaw = root["history"] as? [[String: Any]]
        let artRaw = root["followedArtists"] as? [[String: Any]]

        guard favRaw != nil || plRaw != nil || histRaw != nil || artRaw != nil else {
            throw BackupError.invalidFormat
        }

        let favorites = Library.songs(favRaw)
        let history = Library.songs(histRaw)
        let playlists: [LocalPlaylist] = (plRaw ?? []).compactMap { p in
            guard let id = p["id"] as? String else { return nil }
            let name = p["name"] as? String ?? "Playlist"
            let songs = Library.songs(p["tracks"] as? [[String: Any]])
            return LocalPlaylist(id: id, name: name, songs: songs)
        }

        var importedArtists = 0
        if let artRaw {
            let artData = try JSONSerialization.data(withJSONObject: artRaw)
            if let decoded = try? JSONDecoder().decode([FollowedArtist].self, from: artData) {
                var merged = library.followedArtists
                var seen = Set(merged.map(\.id))
                for artist in decoded where seen.insert(artist.id).inserted {
                    merged.append(artist)
                    importedArtists += 1
                }
                library.replaceFollowedArtists(merged)
            }
        }

        let beforeFavs = Set(library.favorites.map(\.id))
        let newFavs = favorites.filter { !beforeFavs.contains($0.id) }.count
        if !favorites.isEmpty {
            library.addFavorites(favorites)
        }

        let beforeHistory = Set(library.history.map(\.id))
        let newHistory = history.filter { !beforeHistory.contains($0.id) }.count
        if !history.isEmpty {
            library.addHistory(history)
        }

        if !playlists.isEmpty {
            library.upsertPlaylists(playlists)
        }

        return "Importati \(newFavs) preferiti, \(playlists.count) playlist, \(newHistory) brani in cronologia e \(importedArtists) artisti."
    }
}
