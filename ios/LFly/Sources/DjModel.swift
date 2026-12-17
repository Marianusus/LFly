import Foundation
import Observation

/// LFly DJ: builds continuous themed listening blocks from favorites, history, followed
/// artists, and YouTube Music radio recommendations.
@MainActor
@Observable
final class DjModel {
    static let blockKinds = ["Flow", "Più ascoltati", "Artista seguito", "Scoperta", "Ricordi", "Mix"]

    private(set) var isActive = false
    private(set) var blockKind = "Flow"
    private(set) var caption: String?
    private(set) var isBuilding = false

    private var blockIndex = 0
    private var buildTask: Task<Void, Never>?

    func toggle(player: Player, library: Library, core: Core) {
        if isActive {
            stop()
            return
        }
        startNextBlock(player: player, library: library, core: core)
    }

    func nextBlock(player: Player, library: Library, core: Core) {
        startNextBlock(player: player, library: library, core: core)
    }

    func stop() {
        buildTask?.cancel()
        buildTask = nil
        isActive = false
        isBuilding = false
        caption = nil
    }

    private func startNextBlock(player: Player, library: Library, core: Core) {
        buildTask?.cancel()
        let kind = Self.blockKinds[blockIndex % Self.blockKinds.count]
        blockIndex = (blockIndex + 1) % Self.blockKinds.count
        blockKind = kind
        isActive = true
        isBuilding = true
        caption = localizedBuildingCaption(for: kind)

        buildTask = Task { [weak self] in
            guard let self else { return }
            let (songs, subtitle) = await buildQueue(kind: kind, player: player, library: library, core: core)
            guard !Task.isCancelled, self.isActive else { return }
            self.isBuilding = false
            self.caption = subtitle
            if !songs.isEmpty {
                player.play(songs)
            } else {
                self.isActive = false
            }
        }
    }

    private func buildQueue(
        kind: String,
        player: Player,
        library: Library,
        core: Core
    ) async -> ([Song], String) {
        var seeds: [Song] = []
        var customNote: String?

        switch kind {
        case "Flow":
            seeds = Array(library.favorites.shuffled().prefix(12))
            if seeds.isEmpty { seeds = Array(library.history.prefix(12)) }
        case "Più ascoltati":
            seeds = Array(library.history.prefix(16))
            if seeds.isEmpty { seeds = Array(library.favorites.prefix(16)) }
        case "Artista seguito":
            if let artist = library.followedArtists.randomElement(),
               let page = try? await core.artist(browseId: artist.id),
               !page.songs.isEmpty {
                seeds = Array(page.songs.shuffled().prefix(15))
                customNote = artist.name
            } else {
                seeds = Array(library.favorites.shuffled().prefix(12))
            }
        case "Scoperta":
            if let seed = library.favorites.randomElement() ?? library.history.first ?? player.current,
               let upNext = try? await core.upNext(song: seed),
               !upNext.isEmpty {
                let known = Set(library.favorites.map(\.id) + library.history.prefix(10).map(\.id))
                let fresh = upNext.filter { !known.contains($0.id) }
                seeds = Array((fresh.isEmpty ? upNext : fresh).prefix(18))
                customNote = seed.artist
            }
        case "Ricordi":
            let older = Array(library.history.dropFirst(min(12, library.history.count)))
            seeds = Array((older.isEmpty ? library.history : older).shuffled().prefix(15))
        default: // "Mix"
            let mixPool = Array(library.favorites.prefix(8)) + Array(library.history.prefix(8))
            seeds = mixPool.shuffled()
        }

        if seeds.isEmpty, let cur = player.current {
            seeds = [cur]
        }

        // Deduplicate while preserving order, then top up via upNext if short.
        var seen = Set<String>()
        var queue = seeds.filter { seen.insert($0.id).inserted }
        if queue.count < 12, let anchor = queue.first {
            if let more = try? await core.upNext(song: anchor) {
                for s in more where seen.insert(s.id).inserted {
                    queue.append(s)
                    if queue.count >= 20 { break }
                }
            }
        }

        let subtitle = localizedCaption(for: kind, detail: customNote)
        return (Array(queue.prefix(25)), subtitle)
    }

    private func langCode() -> String {
        let saved = UserDefaults.standard.string(forKey: "appLanguage") ?? "system"
        if saved == "it" || saved == "en" || saved == "ro" { return saved }
        let sys = Locale.current.language.languageCode?.identifier ?? "it"
        return (sys == "en" || sys == "ro") ? sys : "it"
    }

    private func localizedBuildingCaption(for kind: String) -> String {
        switch langCode() {
        case "en": "LFly DJ is preparing \(kind)…"
        case "ro": "LFly DJ pregătește \(kind)…"
        default: "LFly DJ prepara \(kind)…"
        }
    }

    private func localizedCaption(for kind: String, detail: String?) -> String {
        let lang = langCode()
        switch kind {
        case "Flow":
            return switch lang {
            case "en": "A tailored flow built from your favorites"
            case "ro": "Un flow creat din melodiile tale favorite"
            default: "Un flow su misura dai tuoi brani preferiti"
            }
        case "Più ascoltati":
            return switch lang {
            case "en": "Your heavy rotation right now"
            case "ro": "Cele mai ascultate piese ale tale"
            default: "I tuoi brani più ascoltati di recente"
            }
        case "Artista seguito":
            let who = detail ?? "LFly"
            return switch lang {
            case "en": "Spotlight set for \(who)"
            case "ro": "Selecție dedicată pentru \(who)"
            default: "Selezione dedicata a \(who)"
            }
        case "Scoperta":
            return switch lang {
            case "en": "Fresh picks inspired by \(detail ?? "your taste")"
            case "ro": "Descoperiri inspirate de \(detail ?? "gusturile tale")"
            default: "Nuove scoperte ispirate da \(detail ?? "i tuoi ascolti")"
            }
        case "Ricordi":
            return switch lang {
            case "en": "Throwback tracks from your listening history"
            case "ro": "Piese din istoricul tău de ascultare"
            default: "Un tuffo nei tuoi ascolti passati"
            }
        default:
            return switch lang {
            case "en": "Dynamic LFly DJ mix"
            case "ro": "Mix dinamic LFly DJ"
            default: "Mix dinamico LFly DJ"
            }
        }
    }
}
