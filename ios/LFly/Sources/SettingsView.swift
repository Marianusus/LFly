import SwiftUI
import UniformTypeIdentifiers

/// Settings organized into the 4 Android groups: Account, Ascolto, Aspetto e interfaccia, Sistema.
struct SettingsView: View {
    @Environment(Account.self) private var account
    @Environment(ChatStore.self) private var chat
    @Environment(L10n.self) private var l10n
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    var initialPage: String? = nil
    @State private var activePage: String? = UserDefaults.standard.string(forKey: "settingsPage")

    var body: some View {
        let _ = l10n.effectiveCode
        SettingsPage(title: L10n.t("Impostazioni"), root: true) {
            // Group 1: Account
            SettingsGroup(header: "Account") {
                NavigationLink { LFlyAccountSettings() } label: {
                    SettingsRow(
                        title: L10n.t("Account LFly"),
                        subtitle: chat.isSignedIn ? "@\(chat.myProfile.username)" : (chat.isDemoMode ? L10n.t("Modalità anteprima") : L10n.t("Privacy della chat")),
                        chevron: true
                    ) {
                        SettingsIconTile(icon: "bubble.left.and.bubble.right.fill", color: SettingsTile.pink)
                    }
                }
                .buttonStyle(RowPress())
                SettingsDivider()
                NavigationLink { AccountSettings() } label: {
                    SettingsRow(
                        title: account.profile?.name ?? L10n.t("Account YouTube Music"),
                        subtitle: account.profile == nil ? L10n.t("Libreria, Mi piace e playlist") : L10n.t("Account YouTube Music"),
                        chevron: true
                    ) {
                        ZStack {
                            Circle().fill(SettingsTile.red)
                            if let avatar = account.profile?.avatarUrl {
                                Artwork(url: avatar, radius: 15)
                            } else {
                                Image(systemName: "person.crop.circle.fill").font(.system(size: 17)).foregroundStyle(.white)
                            }
                        }
                        .frame(width: 30, height: 30)
                        .clipShape(.circle)
                    }
                }
                .buttonStyle(RowPress())
            }

            // Group 2: Ascolto
            SettingsGroup(header: "Ascolto") {
                link(L10n.t("Riproduzione"), "play.fill", SettingsTile.red) { PlaybackSettings() }
                SettingsDivider()
                link(L10n.t("Audio ed equalizzatore"), "waveform", SettingsTile.orange) { AudioSettings() }
                SettingsDivider()
                link(L10n.t("Download"), "arrow.down.circle.fill", SettingsTile.green) { DownloadSettings() }
                SettingsDivider()
                link(L10n.t("Testi"), "quote.bubble.fill", SettingsTile.purple) { LyricsSettings() }
            }

            // Group 3: Aspetto e interfaccia
            SettingsGroup(header: L10n.t("Aspetto e interfaccia")) {
                link(L10n.t("Aspetto"), "paintpalette.fill", SettingsTile.blue) { AppearanceSettings() }
                SettingsDivider()
                link(L10n.t("Interfaccia"), "rectangle.3.group.fill", SettingsTile.indigo) { InterfaceSettings() }
                SettingsDivider()
                link(L10n.t("Lingua e Paese"), "globe", SettingsTile.teal) { LanguageCountrySettings() }
                SettingsDivider()
                link(L10n.t("Orologio"), "applewatch", SettingsTile.graphite) { WatchSettings() }
                SettingsDivider()
                link(L10n.t("Dispositivi"), "hifispeaker.2.fill", SettingsTile.green) { DevicesView() }
                SettingsDivider()
                link(L10n.t("LFly Party"), "party.popper.fill", SettingsTile.orange) { PartyView() }
            }

            // Group 4: Sistema
            SettingsGroup(header: "Sistema") {
                link(L10n.t("Dati e spazio"), "internaldrive.fill", SettingsTile.teal) { DataSettings() }
                SettingsDivider()
                link(L10n.t("Avanzate"), "slider.horizontal.3", SettingsTile.graphite) { AdvancedSettings() }
                SettingsDivider()
                link(L10n.t("Info su LFly"), "info.circle.fill", SettingsTile.graphite) { AboutSettings() }
            }
        }
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(L10n.t("Fine")) { dismiss() }
            }
        }
        .onAppear {
            if let initialPage, activePage == nil {
                activePage = initialPage
            }
        }
        .navigationDestination(item: $activePage) { page in
            switch page.lowercased() {
            case "account", "lflyaccount": AccountSettings()
            case "chat", "privacy": LFlyAccountSettings()
            case "playback": PlaybackSettings()
            case "audio", "equalizer": AudioSettings()
            case "downloads", "download": DownloadSettings()
            case "lyrics": LyricsSettings()
            case "appearance": AppearanceSettings()
            case "interface", "interfaccia": InterfaceSettings()
            case "language", "lang": LanguageCountrySettings()
            case "watch": WatchSettings()
            case "data": DataSettings()
            case "advanced": AdvancedSettings()
            default: AboutSettings()
            }
        }
    }

    private func link(_ title: String, _ icon: String, _ tile: Color, @ViewBuilder _ page: @escaping () -> some View) -> some View {
        NavigationLink { page() } label: { SettingsRow(title: title, icon: icon, tile: tile, chevron: true) }
            .buttonStyle(RowPress())
    }
}

// MARK: - Group 1: Account

private struct LFlyAccountSettings: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        @Bindable var chat = chat
        SettingsPage(title: L10n.t("Account LFly")) {
            SettingsGroup(footer: chat.firebaseConfigNote) {
                if chat.isSignedIn {
                    SettingsRow(title: chat.myProfile.name, subtitle: "@\(chat.myProfile.username) · \(chat.myFriendCode)") {
                        SettingsIconTile(icon: "person.crop.circle.fill", color: SettingsTile.pink)
                    }
                    SettingsDivider()
                    SettingsRow(
                        title: L10n.t("Esci"),
                        icon: "rectangle.portrait.and.arrow.right",
                        tile: SettingsTile.graphite,
                        titleColor: SettingsTile.destructive,
                        action: { chat.signOut() }
                    )
                } else {
                    SettingsRow(
                        title: L10n.t("Modalità anteprima"),
                        subtitle: "Demo locale con Note, Momenti, Chat E2E e Jam",
                        icon: "sparkles",
                        tile: SettingsTile.pink,
                        chevron: true,
                        action: { chat.enableDemoPreview() }
                    )
                }
            }

            SettingsGroup(header: L10n.t("Privacy della chat")) {
                SettingsToggle(
                    title: L10n.t("Mostra cosa ascolti"),
                    icon: "music.note",
                    tile: SettingsTile.green,
                    isOn: $chat.privacyShareNow
                )
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Mostra quando sei online"),
                    icon: "circle.fill",
                    tile: SettingsTile.blue,
                    isOn: $chat.privacyShowOnline
                )
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Mostra i tuoi amici"),
                    icon: "person.2.fill",
                    tile: SettingsTile.indigo,
                    isOn: $chat.privacyShowFriends
                )
            }
        }
    }
}

