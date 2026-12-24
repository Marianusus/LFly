import Foundation
import Network
import UIKit
import WebKit

/// A PO token (proof of origin) session. YouTube treats a request carrying one as coming from
/// its own website, so a carrier that caps anonymous clients cannot stop a song after its first
/// megabyte. `stream` is bound to `visitor` and goes on the media url, `player` to the video.
struct PoTokenSession {
    let visitor: String
    let player: String
    let stream: String
}

/// Whether the current route is a mobile network, where the cap applies. Wi-Fi keeps the plain,
/// faster anonymous requests.
@MainActor
final class CellLink {
    static let shared = CellLink()

    private let monitor = NWPathMonitor()
    private var started = false
    private(set) var isCellular = false

    func start() {
        guard !started else { return }
        started = true
        monitor.pathUpdateHandler = { [weak self] path in
            Task { @MainActor in
                self?.isCellular = path.usesInterfaceType(.cellular)
            }
        }
        monitor.start(queue: .main)
    }
}

/// The hidden page that runs Google's BotGuard exactly as youtube.com does: it takes a challenge
/// from the Web Anti-Abuse service, runs the obfuscated virtual machine in a WKWebView, exchanges
/// its snapshot for an integrity token and mints PO tokens from it. Nothing is shown on screen.
@MainActor
final class PoTokenPage: NSObject {
    private static let origin = "https://www.youtube.com"
    private static let handler = "lflyPo"
    /// Public BotGuard request and API keys, the ones the YouTube page itself uses.
    private static let requestKey = "O43z0dpjhgX20SCx4KAo"
    private static let apiKey = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
    static let desktopUA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
    private static let initTimeout: TimeInterval = 30
    private static let mintTimeout: TimeInterval = 8

    private var webView: WKWebView
    private var initContinuation: CheckedContinuation<Void, Error>?
    private var mintContinuations: [String: CheckedContinuation<String, Error>] = [:]
    private var expiresAt: Date?
    private var broken = false

    private(set) var isReady = false
    var isExpired: Bool { broken || (expiresAt.map { $0 < Date() } ?? true) }

    /// A loaded page holding a valid integrity token.
    static func make() async throws -> PoTokenPage {
        let page = PoTokenPage()
        // Attached to the window (invisible) so WebKit never treats it as an occluded page and
        // throttles the VM's timers.
        page.attach()
        do {
            try await page.load()
            return page
        } catch {
            page.close()
            throw error
        }
    }

    private func attach() {
        let window = UIApplication.shared.connectedScenes
            .compactMap { ($0 as? UIWindowScene)?.keyWindow }
            .first
        window?.addSubview(webView)
        webView.isHidden = false
        webView.alpha = 0
        webView.isUserInteractionEnabled = false
    }

    private override init() {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        let content = WKUserContentController()
        configuration.userContentController = content
        webView = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        super.init()
        content.add(self, name: Self.handler)
        webView.isHidden = true
        webView.customUserAgent = Self.desktopUA
        webView.navigationDelegate = self
    }

    /// Mints a token for `identifier` (a visitor id for media urls, a video id for player calls).
    func mint(_ identifier: String) async throws -> String {
        guard isReady, !isExpired else { throw PoTokenError.notReady }
        return try await withThrowingTaskGroup(of: String.self) { group in
            group.addTask { [weak self] in
                guard let self else { throw PoTokenError.closed }
                return try await self.mintNow(identifier)
            }
            group.addTask { [weak self] in
                try await Task.sleep(nanoseconds: UInt64(Self.mintTimeout * 1_000_000_000))
                // The group waits for both tasks: a page that never answers has to be given up on,
                // or this would never return and the song would never start.
                await self?.failMint(identifier, PoTokenError.timeout)
                throw PoTokenError.timeout
            }
            guard let token = try await group.next() else { throw PoTokenError.timeout }
            group.cancelAll()
            return token
        }
    }

    func close() {
        webView.stopLoading()
        webView.configuration.userContentController.removeScriptMessageHandler(forName: Self.handler)
        webView.loadHTMLString("", baseURL: nil)
        webView.removeFromSuperview()
        if let continuation = initContinuation {
            initContinuation = nil
            continuation.resume(throwing: PoTokenError.closed)
        }
        for continuation in mintContinuations.values { continuation.resume(throwing: PoTokenError.closed) }
        mintContinuations.removeAll()
    }

    // MARK: - Initialization

