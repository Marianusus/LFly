import Foundation
import Observation
import Security
import UIKit
import os

private let chatLog = Logger(subsystem: "org.sonora.lfly", category: "chat")

/// Codable conformance for UniFFI's generated `Song` struct so `ChatMessage` and local caches
/// can serialize shared tracks directly.
extension Song: Codable {
    private enum CodingKeys: String, CodingKey {
        case id, title, artist, album, durationMs, coverUrl, isVideo, raw
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let id = try c.decode(String.self, forKey: .id)
        let title = try c.decode(String.self, forKey: .title)
        let artist = try c.decode(String.self, forKey: .artist)
        let album = try c.decodeIfPresent(String.self, forKey: .album)
        let durationMs = try c.decode(Int64.self, forKey: .durationMs)
        let coverUrl = try c.decodeIfPresent(String.self, forKey: .coverUrl)
        let isVideo = try c.decode(Bool.self, forKey: .isVideo)
        let raw = try c.decodeIfPresent(String.self, forKey: .raw) ?? "{}"
        self.init(
            id: id,
            title: title,
            artist: artist,
            album: album,
            durationMs: durationMs,
            coverUrl: coverUrl,
            isVideo: isVideo,
            raw: raw
        )
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(title, forKey: .title)
        try c.encode(artist, forKey: .artist)
        try c.encodeIfPresent(album, forKey: .album)
        try c.encode(durationMs, forKey: .durationMs)
        try c.encodeIfPresent(coverUrl, forKey: .coverUrl)
        try c.encode(isVideo, forKey: .isVideo)
        try c.encode(raw, forKey: .raw)
    }
}

enum ChatFilter: String, CaseIterable, Identifiable {
    case all, unread, online
    var id: String { rawValue }
}

struct ChatUser: Identifiable, Codable, Equatable {
    let id: String
    var name: String
    var username: String
    var avatarUrl: String?
    var bio: String
    var isOnline: Bool
    var currentSongTitle: String?
    var currentSongArtist: String?
    var favoriteArtists: [String]
}

struct ChatNote: Identifiable, Codable, Equatable {
    let id: String
    let userId: String
    var userName: String
    var avatarUrl: String?
    var text: String
    var mood: String
    var songTitle: String?
    var songArtist: String?
    var coverUrl: String?
    var createdAtMs: Int64
}

struct ChatMoment: Identifiable, Codable, Equatable {
    let id: String
    let userId: String
    var userName: String
    var imageDataUri: String
    var caption: String
    var songTitle: String?
    var songArtist: String?
    var createdAtMs: Int64
    /// The song, to play it from the moment.
    var track: Song? = nil
}

struct ChatMessage: Identifiable, Codable, Equatable {
    let id: String
    let fromUid: String
    var text: String
    var track: Song?
    /// A playlist sent in the chat, with its songs.
    var playlist: SharedPlaylist?
    var imageDataUri: String?
    var replyToText: String?
    var reactions: [String: String]
    var hearts: [String]
    var isE2e: Bool
    var sentAtMs: Int64
}

extension ChatMessage {
    /// The message in a few words, for the inbox and a reply to it.
    var summary: String {
        if !text.isEmpty { return text }
        if imageDataUri != nil { return L10n.t("📷 Foto") }
        return playlist.map { "🎵 \($0.name)" } ?? track.map { "♪ \($0.title)" } ?? ""
    }
}

struct ChatThread: Identifiable, Codable, Equatable {
    let id: String
    var peer: ChatUser
    var lastText: String
    var lastAtMs: Int64
    var unreadCount: Int
    var muted: Bool
    var messages: [ChatMessage]
    var e2eEnabled: Bool
}

struct ChatJamState: Equatable {
    var threadId: String
    var hostName: String
    var trackTitle: String
    var trackArtist: String
    var isPlaying: Bool
    var queueCount: Int
    var guestCanControl: Bool
}

/// LFly Social, Chat, 24h Notes, Moments, E2E v1 and Live Jam store backed by Firebase
/// project `lfly-c6a50` (`firestore.googleapis.com`).
///
/// NOTE — Firebase iOS Console setup for interactive Google Sign-In on a physical device:
/// 1. Register iOS bundle ID `org.sonora.lfly` in Firebase Console -> Project `lfly-c6a50`.
/// 2. Download `GoogleService-Info.plist` into `ios/LFly/` and add its reversed client ID
///    (`com.googleusercontent.apps.<CLIENT_ID>`) to `CFBundleURLTypes` in `Info.plist`.
/// 3. Pass the resulting Google OIDC `idToken` into `signInWithGoogleIdToken(_:)`.
@MainActor
@Observable
final class ChatStore {
    static let firebaseProjectId = "lfly-c6a50"
    static let firebaseApiKey = "AIzaSyCG42luL38U0xSbSbcJ8V3F3V0JYNZ6f2Q"
    static let firebaseAuthHandlerUrl = "https://lfly-c6a50.firebaseapp.com/__/auth/handler"
    static let firestoreRoot = "https://firestore.googleapis.com/v1/projects/lfly-c6a50/databases/(default)/documents"

    private static let authKeychainKey = "org.sonora.lfly.firebase-auth"
    private static let lockedFallbackText = "🔒 Messaggio cifrato end-to-end: aggiorna LFly per leggerlo"
    private static let unreadableText = "🔒 Messaggio cifrato non leggibile su questo dispositivo"

    private(set) var isSignedIn = false
    private(set) var isDemoMode = false
    var myProfile = ChatUser(
        id: "me",
        name: "Utente LFly",
        username: "lfly",
        avatarUrl: nil,
        bio: "",
        isOnline: true,
        currentSongTitle: nil,
        currentSongArtist: nil,
        favoriteArtists: []
    )
    private(set) var myFriendCode = ""
    private(set) var threads: [ChatThread] = []
    private(set) var notes: [ChatNote] = []
    private(set) var moments: [ChatMoment] = []
    private(set) var activeJam: ChatJamState?
    var statusMessage: String?

    var totalUnread: Int {
        threads.filter { !$0.muted }.reduce(0) { $0 + $1.unreadCount }
    }

    var privacyShareNow: Bool = UserDefaults.standard.object(forKey: "privacyShareNow") as? Bool ?? true {
        didSet { UserDefaults.standard.set(privacyShareNow, forKey: "privacyShareNow") }
    }
    var privacyShowFriends: Bool = UserDefaults.standard.object(forKey: "privacyShowFriends") as? Bool ?? false {
        didSet { UserDefaults.standard.set(privacyShowFriends, forKey: "privacyShowFriends") }
    }
    var privacyShowOnline: Bool = UserDefaults.standard.object(forKey: "privacyShowOnline") as? Bool ?? true {
        didSet { UserDefaults.standard.set(privacyShowOnline, forKey: "privacyShowOnline") }
    }

    let firebaseConfigNote = "Progetto Firebase lfly-c6a50: aggiungi GoogleService-Info.plist (bundle org.sonora.lfly) e l'URL scheme OAuth iOS per l'accesso Google interattivo su dispositivo."

    private struct AuthSession: Codable {
        var uid: String
        var email: String
        var displayName: String
        var photoUrl: String?
        var refreshToken: String
        var idToken: String
        var expiresAtMs: Int64
        var friendCode: String
    }

    private var authSession: AuthSession?
    private var deviceIdentity: (deviceId: String, keys: E2eCodec.DeviceKeys)?
    private var devicePublished = false
    /// Once a peer UID has been seen with E2E devices, never fall back to plaintext with them.
    private var e2eSeenUids: Set<String>
    private var cachedDevices: [String: (fetchedAtMs: Int64, devices: [String: E2eCodec.DevicePublic])] = [:]
    private var mutedThreadIds: Set<String>

    /// A message of this iPhone that the server does not have yet: leaving, or not gone.
    private struct Outgoing {
        let threadId: String
        let message: ChatMessage
        let replyTo: ChatMessage?
        var failed = false
    }
    private var outgoing: [String: Outgoing] = [:]

