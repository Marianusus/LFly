import Foundation
import Observation

/// Follows the player and hands what is really heard to [store]. Started once, when the app opens.
@MainActor
@Observable
final class ListeningLog {
    /// Goes up each time something was written down, so the pages that show the month read it again.
    private(set) var revision = 0

    let store: ListeningStore
    @ObservationIgnored private var session = ListeningSession()
    @ObservationIgnored private var ticker: Task<Void, Never>?

    init(store: ListeningStore) {
        self.store = store
    }

    /// Looks at the player now, and again at its next change.
    func follow(_ player: Player) {
        let song = withObservationTracking {
            player.isHeard ? player.current : nil
        } onChange: {
            // Called before the change: the new value is there at the next turn.
            Task { @MainActor in self.follow(player) }
        }
        add(session.update(song, at: Self.ticks()))
        if song == nil {
            ticker?.cancel()
            ticker = nil
        } else if ticker == nil {
            ticker = Task { [weak self] in
                while true {
                    try? await Task.sleep(for: .milliseconds(ListeningSession.flushEveryMs))
                    guard !Task.isCancelled, let self else { return }
                    self.add(self.session.flush(at: Self.ticks()))
                }
            }
        }
    }

    private func add(_ heard: ListeningSession.Heard?) {
        guard let heard else { return }
        Task {
            await store.record(heard.song, fromMs: heard.fromMs, toMs: heard.toMs)
            revision += 1
        }
    }

    /// Milliseconds that only go forward, whatever happens to the clock.
    private static func ticks() -> Int64 { Int64(ProcessInfo.processInfo.systemUptime * 1000) }
}