    private func load() async throws {
        try await withThrowingTaskGroup(of: Void.self) { group in
            group.addTask { [weak self] in
                guard let self else { throw PoTokenError.closed }
                try await self.openPage()
            }
            group.addTask { [weak self] in
                try await Task.sleep(nanoseconds: UInt64(Self.initTimeout * 1_000_000_000))
                await self?.failInitialization(PoTokenError.timeout)
                throw PoTokenError.timeout
            }
            guard try await group.next() != nil else { throw PoTokenError.timeout }
            group.cancelAll()
        }
    }

    /// Loads the page, and returns once it holds an integrity token ([exchangeToken]).
    private func openPage() async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            initContinuation = continuation
            webView.loadHTMLString(Self.html, baseURL: URL(string: Self.origin))
        }
    }

    /// Called by the page once its DOM is ready: fetch a challenge and run the VM against it.
    private func runChallenge() async {
        do {
            let raw = try await Self.post(Self.origin + "/api/jnn/v1/Create", body: "[\"\(Self.requestKey)\"]")
            var challenge = try Self.parseChallenge(raw)
            if (challenge["interpreterJavascript"] as? String ?? "").isEmpty {
                if let url = challenge["interpreterUrl"] as? String {
                    challenge["interpreterJavascript"] = try await Self.fetchText(url)
                }
            }
            let data = try JSONSerialization.data(withJSONObject: challenge)
            let json = String(decoding: data, as: UTF8.self)
            try await js("startBotguard(\(json))")
        } catch {
            failInitialization(error)
        }
    }

    /// Called by the page with the BotGuard snapshot: exchange it for an integrity token.
    private func exchangeToken(snapshot: String) async {
        do {
            let body = try JSONSerialization.data(withJSONObject: [Self.requestKey, snapshot])
            let raw = try await Self.post(
                Self.origin + "/api/jnn/v1/GenerateIT",
                body: String(decoding: body, as: UTF8.self)
            )
            let (bytes, lifetime) = try Self.parseIntegrityToken(raw)
            _ = try await js("setIntegrityToken(\(Self.uint8(bytes)))")
            expiresAt = Date().addingTimeInterval(max(lifetime - 600, 60))
            isReady = true
            if let continuation = initContinuation {
                initContinuation = nil
                continuation.resume()
            }
        } catch {
            failInitialization(error)
        }
    }

    private func failInitialization(_ error: Error) {
        broken = true
        if let continuation = initContinuation {
            initContinuation = nil
            continuation.resume(throwing: error)
        }
        for continuation in mintContinuations.values { continuation.resume(throwing: error) }
        mintContinuations.removeAll()
    }

    // MARK: - Minting

    private func mintNow(_ identifier: String) async throws -> String {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<String, Error>) in
            mintContinuations[identifier] = continuation
            let bytes = Array(identifier.utf8)
            let script = "mintToken(\(Self.quoted(identifier)), \(Self.uint8(bytes)))"
            webView.evaluateJavaScript(script) { [weak self] _, error in
                guard let error else { return }
                Task { @MainActor in self?.failMint(identifier, error) }
            }
        }
    }

    private func failMint(_ identifier: String, _ error: Error) {
        broken = true
        mintContinuations.removeValue(forKey: identifier)?.resume(throwing: error)
    }

    // MARK: - Helpers

    @discardableResult
    private func js(_ script: String) async throws -> Any? {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Any?, Error>) in
            webView.evaluateJavaScript(script) { value, error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume(returning: value) }
            }
        }
    }

    private static func post(_ url: String, body: String) async throws -> String {
        var request = URLRequest(url: URL(string: url)!)
        request.httpMethod = "POST"
        request.httpBody = Data(body.utf8)
        request.setValue("application/json+protobuf", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(apiKey, forHTTPHeaderField: "x-goog-api-key")
        request.setValue("grpc-web-javascript/0.1", forHTTPHeaderField: "x-user-agent")
        request.setValue(desktopUA, forHTTPHeaderField: "User-Agent")
        request.setValue(origin, forHTTPHeaderField: "Origin")
        request.setValue(origin + "/", forHTTPHeaderField: "Referer")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else {
            throw PoTokenError.service("HTTP \((response as? HTTPURLResponse)?.statusCode ?? 0)")
        }
        guard let text = String(data: data, encoding: .utf8), !text.isEmpty else {
            throw PoTokenError.service("empty answer")
        }
        return text
    }

    private static func fetchText(_ path: String) async throws -> String {
        let address = path.hasPrefix("//") ? "https:\(path)" : (path.hasPrefix("/") ? origin + path : path)
        var request = URLRequest(url: URL(string: address)!)
        request.setValue(desktopUA, forHTTPHeaderField: "User-Agent")
        request.setValue(origin + "/", forHTTPHeaderField: "Referer")
        let (data, _) = try await URLSession.shared.data(for: request)
        guard let text = String(data: data, encoding: .utf8), !text.isEmpty else {
            throw PoTokenError.service("no interpreter")
        }
        return text
    }

    /// The Create answer, cleartext (`[[challenge]]`) or scrambled (`[null, "<base64>"]`).
    private static func parseChallenge(_ raw: String) throws -> [String: Any] {
        guard let root = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [Any] else {
            throw PoTokenError.service("bad challenge")
        }
        let challenge: [Any]
        if root.count > 1, let scrambled = root[1] as? String {
            let plain = try descramble(scrambled)
            guard let array = try JSONSerialization.jsonObject(with: plain) as? [Any] else {
                throw PoTokenError.service("bad scrambled challenge")
            }
            challenge = array
        } else if let array = root.first as? [Any] {
            challenge = array
        } else {
            throw PoTokenError.service("bad challenge shape")
        }

        func text(_ index: Int) -> String? { challenge.count > index ? challenge[index] as? String : nil }
        let interpreter = (challenge.count > 1 ? challenge[1] as? [Any] : nil)?
            .compactMap { $0 as? String }
            .max { $0.count < $1.count } ?? ""
        let url = (challenge.count > 2 ? challenge[2] as? [Any] : nil)?
            .compactMap { ($0 as? String).flatMap { $0.hasPrefix("//") || $0.hasPrefix("https") ? $0 : nil } }
            .first
        guard let program = text(4), let globalName = text(5) else {
            throw PoTokenError.service("challenge without program")
        }
        return [
            "messageId": text(0) ?? "",
            "interpreterJavascript": interpreter,
            "interpreterUrl": url ?? "",
            "interpreterHash": text(3) ?? "",
            "program": program,
            "globalName": globalName,
            "clientExperimentsStateBlob": text(7) ?? "",
        ]
    }

    private static func parseIntegrityToken(_ raw: String) throws -> ([UInt8], Double) {
        guard let root = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [Any],
              let token = root.first as? String else {
            throw PoTokenError.service("bad integrity token")
        }
        let lifetime = (root.count > 1 ? root[1] as? NSNumber : nil)?.doubleValue ?? 3600
        return (try base64Url(token), lifetime)
    }

    private static func descramble(_ scrambled: String) throws -> Data {
        let shifted = try base64Url(scrambled).map { UInt8(truncatingIfNeeded: Int($0) + 97) }
        return Data(shifted)
    }

    private static func base64Url(_ value: String) throws -> [UInt8] {
        var text = value.replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
            .replacingOccurrences(of: ".", with: "=")
        while text.count % 4 != 0 { text += "=" }
        guard let data = Data(base64Encoded: text) else { throw PoTokenError.service("bad base64") }
        return Array(data)
    }

    private static func uint8(_ bytes: [UInt8]) -> String {
        "new Uint8Array([\(bytes.map { String($0) }.joined(separator: ","))])"
    }

    private static func quoted(_ value: String) -> String {
        let data = try? JSONSerialization.data(withJSONObject: [value])
        let text = data.map { String(decoding: $0, as: UTF8.self) } ?? "[\"\"]"
        return String(text.dropFirst().dropLast())
    }

    /// The page: BotGuard helpers plus the mint, nothing else.
    private static let html = #"""
    <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title></title><script>
    "use strict";
    var vm = null, program = null, vmFunctions = {}, webPoSignalOutput = [], integrityToken = null;
    function describe(error) { return error && error.stack ? String(error) + "\n" + error.stack : String(error); }
    function loadBotGuard(challengeData) {
      vm = window[challengeData.globalName];
      program = challengeData.program;
      vmFunctions = {};
      if (!vm) throw new Error("[BotGuard] VM not found");
      if (!vm.a) throw new Error("[BotGuard] VM has no program entry");
      var callback = function (asyncSnapshot, shutdown, passEvent, checkCamera) {
        vmFunctions = { asyncSnapshot: asyncSnapshot, shutdown: shutdown, passEvent: passEvent, checkCamera: checkCamera };
      };
      vm.a(program, callback, true, undefined, function () {}, [[], []], undefined, false, undefined);
      return new Promise(function (resolve, reject) {
        var tries = 0;
        var timer = setInterval(function () {
          if (vmFunctions.asyncSnapshot) { clearInterval(timer); resolve(); return; }
          if (++tries > 10000) { clearInterval(timer); reject(new Error("no snapshot function")); }
        }, 1);
      });
    }
    function snapshot(args) {
      return new Promise(function (resolve, reject) {
        if (!vmFunctions.asyncSnapshot) return reject(new Error("no snapshot function"));
        vmFunctions.asyncSnapshot(function (response) { resolve(response) },
          [args.contentBinding, args.signedTimestamp, args.webPoSignalOutput, args.skipPrivacyBuffer]);
      });
    }
    function runBotGuard(challengeData) {
      var interpreter = challengeData.interpreterJavascript;
      if (!interpreter) throw new Error("no interpreter");
      new Function(interpreter)();
      webPoSignalOutput = [];
      return loadBotGuard(challengeData)
        .then(function () { return snapshot({ webPoSignalOutput: webPoSignalOutput }) })
        .then(function (response) { return { webPoSignalOutput: webPoSignalOutput, botguardResponse: response }; });
    }
    function startBotguard(challengeData) {
      runBotGuard(challengeData).then(function (result) {
        webPoSignalOutput = result.webPoSignalOutput;
        window.webkit.messageHandlers.lflyPo.postMessage({ kind: "snapshot", value: result.botguardResponse });
      }, function (error) {
        window.webkit.messageHandlers.lflyPo.postMessage({ kind: "error", id: "", value: describe(error) });
      });
    }
    function mintToken(identifier, bytes) {
      try {
        var getMinter = webPoSignalOutput[0];
        if (!getMinter) throw new Error("PMD:Undefined");
        Promise.resolve(getMinter(integrityToken)).then(function (mintCallback) {
          if (typeof mintCallback !== "function") throw new Error("APF:Failed");
          return Promise.resolve(mintCallback(bytes));
        }).then(function (result) {
          if (!result) throw new Error("YNJ:Undefined");
          if (!(result instanceof Uint8Array)) throw new Error("ODM:Invalid");
          window.webkit.messageHandlers.lflyPo.postMessage({ kind: "minted", id: identifier, value: Array.prototype.join.call(result, ",") });
        }).catch(function (error) {
          window.webkit.messageHandlers.lflyPo.postMessage({ kind: "error", id: identifier, value: describe(error) });
        });
      } catch (error) {
        window.webkit.messageHandlers.lflyPo.postMessage({ kind: "error", id: identifier, value: describe(error) });
      }
    }
    function setIntegrityToken(bytes) { integrityToken = bytes; }
    </script></head><body>
    <script>window.webkit.messageHandlers.lflyPo.postMessage({ kind: "ready", id: "", value: "" });</script>
    </body></html>
    """#
}

extension PoTokenPage: WKScriptMessageHandler, WKNavigationDelegate {
    nonisolated func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any] else { return }
        let kind = body["kind"] as? String ?? ""
        let id = body["id"] as? String ?? ""
        let value = body["value"] as? String ?? ""
        Task { @MainActor [weak self] in
            guard let self else { return }
            switch kind {
            case "ready": await self.runChallenge()
            case "snapshot": await self.exchangeToken(snapshot: value)
            case "minted": self.completeMint(id, value)
            case "error":
                let error = PoTokenError.service(value)
                if !id.isEmpty { self.failMint(id, error) } else { self.failInitialization(error) }
            default: break
            }
        }
    }

    nonisolated func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {}

    private func completeMint(_ identifier: String, _ rawBytes: String) {
        guard let continuation = mintContinuations.removeValue(forKey: identifier) else { return }
        let bytes = rawBytes.split(separator: ",").compactMap { UInt8($0.trimmingCharacters(in: .whitespaces)) }
        guard !bytes.isEmpty else {
            continuation.resume(throwing: PoTokenError.service("empty token"))
            return
        }
        continuation.resume(returning: Data(bytes).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .trimmingCharacters(in: CharacterSet(charactersIn: "=")))
    }
}

enum PoTokenError: LocalizedError {
    case notReady, closed, timeout
    case service(String)

    var errorDescription: String? {
        switch self {
        case .notReady: "generator not ready"
        case .closed: "generator closed"
        case .timeout: "BotGuard timed out"
        case .service(let reason): "BotGuard: \(reason)"
        }
    }
}

/// One generator at a time: creates it on demand, mints against a fresh visitor, caches player
/// tokens per video and throws everything away when Google's announced lifetime runs out or
/// something breaks. Without WebKit, or when BotGuard keeps failing, callers get `nil` and the
/// player stays on the anonymous clients.
@MainActor
final class PoTokenProvider {
    static let shared = PoTokenProvider()

    private static let visitorURL = "https://www.youtube.com/sw.js_data"
    private static let desktopUA = PoTokenPage.desktopUA
    private static let retryGap: TimeInterval = 30 * 60
    private static let maxFailures = 3

    private var page: PoTokenPage?
    private var visitor: String?
    private var streamToken: String?
    private var generation = 0
    private var cache: [String: (token: String, generation: Int)] = [:]
    private var failures = 0
    private var retryAfter = Date.distantPast
    private var locked = false
    private var waiting: [CheckedContinuation<Void, Never>] = []

    /// Hands the core a session when the route is mobile, and none otherwise: on Wi-Fi the plain
    /// anonymous requests stay the first choice.
    func install(on core: Core, songId: String) async {
        let link = CellLink.shared
        link.start()
        guard link.isCellular, songId.hasPrefix("yt_"),
              let session = await tokens(for: String(songId.dropFirst(3))) else {
            core.clearPoSession()
            return
        }
        core.setPoSession(
            visitor: session.visitor,
            playerToken: session.player,
            streamToken: session.stream
        )
    }

    func tokens(for videoId: String) async -> PoTokenSession? {
        CellLink.shared.start()
        if failures >= Self.maxFailures, Date() < retryAfter { return nil }

        await acquire()
        defer { release() }

        do {
            let (page, visitor, stream) = try await ready()
            let player: String
            if let cached = cache[videoId], cached.generation == generation {
                player = cached.token
            } else {
                player = try await page.mint(videoId)
                cache[videoId] = (player, generation)
            }
            failures = 0
            return PoTokenSession(visitor: visitor, player: player, stream: stream)
        } catch {
            await discard()
            failures += 1
            if failures >= Self.maxFailures {
                retryAfter = Date().addingTimeInterval(Self.retryGap)
                NSLog("LFly: BotGuard keeps failing, pausing PO tokens for 30 minutes")
            } else {
                NSLog("LFly: PO token unavailable: \(error.localizedDescription)")
            }
            return nil
        }
    }

    /// Throws the current visitor away (YouTube refused it, the next call mints another).
    func invalidate() async {
        await acquire()
        defer { release() }
        await discard()
    }

    private func ready() async throws -> (PoTokenPage, String, String) {
        if let page, !page.isExpired, let visitor, let streamToken {
            return (page, visitor, streamToken)
        }
        await discard()

        guard let freshVisitor = try await fetchVisitor() else {
            throw PoTokenError.service("no visitor id")
        }
        let freshPage = try await PoTokenPage.make()
        do {
            // YouTube expects this token first, before any player token of the same visitor.
            let first = try await freshPage.mint(freshVisitor)
            generation += 1
            page = freshPage
            visitor = freshVisitor
            streamToken = first
            cache.removeAll()
            return (freshPage, freshVisitor, first)
        } catch {
            freshPage.close()
            throw error
        }
    }

    private func discard() async {
        guard let old = page else { return }
        page = nil
        visitor = nil
        streamToken = nil
        cache.removeAll()
        old.close()
    }

    private func fetchVisitor() async throws -> String? {
        var request = URLRequest(url: URL(string: Self.visitorURL)!)
        request.setValue(Self.desktopUA, forHTTPHeaderField: "User-Agent")
        let (data, _) = try await URLSession.shared.data(for: request)
        let body = String(decoding: data, as: UTF8.self)
        guard let range = body.range(of: "\"Cg[A-Za-z0-9%_+=-]{20,}\"", options: .regularExpression) else { return nil }
        return String(body[range].dropFirst().dropLast())
    }

    private func acquire() async {
        if !locked { locked = true; return }
        await withCheckedContinuation { waiting.append($0) }
    }

    private func release() {
        if waiting.isEmpty { locked = false } else { waiting.removeFirst().resume() }
    }
}