private struct AccountSettings: View {
    @Environment(Account.self) private var account
    @Environment(SpotifyModel.self) private var spotify
    @State private var signingIn = false
    @State private var spotifySignIn = false

    var body: some View {
        SettingsPage(title: L10n.t("Account YouTube Music")) {
            if let p = account.profile {
                SettingsGroup(footer: "La Home e le playlist sono quelle del tuo account, e i brani che ti piacciono su YouTube Music sono anche qui.") {
                    SettingsRow(title: p.name, subtitle: p.email) {
                        Artwork(url: p.avatarUrl, radius: 15).frame(width: 30, height: 30)
                    }
                    SettingsDivider()
                    SettingsRow(
                        title: L10n.t("Esci"),
                        icon: "rectangle.portrait.and.arrow.right",
                        tile: SettingsTile.graphite,
                        titleColor: SettingsTile.destructive,
                        action: { account.signOut() }
                    )
                }
            } else {
                SettingsGroup(footer: "Senza account, la Home e le playlist sono quelle pubbliche. Si apre la vera pagina di accesso di Google: la password non passa da LFly.") {
                    SettingsRow(
                        title: L10n.t("Accedi a YouTube Music"),
                        icon: "person.badge.key.fill",
                        tile: SettingsTile.red,
                        chevron: true,
                        action: account.busy ? nil : { signingIn = true }
                    )
                }
            }

            SettingsGroup(header: L10n.t("Spotify"), footer: "Porta in LFly le tue playlist e i brani che ti piacciono su Spotify. LFly tiene solo la sessione, su questo iPhone; ogni brano viene cercato su YouTube Music quando lo ascolti.") {
                if spotify.connected {
                    SettingsRow(
                        title: L10n.t("Importa la libreria ora"),
                        subtitle: spotify.last.map { "Importate \($0.playlists) playlist e \($0.liked) brani (\($0.newFavorites) nuovi)" },
                        icon: "square.and.arrow.down.fill",
                        tile: SettingsTile.green,
                        action: spotify.busy ? nil : { Task { await spotify.importNow() } }
                    ) {
                        if spotify.busy { ProgressView() }
                    }
                    SettingsDivider()
                    SettingsRow(
                        title: L10n.t("Scollega Spotify"),
                        icon: "link",
                        tile: SettingsTile.graphite,
                        titleColor: SettingsTile.destructive,
                        action: { spotify.disconnect() }
                    )
                } else {
                    SettingsRow(
                        title: L10n.t("Collega Spotify"),
                        icon: "link",
                        tile: SettingsTile.green,
                        chevron: true,
                        action: { spotifySignIn = true }
                    )
                }
            }

            SettingsGroup(header: L10n.t("Servizi collegati")) {
                SettingsRow(
                    title: L10n.t("Discord Rich Presence"),
                    subtitle: "Disponibile su macOS/Desktop; su iOS usa iOS Now Playing & Live Activity",
                    icon: "gamecontroller.fill",
                    tile: SettingsTile.indigo
                )
                SettingsDivider()
                SettingsRow(
                    title: L10n.t("Google Drive Sync"),
                    subtitle: "Usa LFly Connect (Wi-Fi) o Esporta dati (.lfly) su iCloud/Drive",
                    icon: "externaldrive.badge.icloud",
                    tile: SettingsTile.blue
                )
            }
        }
        .sheet(isPresented: $signingIn) { SignInView() }
        .sheet(isPresented: $spotifySignIn) { SpotifySignInView() }
        .alert(L10n.t("Spotify"), isPresented: Binding(get: { spotify.failed != nil }, set: { if !$0 { spotify.failed = nil } })) {
            Button(L10n.t("OK"), role: .cancel) {}
        } message: {
            Text(spotify.failed ?? "")
        }
    }
}

// MARK: - Group 2: Ascolto

private struct PlaybackSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(DjModel.self) private var dj
    @Environment(PhoneTheme.self) private var theme

    private static let automixStyles: [(id: String, label: String)] = [
        ("AUTO", "Automatico"),
        ("BLEND", "Blend"),
        ("BASS_SWAP", "Bass Swap"),
        ("EQ_SWAP", "EQ Swap"),
        ("FILTER", "Filter"),
        ("RISE", "Rise")
    ]

    var body: some View {
        @Bindable var player = player
        SettingsPage(title: L10n.t("Riproduzione")) {
            SettingsGroup(header: "Riproduzione e coda") {
                SettingsToggle(
                    title: L10n.t("Riproduzione automatica / Radio infinita"),
                    subtitle: L10n.t("Continua la riproduzione con brani simili al termine della coda"),
                    icon: "infinity",
                    tile: SettingsTile.red,
                    isOn: Binding(get: { player.autoplay }, set: { if $0 != player.autoplay { player.toggleAutoplay() } })
                )
                SettingsDivider()
                SettingsRow(title: L10n.t("Velocità"), icon: "gauge.with.dots.needle.67percent", tile: SettingsTile.orange) {
                    AccentMenu(
                        selection: Binding(get: { player.rate }, set: { player.setRate($0) }),
                        value: player.rate == 1 ? "Normale" : "\(player.rate.formatted())×"
                    ) {
                        ForEach([Float(0.5), 0.75, 1, 1.25, 1.5, 2.0], id: \.self) { r in
                            Text(r == 1 ? "Normale" : "\(r.formatted())×").tag(r)
                        }
                    }
                }
            }

            SettingsGroup(header: "Crossfade e Automix") {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 12) {
                        SettingsIconTile(icon: "waveform.path.ecg", color: SettingsTile.blue)
                        Text(L10n.t("Crossfade")).font(.system(size: 16)).foregroundStyle(theme.ink)
                        Spacer()
                        Text(player.crossfadeSeconds == 0 ? L10n.t("Spento") : "\(player.crossfadeSeconds) s")
                            .font(.system(size: 15)).monospacedDigit().foregroundStyle(theme.accent)
                    }
                    Slider(
                        value: Binding(
                            get: { Double(player.crossfadeSeconds) },
                            set: { player.crossfadeSeconds = Int($0.rounded()) }
                        ),
                        in: 0...12,
                        step: 1
                    )
                    .tint(theme.accent)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Automix"),
                    subtitle: "Transizioni intelligenti a fine brano",
                    icon: "wand.and.stars",
                    tile: SettingsTile.purple,
                    isOn: $player.automixEnabled
                )
                if player.automixEnabled {
                    SettingsDivider()
                    SettingsRow(title: L10n.t("Stile Automix"), icon: "dial.medium.fill", tile: SettingsTile.indigo) {
                        AccentMenu(
                            selection: $player.automixStyle,
                            value: Self.automixStyles.first { $0.id == player.automixStyle }?.label ?? player.automixStyle
                        ) {
                            ForEach(Self.automixStyles, id: \.id) { s in
                                Text(s.label).tag(s.id)
                            }
                        }
                    }
                }
            }

            SettingsGroup(header: L10n.t("DJ")) {
                SettingsRow(
                    title: dj.isActive ? L10n.t("Ferma il DJ") : L10n.t("Avvia il DJ"),
                    subtitle: dj.caption ?? L10n.t("La tua musica, scelta e presentata per te"),
                    icon: "headphones",
                    tile: SettingsTile.green,
                    chevron: true,
                    action: { dj.toggle(player: player, library: library, core: model.core) }
                )
            }
        }
    }
}