    enum Delivery { case sent, leaving, failed }

    /// Where a message of this iPhone stands.
    func delivery(of messageId: String) -> Delivery {
        outgoing[messageId].map { $0.failed ? .failed : .leaving } ?? .sent
    }

    init() {
        let d = UserDefaults.standard
        self.e2eSeenUids = Set(d.stringArray(forKey: "e2eSeenUids") ?? [])
        self.mutedThreadIds = Set(d.stringArray(forKey: "chatMutedThreadIds") ?? [])

        if let saved = Self.loadAuthSession() {
            self.authSession = saved
            self.isSignedIn = true
            self.myFriendCode = saved.friendCode
            self.myProfile = ChatUser(
                id: saved.uid,
                name: saved.displayName,
                username: "",
                avatarUrl: saved.photoUrl,
                bio: "",
                isOnline: true,
                currentSongTitle: nil,
                currentSongArtist: nil,
                favoriteArtists: []
            )
        }

        if d.bool(forKey: "chatDemo") || ProcessInfo.processInfo.arguments.contains("-chatDemo") {
            enableDemoPreview()
        }
    }

    // MARK: Demo Preview

    func enableDemoPreview() {
        isDemoMode = true
        isSignedIn = true
        myFriendCode = "LF26-9K4M"
        myProfile = ChatUser(
            id: "demo-me",
            name: "Marian",
            username: "marian",
            avatarUrl: nil,
            bio: "Sempre alla ricerca del prossimo brano in lossless.",
            isOnline: true,
            currentSongTitle: "Midnight City",
            currentSongArtist: "M83",
            favoriteArtists: ["M83", "Daft Punk", "Tame Impala"]
        )

        let now = Self.nowMs()
        let peer1 = ChatUser(
            id: "demo-elena",
            name: "Elena",
            username: "elena.v",
            avatarUrl: nil,
            bio: "Indie & elettronica di notte",
            isOnline: true,
            currentSongTitle: "Instant Crush",
            currentSongArtist: "Daft Punk",
            favoriteArtists: ["Daft Punk", "Justice"]
        )
        let peer2 = ChatUser(
            id: "demo-luca",
            name: "Luca",
            username: "luca_m",
            avatarUrl: nil,
            bio: "Vinili e synth",
            isOnline: true,
            currentSongTitle: "Let It Happen",
            currentSongArtist: "Tame Impala",
            favoriteArtists: ["Tame Impala", "Phoenix"]
        )
        let peer3 = ChatUser(
            id: "demo-sofia",
            name: "Sofia",
            username: "sofia.r",
            avatarUrl: nil,
            bio: "Solo bassi profondi",
            isOnline: false,
            currentSongTitle: nil,
            currentSongArtist: nil,
            favoriteArtists: ["Fred again.."]
        )

        let m1 = ChatMessage(
            id: "dm1",
            fromUid: peer1.id,
            text: "Hai sentito come suona questo pezzo con l'equalizzatore attivo?",
            track: DemoFriends.songs[0],
            playlist: nil,
            imageDataUri: nil,
            replyToText: nil,
            reactions: [myProfile.id: "🔥"],
            hearts: [myProfile.id],
            isE2e: true,
            sentAtMs: now - 420_000
        )
        let m2 = ChatMessage(
            id: "dm2",
            fromUid: myProfile.id,
            text: "Sì! Pulitissimo, ti mando quello che sto ascoltando ora.",
            track: DemoFriends.songs[1],
            playlist: nil,
            imageDataUri: nil,
            replyToText: "Hai sentito come suona questo pezzo con l'equalizzatore attivo?",
            reactions: [peer1.id: "❤️"],
            hearts: [peer1.id],
            isE2e: true,
            sentAtMs: now - 180_000
        )
        let m3 = ChatMessage(
            id: "dm3",
            fromUid: peer1.id,
            text: "Apriamo una Jam insieme stasera?",
            track: nil,
            playlist: DemoFriends.night,
            imageDataUri: nil,
            replyToText: nil,
            reactions: [:],
            hearts: [],
            isE2e: true,
            sentAtMs: now - 45_000
        )

        threads = [
            ChatThread(
                id: "demo-me_demo-elena",
                peer: peer1,
                lastText: m3.text,
                lastAtMs: m3.sentAtMs,
                unreadCount: 1,
                muted: mutedThreadIds.contains("demo-me_demo-elena"),
                messages: [m1, m2, m3],
                e2eEnabled: true
            ),
            ChatThread(
                id: "demo-luca_demo-me",
                peer: peer2,
                lastText: "Ti ho condiviso la playlist del weekend",
                lastAtMs: now - 3_600_000,
                unreadCount: 0,
                muted: mutedThreadIds.contains("demo-luca_demo-me"),
                messages: [
                    ChatMessage(
                        id: "dl1",
                        fromUid: peer2.id,
                        text: "Ti ho condiviso la playlist del weekend",
                        track: nil,
                        playlist: DemoFriends.weekend,
                        imageDataUri: nil,
                        replyToText: nil,
                        reactions: [:],
                        hearts: [myProfile.id],
                        isE2e: true,
                        sentAtMs: now - 3_600_000
                    )
                ],
                e2eEnabled: true
            ),
            ChatThread(
                id: "demo-me_demo-sofia",
                peer: peer3,
                lastText: "Ci sentiamo dopo il concerto!",
                lastAtMs: now - 14_400_000,
                unreadCount: 0,
                muted: mutedThreadIds.contains("demo-me_demo-sofia"),
                messages: [],
                e2eEnabled: true
            ),
        ]

        notes = [
            ChatNote(
                id: "note-elena",
                userId: peer1.id,
                userName: peer1.name,
                avatarUrl: nil,
                text: "In loop tutto il giorno",
                mood: "🎧",
                songTitle: "Instant Crush",
                songArtist: "Daft Punk",
                coverUrl: nil,
                createdAtMs: now - 900_000
            ),
            ChatNote(
                id: "note-luca",
                userId: peer2.id,
                userName: peer2.name,
                avatarUrl: nil,
                text: "Caffè e synth analogici",
                mood: "☕️",
                songTitle: "Let It Happen",
                songArtist: "Tame Impala",
                coverUrl: nil,
                createdAtMs: now - 2_400_000
            ),
        ]

        let sampleDataUri = Self.makeDemoMomentDataUri()
        moments = [
            ChatMoment(
                id: "mom-1",
                userId: peer1.id,
                userName: peer1.name,
                imageDataUri: sampleDataUri,
                caption: "Luci dalla finestra mentre gira Daft Punk",
                songTitle: "Instant Crush",
                songArtist: "Daft Punk",
                createdAtMs: now - 1_800_000,
                track: DemoFriends.songs[0]
            ),
            ChatMoment(
                id: "mom-2",
                userId: myProfile.id,
                userName: myProfile.name,
                imageDataUri: sampleDataUri,
                caption: "Sessione notturna su LFly",
                songTitle: "Midnight City",
                songArtist: "M83",
                createdAtMs: now - 5_400_000,
                track: DemoFriends.songs[1]
            ),
        ]

        activeJam = ChatJamState(
            threadId: "demo-me_demo-elena",
            hostName: peer1.name,
            trackTitle: "Instant Crush",
            trackArtist: "Daft Punk",
            isPlaying: true,
            queueCount: 6,
            guestCanControl: true
        )
    }

    // MARK: Public Actions

    func loadFromFirestoreIfSignedIn() {
        guard !isDemoMode, authSession != nil else { return }
        Task { await syncFromFirestore() }
    }

    func openThread(_ threadId: String) {
        if let idx = threads.firstIndex(where: { $0.id == threadId }) {
            threads[idx].unreadCount = 0
        }
        guard !isDemoMode, authSession != nil else { return }
        Task { await loadMessagesAndMarkRead(threadId: threadId) }
    }

