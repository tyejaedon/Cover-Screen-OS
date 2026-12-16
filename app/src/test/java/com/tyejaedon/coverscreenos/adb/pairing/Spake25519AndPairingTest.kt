package com.tyejaedon.coverscreenos.adb.pairing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom

class Spake25519AndPairingTest {

    @Test
    fun `Ed25519 base point and BoringSSL M and N constants lie on curve`() {
        assertTrue(Ed25519.isOnCurve(Ed25519.B))
        assertTrue(Ed25519.isOnCurve(Ed25519.M))
        assertTrue(Ed25519.isOnCurve(Ed25519.N))

        val encodedM = Ed25519.encodePoint(Ed25519.M)
        val decodedM = Ed25519.decodePoint(encodedM)
        assertEquals(Ed25519.M, decodedM)

        val encodedN = Ed25519.encodePoint(Ed25519.N)
        val decodedN = Ed25519.decodePoint(encodedN)
        assertEquals(Ed25519.N, decodedN)
    }

    @Test
    fun `SPAKE2 client and server derive identical 64-byte key material for matching password`() {
        val password = "482910".toByteArray(Charsets.UTF_8) + ByteArray(64) { idx -> (idx * 7).toByte() }
        val alice = Spake25519Context(Spake25519Context.Role.CLIENT, random = SecureRandom())
        val bob = Spake25519Context(Spake25519Context.Role.SERVER, random = SecureRandom())

        val aliceMsg = alice.generateMessage(password)
        val bobMsg = bob.generateMessage(password)

        assertEquals(32, aliceMsg.size)
        assertEquals(32, bobMsg.size)

        val aliceKey = alice.processMessage(bobMsg)
        val bobKey = bob.processMessage(aliceMsg)

        assertEquals(64, aliceKey.size)
        assertArrayEquals(aliceKey, bobKey)
    }

    @Test
    fun `SPAKE2 client and server derive different keys when PIN differs`() {
        val suffix = ByteArray(64) { idx -> (idx + 3).toByte() }
        val alice = Spake25519Context(Spake25519Context.Role.CLIENT)
        val bob = Spake25519Context(Spake25519Context.Role.SERVER)

        val aliceMsg = alice.generateMessage("123456".toByteArray() + suffix)
        val bobMsg = bob.generateMessage("654321".toByteArray() + suffix)

        val aliceKey = alice.processMessage(bobMsg)
        val bobKey = bob.processMessage(aliceMsg)

        assertFalse(aliceKey.contentEquals(bobKey))
    }

    @Test
    fun `AdbPairingAesGcm encrypts and decrypts 8192-byte PeerInfo across sequence increments`() {
        val sharedKey = ByteArray(64) { it.toByte() }
        val sender = AdbPairingAesGcm(sharedKey)
        val receiver = AdbPairingAesGcm(sharedKey)

        val peerInfo = AdbPairingClient.buildRsaPeerInfo("AAAA_TEST_RSA_KEY cover-screen-os@local")
        assertEquals(8192, peerInfo.size)
        assertEquals(0.toByte(), peerInfo[0])

        val sealed = sender.encrypt(peerInfo)
        val decrypted = receiver.decrypt(sealed)
        assertArrayEquals(peerInfo, decrypted)
        assertEquals("AAAA_TEST_RSA_KEY cover-screen-os@local", AdbPairingClient.extractPeerLabel(decrypted))
    }

    @Test
    fun `PairingPacketHeader encodes big-endian payload size and verifies version and type`() {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        AdbPairingClient.writePacket(out, type = 0, payload = payload)

        val raw = baos.toByteArray()
        assertEquals(11, raw.size)
        assertEquals(1.toByte(), raw[0])
        assertEquals(0.toByte(), raw[1])
        assertEquals(5, raw[5].toInt())

        val decoded = AdbPairingClient.readPacket(DataInputStream(ByteArrayInputStream(raw)), expectedType = 0)
        assertArrayEquals(payload, decoded)
    }
}
