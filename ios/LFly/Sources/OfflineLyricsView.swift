import SwiftUI

/// Manage offline lyrics for downloaded songs: filter All/With/Missing, batch download missing, or delete.
struct OfflineLyricsView: View {
    @Environment(AppModel.self) private var model
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme

    enum Filter: String, CaseIterable, Identifiable {
        case all, withLyrics, withoutLyrics
        var id: String { rawValue }
    }

    @State private var filter: Filter = .all
    @State private var isDownloadingMissing = false
    @Namespace private var chipsNS

    /// Reads every saved lyrics file: call it once per body and pass the result down.
    private func savedIds() -> Set<String> { Set(library.allOfflineLyricsIds()) }

    private func visibleDownloads(_ ids: Set<String>) -> [Song] {
        switch filter {
        case .all: return library.downloads
        case .withLyrics: return library.downloads.filter { ids.contains($0.id) }
        case .withoutLyrics: return library.downloads.filter { !ids.contains($0.id) }
        }
    }

    var body: some View {
        let ids = savedIds()
        let visible = visibleDownloads(ids)
        let missingCount = library.downloads.filter { !ids.contains($0.id) }.count
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if library.downloads.isEmpty {
                    ContentUnavailableView(
                        L10n.t("Nessun brano scaricato"),
                        systemImage: "arrow.down.circle",
                        description: Text(L10n.t("Scarica i brani per gestire i loro testi offline."))
                    )
                    .padding(.top, 48)
                } else {
                    summaryCard(missingCount: missingCount)
                    filterChips
                    songsList(visible, savedIds: ids)
                }
            }
            .padding(.horizontal, Phone.gutter)
            .padding(.vertical, 14)
            .animation(theme.fade(Motion.smooth), value: visible.map(\.id))
            .animation(theme.fade(Motion.crossfade), value: ids)
        }
        .scrollIndicators(.hidden)
        .phonePage()
        .navigationTitle(L10n.t("Testi offline"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func summaryCard(missingCount: Int) -> some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text("\(library.downloads.count - missingCount) / \(library.downloads.count)")
                    .font(.system(size: 24, weight: .bold))
                    .monospacedDigit()
                    .foregroundStyle(theme.ink)
                    .lflyNumeric(library.downloads.count - missingCount)
                Text(L10n.t("Testi offline"))
                    .font(.system(size: 13))
                    .foregroundStyle(theme.secondaryInk)
            }
            Spacer()
            if missingCount > 0 {
                Button {
                    guard !isDownloadingMissing else { return }
                    isDownloadingMissing = true
                    Task {
                        await library.downloadMissingLyrics(using: model.core)
                        isDownloadingMissing = false
                    }
                } label: {
                    HStack(spacing: 6) {
                        ZStack {
                            if isDownloadingMissing {
                                ProgressView().controlSize(.small).tint(theme.onAccent)
                                    .transition(theme.transition(.lflyPop))
                            } else {
                                Image(systemName: "arrow.down.circle.fill")
                                    .transition(theme.transition(.lflyPop))
                            }
                        }
                        .animation(theme.fade(Motion.snappy), value: isDownloadingMissing)
                        Text(L10n.t("Scarica mancanti"))
                            .font(.system(size: 14, weight: .semibold))
                    }
                    .foregroundStyle(theme.onAccent)
                    .padding(.horizontal, 14)
                    .frame(height: 38)
                    .background(theme.accent, in: .capsule)
                }
                .buttonStyle(PressScale())
                .disabled(isDownloadingMissing)
                .transition(theme.transition(.lflyPop))
            }
        }
        .animation(theme.fade(Motion.snappy), value: missingCount > 0)
        .sensoryFeedback(.success, trigger: missingCount == 0) { _, done in done }
        .padding(16)
        .phoneGlass(radius: 20)
    }

    private var filterChips: some View {
        HStack(spacing: 8) {
            chip(.all, title: L10n.t("Tutto"))
            chip(.withLyrics, title: L10n.t("Con testo"))
            chip(.withoutLyrics, title: L10n.t("Senza testo"))
        }
    }

    private func chip(_ target: Filter, title: String) -> some View {
        let on = filter == target
        return Button { withAnimation(theme.fade(Motion.snappy)) { filter = target } } label: {
            Text(title)
                .font(.system(size: 13, weight: on ? .semibold : .medium))
                .foregroundStyle(on ? theme.onAccent : theme.ink)
                .padding(.horizontal, 14)
                .frame(height: 34)
                .background { SlidingChipBackground(on: on, id: "offlineFilter", namespace: chipsNS, place: target.rawValue) }
        }
        .buttonStyle(PressScale())
        .sensoryFeedback(.selection, trigger: on) { _, now in now }
    }

    private func songsList(_ visibleDownloads: [Song], savedIds: Set<String>) -> some View {
        LazyVStack(spacing: 0) {
            ForEach(Array(visibleDownloads.enumerated()), id: \.element.id) { idx, song in
                let hasLyrics = savedIds.contains(song.id)
                let entry = library.offlineLyricsEntry(for: song.id)
                HStack(spacing: 12) {
                    Artwork(url: song.coverUrl, radius: 6).frame(width: 44, height: 44)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(song.title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                        Text(hasLyrics ? (entry?.lyrics.source ?? L10n.t("Con testo")) : song.artist)
                            .font(.system(size: 12))
                            .foregroundStyle(hasLyrics ? theme.accent : theme.secondaryInk)
                            .lineLimit(1)
                    }
                    Spacer()
                    if hasLyrics {
                        Button(role: .destructive) {
                            withAnimation(theme.fade(Motion.smooth)) { library.deleteOfflineLyrics(for: song.id) }
                        } label: {
                            Image(systemName: "trash")
                                .font(.system(size: 15))
                                .foregroundStyle(theme.secondaryInk)
                                .frame(width: 36, height: 36)
                        }
                        .buttonStyle(.plain)
                    } else {
                        Button {
                            Task {
                                if let l = try? await model.core.lyrics(song: song, source: nil) {
                                    library.saveOfflineLyrics(l, for: song)
                                }
                            }
                        } label: {
                            Image(systemName: "arrow.down.circle")
                                .font(.system(size: 18))
                                .foregroundStyle(theme.accent)
                                .frame(width: 36, height: 36)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 8)
                .transition(theme.transition(.lflyRowRemoval))
                if idx < visibleDownloads.count - 1 {
                    Divider().overlay(theme.glassBorder).padding(.leading, 56)
                }
            }
        }
    }
}