private struct AudioSettings: View {
    @Environment(Player.self) private var player
    @Environment(AudioEqualizer.self) private var eq
    @Environment(PhoneTheme.self) private var theme
    @State private var eqOpen = false

    private static let qualities: [(id: String, label: String)] = [
        ("NORMAL", "Normale (128 kbps)"),
        ("HIGH", "Alta (256 kbps)"),
        ("VERY_HIGH", "Molto alta (320 kbps)"),
        ("LOSSLESS", "Lossless (FLAC / AAC)")
    ]

    var body: some View {
        @Bindable var player = player
        SettingsPage(title: L10n.t("Audio ed equalizzatore")) {
            SettingsGroup(header: L10n.t("Equalizzatore")) {
                SettingsRow(
                    title: L10n.t("Equalizzatore"),
                    subtitle: eq.enabled ? "\(eq.preset.rawValue.capitalized) · \(L10n.t("DSP di LFly attivo"))" : L10n.t("Disattivato"),
                    icon: "slider.vertical.3",
                    tile: SettingsTile.purple,
                    chevron: true,
                    action: { eqOpen = true }
                )
            }

            SettingsGroup(header: L10n.t("Qualità audio")) {
                SettingsRow(title: L10n.t("Qualità audio"), icon: "hifispeaker.fill", tile: SettingsTile.orange) {
                    AccentMenu(
                        selection: $player.audioQuality,
                        value: Self.qualities.first { $0.id == player.audioQuality }?.label ?? player.audioQuality
                    ) {
                        ForEach(Self.qualities, id: \.id) { q in Text(q.label).tag(q.id) }
                    }
                }
            }

            SettingsGroup(
                header: L10n.t("Sorgente streaming"),
                footer: "Quale API preferire per risolvere i brani. Su iPhone YouTube Music è la più veloce: Auto aspetta Monochrome fino a 1,5 s per ogni brano."
            ) {
                choice("YouTube Music", "YouTube Music, poi Monochrome", "YOUTUBE_MUSIC", "play.rectangle.fill", SettingsTile.red)
                SettingsDivider()
                choice("Auto", "Entrambe insieme, Monochrome se risponde presto", "AUTO", "sparkles", SettingsTile.blue)
                SettingsDivider()
                choice("Monochrome", "Monochrome (AAC fino a 320 kbit/s), poi YouTube Music", "MONOCHROME", "waveform.circle.fill", SettingsTile.indigo)
            }

            if let p = player.currentStreamInfo ?? player.provider {
                SettingsGroup(header: L10n.t("IN RIPRODUZIONE")) {
                    SettingsRow(title: L10n.t("Sorgente brano"), icon: "dot.radiowaves.left.and.right", tile: SettingsTile.teal) {
                        Text(p).font(.system(size: 14)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                    }
                }
            }
        }
        .sheet(isPresented: $eqOpen) { EqualizerSheet() }
    }

    private func choice(_ title: String, _ subtitle: String, _ id: String, _ icon: String, _ tile: Color) -> some View {
        SettingsChoice(
            title: title,
            subtitle: subtitle,
            selected: player.playbackSource == id,
            action: { player.playbackSource = id }
        ) { SettingsIconTile(icon: icon, color: tile) }
    }
}

private struct DownloadSettings: View {
    @Environment(Library.self) private var library
    @AppStorage("downloadWifiOnly") private var wifiOnly = false
    @State private var confirm = false

    private static let qualities: [(id: String, label: String)] = [
        ("NORMAL", "Normale"),
        ("HIGH", "Alta"),
        ("VERY_HIGH", "Molto alta"),
        ("LOSSLESS", "Lossless")
    ]

    var body: some View {
        @Bindable var library = library
        SettingsPage(title: L10n.t("Download")) {
            SettingsGroup(header: L10n.t("Download")) {
                SettingsRow(title: L10n.t("Qualità download"), icon: "arrow.down.circle.fill", tile: SettingsTile.green) {
                    AccentMenu(
                        selection: $library.downloadQuality,
                        value: Self.qualities.first { $0.id == library.downloadQuality }?.label ?? library.downloadQuality
                    ) {
                        ForEach(Self.qualities, id: \.id) { q in Text(q.label).tag(q.id) }
                    }
                }
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Scarica solo in Wi-Fi"),
                    subtitle: L10n.t("Evita il consumo di dati mobili"),
                    icon: "wifi",
                    tile: SettingsTile.blue,
                    isOn: $wifiOnly
                )
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Scarica testi con i brani"),
                    subtitle: L10n.t("Salva i testi sincronizzati automaticamente per l'ascolto offline"),
                    icon: "text.bubble.fill",
                    tile: SettingsTile.purple,
                    isOn: $library.downloadLyricsWithSongs
                )
                SettingsDivider()
                NavigationLink { OfflineLyricsView() } label: {
                    SettingsRow(
                        title: L10n.t("Testi offline"),
                        subtitle: "\(library.allOfflineLyricsIds().count) / \(library.downloads.count)",
                        icon: "doc.text.fill",
                        tile: SettingsTile.indigo,
                        chevron: true
                    )
                }
                .buttonStyle(RowPress())
            }

