import SwiftUI
import os

private let appLog = Logger(subsystem: "org.sonora.lfly", category: "app")

@main
struct LFlyApp: App {
    @State private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .environment(model.library)
                .environment(model.listening)
                .environment(model.player)
                .environment(model.account)
                .environment(model.connect)
                .environment(model.party)
                .environment(model.spotify)
                .environment(model.lyricsPrefs)
                .environment(model.theme)
                .environment(model.interfaceChoices)
                .environment(model.l10n)
                .environment(model.dj)
                .environment(model.chat)
                .environment(model.equalizer)
                .environment(model.backup)
                .onOpenURL { url in
                    handleOpenURL(url)
                }
        }
    }

    private func handleOpenURL(_ url: URL) {
        if url.scheme?.lowercased() == "lfly" {
            if url.host?.lowercased() == "party",
               let code = PartyCode.parse(uri: url.absoluteString) {
                model.party.pendingOpenFromURL = true
                _ = model.party.join(code: code)
            }
            return
        }
        if url.pathExtension.lowercased() == "lfly" {
            _ = try? model.backup.importBackup(from: url, into: model.library)
        }
    }
}

/// The core and all shared app models, injected into the SwiftUI environment.
@MainActor
@Observable
final class AppModel {
    let core: Core
    let library: Library
    /// What is listened each month, for "Il tuo mese".
    let listening: ListeningLog
    let player: Player
    let account: Account
    let connect: ConnectModel
    let party: PartyManager
    let spotify: SpotifyModel
    let lyricsPrefs: LyricsPrefs
    let theme: PhoneTheme
    let interfaceChoices: InterfaceChoices
    let l10n: L10n
    let dj: DjModel
    let chat: ChatStore
    let equalizer: AudioEqualizer
    let backup: BackupManager

    init() {
        let d = UserDefaults.standard
        let muted = d.bool(forKey: "mute") || ProcessInfo.processInfo.arguments.contains("-mute")
        if d.bool(forKey: "testE2E") || ProcessInfo.processInfo.arguments.contains("-testE2E") {
            let ok = E2eCodec.runSelfTest()
            let line = ok ? "[E2E] PASS" : "[E2E] FAIL"
            print(line)
            appLog.info("\(line, privacy: .public)")
        }
        if d.bool(forKey: "testDSP") || ProcessInfo.processInfo.arguments.contains("-testDSP") {
            let res = AudioEqualizer.runDspSelfTest()
            let line = res.passed ? "[DSP] PASS: \(res.summary)" : "[DSP] FAIL: \(res.summary)"
            print(line)
            appLog.info("\(line, privacy: .public)")
        }

        if d.bool(forKey: "testMonth") || ProcessInfo.processInfo.arguments.contains("-testMonth") {
            Task {
                let failures = await ListeningSelfTest.run()
                let line = failures.isEmpty ? "[MONTH] PASS" : "[MONTH] FAIL: \(failures.joined(separator: "; "))"
                print(line)
                appLog.info("\(line, privacy: .public)")
            }
        }

        // The core only fails without a network stack at all; there is nothing to show without it.
        let core = try! Core()
        let l10n = L10n()
        core.setLocale(hl: l10n.effectiveCode, gl: l10n.chartCountry)
        l10n.onLocaleChange = { [weak core] hl, gl in
            core?.setLocale(hl: hl, gl: gl)
        }

        let library = Library()
        let lyricsPrefs = LyricsPrefs()
        lyricsPrefs.applyToCore(core)

        let equalizer = AudioEqualizer()
        equalizer.setMuted(muted)
        let player = Player(core: core, library: library)
        player.equalizer = equalizer
        player.library = library
        let listening = ListeningLog(store: ListeningStore(dir: library.folder))
        listening.follow(player)

        let connect = ConnectModel(library: library)
        let chat = ChatStore()
        chat.loadFromFirestoreIfSignedIn()

        self.core = core
        self.library = library
        self.listening = listening
        self.player = player
        self.party = PartyManager(player: player)
        self.spotify = SpotifyModel(library: library)
        self.connect = connect
        self.lyricsPrefs = lyricsPrefs
        self.theme = PhoneTheme()
        self.interfaceChoices = InterfaceChoices()
        self.l10n = l10n
        self.dj = DjModel()
        self.chat = chat
        self.equalizer = equalizer
        self.backup = BackupManager()
        self.account = Account(core: core, library: library) { [weak connect] _ in
            connect?.setAccount(core.connectSecret())
        }

        if muted && (d.bool(forKey: "testDuration") || ProcessInfo.processInfo.arguments.contains("-testDuration")) {
            Task { @MainActor in
                let res = await player.runDurationVerificationTest(core: core, library: library)
                let line = res.passed ? "[DURATION] PASS: \(res.summary)" : "[DURATION] FAIL: \(res.summary)"
                print(line)
                appLog.info("\(line, privacy: .public)")
            }
        }
    }
}
