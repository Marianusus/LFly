import CryptoKit
import Foundation
import Security

/// End-to-end encryption for LFly chat (wire format v1, byte-identical to
/// `desktop/crates/lfly-core/src/social/e2e.rs` and Android `E2eCodec.kt`).
enum E2eCodec {
    static let version: UInt32 = 1
    private static let aadPrefix = Data("lfly-e2e-v1".utf8)
    private static let wrapInfo = Data("lfly-wrap-v1".utf8)
    private static let sigPrefix = Data("lfly-sig-v1".utf8)

    struct DevicePublic: Codable, Equatable, Hashable {
        let x25519: String
        let ed25519: String

        var isValid: Bool {
            guard let xData = Data(base64Encoded: x25519), xData.count == 32,
                  let eData = Data(base64Encoded: ed25519), eData.count == 32 else {
                return false
            }
            guard let xPub = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: xData),
                  let _ = try? Curve25519.Signing.PublicKey(rawRepresentation: eData) else {
                return false
            }
            // Reject small-order X25519 points (all-zero shared secret) and all-zero Ed25519 keys.
            guard eData.contains(where: { $0 != 0 }) else { return false }
            let probe = try! Curve25519.KeyAgreement.PrivateKey(rawRepresentation: Data(repeating: 0x42, count: 32))
            guard let shared = try? probe.sharedSecretFromKeyAgreement(with: xPub) else { return false }
            return shared.withUnsafeBytes { $0.contains(where: { $0 != 0 }) }
        }
    }

    final class DeviceKeys {
        let x: Curve25519.KeyAgreement.PrivateKey
        let sign: Curve25519.Signing.PrivateKey

        init() {
            self.x = Curve25519.KeyAgreement.PrivateKey()
            self.sign = Curve25519.Signing.PrivateKey()
        }

        init(xBytes: Data, signBytes: Data) throws {
            guard xBytes.count == 32, signBytes.count == 32 else {
                throw E2eError.badEncoding
            }
            self.x = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: xBytes)
            self.sign = try Curve25519.Signing.PrivateKey(rawRepresentation: signBytes)
        }

        /// 64 bytes: X25519 private (32) || Ed25519 seed (32).
        var rawBytes64: Data {
            var out = Data(capacity: 64)
            out.append(x.rawRepresentation)
            out.append(sign.rawRepresentation)
            return out
        }

        var publicKeys: DevicePublic {
            DevicePublic(
                x25519: x.publicKey.rawRepresentation.base64EncodedString(),
                ed25519: sign.publicKey.rawRepresentation.base64EncodedString()
            )
        }
    }

    struct Envelope: Codable, Equatable {
        let v: UInt32
        let dev: String
        let epk: String
        let n: String
        let ct: String
        let keys: [String: String]
        let sig: String
    }

    enum E2eError: Error, Equatable {
        case badEncoding
        case notForThisDevice
        case badSignature
        case decrypt
        case unsupportedVersion
    }

    static func messageContext(chatId: String, from: String, messageId: String) -> String {
        "lfly-msg|\(chatId)|\(from)|\(messageId)"
    }

    static func seal(
        ctx: String,
        senderDev: String,
        senderKeys: DeviceKeys,
        recipients: [(String, DevicePublic)],
        plaintext: Data
    ) throws -> Envelope {
        var k = Data(count: 32)
        var n = Data(count: 12)
        var eph = Data(count: 32)
        let r1 = k.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!) }
        let r2 = n.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 12, $0.baseAddress!) }
        let r3 = eph.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!) }
        guard r1 == errSecSuccess, r2 == errSecSuccess, r3 == errSecSuccess else {
            throw E2eError.decrypt
        }
        return try sealWith(
            ctx: ctx,
            senderDev: senderDev,
            senderKeys: senderKeys,
            recipients: recipients,
            plaintext: plaintext,
            k: k,
            n: n,
            ephBytes: eph
        )
    }

    private static func sealWith(
        ctx: String,
        senderDev: String,
        senderKeys: DeviceKeys,
        recipients: [(String, DevicePublic)],
        plaintext: Data,
        k: Data,
        n: Data,
        ephBytes: Data
    ) throws -> Envelope {
        let eph = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: ephBytes)
        let epk = eph.publicKey.rawRepresentation
        let hdr = header(ctx: ctx, dev: senderDev, epk: epk, n: n)
        var aad = aadPrefix
        aad.append(hdr)

        let contentBox = try AES.GCM.seal(
            plaintext,
            using: SymmetricKey(data: k),
            nonce: try AES.GCM.Nonce(data: n),
            authenticating: aad
        )
        var ct = Data(capacity: contentBox.ciphertext.count + 16)
        ct.append(contentBox.ciphertext)
        ct.append(contentBox.tag)

        let zeroNonce = try AES.GCM.Nonce(data: Data(repeating: 0, count: 12))
        var wrapped: [String: Data] = [:]
        for (dev, pub) in recipients {
            if wrapped[dev] != nil { throw E2eError.badEncoding }
            let xBytes = try b32(pub.x25519)
            let wk = try wrapKey(ephOrMine: eph, their: xBytes, epk: epk, recipientDev: dev, recipientX: xBytes)
            let wBox = try AES.GCM.seal(k, using: wk, nonce: zeroNonce)
            var w = Data(capacity: wBox.ciphertext.count + 16)
            w.append(wBox.ciphertext)
            w.append(wBox.tag)
            wrapped[dev] = w
        }

        let transcript = sigMessage(header: hdr, ct: ct, keys: wrapped)
        let sig = try senderKeys.sign.signature(for: transcript)

        return Envelope(
            v: version,
            dev: senderDev,
            epk: epk.base64EncodedString(),
            n: n.base64EncodedString(),
            ct: ct.base64EncodedString(),
            keys: wrapped.mapValues { $0.base64EncodedString() },
            sig: sig.base64EncodedString()
        )
    }

    static func open(
        ctx: String,
        myDev: String,
        myKeys: DeviceKeys,
        senderEd25519Pub: String,
        envelope: Envelope
    ) throws -> Data {
        guard envelope.v == version else { throw E2eError.unsupportedVersion }
        let epk = try b32(envelope.epk)
        guard let n = Data(base64Encoded: envelope.n), n.count == 12,
              let ct = Data(base64Encoded: envelope.ct), ct.count >= 16,
              let sig = Data(base64Encoded: envelope.sig), sig.count == 64 else {
            throw E2eError.badEncoding
        }

        var wrapped: [String: Data] = [:]
        for (dev, b64) in envelope.keys {
            guard let w = Data(base64Encoded: b64) else { throw E2eError.badEncoding }
            wrapped[dev] = w
        }

        let vkBytes = try b32(senderEd25519Pub)
        guard let vk = try? Curve25519.Signing.PublicKey(rawRepresentation: vkBytes) else {
            throw E2eError.badEncoding
        }
        let hdr = header(ctx: ctx, dev: envelope.dev, epk: epk, n: n)
        let transcript = sigMessage(header: hdr, ct: ct, keys: wrapped)
        guard vk.isValidSignature(sig, for: transcript) else {
            throw E2eError.badSignature
        }

        guard let w = wrapped[myDev] else { throw E2eError.notForThisDevice }
        guard w.count >= 16 else { throw E2eError.decrypt }

        let myX = myKeys.x.publicKey.rawRepresentation
        let wk = try wrapKey(ephOrMine: myKeys.x, their: epk, epk: epk, recipientDev: myDev, recipientX: myX)

        let zeroNonce = try AES.GCM.Nonce(data: Data(repeating: 0, count: 12))
        let wSealed = try AES.GCM.SealedBox(
            nonce: zeroNonce,
            ciphertext: w.dropLast(16),
            tag: w.suffix(16)
        )
        let k: Data
        do {
            k = try AES.GCM.open(wSealed, using: wk)
        } catch {
            throw E2eError.decrypt
        }

        var aad = aadPrefix
        aad.append(hdr)
        let ctSealed = try AES.GCM.SealedBox(
            nonce: try AES.GCM.Nonce(data: n),
            ciphertext: ct.dropLast(16),
            tag: ct.suffix(16)
        )
        do {
            return try AES.GCM.open(ctSealed, using: SymmetricKey(data: k), authenticating: aad)
        } catch {
            throw E2eError.decrypt
        }
    }

    static func safetyCode(mine: [DevicePublic], theirs: [DevicePublic]) -> String {
        safetyCode(devices: mine + theirs)
    }

    static func safetyCode(devices: [DevicePublic]) -> String {
        var entries: [Data] = devices.map { d in
            var entry = Data()
            appendLengthPrefixed(&entry, Data(d.x25519.utf8))
            appendLengthPrefixed(&entry, Data(d.ed25519.utf8))
            return entry
        }
        entries.sort { $0.lexicographicallyPrecedes($1) }
        var deduped: [Data] = []
        for e in entries where deduped.last != e {
            deduped.append(e)
        }
        var buf = Data()
        for e in deduped {
            appendLengthPrefixed(&buf, e)
        }
        let digest = Data(SHA256.hash(data: buf))
        let digits = u128Mod10Pow24(digest.prefix(16))
        return stride(from: 0, to: 24, by: 4).map { i in
            let start = digits.index(digits.startIndex, offsetBy: i)
            let end = digits.index(start, offsetBy: 4)
            return String(digits[start..<end])
        }.joined(separator: " ")
    }

    // MARK: Keychain

    static func loadOrCreateDevice(uid: String) -> (deviceId: String, keys: DeviceKeys)? {
        let account = "org.sonora.lfly.e2e.\(uid)"
        if let existing = keychainGet(account: account) {
            let parts = existing.split(separator: ":", maxSplits: 1).map(String.init)
            if parts.count == 2,
               let raw = Data(base64Encoded: parts[1]),
               raw.count == 64,
               let keys = try? DeviceKeys(xBytes: raw.prefix(32), signBytes: raw.suffix(32)) {
                return (parts[0], keys)
            }
            // Key exists but couldn't be parsed: do not silently overwrite!
            return nil
        }
        let deviceId = "ios-\(UUID().uuidString.lowercased())"
        let keys = DeviceKeys()
        let encoded = "\(deviceId):\(keys.rawBytes64.base64EncodedString())"
        guard keychainSet(account: account, value: encoded) else { return nil }
        return (deviceId, keys)
    }

    private static func keychainGet(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
              let data = out as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    private static func keychainSet(account: String, value: String) -> Bool {
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = Data(value.utf8)
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }

    // MARK: Binary Framing Helpers

    private static func b32(_ s: String) throws -> Data {
        guard let d = Data(base64Encoded: s), d.count == 32 else {
            throw E2eError.badEncoding
        }
        return d
    }

    private static func appendLengthPrefixed(_ out: inout Data, _ bytes: Data) {
        var len = UInt32(bytes.count).bigEndian
        withUnsafeBytes(of: &len) { out.append(contentsOf: $0) }
        out.append(bytes)
    }

    private static func header(ctx: String, dev: String, epk: Data, n: Data) -> Data {
        var h = Data()
        appendLengthPrefixed(&h, Data(ctx.utf8))
        appendLengthPrefixed(&h, Data(dev.utf8))
        h.append(epk)
        h.append(n)
        return h
    }

    private static func wrapKey(
        ephOrMine: Curve25519.KeyAgreement.PrivateKey,
        their: Data,
        epk: Data,
        recipientDev: String,
        recipientX: Data
    ) throws -> SymmetricKey {
        guard let theirPub = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: their),
              let shared = try? ephOrMine.sharedSecretFromKeyAgreement(with: theirPub) else {
            throw E2eError.badEncoding
        }
        let nonZero = shared.withUnsafeBytes { $0.contains(where: { $0 != 0 }) }
        guard nonZero else { throw E2eError.badEncoding }
        var info = wrapInfo
        appendLengthPrefixed(&info, Data(recipientDev.utf8))
        info.append(recipientX)
        return shared.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: epk,
            sharedInfo: info,
            outputByteCount: 32
        )
    }

    private static func sigMessage(header: Data, ct: Data, keys: [String: Data]) -> Data {
        var m = sigPrefix
        m.append(header)
        appendLengthPrefixed(&m, ct)
        var count = UInt32(keys.count).bigEndian
        withUnsafeBytes(of: &count) { m.append(contentsOf: $0) }
        for dev in keys.keys.sorted(by: { $0.utf8.lexicographicallyPrecedes($1.utf8) }) {
            appendLengthPrefixed(&m, Data(dev.utf8))
            appendLengthPrefixed(&m, keys[dev]!)
        }
        return m
    }

    private static func u128Mod10Pow24(_ bytes16: Data) -> String {
        let base: UInt64 = 100_000_000
        var limbs: [UInt64] = [0, 0, 0] // base 10^8, total capacity 10^24
        for byte in bytes16 {
            var carry = UInt64(byte)
            for i in 0..<3 {
                let cur = limbs[i] * 256 + carry
                limbs[i] = cur % base
                carry = cur / base
            }
        }
        return String(format: "%08llu%08llu%08llu", limbs[2], limbs[1], limbs[0])
    }

    // MARK: Self-Test (Cross-Platform Vector + Adversarial Checks)

    static func runSelfTest() -> Bool {
        do {
            // 1. Cross-platform deterministic vector from Rust `e2e.rs` / Android `E2eCodecTest`.
            let a = try DeviceKeys(
                xBytes: Data(repeating: 1, count: 32),
                signBytes: Data(repeating: 101, count: 32)
            )
            let b = try DeviceKeys(
                xBytes: Data(repeating: 2, count: 32),
                signBytes: Data(repeating: 102, count: 32)
            )
            let vectorEnv = try sealWith(
                ctx: "uidA_uidB",
                senderDev: "devA",
                senderKeys: a,
                recipients: [("devB", b.publicKeys), ("devA", a.publicKeys)],
                plaintext: Data("ciao 👋".utf8),
                k: Data(repeating: 7, count: 32),
                n: Data(repeating: 9, count: 12),
                ephBytes: Data(repeating: 3, count: 32)
            )
            let vectorCt = "ROzl+54AXvArkxj9gVFxoW1omC4Hnr6k1w=="
            let vectorWrap = "mdQgvlInH4kx/rBKyZhFClGnmHOKlD9EC0gFqsaoWPOQOwuc00WXc+07AttkumD7"
            let vectorSig = "kWe8OQzLOASRqgMuaCgTVmruQ/2wsnx8SJHmNnPzdbItQM/9TL+2eL5eGTcjGR90+GkyFDr3Y++NDkrZQmv8Bg=="
            guard vectorEnv.ct == vectorCt else {
                print("[E2E] ct mismatch: \(vectorEnv.ct)")
                return false
            }
            guard vectorEnv.keys["devB"] == vectorWrap else {
                print("[E2E] wrap mismatch: \(vectorEnv.keys["devB"] ?? "nil")")
                return false
            }
            // Verify Rust `e2e.rs` exact vector (including deterministic Ed25519 signature) opens cleanly in Swift.
            let rustVector = Envelope(
                v: 1,
                dev: "devA",
                epk: vectorEnv.epk,
                n: vectorEnv.n,
                ct: vectorCt,
                keys: vectorEnv.keys,
                sig: vectorSig
            )
            let openedRust = try open(
                ctx: "uidA_uidB",
                myDev: "devB",
                myKeys: b,
                senderEd25519Pub: a.publicKeys.ed25519,
                envelope: rustVector
            )
            guard String(data: openedRust, encoding: .utf8) == "ciao 👋" else {
                print("[E2E] open rust vector mismatch")
                return false
            }
            let openedVec = try open(
                ctx: "uidA_uidB",
                myDev: "devB",
                myKeys: b,
                senderEd25519Pub: a.publicKeys.ed25519,
                envelope: vectorEnv
            )
            guard String(data: openedVec, encoding: .utf8) == "ciao 👋" else {
                print("[E2E] open swift vector mismatch")
                return false
            }

            let sc1 = safetyCode(mine: [a.publicKeys], theirs: [b.publicKeys])
            let sc2 = safetyCode(mine: [b.publicKeys], theirs: [a.publicKeys])
            guard sc1 == "6532 9871 9891 4121 1705 8283", sc1 == sc2 else {
                print("[E2E] safety code mismatch: \(sc1) vs \(sc2)")
                return false
            }

            // 2. Random multi-device roundtrip + tamper + context + recipient checks.
            let alice = DeviceKeys()
            let bob = DeviceKeys()
            let eve = DeviceKeys()
            let env = try seal(
                ctx: messageContext(chatId: "a_b", from: "a", messageId: "m1"),
                senderDev: "a1",
                senderKeys: alice,
                recipients: [("a1", alice.publicKeys), ("b1", bob.publicKeys)],
                plaintext: Data("hello lfly".utf8)
            )
            let decrypted = try open(
                ctx: messageContext(chatId: "a_b", from: "a", messageId: "m1"),
                myDev: "b1",
                myKeys: bob,
                senderEd25519Pub: alice.publicKeys.ed25519,
                envelope: env
            )
            guard String(data: decrypted, encoding: .utf8) == "hello lfly" else { return false }

            // Tampered ciphertext rejected.
            let tampered = Envelope(
                v: env.v, dev: env.dev, epk: env.epk, n: env.n,
                ct: Data("tampered-ciphertext!".utf8).base64EncodedString(),
                keys: env.keys, sig: env.sig
            )
            do {
                _ = try open(
                    ctx: messageContext(chatId: "a_b", from: "a", messageId: "m1"),
                    myDev: "b1",
                    myKeys: bob,
                    senderEd25519Pub: alice.publicKeys.ed25519,
                    envelope: tampered
                )
                return false
            } catch E2eError.badSignature {}

            // Wrong context rejected.
            do {
                _ = try open(
                    ctx: "other",
                    myDev: "b1",
                    myKeys: bob,
                    senderEd25519Pub: alice.publicKeys.ed25519,
                    envelope: env
                )
                return false
            } catch E2eError.badSignature {}

            // Wrong device rejected.
            do {
                _ = try open(
                    ctx: messageContext(chatId: "a_b", from: "a", messageId: "m1"),
                    myDev: "e1",
                    myKeys: eve,
                    senderEd25519Pub: alice.publicKeys.ed25519,
                    envelope: env
                )
                return false
            } catch E2eError.notForThisDevice {}

            return true
        } catch {
            return false
        }
    }
}