            SettingsGroup(header: L10n.t("Dati e spazio")) {
                SettingsRow(
                    title: library.downloads.isEmpty
                        ? L10n.t("Nessun brano scaricato")
                        : L10n.tf("Spazio occupato: %@", ByteCountFormatter.string(fromByteCount: library.downloadsBytes, countStyle: .file)),
                    subtitle: library.downloads.isEmpty ? nil : L10n.tf("%d brani", library.downloads.count),
                    icon: "internaldrive.fill",
                    tile: SettingsTile.teal
                )
                if !library.downloads.isEmpty {
                    SettingsDivider()
                    SettingsRow(
                        title: L10n.t("Elimina tutti i download"),
                        icon: "trash.fill",
                        tile: SettingsTile.graphite,
                        titleColor: SettingsTile.destructive,
                        action: { confirm = true }
                    )
                }
            }
        }
        .confirmationDialog(L10n.t("Eliminare tutti i brani scaricati?"), isPresented: $confirm, titleVisibility: .visible) {
            Button(L10n.t("Elimina tutti i download"), role: .destructive) { library.removeAllDownloads() }
        }
    }
}

private struct LyricsSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var prefs
    @Environment(PhoneTheme.self) private var theme

    @State private var supportedLangs: [String] = ["it", "en", "ro", "es", "fr", "de", "pt", "ja", "ko"]

    private var orderedSources: [LyricsSource] {
        let all = lyricsSources()
        let byId = Dictionary(uniqueKeysWithValues: all.map { ($0.id, $0) })
        var ordered = prefs.sourceOrder.compactMap { byId[$0] }
        let seen = Set(ordered.map(\.id))
        ordered.append(contentsOf: all.filter { !seen.contains($0.id) })
        return ordered
    }

    var body: some View {
        @Bindable var prefs = prefs
        SettingsPage(title: L10n.t("Testi")) {
            SettingsGroup(header: "Traduzione dei testi", footer: "Traduzione sul dispositivo mostrata sotto il testo originale") {
                SettingsToggle(
                    title: L10n.t("Traduci testi"),
                    subtitle: L10n.t("Traduci i testi sul dispositivo con Apple Translation"),
                    icon: "character.bubble.fill",
                    tile: SettingsTile.teal,
                    isOn: $prefs.translate
                )
                SettingsDivider()
                SettingsRow(title: L10n.t("Lingua di destinazione"), icon: "globe", tile: SettingsTile.blue) {
                    AccentMenu(selection: $prefs.targetLang, value: LyricsLanguageSheet.label(prefs.targetLang)) {
                        ForEach(supportedLangs, id: \.self) { Text(LyricsLanguageSheet.label($0)).tag($0) }
                    }
                }
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Romanizza testi"),
                    subtitle: L10n.t("Traslittera caratteri non latini (giapponese, coreano, cirillico...)"),
                    icon: "character.phonetic",
                    tile: SettingsTile.indigo,
                    isOn: $prefs.romanize
                )
            }

            SettingsGroup(header: L10n.t("Evidenziazione dei testi")) {
                highlight("Auto", "Parola per parola se la fonte lo sa fare, se no per righe", .auto)
                SettingsDivider()
                highlight("Parole", "Ogni parola si accende mentre è cantata", .word)
                SettingsDivider()
                highlight("Righe", "Una riga alla volta", .line)
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Preferisci testi parola per parola"),
                    icon: "sparkles",
                    tile: SettingsTile.purple,
                    isOn: $prefs.preferWords
                )
            }

            SettingsGroup(header: L10n.t("Chiave API PaxSenix")) {
                HStack(spacing: 12) {
                    SettingsIconTile(icon: "key.fill", color: SettingsTile.orange)
                    TextField("PaxSenix API Key", text: $prefs.paxsenixKey)
                        .foregroundStyle(theme.ink)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            }

            SettingsGroup(
                header: L10n.t("Fonti dei testi"),
                footer: "Automatica chiede a tutte insieme e tiene la migliore che arriva per prima. Ordina con le frecce o abilita/disabilita."
            ) {
                SettingsChoice(
                    title: L10n.t("Automatica"),
                    subtitle: "La più veloce tra tutte",
                    selected: player.lyricsSource == nil,
                    action: {
                        prefs.source = nil
                        player.setLyricsSource(nil)
                    }
                ) { SettingsIconTile(icon: "sparkles", color: SettingsTile.indigo) }

                let sources = orderedSources
                ForEach(Array(sources.enumerated()), id: \.element.id) { idx, s in
                    SettingsDivider()
                    let enabled = !prefs.disabledSources.contains(s.id)
                    HStack(spacing: 10) {
                        Button {
                            prefs.source = s.id
                            player.setLyricsSource(s.id)
                        } label: {
                            HStack(spacing: 10) {
                                SettingsIconTile(icon: s.words ? "text.word.spacing" : "quote.bubble.fill", color: s.needsKey ? SettingsTile.orange : SettingsTile.indigo)
                                VStack(alignment: .leading, spacing: 1) {
                                    HStack(spacing: 6) {
                                        Text(s.label).font(.system(size: 15.5)).foregroundStyle(theme.ink)
                                        if player.lyricsSource == s.id {
                                            Image(systemName: "checkmark").font(.caption.bold()).foregroundStyle(theme.accent)
                                        }
                                    }
                                    Text(s.words ? "\(s.detail) · parola per parola" : s.detail)
                                        .font(.system(size: 12.5))
                                        .foregroundStyle(theme.secondaryInk)
                                        .lineLimit(2)
                                }
                                Spacer(minLength: 4)
                            }
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)

                        VStack(spacing: 2) {
                            Button {
                                moveSource(at: idx, delta: -1, in: sources)
                            } label: {
                                Image(systemName: "chevron.up").font(.caption2.bold()).foregroundStyle(theme.secondaryInk)
                            }
                            .disabled(idx == 0)
                            Button {
                                moveSource(at: idx, delta: 1, in: sources)
                            } label: {
                                Image(systemName: "chevron.down").font(.caption2.bold()).foregroundStyle(theme.secondaryInk)
                            }
                            .disabled(idx == sources.count - 1)
                        }
                        .buttonStyle(.plain)

                        Toggle("", isOn: Binding(
                            get: { enabled },
                            set: { on in
                                if on { prefs.disabledSources.remove(s.id) } else { prefs.disabledSources.insert(s.id) }
                            }
                        ))
                        .labelsHidden()
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .opacity(enabled ? 1 : 0.55)
                }
            }
        }
        .task {
            let codes = await LyricsLanguageSheet.supported()
            if !codes.isEmpty {
                supportedLangs = codes.sorted { LyricsLanguageSheet.label($0) < LyricsLanguageSheet.label($1) }
            }
        }
        .onChange(of: prefs.sourceOrder) { _, _ in prefs.applyToCore(model.core) }
        .onChange(of: prefs.disabledSources) { _, _ in prefs.applyToCore(model.core) }
        .onChange(of: prefs.preferWords) { _, _ in prefs.applyToCore(model.core) }
        .onChange(of: prefs.paxsenixKey) { _, _ in prefs.applyToCore(model.core) }
    }

    private func moveSource(at idx: Int, delta: Int, in list: [LyricsSource]) {
        let target = idx + delta
        guard list.indices.contains(idx), list.indices.contains(target) else { return }
        var ids = list.map(\.id)
        ids.swapAt(idx, target)
        prefs.sourceOrder = ids
    }

    private func highlight(_ title: String, _ subtitle: String, _ mode: LyricsPrefs.Highlight) -> some View {
        SettingsChoice(title: title, subtitle: subtitle, selected: prefs.highlight == mode, action: { prefs.highlight = mode }) {
            SettingsIconTile(icon: mode == .word ? "textformat.abc" : mode == .line ? "text.alignleft" : "sparkles", color: SettingsTile.purple)
        }
    }
}

