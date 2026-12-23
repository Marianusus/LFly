package org.sonora.android.chat.crypto

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.sonora.android.auth.SecurePrefs
import java.util.UUID

/**
 * This phone's end-to-end keys and the public keys of every device of the listener and their friends.
 *
 * Private keys stay in [SecurePrefs] (AES-GCM with a key in the Android Keystore), one set per
 * signed-in uid, excluded from backups: a new phone gets new keys and reads only what is sent
 * after it joined. Public keys live in `users/{uid}/devices/{deviceId}` {x25519, ed25519, name}.
 * All methods run on the main thread except [load], which reads the Keystore off it.
 */
class DeviceRegistry(context: Context, private val uid: String) {
    private val appContext = context.applicationContext
    private val db = FirebaseFirestore.getInstance()

    private var deviceId: String? = null
    private var keys: E2eCodec.DeviceKeys? = null
    private var published = false
    private var stopped = false
    private val loading = Mutex()

    /** uid -> (deviceId -> public keys), as last read from Firestore; absent until first read. */
    private val devices = mutableMapOf<String, Map<String, E2eCodec.DevicePublic>>()
    private val listeners = mutableMapOf<String, ListenerRegistration>()

    /** Called on the main thread when keys load or someone's device list changes. */
    var onChange: (() -> Unit)? = null

    val ready: Boolean get() = keys != null

    /**
     * Loads (or creates) this device's keys. A stored set that cannot be read right now is left
     * alone and end-to-end stays off this session: new keys would lose the conversation history.
     * One at a time: the start and a message sent meanwhile would each make a set of their own.
     */
    suspend fun load() = loading.withLock { if (keys == null) readOrCreate() }

    private suspend fun readOrCreate() {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val prefs = SecurePrefs(appContext, "lfly_e2e", dropUnreadable = false)
                val idKey = "device_id_$uid"
                val keysKey = "device_keys_$uid"
                val id = prefs.getString(idKey)
                val k = prefs.getString(keysKey)?.let { E2eCodec.DeviceKeys.fromBytes(Base64.decode(it, Base64.NO_WRAP)) }
                when {
                    id != null && k != null -> id to k
                    prefs.contains(idKey) || prefs.contains(keysKey) -> error("stored e2e keys unreadable")
                    else -> {
                        val newId = UUID.randomUUID().toString()
                        val newKeys = E2eCodec.DeviceKeys.generate()
                        prefs.putString(keysKey, Base64.encodeToString(newKeys.toBytes(), Base64.NO_WRAP))
                        prefs.putString(idKey, newId)
                        newId to newKeys
                    }
                }
            }.onFailure { Log.w(TAG, "e2e keys: ${it.message}") }.getOrNull()
        } ?: return
        deviceId = loaded.first
        keys = loaded.second
        onChange?.invoke()
    }

    /** Publishes this device's public keys once (retried on the next call after a failure). */
    suspend fun ensurePublished(): Boolean {
        if (published) return true
        val id = deviceId ?: return false
        val pub = keys?.public() ?: return false
        return runCatching {
            val ref = db.collection("users").document(uid).collection("devices").document(id)
            val existing = runCatching { ref.get().await() }.getOrNull()
            // The account may have been closed, or deleted, during the read.
            check(!stopped) { "stopped" }
            if (existing?.getString("x25519") != pub.x25519 || existing.getString("ed25519") != pub.ed25519) {
                ref.set(
                    mapOf(
                        "x25519" to pub.x25519,
                        "ed25519" to pub.ed25519,
                        "name" to "${Build.MANUFACTURER} ${Build.MODEL}".take(60),
                        "platform" to "android",
                        "addedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            published = true
            true
        }.onFailure { Log.w(TAG, "e2e publish: ${it.message}") }.getOrDefault(false)
    }

    private fun parse(docs: List<com.google.firebase.firestore.DocumentSnapshot>): Map<String, E2eCodec.DevicePublic> =
        docs.mapNotNull { d ->
            val p = E2eCodec.DevicePublic(d.getString("x25519") ?: return@mapNotNull null, d.getString("ed25519") ?: return@mapNotNull null)
            if (E2eCodec.isValid(p)) d.id to p else null
        }.toMap()

    /** Starts following a listener's devices (own or a friend's). */
    fun watch(who: String) {
        if (who in listeners) return
        listeners[who] = db.collection("users").document(who).collection("devices")
            .addSnapshotListener { snap, error ->
                if (error != null || snap == null) {
                    Log.w(TAG, "devices of $who: ${error?.message}")
                    return@addSnapshotListener
                }
                val map = parse(snap.documents)
                if (devices[who] != map) {
                    devices[who] = map
                    onChange?.invoke()
                }
            }
    }

    /** Makes sure [who]'s devices have been read at least once (a direct read if the listener has not answered). */
    suspend fun ensureLoaded(who: String) {
        if (who in devices) return
        val docs = db.collection("users").document(who).collection("devices").get().await()
        if (who !in devices) devices[who] = parse(docs.documents)
    }

    fun devicesOf(who: String): Map<String, E2eCodec.DevicePublic> = devices[who].orEmpty()

    /** Safety code of a conversation (same on both phones), or null before the friend has keys. */
    fun safetyCode(friend: String): String? {
        val mine = keys?.public() ?: return null
        if (devicesOf(friend).isEmpty()) return null
        return E2eCodec.safetyCode(devicesOf(uid).values + devicesOf(friend).values + mine)
    }

    /**
     * Encrypts for all devices of [friend] and of this listener. Null only when the friend has no
     * device with keys (an older LFly): the caller then sends as before. Throws on any failure.
     */
    fun seal(ctx: String, friend: String, plaintext: ByteArray): E2eCodec.Envelope? {
        val theirs = devicesOf(friend)
        if (theirs.isEmpty()) return null
        val id = deviceId ?: error("e2e keys not loaded")
        val k = keys ?: error("e2e keys not loaded")
        val recipients = theirs + devicesOf(uid) + (id to k.public())
        return E2eCodec.seal(ctx, plaintext, k, id, recipients)
    }

    sealed interface Opened {
        class Ok(val bytes: ByteArray) : Opened
        /** Not now (keys or the sender's device not loaded yet). */
        data object Later : Opened
        /** Never on this device (not addressed to it, malformed). */
        data object Never : Opened
    }

    /** Decrypts an envelope sent by [from]. */
    fun open(ctx: String, from: String, env: E2eCodec.Envelope): Opened {
        val id = deviceId ?: return Opened.Later
        val k = keys ?: return Opened.Later
        if (id !in env.keys) return Opened.Never
        val sender = (if (from == uid && env.dev == id) k.public() else devicesOf(from)[env.dev]) ?: return Opened.Later
        return try {
            Opened.Ok(E2eCodec.open(ctx, env, id, k, sender.ed25519))
        } catch (e: E2eCodec.E2eException) {
            Log.w(TAG, "e2e open: ${e.reason}")
            if (e.reason == E2eCodec.Reason.BAD_SIGNATURE || e.reason == E2eCodec.Reason.DECRYPT) Opened.Later else Opened.Never
        }
    }

    fun stop() {
        stopped = true
        listeners.values.forEach { it.remove() }
        listeners.clear()
    }

    private companion object {
        const val TAG = "E2eDevices"
    }
}