    func toggleMute(threadId: String) {
        if mutedThreadIds.contains(threadId) {
            mutedThreadIds.remove(threadId)
        } else {
            mutedThreadIds.insert(threadId)
        }
        UserDefaults.standard.set(Array(mutedThreadIds), forKey: "chatMutedThreadIds")
        if let idx = threads.firstIndex(where: { $0.id == threadId }) {
            threads[idx].muted = mutedThreadIds.contains(threadId)
        }
    }

    func sendMessage(
        threadId: String,
        text: String,
        track: Song? = nil,
        playlist: SharedPlaylist? = nil,
        replyTo: ChatMessage? = nil
    ) {
        let trimmed = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(4000))
        guard !trimmed.isEmpty || track != nil || playlist != nil else { return }

        let msgId = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let now = Self.nowMs()
        let peerUid = threads.first(where: { $0.id == threadId })?.peer.id ?? ""
        let willEncrypt = isDemoMode || e2eSeenUids.contains(peerUid) || (threads.first(where: { $0.id == threadId })?.e2eEnabled ?? false)

        let msg = ChatMessage(
            id: msgId,
            fromUid: myProfile.id,
            text: trimmed,
            track: track,
            playlist: playlist,
            imageDataUri: nil,
            replyToText: replyTo?.summary,
            reactions: [:],
            hearts: [],
            isE2e: willEncrypt,
            sentAtMs: now
        )

        if let idx = threads.firstIndex(where: { $0.id == threadId }) {
            threads[idx].messages.append(msg)
            threads[idx].lastText = msg.summary
            threads[idx].lastAtMs = now
        }