// MARK: - Group 3: Aspetto e interfaccia

private struct AppearanceSettings: View {
    @Environment(PhoneTheme.self) private var theme
    @Environment(InterfaceChoices.self) private var interfaceChoices

    var body: some View {
        @Bindable var theme = theme
        @Bindable var interfaceChoices = interfaceChoices
        SettingsPage(title: L10n.t("Aspetto")) {
            SettingsGroup(header: L10n.t("Aspetto"), footer: "Canvas Liquid Glass e animazioni") {
                ForEach(Array(PhoneTheme.Mode.allCases.enumerated()), id: \.element) { i, mode in
                    if i > 0 { SettingsDivider() }
                    SettingsChoice(title: mode.title, subtitle: mode.subtitle, selected: theme.mode == mode, action: { withAnimation(theme.fade(Motion.smooth)) { theme.mode = mode } }) {
                        preview(mode)
                    }
                }
            }

            SettingsGroup {
                SettingsToggle(
                    title: L10n.t("Liquid Glass"),
                    subtitle: L10n.t("Il vetro di iOS su barra e miniplayer, che si stringono scorrendo"),
                    icon: "drop.fill",
                    tile: SettingsTile.blue,
                    isOn: $theme.liquidGlass
                )
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Riduci animazioni"),
                    subtitle: L10n.t("Disattiva molle, dissolvenze e sfondi animati"),
                    icon: "figure.walk.motion",
                    tile: SettingsTile.graphite,
                    isOn: $theme.reduceMotion
                )
                SettingsDivider()
                SettingsToggle(
                    title: L10n.t("Apri Ambient ruotando il telefono"),
                    subtitle: L10n.t("Con il player grande aperto. Se la disattivi, la apri dal menu del player"),
                    icon: "rotate.right.fill",
                    tile: SettingsTile.orange,
                    isOn: $interfaceChoices.ambientOnRotate
                )
            }

            SettingsGroup(
                header: L10n.t("Colore accento"),
                footer: "Si applica a tutti i temi; nei temi dinamici segue la copertina quando disponibile"
            ) {
                ScrollView(.horizontal) {
                    HStack(spacing: 12) {
                        ForEach(PhoneTheme.accents) { swatch in
                            let on = theme.resolvedUserAccent == swatch.rgb
                            Button { withAnimation(theme.fade(Motion.smooth)) { theme.userAccent = swatch.rgb } } label: {
                                Circle()
                                    .fill(swatch.rgb.color)
                                    .padding(5)
                                    .overlay(Circle().strokeBorder(theme.ink, lineWidth: 2).opacity(on ? 1 : 0).scaleEffect(on || theme.motionReduced ? 1 : 0.8))
                                    .overlay {
                                        if on {
                                            Image(systemName: "checkmark")
                                                .font(.system(size: 16, weight: .bold))
                                                .foregroundStyle(swatch.rgb.luma > 0.55 ? .black : .white)
                                                .transition(theme.transition(.lflyPop))
                                        }
                                    }
                                    .animation(theme.fade(Motion.snappy), value: on)
                                    .frame(width: 48, height: 48)
                            }
                            .buttonStyle(PressScale())
                            .sensoryFeedback(.selection, trigger: on) { _, now in now }
                            .accessibilityLabel(swatch.nameKey)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 14)
                }
                .scrollIndicators(.hidden)
            }
        }
    }

    private func preview(_ mode: PhoneTheme.Mode) -> some View {
        let colors: [Color] = switch mode {
        case .amoled: [.black, .black]
        case .white: [.white, Color(red: 0.94, green: 0.94, blue: 0.97)]
        case .dynamicLight: [RGB.white.mix(theme.resolvedUserAccent, 0.42).lightened(to: 0.82).color, Color(red: 0.98, green: 0.98, blue: 1.0)]
        case .dynamicDark, .dynamicCover: [RGB.black.mix(theme.resolvedUserAccent, 0.55).darkened(to: 0.29).color, RGB(0x05, 0x05, 0x09).color]
        }
        return RoundedRectangle(cornerRadius: 8)
            .fill(LinearGradient(colors: colors, startPoint: .top, endPoint: .bottom))
            .overlay {
                if mode == .dynamicCover {
                    Image(systemName: "photo.fill").font(.system(size: 13)).foregroundStyle(.white.opacity(0.8))
                } else {
                    Circle().fill(theme.resolvedUserAccent.color).frame(width: 10, height: 10)
                }
            }
            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(theme.glassBorder, lineWidth: 0.5))
            .frame(width: 30, height: 30)
    }
}

private struct InterfaceSettings: View {
    @Environment(InterfaceChoices.self) private var choices

