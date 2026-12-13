package org.sonora.android.chat.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Base64

class E2eCodecTest {
    @Before
    fun jvmBase64() {
        E2eCodec.b64Encode = { Base64.getEncoder().encodeToString(it) }
        E2eCodec.b64Decode = { Base64.getDecoder().decode(it) }
    }

    private fun fixed(seed: Int) = E2eCodec.DeviceKeys(ByteArray(32) { seed.toByte() }, ByteArray(32) { (seed + 100).toByte() })

    private fun reason(block: () -> Unit): E2eCodec.Reason? =
        try { block(); null } catch (e: E2eCodec.E2eException) { e.reason }

    /** Same vector as desktop `e2e::tests::cross_platform_vector`. */
    @Test
    fun crossPlatformVector() {
        val a = fixed(1)
        val b = fixed(2)
        assertEquals("pOCSkrZRwni5dyxWn1+puxPZBrRqtoyd+dwrRAn4ogk=", a.public().x25519)
        assertEquals("1i8Bah79Hk/feT60LNhEceG6nwzwTRKHtcxx9hYofLg=", a.public().ed25519)
        val env = E2eCodec.sealWith(
            "uidA_uidB", "ciao 👋".toByteArray(), a, "devA", mapOf("devB" to b.public(), "devA" to a.public()),
            ByteArray(32) { 7 }, ByteArray(12) { 9 }, ByteArray(32) { 3 },
        )
        assertEquals("Xf7dO2vUf2+ijuFdlp1bsOpTd01Ii9r53xxuASSz7yI=", env.epk)
        assertEquals("ROzl+54AXvArkxj9gVFxoW1omC4Hnr6k1w==", env.ct)
        assertEquals("mdQgvlInH4kx/rBKyZhFClGnmHOKlD9EC0gFqsaoWPOQOwuc00WXc+07AttkumD7", env.keys["devB"])
        assertEquals("CpVC+Sg9yapigMv/oZyXn8dSzBNWtc2+PsSB5Ta6S9+wta8fdRsDlMXUp07Jl/yk", env.keys["devA"])
        assertEquals(
            "kWe8OQzLOASRqgMuaCgTVmruQ/2wsnx8SJHmNnPzdbItQM/9TL+2eL5eGTcjGR90+GkyFDr3Y++NDkrZQmv8Bg==",
            env.sig,
        )
        assertArrayEquals("ciao 👋".toByteArray(), E2eCodec.open("uidA_uidB", env, "devB", b, a.public().ed25519))
        assertEquals("6532 9871 9891 4121 1705 8283", E2eCodec.safetyCode(listOf(b.public(), a.public())))
        assertEquals("6532 9871 9891 4121 1705 8283", E2eCodec.safetyCode(listOf(a.public(), b.public())))
    }

    @Test
    fun multiDeviceAndRejections() {
        val phone = E2eCodec.DeviceKeys.generate()
        val pc = E2eCodec.DeviceKeys.generate()
        val bob = E2eCodec.DeviceKeys.generate()
        val env = E2eCodec.seal("c", "hi".toByteArray(), phone, "a1", mapOf("a1" to phone.public(), "a2" to pc.public(), "b1" to bob.public()))
        val sp = phone.public().ed25519
        assertArrayEquals("hi".toByteArray(), E2eCodec.open("c", env, "b1", bob, sp))
        assertArrayEquals("hi".toByteArray(), E2eCodec.open("c", env, "a2", pc, sp))
        val eve = E2eCodec.DeviceKeys.generate()
        assertEquals(E2eCodec.Reason.NOT_FOR_THIS_DEVICE, reason { E2eCodec.open("c", env, "e1", eve, sp) })
        assertEquals(E2eCodec.Reason.DECRYPT, reason { E2eCodec.open("c", env, "b1", eve, sp) })
        assertEquals(E2eCodec.Reason.BAD_SIGNATURE, reason { E2eCodec.open("c", env, "b1", bob, bob.public().ed25519) })
        assertEquals(E2eCodec.Reason.BAD_SIGNATURE, reason { E2eCodec.open("other", env, "b1", bob, sp) })
        assertEquals(E2eCodec.Reason.BAD_SIGNATURE, reason { E2eCodec.open("c", env.copy(keys = env.keys - "a2"), "b1", bob, sp) })
        assertEquals(E2eCodec.Reason.BAD_SIGNATURE, reason { E2eCodec.open("c", env.copy(dev = "z"), "b1", bob, sp) })
        val tampered = env.copy(ct = Base64.getEncoder().encodeToString("tampered-ciphertext!".toByteArray()))
        assertEquals(E2eCodec.Reason.BAD_SIGNATURE, reason { E2eCodec.open("c", tampered, "b1", bob, sp) })
        assertEquals(env, E2eCodec.Envelope.fromMap(env.toMap()))
        assertEquals(null, E2eCodec.Envelope.fromMap(env.toMap() + ("keys" to mapOf("x" to 5L))))
        val zero = E2eCodec.DevicePublic(Base64.getEncoder().encodeToString(ByteArray(32)), sp)
        assertEquals(E2eCodec.Reason.BAD_ENCODING, reason { E2eCodec.seal("c", "x".toByteArray(), phone, "a1", mapOf("z" to zero)) })
    }
}
