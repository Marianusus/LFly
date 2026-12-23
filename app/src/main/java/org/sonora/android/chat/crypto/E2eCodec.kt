package org.sonora.android.chat.crypto

import android.util.Base64 as AndroidBase64
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for LFly chat, wire format v1.
 * Byte-identical to desktop `lfly-core/src/social/e2e.rs` (see the shared test vector).
 */
object E2eCodec {
    const val VERSION = 1
    private val AAD = "lfly-e2e-v1".toByteArray()
    private val WRAP_INFO = "lfly-wrap-v1".toByteArray()
    private val SIG_PREFIX = "lfly-sig-v1".toByteArray()
    private val random = SecureRandom()

    /** Base64 hook so unit tests (no Android framework) can swap in java.util.Base64. */
    internal var b64Encode: (ByteArray) -> String = { AndroidBase64.encodeToString(it, AndroidBase64.NO_WRAP) }
    internal var b64Decode: (String) -> ByteArray = { AndroidBase64.decode(it, AndroidBase64.NO_WRAP) }

    class DeviceKeys(val x: ByteArray, val sign: ByteArray) {
        init { require(x.size == 32 && sign.size == 32) }
        fun toBytes(): ByteArray = x + sign
        fun public(): DevicePublic = DevicePublic(
            x25519 = b64Encode(X25519PrivateKeyParameters(x, 0).generatePublicKey().encoded),
            ed25519 = b64Encode(Ed25519PrivateKeyParameters(sign, 0).generatePublicKey().encoded),
        )
        companion object {
            fun generate(): DeviceKeys = DeviceKeys(ByteArray(32).also(random::nextBytes), ByteArray(32).also(random::nextBytes))
            fun fromBytes(b: ByteArray): DeviceKeys {
                require(b.size == 64)
                return DeviceKeys(b.copyOfRange(0, 32), b.copyOfRange(32, 64))
            }
        }
    }

    data class DevicePublic(val x25519: String, val ed25519: String)

    data class Envelope(
        val v: Int,
        val dev: String,
        val epk: String,
        val n: String,
        val ct: String,
        val keys: Map<String, String>,
        val sig: String,
    ) {
        fun toMap(): Map<String, Any> = mapOf(
            "v" to v.toLong(), "dev" to dev, "epk" to epk, "n" to n, "ct" to ct, "keys" to keys, "sig" to sig,
        )
        companion object {
            fun fromMap(m: Map<*, *>): Envelope? {
                val v = (m["v"] as? Number)?.takeIf { it.toDouble() == it.toInt().toDouble() }?.toInt() ?: return null
                val keys = (m["keys"] as? Map<*, *>)?.entries?.associate { (k, w) ->
                    (k as? String ?: return null) to (w as? String ?: return null)
                } ?: return null
                return Envelope(
                    v = v,
                    dev = m["dev"] as? String ?: return null,
                    epk = m["epk"] as? String ?: return null,
                    n = m["n"] as? String ?: return null,
                    ct = m["ct"] as? String ?: return null,
                    keys = keys,
                    sig = m["sig"] as? String ?: return null,
                )
            }
        }
    }

    class E2eException(val reason: Reason) : Exception(reason.name)
    enum class Reason { BAD_ENCODING, NOT_FOR_THIS_DEVICE, BAD_SIGNATURE, DECRYPT, UNSUPPORTED_VERSION }

    private fun aesGcm(mode: Int, key: ByteArray, nonce: ByteArray, data: ByteArray, aad: ByteArray?): ByteArray {
        require(key.size == 32 && nonce.size == 12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(data)
    }

    /** u32 big-endian length + bytes, as desktop `lp`. */
    private fun lp(out: java.io.ByteArrayOutputStream, b: ByteArray) {
        out.write(java.nio.ByteBuffer.allocate(4).putInt(b.size).array())
        out.write(b)
    }

    /** A chat message is bound to its chat, its sender and its id (same string as the Rust side). */
    fun messageContext(chatId: String, from: String, messageId: String): String = "lfly-msg|$chatId|$from|$messageId"

    private fun header(ctx: String, dev: String, epk: ByteArray, n: ByteArray): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        lp(o, ctx.toByteArray())
        lp(o, dev.toByteArray())
        o.write(epk)
        o.write(n)
        return o.toByteArray()
    }

    private fun wrapKey(priv: ByteArray, their: ByteArray, epk: ByteArray, recipientDev: String, recipientX: ByteArray): ByteArray {
        val agree = X25519Agreement()
        agree.init(X25519PrivateKeyParameters(priv, 0))
        val shared = ByteArray(32)
        try {
            agree.calculateAgreement(X25519PublicKeyParameters(their, 0), shared, 0)
        } catch (_: Exception) {
            throw E2eException(Reason.BAD_ENCODING) // small-order point: non-contributory
        }
        if (shared.all { it == 0.toByte() }) throw E2eException(Reason.BAD_ENCODING)
        val info = java.io.ByteArrayOutputStream().apply {
            write(WRAP_INFO)
            lp(this, recipientDev.toByteArray())
            write(recipientX)
        }.toByteArray()
        val h = HKDFBytesGenerator(SHA256Digest())
        h.init(HKDFParameters(shared, epk, info))
        return ByteArray(32).also { h.generateBytes(it, 0, 32) }
    }