    var body: some View {
        SettingsPage(title: L10n.t("Interfaccia")) {
            SettingsGroup(header: L10n.t("Pagine playlist e album")) {
                ForEach(Array(InterfaceChoices.PageStyle.allCases.enumerated()), id: \.element) { idx, style in
                    if idx > 0 { SettingsDivider() }
                    SettingsChoice(
                        title: L10n.t(style.titleKey),
                        subtitle: L10n.t(style.subtitleKey),
                        selected: choices.pageStyle == style,
                        action: { choices.pageStyle = style }
                    ) {
                        SettingsIconTile(
                            icon: style == .luceSonora ? "sparkles" : style == .fullCover ? "photo.fill" : "square.text.square.fill",
                            color: style == .luceSonora ? SettingsTile.pink : SettingsTile.blue
                        )
                    }
                }
            }

            SettingsGroup(header: L10n.t("Player")) {
                ForEach(Array(InterfaceChoices.PlayerStyle.allCases.enumerated()), id: \.element) { idx, style in
                    if idx > 0 { SettingsDivider() }
                    SettingsChoice(
                        title: L10n.t(style.titleKey),
                        subtitle: L10n.t(style.subtitleKey),
                        selected: choices.playerStyle == style,
                        action: { choices.playerStyle = style }
                    ) {
                        SettingsIconTile(
                            icon: style == .luceSonora ? "sun.max.fill" : style == .immersive ? "rectangle.inset.filled" : "play.square.fill",
                            color: style == .luceSonora ? SettingsTile.orange : SettingsTile.purple
                        )
                    }
                }
            }

            SettingsGroup(header: L10n.t("Cambio scheda")) {
                ForEach(Array(InterfaceChoices.TabMotion.allCases.enumerated()), id: \.element) { idx, motion in
                    if idx > 0 { SettingsDivider() }
                    SettingsChoice(
                        title: L10n.t(motion.titleKey),
                        subtitle: L10n.t(motion.subtitleKey),
                        selected: choices.tabMotion == motion,
                        action: { choices.tabMotion = motion }
                    ) {
                        SettingsIconTile(icon: "rectangle.stack.fill", color: SettingsTile.teal)
                    }
                }
            }
        }
    }
}

private struct LanguageCountrySettings: View {
    @Environment(L10n.self) private var l10n

    var body: some View {
        @Bindable var l10n = l10n
        SettingsPage(title: L10n.t("Lingua e Paese")) {
            SettingsGroup(header: L10n.t("Lingua dell'app")) {
                ForEach(Array(L10n.AppLang.allCases.enumerated()), id: \.element) { idx, lang in
                    if idx > 0 { SettingsDivider() }
                    SettingsChoice(
                        title: lang == .system ? L10n.t("Sistema") : lang.nativeLabel,
                        subtitle: lang == .system ? "Segue la lingua di iOS" : lang.rawValue.uppercased(),
                        selected: l10n.lang == lang,
                        action: { l10n.lang = lang }
                    ) {
                        SettingsIconTile(icon: "globe", color: SettingsTile.blue)
                    }
                }
            }

            SettingsGroup(header: L10n.t("Paese delle classifiche")) {
                SettingsRow(title: L10n.t("Paese delle classifiche"), icon: "chart.bar.fill", tile: SettingsTile.red) {
                    AccentMenu(selection: $l10n.chartCountry, value: l10n.chartCountryName) {
                        ForEach(L10n.chartCountryCodes, id: \.self) { code in
                            Text(L10n.chartCountryName(for: code)).tag(code)
                        }
                    }
                }
            }
        }
    }
}

private struct WatchSettings: View {
    @Environment(ConnectModel.self) private var connect

    var body: some View {
        SettingsPage(title: L10n.t("Orologio")) {
            let watches = connect.peers.filter { $0.kind == "watch" }
            SettingsGroup(
                header: L10n.t("LFly su Apple Watch"),
                footer: "Controlla riproduzione e sincronizza la libreria con Apple Watch tramite LFly Connect."
            ) {
                if watches.isEmpty {
                    SettingsRow(
                        title: "Nessun Apple Watch rilevato",
                        subtitle: "Assicurati che LFly Watch sia aperto sulla stessa rete Wi-Fi",
                        icon: "applewatch",
                        tile: SettingsTile.graphite
                    )
                } else {
                    ForEach(Array(watches.enumerated()), id: \.element.id) { idx, w in
                        if idx > 0 { SettingsDivider() }
                        SettingsRow(
                            title: w.name,
                            subtitle: connect.following?.id == w.id ? "Connesso" : "Tocca per seguire",
                            icon: "applewatch",
                            tile: SettingsTile.green,
                            action: { connect.follow(w) }
                        )
                    }
                }
            }
        }
    }
}

// MARK: - Group 4: Sistema

private struct DataSettings: View {
    @Environment(Library.self) private var library
    @Environment(BackupManager.self) private var backup
    @Environment(PhoneTheme.self) private var theme

    @State private var cacheBytes = Int64(URLCache.shared.currentDiskUsage)
    @State private var cleared = false
    @State private var exportedURL: URL?
    @State private var importerOpen = false
    @State private var statusAlert: String?

