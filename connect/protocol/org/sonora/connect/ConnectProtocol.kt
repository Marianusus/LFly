package org.sonora.connect

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * LFly Connect: play on one device, control it from any other, and move the music between them.
 *
 * Plain Kotlin on purpose (Gson, the JDK and BouncyCastle's X25519, nothing from Android); the
 * desktop app speaks the same protocol in Rust (`lfly-connect`), checked against shared vectors.
 *
 * How it works:
 *  - Every LFly announces itself on the local network over DNS-SD as [SERVICE_TYPE], with the TXT
 *    keys [TXT_ID], [TXT_NAME], [TXT_KIND] and [TXT_OWNER], and serves a WebSocket on that port.
 *  - A controller opens a WebSocket to the device it wants to see or command and sends [Hello].
 *    Devices of the same account prove it with [Proof] (an HMAC of the host's nonce under a key
 *    from the account, which never travels), and are trusted at once; any other device is shown to
 *    the host's owner with a short code to accept or refuse, and remembered once accepted.
 *  - No audio travels: the playing device streams by itself. The wire only carries what is playing
 *    ([State]), commands ([Command]) and hand-overs ([Transfer]).
 */
object ConnectProtocol {
    /** 2: every link is end-to-end encrypted and both ends prove who they are ([Ephemeral]). */
    const val VERSION = 2
    const val SERVICE_TYPE = "_lfly-connect._tcp"

    const val TXT_ID = "id"
    const val TXT_NAME = "name"
    const val TXT_KIND = "kind"

    /** Short public tag of the owner's account, so the picker can say "your device"; not proof. */
    const val TXT_OWNER = "owner"

    // ---- Device kinds ----
    const val KIND_PHONE = "phone"
    const val KIND_TABLET = "tablet"
    const val KIND_DESKTOP = "desktop"
    const val KIND_TV = "tv"
    const val KIND_WATCH = "watch"

    // ---- Commands ----
    const val CMD_PLAY = "play"
    const val CMD_PAUSE = "pause"
    const val CMD_TOGGLE = "toggle"
    const val CMD_NEXT = "next"
    const val CMD_PREVIOUS = "previous"

    /** Value: position in ms. */
    const val CMD_SEEK = "seek"

    /** Value: absolute queue index. */
    const val CMD_SKIP_TO = "skip_to"

    /** Value: volume 0..100. */
    const val CMD_VOLUME = "volume"

    /** Value: +1 or -1, one step of the host's own volume scale (the volume keys). */
    const val CMD_VOLUME_STEP = "volume_step"

    /** Stop playing here: another device takes over. */
    const val CMD_RELEASE = "release"

    /** Value: 1 on, 0 off. */
    const val CMD_SHUFFLE = "shuffle"

    /** Value: [REPEAT_OFF], [REPEAT_ONE] or [REPEAT_ALL]. */
    const val CMD_REPEAT = "repeat"

    const val REPEAT_OFF = 0L
    const val REPEAT_ONE = 1L
    const val REPEAT_ALL = 2L

    // ---- Queue edits ([QueueEdit.op]) ----
    /** Append [QueueEdit.tracks]. */
    const val EDIT_ADD = "add"

    /** Insert [QueueEdit.tracks] right after the playing track. */
    const val EDIT_NEXT = "next"

    /** Remove the row at [QueueEdit.index]. */
    const val EDIT_REMOVE = "remove"

    /** Move the row at [QueueEdit.index] to [QueueEdit.to]. */
    const val EDIT_MOVE = "move"

    /** Drop what the listener queued after the playing track. */
    const val EDIT_CLEAR = "clear"

    private val gson = Gson()

    // ---- Messages ----

    sealed interface Message

    /** First message from the controller. */
    data class Hello(val device: Device, val protocol: Int = VERSION, val epk: String? = null) : Message

    /** Host's answer to [Hello]: a nonce to prove the account with, and whether pairing is needed. */
    data class Challenge(
        val device: Device,
        val nonce: String,
        /** The host's one-link X25519 key, in hex. */
        val epk: String? = null,
        /** Proof of the host's account, bound to this link. */
        val acct: String? = null,
        /** Proof of an earlier pairing with this controller, bound to this link. */
        val pair: String? = null,
    ) : Message

    /** Controller's proof: HMAC-SHA256(accountKey, nonce) in hex, or null without an account. */
    data class Proof(val hmac: String?, val pair: String? = null) : Message

    /** Any message after [Welcome], encrypted for this link ([Sealer]). */
    data class Sealed(val c: String) : Message

    /** The host waits for its owner to accept; [code] is shown on both screens to compare. */
    data class PairPending(val code: String) : Message

    /** The session is open (or refused when [accepted] is false). */
    data class Welcome(val accepted: Boolean) : Message

    /** What the host is playing. Sent on change and every few seconds while playing. */
    data class State(
        val deviceId: String,
        val active: Boolean,
        val playing: Boolean,
        val positionMs: Long,
        /** Host clock when [positionMs] was read, to extrapolate between updates. */
        val at: Long,
        val durationMs: Long,
        val index: Int,
        val queue: List<TrackRef>,
        val shuffle: Boolean = false,
        val repeat: String = "off",
        val volume: Int = -1,
        /** Set when the host stopped because the music moved to that device. */
        val handedTo: String? = null
    ) : Message

    data class Command(val action: String, val value: Long = 0) : Message

    /** A change to the host's queue. */
    data class QueueEdit(val op: String, val tracks: List<TrackRef> = emptyList(), val index: Int = -1, val to: Int = -1) : Message

    /** Play this queue here, from [index] at [positionMs]: the music moves to this device. */
    data class Transfer(
        val queue: List<TrackRef>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val fromDeviceId: String
    ) : Message

    /**
     * The library (favorites, playlists, history, in the phone's JSON) to merge with the
     * receiver's; the receiver answers with the merged one ([reply]). Same account only.
     */
    data class Library(val library: JsonObject?, val reply: Boolean = false) : Message

    data class Device(val id: String, val name: String, val kind: String, val owner: String? = null)

    /** A track as the wire carries it: enough for any LFly to find and stream it itself. */
    data class TrackRef(
        val id: String,
        val title: String,
        val artist: String,
        val album: String? = null,
        val durationMs: Long = 0,
        val coverUrl: String? = null,
        val provider: String = "Unknown",
        val artistId: String? = null,
        val albumId: String? = null,
        val isVideo: Boolean = false,
        /**
         * Only on hand-overs, for the playing track: the stream the old device already resolved, so
         * the new one starts at once instead of resolving it again (Spotify switches in a second).
         */
        val streamUrl: String? = null
    )

    fun encode(message: Message): String {
        val body = gson.toJsonTree(message).asJsonObject
        body.addProperty("type", typeOf(message))
        return body.toString()
    }

    /** Null for anything this version does not understand: newer peers may send more. */
    fun decode(text: String): Message? = runCatching {
        val json: JsonObject = JsonParser.parseString(text).asJsonObject
        val type = json.get("type")?.asString ?: return null
        val cls = when (type) {
            "hello" -> Hello::class.java
            "challenge" -> Challenge::class.java
            "proof" -> Proof::class.java
            "pair_pending" -> PairPending::class.java
            "welcome" -> Welcome::class.java
            "state" -> State::class.java
            "command" -> Command::class.java
            "transfer" -> Transfer::class.java
            "queue_edit" -> QueueEdit::class.java
            "library" -> Library::class.java
            "sealed" -> Sealed::class.java
            else -> return null
        }
        gson.fromJson(json, cls).takeIf(::complete)
    }.getOrNull()

    /** Gson leaves missing fields null even where Kotlin says they cannot be: such a message is refused. */
    private fun complete(m: Message): Boolean {
        fun present(vararg v: Any?) = v.all { it != null }
        fun device(d: Device?) = d != null && present(d.id, d.name, d.kind)
        return when (m) {
            is Hello -> device(m.device)
            is Challenge -> device(m.device) && present(m.nonce)
            is Proof -> true
            is PairPending -> present(m.code)
            is Welcome -> true
            is State -> present(m.deviceId, m.queue, m.repeat)
            is Command -> present(m.action)
            is QueueEdit -> present(m.op, m.tracks)
            is Transfer -> present(m.queue, m.fromDeviceId)
            is Library -> true
            is Sealed -> present(m.c)
        }
    }

    private fun typeOf(message: Message): String = when (message) {
        is Hello -> "hello"
        is Challenge -> "challenge"
        is Proof -> "proof"
        is PairPending -> "pair_pending"
        is Welcome -> "welcome"
        is State -> "state"
        is Command -> "command"
        is Transfer -> "transfer"
        is QueueEdit -> "queue_edit"
        is Library -> "library"
        is Sealed -> "sealed"
    }

    // ---- Account proof ----

    /** The account key every device signed into the same account derives alike. Never sent. */
    fun accountKey(accountSecret: String): ByteArray = sha256("lfly-connect-key:$accountSecret")

    /** Public tag of the account, for [TXT_OWNER]: says "same account" in the picker, proves nothing. */
    fun ownerTag(accountSecret: String): String = hex(sha256("lfly-connect-owner:$accountSecret")).take(12)

    // ---- Link security (protocol 2), as `lfly-connect/src/protocol.rs` ----
    //
    // Each link runs an X25519 exchange between two one-link keys. Its `base` (hash of the transcript
    // and of the shared secret) is known only to the two ends: proofs are HMACs over it (a proof
    // cannot be replayed or relayed to another link), the pairing code and the secret remembered
    // after a pairing come from it (a device in the middle makes the two screens show different
    // codes), and every message after [Welcome] is AES-256-GCM under keys derived from it.

    const val ROLE_HOST = "host"
    const val ROLE_CLIENT = "client"

    private val random = SecureRandom()

    /** This end's key for one link. */
    class Ephemeral(private val secret: ByteArray = ByteArray(32).also { random.nextBytes(it) }) {
        /** Public key in hex, for [Hello.epk] / [Challenge.epk]. */
        val public: String = hex(ByteArray(32).also { X25519.scalarMultBase(secret, 0, it, 0) })

        /** The link's shared base, or null for a malformed or weak peer key. */
        fun agree(peer: String?, hostId: String, clientId: String, iAmHost: Boolean): ByteArray? {
            val bytes = peer?.let(::unhex)?.takeIf { it.size == 32 } ?: return null
            val shared = ByteArray(32)
            if (!X25519.calculateAgreement(secret, 0, bytes, 0, shared, 0)) return null
            val hostEpk = if (iAmHost) public else peer
            val clientEpk = if (iAmHost) peer else public
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update("lfly-connect-v2|$hostId|$clientId|$hostEpk|$clientEpk|".toByteArray())
            digest.update(shared)
            return digest.digest()
        }
    }

    private fun authBytes(key: ByteArray, role: String, base: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update("lfly-connect-auth|$role|".toByteArray())
        return mac.doFinal(base)
    }

    /** Proof that [role] holds [key] (account key or pairing secret), bound to this link. */
    fun auth(key: ByteArray, role: String, base: ByteArray): String = hex(authBytes(key, role, base))

    /** Checks a proof in constant time. */
    fun verifyAuth(key: ByteArray, role: String, base: ByteArray, given: String?): Boolean {
        val bytes = given?.let(::unhex) ?: return false
        return MessageDigest.isEqual(authBytes(key, role, base), bytes)
    }

    private fun tagged(tag: String, base: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(tag.toByteArray())
        digest.update(base)
        return digest.digest()
    }

    /** The secret both ends remember after the owner accepted a pairing on this link. */
    fun pairSecret(base: ByteArray): ByteArray = tagged("lfly-connect-pair|", base)

    /** The four digits both screens show while pairing. */
    fun pairingCode(base: ByteArray): String {
        val d = tagged("lfly-connect-code|", base)
        val n = ((d[0].toInt() and 0xff) shl 8 or (d[1].toInt() and 0xff)) % 10_000
        return n.toString().padStart(4, '0')
    }

    private fun frameNonce(dir: Int, count: Long): ByteArray =
        ByteArray(12).also { n ->
            n[0] = dir.toByte()
            for (i in 0 until 8) n[4 + i] = (count ushr (56 - 8 * i)).toByte()
        }

    /** Sends one direction of a link: AES-256-GCM, nonce = direction byte and a counter. */
    class Sealer internal constructor(private val key: ByteArray, private val dir: Int) {
        private var count = 0L

        /** [message] as the encoded [Sealed] message to send. */
        @Synchronized
        fun seal(message: Message): String = seal(encode(message))

        @Synchronized
        fun seal(text: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, frameNonce(dir, count++)))
            return encode(Sealed(Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray()))))
        }
    }

    /** Reads the other direction; a message out of order or altered is refused. */
    class Opener internal constructor(private val key: ByteArray, private val dir: Int) {
        private var count = 0L

        /**
         * The text inside a [Sealed] message, or null when altered or out of order (the link should
         * then be closed). [decode] it: null there is only a newer kind of message, to skip.
         */
        @Synchronized
        fun open(sealed: Sealed): String? = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, frameNonce(dir, count)))
            String(cipher.doFinal(Base64.getDecoder().decode(sealed.c))).also { count++ }
        }.getOrNull()
    }

    /** The two halves of a link's encryption for this end. */
    fun channel(base: ByteArray, iAmHost: Boolean): Pair<Sealer, Opener> {
        val c2h = tagged("lfly-connect-c2h|", base)
        val h2c = tagged("lfly-connect-h2c|", base)
        return if (iAmHost) Sealer(h2c, 2) to Opener(c2h, 1) else Sealer(c2h, 1) to Opener(h2c, 2)
    }

    fun newNonce(): String = hex(ByteArray(16).also { random.nextBytes(it) })

    private fun sha256(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun unhex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        return runCatching { ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}