        guard !isDemoMode, authSession != nil else { return }
        outgoing[msgId] = Outgoing(threadId: threadId, message: msg, replyTo: replyTo)
        deliver(msgId)
    }

    /// Tries a message that did not leave once more. It keeps its id: if the server had it after
    /// all and only the answer was lost, it stays one message.
    func resend(_ messageId: String) {
        guard outgoing[messageId]?.failed == true else { return }
        outgoing[messageId]?.failed = false
        deliver(messageId)
    }

    private func deliver(_ messageId: String) {
        guard let out = outgoing[messageId] else { return }
        Task {
            let arrived = await sendFirestoreMessage(
                threadId: out.threadId,
                messageId: messageId,
                text: out.message.text,
                track: out.message.track,
                playlist: out.message.playlist,
                replyTo: out.replyTo
            )
            if arrived { outgoing[messageId] = nil } else { outgoing[messageId]?.failed = true }
        }
    }

    func react(threadId: String, messageId: String, emoji: String) {
        let clean = String(emoji.trimmingCharacters(in: .whitespacesAndNewlines).prefix(16))
        if let tIdx = threads.firstIndex(where: { $0.id == threadId }),
           let mIdx = threads[tIdx].messages.firstIndex(where: { $0.id == messageId }) {
            let current = threads[tIdx].messages[mIdx].reactions[myProfile.id]
            if clean.isEmpty || current == clean {
                threads[tIdx].messages[mIdx].reactions.removeValue(forKey: myProfile.id)
                threads[tIdx].messages[mIdx].hearts.removeAll { $0 == myProfile.id }
            } else {
                threads[tIdx].messages[mIdx].reactions[myProfile.id] = clean
                if clean == "❤️" {
                    if !threads[tIdx].messages[mIdx].hearts.contains(myProfile.id) {
                        threads[tIdx].messages[mIdx].hearts.append(myProfile.id)
                    }
                } else {
                    threads[tIdx].messages[mIdx].hearts.removeAll { $0 == myProfile.id }
                }
            }
        }
        guard !isDemoMode, authSession != nil else { return }
        Task { await pushFirestoreReaction(threadId: threadId, messageId: messageId, emoji: clean.isEmpty ? nil : clean) }
    }

    func toggleHeart(threadId: String, messageId: String) {
        let hasHeart: Bool
        if let tIdx = threads.firstIndex(where: { $0.id == threadId }),
           let mIdx = threads[tIdx].messages.firstIndex(where: { $0.id == messageId }) {
            hasHeart = threads[tIdx].messages[mIdx].hearts.contains(myProfile.id)
        } else {
            hasHeart = false
        }
        react(threadId: threadId, messageId: messageId, emoji: hasHeart ? "" : "❤️")
    }

    func postNote(text: String, track: Song? = nil, mood: String = "🎵") {
        let trimmed = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        guard !trimmed.isEmpty || track != nil else { return }
        let note = ChatNote(
            id: "note-\(myProfile.id)",
            userId: myProfile.id,
            userName: myProfile.name,
            avatarUrl: myProfile.avatarUrl,
            text: trimmed,
            mood: mood,
            songTitle: track?.title,
            songArtist: track?.artist,
            coverUrl: track?.coverUrl,
            createdAtMs: Self.nowMs()
        )
        notes.removeAll { $0.userId == myProfile.id }
        notes.insert(note, at: 0)

        guard !isDemoMode, authSession != nil else { return }
        Task { await pushFirestoreNote(text: trimmed, track: track) }
    }

    func postMoment(imageData: Data, caption: String, track: Song? = nil) {
        let compressed = Self.jpegDataUri(from: imageData)
        let cleanCaption = String(caption.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        let momentId = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let moment = ChatMoment(
            id: momentId,
            userId: myProfile.id,
            userName: myProfile.name,
            imageDataUri: compressed,
            caption: cleanCaption,
            songTitle: track?.title,
            songArtist: track?.artist,
            createdAtMs: Self.nowMs(),
            track: track
        )
        moments.insert(moment, at: 0)

        guard !isDemoMode, authSession != nil else { return }
        Task { await pushFirestoreMoment(id: momentId, imageDataUri: compressed, caption: cleanCaption, track: track) }
    }

    /// Puts a picture LFly made on the profile, once it is saved. [jpeg] must already be small: the
    /// server refuses more than 400,000 characters of data URI. False when it was not saved.
    func publishMoment(jpeg: Data, caption: String, track: Song?) async -> Bool {
        let uri = "data:image/jpeg;base64,\(jpeg.base64EncodedString())"
        let cleanCaption = String(caption.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        let momentId = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        if !isDemoMode {
            guard await pushFirestoreMoment(id: momentId, imageDataUri: uri, caption: cleanCaption, track: track) else { return false }
        }
        moments.insert(ChatMoment(
            id: momentId,
            userId: myProfile.id,
            userName: myProfile.name,
            imageDataUri: uri,
            caption: cleanCaption,
            songTitle: track?.title,
            songArtist: track?.artist,
            createdAtMs: Self.nowMs(),
            track: track
        ), at: 0)
        return true
    }

    func startJam(threadId: String, player: Player) {
        let title = player.current?.title ?? "Nessun brano"
        let artist = player.current?.artist ?? myProfile.name
        activeJam = ChatJamState(
            threadId: threadId,
            hostName: myProfile.name,
            trackTitle: title,
            trackArtist: artist,
            isPlaying: player.isPlaying,
            queueCount: player.queue.count,
            guestCanControl: true
        )
        guard !isDemoMode, authSession != nil else { return }
        Task { await pushFirestoreJam(threadId: threadId, player: player) }
    }

    func stopJam() {
        let oldThread = activeJam?.threadId
        activeJam = nil
        guard !isDemoMode, let threadId = oldThread, authSession != nil else { return }
        Task { await endFirestoreJam(threadId: threadId) }
    }

    func addFriend(codeOrUsername: String) async -> Bool {
        let raw = codeOrUsername.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return false }

        if isDemoMode {
            let fakeId = "demo-\(UUID().uuidString.prefix(6).lowercased())"
            let name = raw.replacingOccurrences(of: "@", with: "").capitalized
            let peer = ChatUser(
                id: fakeId,
                name: name,
                username: raw.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "@")),
                avatarUrl: nil,
                bio: "Nuovo amico su LFly",
                isOnline: true,
                currentSongTitle: nil,
                currentSongArtist: nil,
                favoriteArtists: []
            )
            let thread = ChatThread(
                id: Self.chatId(myProfile.id, fakeId),
                peer: peer,
                lastText: "Connessi su LFly",
                lastAtMs: Self.nowMs(),
                unreadCount: 0,
                muted: false,
                messages: [],
                e2eEnabled: true
            )
            threads.insert(thread, at: 0)
            return true
        }

        guard let session = try? await validSession() else {
            statusMessage = "Accedi con Google per aggiungere amici."
            return false
        }
        guard let code = Self.normalizeFriendCode(raw) else {
            statusMessage = "Usa un codice amico nel formato XXXX-XXXX."
            return false
        }
        do {
            guard let codeDoc = try await fsGetDoc(token: session.idToken, relPath: "codes/\(code)"),
                  let otherUid = codeDoc.str("uid"), !otherUid.isEmpty, otherUid != session.uid else {
                statusMessage = "Nessun account trovato con questo codice."
                return false
            }
            let chatId = Self.chatId(session.uid, otherUid)
            if try await fsGetDoc(token: session.idToken, relPath: "chats/\(chatId)") == nil {
                var members = [session.uid, otherUid].sorted()
                members = Array(Set(members)).sorted()
                let fields: [String: Any] = [
                    "members": Self.fsArray(members.map(Self.fsStr)),
                    "inviteCode": Self.fsStr(code),
                    "names": Self.fsMap([session.uid: Self.fsStr(String(session.displayName.prefix(40)))]),
                ]
                let write = Self.fsWriteUpdate(
                    relPath: "chats/\(chatId)",
                    fields: fields,
                    mask: nil,
                    serverTimestamps: ["createdAt"],
                    preconditionExists: false
                )
                try await fsCommit(token: session.idToken, writes: [write])
            }
            await syncFromFirestore()
            return true
        } catch {
            statusMessage = error.localizedDescription
            return false
        }
    }

    func safetyCode(for threadId: String) -> String {
        guard let thread = threads.first(where: { $0.id == threadId }) else {
            return "---- ---- ---- ---- ---- ----"
        }
        if isDemoMode {
            let demoMine = E2eCodec.DevicePublic(
                x25519: Data(repeating: 11, count: 32).base64EncodedString(),
                ed25519: Data(repeating: 12, count: 32).base64EncodedString()
            )
            let demoTheirs = E2eCodec.DevicePublic(
                x25519: Data(thread.peer.id.utf8.prefix(32) + Array(repeating: UInt8(7), count: max(0, 32 - thread.peer.id.utf8.count))).base64EncodedString(),
                ed25519: Data(repeating: 21, count: 32).base64EncodedString()
            )
            return E2eCodec.safetyCode(mine: [demoMine], theirs: [demoTheirs])
        }
        let mine: [E2eCodec.DevicePublic]
        if let dev = ensureLocalDevice() {
            let cached = cachedDevices[myProfile.id]?.devices.values.map { $0 } ?? []
            mine = cached + [dev.keys.publicKeys]
        } else {
            mine = cachedDevices[myProfile.id]?.devices.values.map { $0 } ?? []
        }
        let theirs = Array(cachedDevices[thread.peer.id]?.devices.values ?? [:].values)
        guard !theirs.isEmpty else {
            return "Chiavi non ancora pubblicate"
        }
        return E2eCodec.safetyCode(mine: mine, theirs: theirs)
    }

    func signInWithGoogleIdToken(_ googleIdToken: String) async throws {
        let url = URL(string: "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=\(Self.firebaseApiKey)")!
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "postBody": "id_token=\(googleIdToken)&providerId=google.com",
            "requestUri": Self.firebaseAuthHandlerUrl,
            "returnIdpCredential": true,
            "returnSecureToken": true,
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        guard (200..<300).contains(status),
              let uid = json["localId"] as? String,
              let idToken = json["idToken"] as? String,
              let refreshToken = json["refreshToken"] as? String else {
            let msg = (json["error"] as? [String: Any])?["message"] as? String ?? "Autenticazione Firebase fallita"
            throw NSError(domain: "ChatStore", code: status, userInfo: [NSLocalizedDescriptionKey: msg])
        }
        let expiresIn = Int64((json["expiresIn"] as? String).flatMap(Int64.init) ?? 3600)
        let email = json["email"] as? String ?? ""
        let name = (json["displayName"] as? String) ?? (json["fullName"] as? String) ?? email.split(separator: "@").first.map(String.init) ?? "Utente LFly"
        let session = AuthSession(
            uid: uid,
            email: email,
            displayName: name,
            photoUrl: json["photoUrl"] as? String,
            refreshToken: refreshToken,
            idToken: idToken,
            expiresAtMs: Self.nowMs() + expiresIn * 1000,
            friendCode: ""
        )
        authSession = session
        Self.saveAuthSession(session)
        FriendMixes.shared.clear()
        isSignedIn = true
        isDemoMode = false
        myProfile.name = name
        myProfile.avatarUrl = session.photoUrl
        await syncFromFirestore()
    }

    func signOut() {
        FriendMixes.shared.clear()
        authSession = nil
        deviceIdentity = nil
        devicePublished = false
        cachedDevices.removeAll()
        Self.saveAuthSession(nil)
        isSignedIn = false
        isDemoMode = false
        myFriendCode = ""
        threads = []
        notes = []
        moments = []
        outgoing = [:]
        activeJam = nil
    }

    // MARK: A friend's profile

    // Each throws when the server cannot be reached, and gives nil when there is nothing to see:
    // not shared, or not with this listener.

    func profile(of uid: String) async throws -> FriendProfile? {
        if isDemoMode {
            if let stranger = DemoFriends.strangers[uid] { return stranger }
            return threads.first { $0.peer.id == uid }.map { t in
                FriendProfile(
                    uid: uid, name: t.peer.name, username: t.peer.username, bio: t.peer.bio, photoUrl: t.peer.avatarUrl,
                    artists: t.peer.favoriteArtists.map { TaggedArtist(id: "demo-\($0)", name: $0, image: nil) }
                )
            }
        }
        return try await sharedDoc("users/\(uid)").map { FriendProfile(uid: uid, from: $0.plain) }
    }

    /// A friend's most played songs and numbers; nil when they do not share their listening.
    func card(of uid: String) async throws -> ProfileCard? {
        if isDemoMode { return DemoFriends.cards[uid] }
        return try await sharedDoc("users/\(uid)/shared/card").map { ProfileCard(from: $0.plain) }
    }

    /// A friend's friends; nil when they do not show them.
    func friends(of uid: String) async throws -> [FriendEntry]? {
        if isDemoMode { return DemoFriends.friendLists[uid] }
        return try await sharedDoc("users/\(uid)/shared/friends").flatMap { FriendEntry.list(from: $0.plain) }
    }

    func listening(of uid: String) async throws -> NowListening? {
        if isDemoMode { return DemoFriends.listening(uid, nowMs: Self.nowMs()) }
        guard let doc = try await sharedDoc("users/\(uid)/shared/now"),
              let track = (doc.plain["track"] as? [String: Any]).flatMap(ChatWire.track(from:)) else { return nil }
        return NowListening(track: track, playing: doc.plain["playing"] as? Bool ?? false, atMs: doc.timestampMs("at") ?? 0)
    }

    /// Someone's moments, newest first; nil when they cannot be seen (not a friend).
    func moments(of uid: String, name: String) async throws -> [ChatMoment]? {
        if isDemoMode {
            return threads.contains { $0.peer.id == uid } ? moments.filter { $0.userId == uid } : nil
        }
        let session = try await validSession()
        let query: [String: Any] = [
            "from": [["collectionId": "moments"]],
            "orderBy": [["field": ["fieldPath": "at"], "direction": "DESCENDING"]],
            "limit": 60,
        ]
        let docs: [FsDoc]
        do {
            docs = try await fsRunQuery(token: session.idToken, parentRelPath: "users/\(uid)", structuredQuery: query)
        } catch let error as NSError where error.domain == "Firestore" && error.code == 403 {
            return nil
        }
        return docs.compactMap { doc in
            guard let image = doc.str("image"), ChatWire.isJpeg(image) else { return nil }
            let track = doc.map("track").flatMap(Self.trackFromFsMap)
            return ChatMoment(
                id: doc.id, userId: uid, userName: name, imageDataUri: image, caption: doc.str("caption") ?? "",
                songTitle: track?.title, songArtist: track?.artist,
                createdAtMs: doc.timestampMs("at") ?? Self.nowMs(), track: track
            )
        }
    }

    private func sharedDoc(_ path: String) async throws -> FsDoc? {
        try await fsGetDoc(token: try await validSession().idToken, relPath: path)
    }

    // MARK: Firestore REST Sync & E2E

    private func validSession() async throws -> AuthSession {
        guard var s = authSession else {
            throw NSError(domain: "ChatStore", code: 401, userInfo: [NSLocalizedDescriptionKey: "Non autenticato"])
        }
        if s.expiresAtMs > Self.nowMs() + 300_000 && !s.idToken.isEmpty {
            return s
        }
        let url = URL(string: "https://securetoken.googleapis.com/v1/token?key=\(Self.firebaseApiKey)")!
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let form = "grant_type=refresh_token&refresh_token=\(s.refreshToken.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? s.refreshToken)"
        req.httpBody = Data(form.utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        guard (200..<300).contains(status), let newToken = json["id_token"] as? String else {
            throw NSError(domain: "ChatStore", code: status, userInfo: [NSLocalizedDescriptionKey: "Refresh token fallito"])
        }
        s.idToken = newToken
        if let rt = json["refresh_token"] as? String, !rt.isEmpty { s.refreshToken = rt }
        let expiresIn = Int64((json["expires_in"] as? String).flatMap(Int64.init) ?? 3600)
        s.expiresAtMs = Self.nowMs() + expiresIn * 1000
        authSession = s
        Self.saveAuthSession(s)
        return s
    }

    private func ensureLocalDevice() -> (deviceId: String, keys: E2eCodec.DeviceKeys)? {
        if let cached = deviceIdentity { return cached }
        guard let uid = authSession?.uid,
              let loaded = E2eCodec.loadOrCreateDevice(uid: uid) else {
            return nil
        }
        deviceIdentity = loaded
        return loaded
    }

    private func ensureDevicePublished(token: String, uid: String) async -> (deviceId: String, keys: E2eCodec.DeviceKeys)? {
        guard let dev = ensureLocalDevice() else { return nil }
        if !devicePublished {
            let rel = "users/\(uid)/devices/\(dev.deviceId)"
            let pub = dev.keys.publicKeys
            let existing = try? await fsGetDoc(token: token, relPath: rel)
            if existing?.str("x25519") == pub.x25519 && existing?.str("ed25519") == pub.ed25519 {
                devicePublished = true
            } else {
                let fields: [String: Any] = [
                    "x25519": Self.fsStr(pub.x25519),
                    "ed25519": Self.fsStr(pub.ed25519),
                    "name": Self.fsStr(String("LFly \(UIDevice.current.name)".prefix(60))),
                    "platform": Self.fsStr("ios"),
                ]
                let write = Self.fsWriteUpdate(relPath: rel, fields: fields, mask: nil, serverTimestamps: ["addedAt"], preconditionExists: nil)
                if (try? await fsCommit(token: token, writes: [write])) != nil {
                    devicePublished = true
                }
            }
        }
        return dev
    }

    private func devicesOf(token: String, uid: String, force: Bool = false) async throws -> [String: E2eCodec.DevicePublic] {
        if !force, let cached = cachedDevices[uid], Self.nowMs() - cached.fetchedAtMs < 60_000 {
            return cached.devices
        }
        let query: [String: Any] = ["from": [["collectionId": "devices"]]]
        let docs = try await fsRunQuery(token: token, parentRelPath: "users/\(uid)", structuredQuery: query)
        var map: [String: E2eCodec.DevicePublic] = [:]
        for doc in docs {
            if let x = doc.str("x25519"), let e = doc.str("ed25519") {
                let pub = E2eCodec.DevicePublic(x25519: x, ed25519: e)
                if pub.isValid { map[doc.id] = pub }
            }
        }
        cachedDevices[uid] = (Self.nowMs(), map)
        if !map.isEmpty && uid != authSession?.uid {
            markE2eSeen(uid)
        }
        return map
    }

    private func markE2eSeen(_ uid: String) {
        guard !uid.isEmpty, e2eSeenUids.insert(uid).inserted else { return }
        UserDefaults.standard.set(Array(e2eSeenUids), forKey: "e2eSeenUids")
    }

    private func syncFromFirestore() async {
        do {
            let session = try await validSession()
            _ = await ensureDevicePublished(token: session.idToken, uid: session.uid)
            _ = try? await devicesOf(token: session.idToken, uid: session.uid, force: false)

            if let userDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(session.uid)") {
                myProfile = ChatUser(
                    id: session.uid,
                    name: userDoc.str("name") ?? session.displayName,
                    username: userDoc.str("username") ?? "",
                    avatarUrl: userDoc.str("photoCustom") ?? userDoc.str("photo") ?? session.photoUrl,
                    bio: userDoc.str("bio") ?? "",
                    isOnline: true,
                    currentSongTitle: nil,
                    currentSongArtist: nil,
                    favoriteArtists: []
                )
            }
            if let metaDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(session.uid)/private/meta"),
               let code = metaDoc.str("code") {
                myFriendCode = code
            }

            let query: [String: Any] = [
                "from": [["collectionId": "chats"]],
                "where": [
                    "fieldFilter": [
                        "field": ["fieldPath": "members"],
                        "op": "ARRAY_CONTAINS",
                        "value": Self.fsStr(session.uid),
                    ]
                ],
            ]
            let chatDocs = try await fsRunQuery(token: session.idToken, parentRelPath: "", structuredQuery: query)
            var loadedThreads: [ChatThread] = []
            var loadedNotes: [ChatNote] = []

            for doc in chatDocs {
                let members = doc.strArray("members")
                guard let peerUid = members.first(where: { $0 != session.uid }) else { continue }
                let peerDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(peerUid)")
                let presDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(peerUid)/shared/presence")
                let nowDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(peerUid)/shared/now")
                let noteDoc = try? await fsGetDoc(token: session.idToken, relPath: "users/\(peerUid)/shared/note")
                let peerDevs = (try? await devicesOf(token: session.idToken, uid: peerUid)) ?? [:]
                // What could not be read this time stays as it was shown.
                let shown = threads.first { $0.id == doc.id }

                let nickname = doc.map("names")?[peerUid].flatMap { $0["stringValue"] as? String }
                let peerName = nickname ?? peerDoc?.str("name") ?? shown?.peer.name ?? "Amico"
                let peerAvatar = peerDoc.map { ChatWire.photo(custom: $0.str("photoCustom"), google: $0.str("photo")) } ?? shown?.peer.avatarUrl
                let presState = presDoc?.str("state") ?? "away"
                let presAt = presDoc?.timestampMs("at") ?? 0
                let isOnline = (presState == "app" || presState == "music") && (Self.nowMs() - presAt < 300_000)

                let nowTrack = nowDoc?.map("track")
                let peer = ChatUser(
                    id: peerUid,
                    name: peerName,
                    username: peerDoc?.str("username") ?? shown?.peer.username ?? "",
                    avatarUrl: peerAvatar,
                    bio: peerDoc?.str("bio") ?? shown?.peer.bio ?? "",
                    isOnline: isOnline,
                    currentSongTitle: nowTrack?["title"].flatMap { $0["stringValue"] as? String },
                    currentSongArtist: nowTrack?["artist"].flatMap { $0["stringValue"] as? String },
                    favoriteArtists: []
                )

                if let noteDoc, let nText = noteDoc.str("text") {
                    let nTrack = noteDoc.map("track")
                    loadedNotes.append(ChatNote(
                        id: "note-\(peerUid)",
                        userId: peerUid,
                        userName: peerName,
                        avatarUrl: peerAvatar,
                        text: nText,
                        mood: "🎵",
                        songTitle: nTrack?["title"].flatMap { $0["stringValue"] as? String },
                        songArtist: nTrack?["artist"].flatMap { $0["stringValue"] as? String },
                        coverUrl: nTrack?["coverUrl"].flatMap { $0["stringValue"] as? String },
                        createdAtMs: noteDoc.timestampMs("at") ?? Self.nowMs()
                    ))
                }

                let myReadMs = doc.map("read")?[session.uid].flatMap(Self.timestampMsFromVal) ?? 0
                let asked = Self.nowMs()
                let leaving = Set(outgoing.keys)
                let fetched = await fetchMessages(token: session.idToken, me: session.uid, chatId: doc.id, limit: 25)
                let msgs = fetched.map { withOwn($0, in: doc.id, leaving: leaving, since: asked) } ?? shown?.messages ?? []
                let lastMsg = msgs.last
                let unread = msgs.filter { $0.fromUid != session.uid && $0.sentAtMs > myReadMs }.count

                loadedThreads.append(ChatThread(
                    id: doc.id,
                    peer: peer,
                    lastText: lastMsg?.text ?? "",
                    lastAtMs: lastMsg?.sentAtMs ?? doc.timestampMs("createdAt") ?? 0,
                    unreadCount: unread,
                    muted: mutedThreadIds.contains(doc.id),
                    messages: msgs,
                    e2eEnabled: !peerDevs.isEmpty || e2eSeenUids.contains(peerUid)
                ))
            }

            threads = loadedThreads.sorted { $0.lastAtMs > $1.lastAtMs }
            notes = loadedNotes
        } catch {
            chatLog.error("Firestore sync error: \(error.localizedDescription, privacy: .public)")
        }
    }

    private func loadMessagesAndMarkRead(threadId: String) async {
        guard let session = try? await validSession() else { return }
        let asked = Self.nowMs()
        let leaving = Set(outgoing.keys)
        // Without an answer the conversation stays as it is, and nothing new was read.
        guard let msgs = await fetchMessages(token: session.idToken, me: session.uid, chatId: threadId, limit: 150) else { return }
        if let idx = threads.firstIndex(where: { $0.id == threadId }) {
            threads[idx].messages = withOwn(msgs, in: threadId, leaving: leaving, since: asked)
            threads[idx].unreadCount = 0
        }
        let readMask = Self.fieldOf("read", session.uid)
        let write = Self.fsWriteUpdate(relPath: "chats/\(threadId)", fields: [:], mask: [], serverTimestamps: [readMask], preconditionExists: true)
        _ = try? await fsCommit(token: session.idToken, writes: [write])
    }

    /// The messages [fetched] from the server, with those written here that it does not have yet:
    /// still leaving, not gone, or sent while it was being asked.
    private func withOwn(_ fetched: [ChatMessage], in threadId: String, leaving: Set<String>, since: Int64) -> [ChatMessage] {
        let have = Set(fetched.map(\.id))
        let here = threads.first { $0.id == threadId }?.messages ?? []
        return fetched + here.filter { m in
            !have.contains(m.id) && m.fromUid == myProfile.id
                && (outgoing[m.id] != nil || leaving.contains(m.id) || m.sentAtMs >= since)
        }
    }

    /// The last messages of a conversation, oldest first; nil when the server did not answer.
    private func fetchMessages(token: String, me: String, chatId: String, limit: Int) async -> [ChatMessage]? {
        let query: [String: Any] = [
            "from": [["collectionId": "messages"]],
            "orderBy": [["field": ["fieldPath": "sentAt"], "direction": "DESCENDING"]],
            "limit": limit,
        ]
        guard let docs = try? await fsRunQuery(token: token, parentRelPath: "chats/\(chatId)", structuredQuery: query) else {
            return nil
        }
        var out: [ChatMessage] = []
        for doc in docs.reversed() {
            guard let from = doc.str("from") else { continue }
            let sentAt = doc.timestampMs("sentAt") ?? Self.nowMs()
            var text = doc.str("text") ?? ""
            var track = doc.map("track").flatMap(Self.trackFromFsMap)
            var playlist = doc.map("playlist").flatMap { SharedPlaylist(from: $0.mapValues(Self.fsToPlain)) }
            var imageUri = doc.str("image")
            var replyText = doc.map("replyTo")?["text"].flatMap { $0["stringValue"] as? String }
            var isE2e = false

            if let e2eVal = doc.fields["e2e"],
               let plainObj = Self.fsToPlain(e2eVal) as? [String: Any],
               let envData = try? JSONSerialization.data(withJSONObject: plainObj),
               let env = try? JSONDecoder().decode(E2eCodec.Envelope.self, from: envData) {
                isE2e = true
                if from != me { markE2eSeen(from) }
                if let dev = ensureLocalDevice() {
                    let senderPub: E2eCodec.DevicePublic? = if from == me && env.dev == dev.deviceId {
                        dev.keys.publicKeys
                    } else {
                        (try? await devicesOf(token: token, uid: from))?[env.dev]
                    }
                    let ctx = E2eCodec.messageContext(chatId: chatId, from: from, messageId: doc.id)
                    if let senderPub,
                       let openedData = try? E2eCodec.open(ctx: ctx, myDev: dev.deviceId, myKeys: dev.keys, senderEd25519Pub: senderPub.ed25519, envelope: env),
                       let secret = (try? JSONSerialization.jsonObject(with: openedData)) as? [String: Any] {
                        text = secret["text"] as? String ?? ""
                        if let tObj = secret["track"] as? [String: Any] {
                            track = Self.trackFromPlain(tObj)
                        }
                        if let pObj = secret["playlist"] as? [String: Any] {
                            playlist = SharedPlaylist(from: pObj)
                        }
                        imageUri = secret["image"] as? String
                        if let rObj = secret["replyTo"] as? [String: Any] {
                            replyText = rObj["text"] as? String
                        }
                    } else {
                        text = Self.unreadableText
                    }
                } else {
                    text = Self.unreadableText
                }
            }

            let hearts = doc.strArray("hearts")
            var reactions: [String: String] = [:]
            if let rMap = doc.map("reactions") {
                for (k, v) in rMap {
                    if let s = v["stringValue"] as? String, !s.isEmpty { reactions[k] = s }
                }
            }

            out.append(ChatMessage(
                id: doc.id,
                fromUid: from,
                text: text,
                track: track,
                playlist: playlist,
                imageDataUri: imageUri,
                replyToText: replyText,
                reactions: reactions,
                hearts: hearts,
                isE2e: isE2e,
                sentAtMs: sentAt
            ))
        }
        return out
    }

    /// True when the server has the message.
    private func sendFirestoreMessage(
        threadId: String,
        messageId: String,
        text: String,
        track: Song?,
        playlist: SharedPlaylist?,
        replyTo: ChatMessage?
    ) async -> Bool {
        do {
            let session = try await validSession()
            let otherUid = threads.first(where: { $0.id == threadId })?.peer.id ?? ""
            guard !otherUid.isEmpty else { return false }

            var plainPayload: [String: Any] = ["text": text]
            if let track { plainPayload["track"] = Self.trackToPlain(track) }
            if let playlist { plainPayload["playlist"] = playlist.plain }
            if let replyTo {
                plainPayload["replyTo"] = [
                    "id": replyTo.id,
                    "text": String(replyTo.summary.prefix(200)),
                    "from": replyTo.fromUid,
                ]
            }

            var fields: [String: Any] = ["from": Self.fsStr(session.uid)]

            // Downgrade protection: if peer was ever seen with E2E keys, never fall back to plaintext!
            let knownE2e = e2eSeenUids.contains(otherUid)
            let theirs = try await devicesOf(token: session.idToken, uid: otherUid)

            if !theirs.isEmpty || knownE2e {
                guard !theirs.isEmpty else {
                    statusMessage = "Chiavi dell'amico non disponibili: impossibile inviare in chiaro."
                    return false
                }
                markE2eSeen(otherUid)
                guard let myDev = await ensureDevicePublished(token: session.idToken, uid: session.uid) else {
                    statusMessage = "Chiavi di cifratura non disponibili su questo iPhone."
                    return false
                }
                var recipients: [String: E2eCodec.DevicePublic] = theirs
                let myDevs = (try? await devicesOf(token: session.idToken, uid: session.uid)) ?? [:]
                for (k, v) in myDevs { recipients[k] = v }
                recipients[myDev.deviceId] = myDev.keys.publicKeys

                let plainData = try JSONSerialization.data(withJSONObject: plainPayload)
                let ctx = E2eCodec.messageContext(chatId: threadId, from: session.uid, messageId: messageId)
                let env = try E2eCodec.seal(
                    ctx: ctx,
                    senderDev: myDev.deviceId,
                    senderKeys: myDev.keys,
                    recipients: recipients.map { ($0.key, $0.value) },
                    plaintext: plainData
                )
                let envData = try JSONEncoder().encode(env)
                let envObj = try JSONSerialization.jsonObject(with: envData)
                fields["text"] = Self.fsStr(Self.lockedFallbackText)
                fields["e2e"] = Self.plainToFs(envObj)
            } else {
                for (k, v) in plainPayload {
                    fields[k] = Self.plainToFs(v)
                }
            }

            let msgWrite = Self.fsWriteUpdate(
                relPath: "chats/\(threadId)/messages/\(messageId)",
                fields: fields,
                mask: nil,
                serverTimestamps: ["sentAt"],
                preconditionExists: false
            )
            let readMask = Self.fieldOf("read", session.uid)
            let typingMask = Self.fieldOf("typing", session.uid)
            let chatWrite = Self.fsWriteUpdate(
                relPath: "chats/\(threadId)",
                fields: [:],
                mask: [typingMask],
                serverTimestamps: ["lastAt", readMask],
                preconditionExists: true
            )
            try await fsCommit(token: session.idToken, writes: [msgWrite, chatWrite])
            return true
        } catch {
            // It had arrived before, only the answer was lost.
            if (error as NSError).userInfo["status"] as? String == "ALREADY_EXISTS" { return true }
            statusMessage = error.localizedDescription
            return false
        }
    }

    private func pushFirestoreReaction(threadId: String, messageId: String, emoji: String?) async {
        guard let session = try? await validSession() else { return }
        let rel = "chats/\(threadId)/messages/\(messageId)"
        let heartTransform: [String: Any] = if emoji == "❤️" {
            ["fieldPath": "hearts", "appendMissingElements": ["values": [Self.fsStr(session.uid)]]]
        } else {
            ["fieldPath": "hearts", "removeAllFromArray": ["values": [Self.fsStr(session.uid)]]]
        }
        var fields: [String: Any] = [:]
        if let emoji {
            fields["reactions"] = Self.fsMap([session.uid: Self.fsStr(emoji)])
        }
        let write: [String: Any] = [
            "update": ["name": Self.fsDocName(rel), "fields": fields],
            "updateMask": ["fieldPaths": [Self.fieldOf("reactions", session.uid)]],
            "updateTransforms": [heartTransform],
            "currentDocument": ["exists": true],
        ]
        _ = try? await fsCommit(token: session.idToken, writes: [write])
    }

    private func pushFirestoreNote(text: String, track: Song?) async {
        guard let session = try? await validSession() else { return }
        var fields: [String: Any] = ["text": Self.fsStr(text)]
        if let track { fields["track"] = Self.plainToFs(Self.trackToPlain(track)) }
        let write = Self.fsWriteUpdate(relPath: "users/\(session.uid)/shared/note", fields: fields, mask: nil, serverTimestamps: ["at"], preconditionExists: nil)
        _ = try? await fsCommit(token: session.idToken, writes: [write])
    }

    @discardableResult
    private func pushFirestoreMoment(id: String, imageDataUri: String, caption: String, track: Song?) async -> Bool {
        guard let session = try? await validSession() else { return false }
        var fields: [String: Any] = [
            "image": Self.fsStr(imageDataUri),
            "caption": Self.fsStr(caption),
        ]
        if let track { fields["track"] = Self.plainToFs(Self.trackToPlain(track)) }
        let write = Self.fsWriteUpdate(relPath: "users/\(session.uid)/moments/\(id)", fields: fields, mask: nil, serverTimestamps: ["at"], preconditionExists: false)
        return (try? await fsCommit(token: session.idToken, writes: [write])) != nil
    }

    private func pushFirestoreJam(threadId: String, player: Player) async {
        guard let session = try? await validSession() else { return }
        var fields: [String: Any] = [
            "active": Self.fsBool(true),
            "hostUid": Self.fsStr(session.uid),
            "hostName": Self.fsStr(myProfile.name),
            "allowGuestControl": Self.fsBool(true),
            "isPlaying": Self.fsBool(player.isPlaying),
            "positionMs": Self.fsInt(Int64(player.livePosition() * 1000)),
            "seq": Self.fsInt(1),
            "currentIndex": Self.fsInt(Int64(player.index)),
            "queue": Self.fsArray(player.queue.prefix(30).map { Self.plainToFs(Self.trackToPlain($0)) }),
        ]
        if let cur = player.current {
            fields["track"] = Self.plainToFs(Self.trackToPlain(cur))
        }
        let write = Self.fsWriteUpdate(relPath: "chats/\(threadId)/live/jam", fields: fields, mask: nil, serverTimestamps: ["updatedAt"], preconditionExists: nil)
        _ = try? await fsCommit(token: session.idToken, writes: [write])
    }

    private func endFirestoreJam(threadId: String) async {
        guard let session = try? await validSession() else { return }
        let fields: [String: Any] = [
            "active": Self.fsBool(false),
            "hostUid": Self.fsStr(session.uid),
        ]
        let write = Self.fsWriteUpdate(relPath: "chats/\(threadId)/live/jam", fields: fields, mask: nil, serverTimestamps: ["updatedAt"], preconditionExists: nil)
        _ = try? await fsCommit(token: session.idToken, writes: [write])
    }

    // MARK: Firestore REST Primitives

    private struct FsDoc {
        let id: String
        let fields: [String: [String: Any]]

        init?(json: [String: Any]) {
            guard let name = json["name"] as? String,
                  let id = name.split(separator: "/").last.map(String.init) else { return nil }
            self.id = id
            self.fields = json["fields"] as? [String: [String: Any]] ?? [:]
        }

        var plain: [String: Any] { fields.mapValues(ChatStore.fsToPlain) }
        func str(_ key: String) -> String? { fields[key]?["stringValue"] as? String }
        func map(_ key: String) -> [String: [String: Any]]? {
            (fields[key]?["mapValue"] as? [String: Any])?["fields"] as? [String: [String: Any]]
        }
        func strArray(_ key: String) -> [String] {
            let vals = (fields[key]?["arrayValue"] as? [String: Any])?["values"] as? [[String: Any]] ?? []
            return vals.compactMap { $0["stringValue"] as? String }
        }
        func timestampMs(_ key: String) -> Int64? {
            fields[key].flatMap(ChatStore.timestampMsFromVal)
        }
    }

    private func fsGetDoc(token: String, relPath: String) async throws -> FsDoc? {
        let clean = relPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let url = URL(string: "\(Self.firestoreRoot)/\(clean)")!
        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if status == 404 || status == 403 { return nil }
        guard (200..<300).contains(status),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            throw NSError(domain: "Firestore", code: status, userInfo: [NSLocalizedDescriptionKey: "Firestore GET \(relPath) (\(status))"])
        }
        return FsDoc(json: obj)
    }

    private func fsCommit(token: String, writes: [[String: Any]]) async throws {
        guard !writes.isEmpty else { return }
        let url = URL(string: "\(Self.firestoreRoot):commit")!
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: ["writes": writes])
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let answer = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            let word = (answer?["error"] as? [String: Any])?["status"] as? String ?? ""
            throw NSError(domain: "Firestore", code: status, userInfo: [NSLocalizedDescriptionKey: "Firestore commit (\(status))", "status": word])
        }
    }

    private func fsRunQuery(token: String, parentRelPath: String, structuredQuery: [String: Any]) async throws -> [FsDoc] {
        let clean = parentRelPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let urlStr = clean.isEmpty ? "\(Self.firestoreRoot):runQuery" : "\(Self.firestoreRoot)/\(clean):runQuery"
        var req = URLRequest(url: URL(string: urlStr)!)
        req.httpMethod = "POST"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: ["structuredQuery": structuredQuery])
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status),
              let rows = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            throw NSError(domain: "Firestore", code: status, userInfo: [NSLocalizedDescriptionKey: "Firestore runQuery (\(status))"])
        }
        return rows.compactMap { ($0["document"] as? [String: Any]).flatMap(FsDoc.init(json:)) }
    }

    // MARK: Firestore Typed Value Helpers

    /// One person's entry in a map field, as read.`uid`. The quotes are needed: without them
    /// Firestore refuses the whole write when the uid starts with a digit, as one in six does.
    private nonisolated static func fieldOf(_ map: String, _ uid: String) -> String { "\(map).`\(uid)`" }

    private static func fsDocName(_ relPath: String) -> String {
        let clean = relPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return "projects/\(firebaseProjectId)/databases/(default)/documents/\(clean)"
    }

    private nonisolated static func fsStr(_ s: String) -> [String: Any] { ["stringValue": s] }
    private nonisolated static func fsBool(_ b: Bool) -> [String: Any] { ["booleanValue": b] }
    private nonisolated static func fsInt(_ n: Int64) -> [String: Any] { ["integerValue": String(n)] }
    private nonisolated static func fsArray(_ items: [[String: Any]]) -> [String: Any] { ["arrayValue": ["values": items]] }
    private nonisolated static func fsMap(_ fields: [String: Any]) -> [String: Any] { ["mapValue": ["fields": fields]] }

    private static func fsWriteUpdate(
        relPath: String,
        fields: [String: Any],
        mask: [String]?,
        serverTimestamps: [String],
        preconditionExists: Bool?
    ) -> [String: Any] {
        var w: [String: Any] = [
            "update": ["name": fsDocName(relPath), "fields": fields],
        ]
        if let mask { w["updateMask"] = ["fieldPaths": mask] }
        if !serverTimestamps.isEmpty {
            w["updateTransforms"] = serverTimestamps.map { ["fieldPath": $0, "setToServerValue": "REQUEST_TIME"] }
        }
        if let exists = preconditionExists {
            w["currentDocument"] = ["exists": exists]
        }
        return w
    }

    nonisolated static func plainToFs(_ v: Any) -> [String: Any] {
        switch v {
        case is NSNull: return ["nullValue": NSNull()]
        // Not `as Bool` first: a number that is 1, such as the envelope's version, would pass for
        // true, and the server refuses the message.
        case let n as NSNumber:
            if CFGetTypeID(n) == CFBooleanGetTypeID() { return fsBool(n.boolValue) }
            if floor(n.doubleValue) == n.doubleValue { return fsInt(n.int64Value) }
            return ["doubleValue": n.doubleValue]
        case let s as String: return fsStr(s)
        case let a as [Any]: return fsArray(a.map(plainToFs))
        case let o as [String: Any]: return fsMap(o.mapValues(plainToFs))
        default: return ["nullValue": NSNull()]
        }
    }

    nonisolated static func fsToPlain(_ v: [String: Any]) -> Any {
        if let s = v["stringValue"] as? String { return s }
        if let b = v["booleanValue"] as? Bool { return b }
        if let s = v["integerValue"] as? String, let i = Int64(s) { return i }
        if let i = v["integerValue"] as? Int64 { return i }
        if let d = v["doubleValue"] as? Double { return d }
        if let m = v["mapValue"] as? [String: Any] {
            let fields = m["fields"] as? [String: [String: Any]] ?? [:]
            return fields.mapValues(fsToPlain)
        }
        if let a = v["arrayValue"] as? [String: Any] {
            let vals = a["values"] as? [[String: Any]] ?? []
            return vals.map(fsToPlain)
        }
        return NSNull()
    }

    private static func timestampMsFromVal(_ v: [String: Any]) -> Int64? {
        guard let ts = v["timestampValue"] as? String else { return nil }
        let f1 = ISO8601DateFormatter()
        f1.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f1.date(from: ts) { return Int64(d.timeIntervalSince1970 * 1000) }
        let f2 = ISO8601DateFormatter()
        f2.formatOptions = [.withInternetDateTime]
        return f2.date(from: ts).map { Int64($0.timeIntervalSince1970 * 1000) }
    }

    private static func trackToPlain(_ t: Song) -> [String: Any] { ChatWire.track(t) }

    private static func trackFromPlain(_ o: [String: Any]) -> Song? { ChatWire.track(from: o) }

    private static func trackFromFsMap(_ m: [String: [String: Any]]) -> Song? {
        let plain = m.mapValues(fsToPlain)
        return trackFromPlain(plain)
    }

    // MARK: Utilities & Keychain

    private static func chatId(_ a: String, _ b: String) -> String {
        a < b ? "\(a)_\(b)" : "\(b)_\(a)"
    }

    private static func normalizeFriendCode(_ raw: String) -> String? {
        let candidate = raw.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "/").last.map(String.init) ?? raw
        let cleaned = candidate.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        guard cleaned.count == 8 else { return nil }
        let valid = cleaned.allSatisfy { ("A"..."Z").contains($0) || ("2"..."9").contains($0) }
        guard valid else { return nil }
        let split = cleaned.index(cleaned.startIndex, offsetBy: 4)
        return "\(cleaned[..<split])-\(cleaned[split...])"
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private static func jpegDataUri(from data: Data) -> String {
        if let image = UIImage(data: data),
           let jpeg = image.jpegData(compressionQuality: 0.72) {
            return "data:image/jpeg;base64,\(jpeg.base64EncodedString())"
        }
        return "data:image/jpeg;base64,\(data.base64EncodedString())"
    }

    private static func makeDemoMomentDataUri() -> String {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 120, height: 120))
        let img = renderer.image { ctx in
            let colors = [UIColor(red: 0.11, green: 0.73, blue: 0.33, alpha: 1).cgColor,
                          UIColor(red: 0.10, green: 0.18, blue: 0.42, alpha: 1).cgColor] as CFArray
            if let grad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) {
                ctx.cgContext.drawLinearGradient(grad, start: .zero, end: CGPoint(x: 120, y: 120), options: [])
            }
        }
        let jpeg = img.jpegData(compressionQuality: 0.7) ?? Data()
        return "data:image/jpeg;base64,\(jpeg.base64EncodedString())"
    }

    private static func loadAuthSession() -> AuthSession? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: authKeychainKey,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
              let data = out as? Data else { return nil }
        return try? JSONDecoder().decode(AuthSession.self, from: data)
    }

    private static func saveAuthSession(_ session: AuthSession?) {
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: authKeychainKey,
        ]
        SecItemDelete(base as CFDictionary)
        guard let session, let data = try? JSONEncoder().encode(session) else { return }
        var add = base
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(add as CFDictionary, nil)
    }
}