    var body: some View {
        SettingsPage(title: L10n.t("Dati e spazio")) {
            SettingsGroup(
                header: L10n.t("Backup dati (.lfly)"),
                footer: "Il backup contiene playlist, preferiti, cronologia e impostazioni in formato .lfly compatibile tra Android, Desktop e iOS."
            ) {
                SettingsRow(
                    title: L10n.t("Esporta dati"),
                    subtitle: L10n.t("Salva tutto in un file .lfly"),
                    icon: "square.and.arrow.up.fill",
                    tile: SettingsTile.blue,
                    chevron: true,
                    action: {
                        do {
                            exportedURL = try backup.exportBackup(library: library)
                        } catch {
                            statusAlert = error.localizedDescription
                        }
                    }
                )
                SettingsDivider()
                SettingsRow(
                    title: L10n.t("Importa dati"),
                    subtitle: L10n.t("Ripristina da un file .lfly"),
                    icon: "square.and.arrow.down.fill",
                    tile: SettingsTile.green,
                    chevron: true,
                    action: { importerOpen = true }
                )
            }

            SettingsGroup(header: "Archiviazione e cache", footer: "Immagini e risposte di rete che LFly tiene su questo iPhone.") {
                SettingsRow(title: L10n.t("Dimensione cache"), icon: "internaldrive.fill", tile: SettingsTile.teal) {
                    Text(ByteCountFormatter.string(fromByteCount: cacheBytes, countStyle: .file))
                        .font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                }
                SettingsDivider()
                SettingsRow(
                    title: cleared ? L10n.t("Cache svuotata") : L10n.t("Svuota cache"),
                    icon: "trash.fill",
                    tile: SettingsTile.graphite,
                    titleColor: cleared ? theme.secondaryInk : SettingsTile.destructive,
                    action: cleared ? nil : {
                        URLCache.shared.removeAllCachedResponses()
                        ArtworkCache.shared.clear()
                        cacheBytes = Int64(URLCache.shared.currentDiskUsage)
                        cleared = true
                    }
                )
            }
        }
        .sheet(isPresented: Binding(get: { exportedURL != nil }, set: { if !$0 { exportedURL = nil } })) {
            if let exportedURL {
                ShareSheet(url: exportedURL)
            }
        }
        .fileImporter(isPresented: $importerOpen, allowedContentTypes: [.data, .json]) { res in
            switch res {
            case .success(let url):
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                do {
                    statusAlert = try backup.importBackup(from: url, into: library)
                } catch {
                    statusAlert = error.localizedDescription
                }
            case .failure(let err):
                statusAlert = err.localizedDescription
            }
        }
        .alert("Backup", isPresented: Binding(get: { statusAlert != nil }, set: { if !$0 { statusAlert = nil } })) {
            Button(L10n.t("OK"), role: .cancel) {}
        } message: {
            Text(statusAlert ?? "")
        }
    }
}

/// The system's share sheet for a file.
struct ShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private struct AdvancedSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(PhoneTheme.self) private var theme
    @State private var health: [ApiHealth] = []

    var body: some View {
        SettingsPage(title: L10n.t("Avanzate")) {
            SettingsGroup(header: L10n.t("Endpoint API attivi"), footer: "Stato di ogni sorgente in questa sessione: si aggiorna a ogni brano e testo cercato.") {
                ForEach(Array(health.enumerated()), id: \.offset) { i, h in
                    if i > 0 { SettingsDivider(leading: false) }
                    HStack(spacing: 10) {
                        Circle().fill(color(h)).frame(width: 9, height: 9)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(h.name).font(.system(size: 15)).foregroundStyle(theme.ink).lineLimit(1)
                            if let e = h.lastError, h.status != "ONLINE" {
                                Text(e).font(.system(size: 12)).foregroundStyle(theme.tertiaryInk).lineLimit(1)
                            }
                        }
                        Spacer()
                        Text(label(h)).font(.system(size: 13).monospacedDigit()).foregroundStyle(theme.secondaryInk)
                    }
                    .padding(.horizontal, 16).padding(.vertical, 10)
                }
                SettingsDivider(leading: false)
                SettingsRow(title: L10n.t("Aggiorna"), icon: "arrow.clockwise", tile: SettingsTile.blue, action: { health = model.core.apiHealth() })
            }

            SettingsGroup(header: L10n.t("Diagnostica")) {
                let online = health.filter { $0.status == "ONLINE" }.count
                SettingsRow(title: "API online", icon: "checkmark.shield.fill", tile: SettingsTile.green) {
                    Text("\(online) / \(health.count)").font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                }
            }

            SettingsGroup(header: L10n.t("Sviluppatore")) {
                SettingsRow(
                    title: "Marianusus",
                    subtitle: "@Marianusus su GitHub",
                    icon: "person.fill",
                    tile: SettingsTile.graphite,
                    chevron: true,
                    action: { open("https://github.com/Marianusus") }
                )
                SettingsDivider()
                SettingsRow(
                    title: "Codice sorgente",
                    subtitle: "LFly su GitHub, licenza GPL-3.0",
                    icon: "chevron.left.forwardslash.chevron.right",
                    tile: SettingsTile.graphite,
                    chevron: true,
                    action: { open("https://github.com/Marianusus/LFly") }
                )
                SettingsDivider()
                SettingsRow(title: "Versione", icon: "number", tile: SettingsTile.graphite) {
                    Text(appVersion).font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                }
            }
        }
        .onAppear { health = model.core.apiHealth() }
    }

    private func color(_ h: ApiHealth) -> Color {
        switch h.status {
        case "OFFLINE": .red
        case "DEGRADED": .orange
        default: h.used ? .green : theme.tertiaryInk
        }
    }

    private func label(_ h: ApiHealth) -> String {
        if h.status == "OFFLINE" { return "Offline" }
        if let ms = h.latencyMs { return "\(ms) ms" }
        return h.used ? "Online" : "Non usato"
    }

    private func open(_ url: String) {
        if let u = URL(string: url) { UIApplication.shared.open(u) }
    }
}

private struct AboutSettings: View {
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        SettingsPage(title: L10n.t("Info su LFly")) {
            VStack(spacing: 8) {
                Image(systemName: "waveform")
                    .font(.system(size: 34, weight: .semibold))
                    .foregroundStyle(theme.onAccent)
                    .frame(width: 76, height: 76)
                    .background(
                        LinearGradient(colors: [theme.accent, theme.accent.opacity(0.5)], startPoint: .topLeading, endPoint: .bottomTrailing),
                        in: .rect(cornerRadius: 18)
                    )
                Text("Listen & Fly").font(.system(size: 22, weight: .bold)).foregroundStyle(theme.ink)
                Text("Listen & Fly - 100% Swift nativo, versione \(appVersion)")
                    .font(.system(size: 14)).foregroundStyle(theme.secondaryInk)
                Text("Client audio veloce, resiliente e senza fronzoli, realizzato con SwiftUI e AVFoundation su un core Rust. Failover dello stream, testi sincronizzati e Liquid Glass.")
                    .font(.system(size: 14))
                    .foregroundStyle(theme.secondaryInk)
                    .multilineTextAlignment(.center)
                    .padding(.top, 4)
                Text("Miau will always achieve something")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(theme.tertiaryInk)
                    .padding(.top, 8)
            }
            .frame(maxWidth: .infinity)
            .padding(20)
            .phoneGlass(radius: 16)
        }
    }
}

private var appVersion: String {
    Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
}

// MARK: - Grouped List Primitives

private struct SettingsPage<Content: View>: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var root = false
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Text(title)
                    .font(.system(size: 34, weight: .bold))
                    .tracking(-0.7)
                    .foregroundStyle(theme.ink)
                    .padding(.top, root ? 12 : 0)
                    .padding(.horizontal, 4)
                content()
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 24)
        }
        .scrollIndicators(.hidden)
        .toolbarBackground(.hidden, for: .navigationBar)
        .navigationBarTitleDisplayMode(.inline)
        .phoneCanvas()
    }
}

