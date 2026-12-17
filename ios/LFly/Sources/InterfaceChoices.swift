import Foundation
import Observation

/// Visual layout and transition choices from Settings -> Interfaccia, persisted on device.
@MainActor
@Observable
final class InterfaceChoices {
    enum PageStyle: String, CaseIterable, Identifiable {
        case classic, fullCover, luceSonora
        var id: String { rawValue }

        var titleKey: String {
            switch self {
            case .classic: "Classica"
            case .fullCover: "Copertina piena"
            case .luceSonora: "Luce sonora"
            }
        }

        var subtitleKey: String {
            switch self {
            case .classic: "Copertina al centro, titolo e pulsanti sotto"
            case .fullCover: "La copertina occupa tutta la larghezza e sfuma nella pagina"
            case .luceSonora: "Copertina al centro che tinge la pagina dei suoi colori, lista brani piatta"
            }
        }
    }

    enum PlayerStyle: String, CaseIterable, Identifiable {
        case classic, immersive, luceSonora
        var id: String { rawValue }

        var titleKey: String {
            switch self {
            case .classic: "Classico"
            case .immersive: "Immersivo"
            case .luceSonora: "Luce sonora"
            }
        }

        var subtitleKey: String {
            switch self {
            case .classic: "Copertina grande su sfondo a colori"
            case .immersive: "Copertina sospesa sopra la sua versione sfocata, si fa piccola in pausa; testi più grandi"
            case .luceSonora: "Sfondo animato con i colori della copertina, testi giganti, comandi in basso"
            }
        }
    }

    enum TabMotion: String, CaseIterable, Identifiable {
        case fade, slide, spring
        var id: String { rawValue }

        var titleKey: String {
            switch self {
            case .fade: "Dissolvenza"
            case .slide: "Scorrimento"
            case .spring: "Rimbalzo"
            }
        }

        var subtitleKey: String {
            switch self {
            case .fade: "La scheda nuova appare sopra la vecchia"
            case .slide: "Le schede scorrono di lato, nell’ordine della barra"
            case .spring: "La scheda nuova sale dal basso con una molla"
            }
        }
    }

    var pageStyle: PageStyle {
        didSet { UserDefaults.standard.set(pageStyle.rawValue, forKey: "pageStyle") }
    }

    var playerStyle: PlayerStyle {
        didSet { UserDefaults.standard.set(playerStyle.rawValue, forKey: "playerStyle") }
    }

    var tabMotion: TabMotion {
        didSet { UserDefaults.standard.set(tabMotion.rawValue, forKey: "tabMotion") }
    }

    var ambientOnRotate: Bool {
        didSet { UserDefaults.standard.set(ambientOnRotate, forKey: "ambientOnRotate") }
    }

    init() {
        let d = UserDefaults.standard
        let p = d.string(forKey: "pageStyle").flatMap(Self.parsePageStyle)
        self.pageStyle = p ?? .classic
        let pl = d.string(forKey: "playerStyle").flatMap(Self.parsePlayerStyle)
        self.playerStyle = pl ?? .classic
        let tm = d.string(forKey: "tabMotion").flatMap(TabMotion.init(rawValue:))
        self.tabMotion = tm ?? .fade
        self.ambientOnRotate = d.bool(forKey: "ambientOnRotate")
    }

    private static func parsePageStyle(_ raw: String) -> PageStyle? {
        switch raw.lowercased() {
        case "classic": return .classic
        case "fullcover", "full_cover": return .fullCover
        case "lucesonora", "luce_sonora", "gemini": return .luceSonora
        default: return PageStyle(rawValue: raw)
        }
    }

    private static func parsePlayerStyle(_ raw: String) -> PlayerStyle? {
        switch raw.lowercased() {
        case "classic": return .classic
        case "immersive": return .immersive
        case "lucesonora", "luce_sonora", "gemini": return .luceSonora
        default: return PlayerStyle(rawValue: raw)
        }
    }
}