    private fun sigMessage(header: ByteArray, ct: ByteArray, keys: java.util.SortedMap<String, ByteArray>): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        o.write(SIG_PREFIX)
        o.write(header)
        lp(o, ct)
        o.write(java.nio.ByteBuffer.allocate(4).putInt(keys.size).array())
        keys.forEach { (dev, w) -> lp(o, dev.toByteArray()); lp(o, w) }
        return o.toByteArray()
    }

    private fun decode(s: String): ByteArray =
        runCatching { b64Decode(s) }.getOrNull() ?: throw E2eException(Reason.BAD_ENCODING)

    private fun decode32(s: String): ByteArray = decode(s).takeIf { it.size == 32 } ?: throw E2eException(Reason.BAD_ENCODING)

    /** Encrypts [plaintext] in conversation [ctx] for every recipient device (include the sender's own). */
    fun seal(ctx: String, plaintext: ByteArray, sender: DeviceKeys, senderDev: String, recipients: Map<String, DevicePublic>): Envelope =
        sealWith(
            ctx, plaintext, sender, senderDev, recipients,
            ByteArray(32).also(random::nextBytes), ByteArray(12).also(random::nextBytes), ByteArray(32).also(random::nextBytes),
        )

    internal fun sealWith(
        ctx: String,
        plaintext: ByteArray,
        sender: DeviceKeys,
        senderDev: String,
        recipients: Map<String, DevicePublic>,
        k: ByteArray,
        n: ByteArray,
        eph: ByteArray,
    ): Envelope {
        require(k.size == 32 && n.size == 12 && eph.size == 32)
        val epk = X25519PrivateKeyParameters(eph, 0).generatePublicKey().encoded
        val header = header(ctx, senderDev, epk, n)
        val ct = aesGcm(Cipher.ENCRYPT_MODE, k, n, plaintext, AAD + header)
        val wrapped = java.util.TreeMap<String, ByteArray>()
        recipients.forEach { (dev, pub) ->
            val x = decode32(pub.x25519)
            wrapped[dev] = aesGcm(Cipher.ENCRYPT_MODE, wrapKey(eph, x, epk, dev, x), ByteArray(12), k, null)
        }
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(sender.sign, 0))
        val msg = sigMessage(header, ct, wrapped)
        signer.update(msg, 0, msg.size)
        return Envelope(
            VERSION, senderDev, b64Encode(epk), b64Encode(n), b64Encode(ct),
            wrapped.mapValues { b64Encode(it.value) }, b64Encode(signer.generateSignature()),
        )
    }

    /** Decrypts an envelope of conversation [ctx] after checking it against the sender device's key. */
    fun open(ctx: String, env: Envelope, myDev: String, mine: DeviceKeys, senderEd25519: String): ByteArray {
        if (env.v != VERSION) throw E2eException(Reason.UNSUPPORTED_VERSION)
        val epk = decode32(env.epk)
        val n = decode(env.n).takeIf { it.size == 12 } ?: throw E2eException(Reason.BAD_ENCODING)
        val ct = decode(env.ct)
        val sig = decode(env.sig).takeIf { it.size == 64 } ?: throw E2eException(Reason.BAD_ENCODING)
        val wrapped = java.util.TreeMap<String, ByteArray>().apply { env.keys.forEach { (d, w) -> put(d, decode(w)) } }
        val header = header(ctx, env.dev, epk, n)
        val verifier = Ed25519Signer()
        val senderKey = runCatching { Ed25519PublicKeyParameters(decode32(senderEd25519), 0) }.getOrNull()
            ?: throw E2eException(Reason.BAD_ENCODING)
        verifier.init(false, senderKey)
        val msg = sigMessage(header, ct, wrapped)
        verifier.update(msg, 0, msg.size)
        if (!verifier.verifySignature(sig)) throw E2eException(Reason.BAD_SIGNATURE)
        val w = wrapped[myDev] ?: throw E2eException(Reason.NOT_FOR_THIS_DEVICE)
        val myX = X25519PrivateKeyParameters(mine.x, 0).generatePublicKey().encoded
        val wk = wrapKey(mine.x, epk, epk, myDev, myX)
        return try {
            val k = aesGcm(Cipher.DECRYPT_MODE, wk, ByteArray(12), w, null)
            aesGcm(Cipher.DECRYPT_MODE, k, n, ct, AAD + header)
        } catch (_: Exception) {
            throw E2eException(Reason.DECRYPT)
        }
    }

    /** Lexicographic unsigned byte order, as Rust `Vec<u8>` (Arrays.compareUnsigned needs API 33). */
    private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    /** Both keys decode to 32 bytes, X25519 is not a small-order point, Ed25519 is a valid point. */
    fun isValid(p: DevicePublic): Boolean = runCatching {
        val x = decode32(p.x25519)
        Ed25519PublicKeyParameters(decode32(p.ed25519), 0)
        val probe = ByteArray(32) { 0x42 }
        val out = ByteArray(32)
        X25519Agreement().apply { init(X25519PrivateKeyParameters(probe, 0)) }
            .calculateAgreement(X25519PublicKeyParameters(x, 0), out, 0)
        out.any { it != 0.toByte() }
    }.getOrDefault(false)

    /** Safety code (24 digits), identical to desktop `safety_code`: covers X25519 and Ed25519 of every device. */
    fun safetyCode(devices: Collection<DevicePublic>): String {
        val entries = devices.map { d ->
            java.io.ByteArrayOutputStream().apply { lp(this, d.x25519.toByteArray()); lp(this, d.ed25519.toByteArray()) }.toByteArray()
        }.distinctBy { it.toList() }.sortedWith(::compareUnsigned)
        val buf = java.io.ByteArrayOutputStream().apply { entries.forEach { lp(this, it) } }.toByteArray()
        val h = MessageDigest.getInstance("SHA-256").digest(buf)
        val num = java.math.BigInteger(1, h.copyOfRange(0, 16)).mod(java.math.BigInteger.TEN.pow(24))
        return num.toString().padStart(24, '0').chunked(4).joinToString(" ")
    }
}