enum SettingsTile {
    static let blue = Color(red: 0x0A / 255, green: 0x6C / 255, blue: 1)
    static let indigo = Color(red: 0x58 / 255, green: 0x56 / 255, blue: 0xD6 / 255)
    static let purple = Color(red: 0x89 / 255, green: 0x44 / 255, blue: 0xAB / 255)
    static let pink = Color(red: 0xFF / 255, green: 0x2D / 255, blue: 0x78 / 255)
    static let red = Color(red: 0xD7 / 255, green: 0, blue: 0x15 / 255)
    static let teal = Color(red: 0x0E / 255, green: 0x7C / 255, blue: 0x86 / 255)
    static let orange = Color(red: 0xC2 / 255, green: 0x57 / 255, blue: 0x0C / 255)
    static let graphite = Color(red: 0x63 / 255, green: 0x63 / 255, blue: 0x66 / 255)
    static let green = Color(red: 0x24 / 255, green: 0x8A / 255, blue: 0x3D / 255)
    static let destructive = Color(red: 1, green: 0x45 / 255, blue: 0x3A / 255)
}

private struct SettingsGroup<Content: View>: View {
    @Environment(PhoneTheme.self) private var theme
    var header: String?
    var footer: String?
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            if let header {
                Text(header)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(theme.secondaryInk)
                    .padding(.horizontal, 16)
                    .accessibilityAddTraits(.isHeader)
            }
            VStack(spacing: 0, content: content)
                .background(theme.isLight ? Color.black.opacity(0.04) : Color.white.opacity(0.08), in: .rect(cornerRadius: 16))
                .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(theme.glassBorder, lineWidth: 0.5))
                .clipShape(.rect(cornerRadius: 16))
            if let footer {
                Text(footer)
                    .font(.system(size: 13))
                    .foregroundStyle(theme.secondaryInk)
                    .padding(.horizontal, 16)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

private struct SettingsDivider: View {
    @Environment(PhoneTheme.self) private var theme
    var leading = true

    var body: some View {
        Rectangle()
            .fill(theme.glassBorder)
            .frame(height: 0.5)
            .padding(.leading, leading ? 16 + 30 + 12 : 16)
    }
}

private struct SettingsRow<Leading: View, Trailing: View>: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var subtitle: String?
    var titleColor: Color? = nil
    var chevron = false
    var action: (() -> Void)?
    let leading: Leading
    let trailing: Trailing

    init(
        title: String,
        subtitle: String? = nil,
        icon: String,
        tile: Color,
        titleColor: Color? = nil,
        chevron: Bool = false,
        action: (() -> Void)? = nil,
        @ViewBuilder trailing: () -> Trailing = { EmptyView() }
    ) where Leading == SettingsIconTile {
        self.title = title; self.subtitle = subtitle; self.titleColor = titleColor
        self.chevron = chevron; self.action = action
        self.leading = SettingsIconTile(icon: icon, color: tile)
        self.trailing = trailing()
    }

    init(
        title: String,
        subtitle: String? = nil,
        chevron: Bool = false,
        action: (() -> Void)? = nil,
        @ViewBuilder leading: () -> Leading
    ) where Trailing == EmptyView {
        self.title = title; self.subtitle = subtitle; self.chevron = chevron; self.action = action
        self.leading = leading()
        self.trailing = EmptyView()
    }

    var body: some View {
        if let action {
            Button(action: action) { row }.buttonStyle(RowPress())
        } else {
            row
        }
    }

    private var row: some View {
        HStack(spacing: 12) {
            leading
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.system(size: 16)).foregroundStyle(titleColor ?? theme.ink).lineLimit(2)
                if let subtitle {
                    Text(subtitle).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(3)
                }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 8)
            trailing
            if chevron {
                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 50)
        .contentShape(.rect)
    }
}

private struct SettingsToggle: View {
    let title: String
    var subtitle: String?
    let icon: String
    let tile: Color
    @Binding var isOn: Bool

    var body: some View {
        SettingsRow(title: title, subtitle: subtitle, icon: icon, tile: tile) {
            Toggle("", isOn: $isOn).labelsHidden()
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isToggle)
    }
}

private struct SettingsChoice<Leading: View>: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    let subtitle: String
    let selected: Bool
    let action: () -> Void
    @ViewBuilder let leading: () -> Leading

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                leading()
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).font(.system(size: 16)).foregroundStyle(theme.ink)
                    Text(subtitle).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(3)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 8)
                Image(systemName: "checkmark").font(.system(size: 16, weight: .bold)).foregroundStyle(theme.accent)
                    .opacity(selected ? 1 : 0)
                    .scaleEffect(selected || theme.motionReduced ? 1 : 0.5)
                    .lflyBounce(selected)
                    .animation(theme.fade(Motion.snappy), value: selected)
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .frame(minHeight: 50)
            .contentShape(.rect)
        }
        .buttonStyle(RowPress())
        .sensoryFeedback(.selection, trigger: selected) { _, now in now }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

struct SettingsIconTile: View {
    let icon: String
    let color: Color

    var body: some View {
        Image(systemName: icon)
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 30, height: 30)
            .background(color, in: .rect(cornerRadius: 8))
            .accessibilityHidden(true)
    }
}

private struct RowPress: ButtonStyle {
    @Environment(PhoneTheme.self) private var theme
    func makeBody(configuration: Configuration) -> some View {
        // Lights up at once on touch, then fades out on release.
        configuration.label
            .background(theme.ink.opacity(configuration.isPressed ? 0.08 : 0))
            .animation(configuration.isPressed ? nil : Motion.exit(Motion.standard), value: configuration.isPressed)
    }
}

private struct AccentMenu<Value: Hashable, Options: View>: View {
    @Environment(PhoneTheme.self) private var theme
    @Binding var selection: Value
    let value: String
    @ViewBuilder let options: () -> Options

    var body: some View {
        Menu {
            Picker("", selection: $selection, content: options)
        } label: {
            HStack(spacing: 4) {
                Text(value).font(.system(size: 15)).lineLimit(1)
                Image(systemName: "chevron.up.chevron.down").font(.system(size: 11, weight: .semibold))
            }
            .foregroundStyle(theme.accent)
        }
    }
}
