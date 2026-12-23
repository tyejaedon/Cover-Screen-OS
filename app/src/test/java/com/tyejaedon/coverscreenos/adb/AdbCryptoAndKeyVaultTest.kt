package com.tyejaedon.coverscreenos.adb

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdbCryptoAndKeyVaultTest {

    private class InMemoryAesGcmVaultCipher : AdbVaultCipher {
        var key: SecretKey? = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var simulateInvalidated = false

        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
            val activeKey = key ?: throw AdbKeystoreInvalidatedException("missing")
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, activeKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(associatedData)
            val sealed = cipher.doFinal(plaintext)
            return byteArrayOf(iv.size.toByte()) + iv + sealed
        }

        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
            if (simulateInvalidated) {
                throw AdbKeystoreInvalidatedException("Keystore key permanently invalidated")
            }
            val activeKey = key ?: throw AdbKeystoreInvalidatedException("missing")
            val ivLen = ciphertext[0].toInt() and 0xFF
            val iv = ciphertext.copyOfRange(1, 1 + ivLen)
            val body = ciphertext.copyOfRange(1 + ivLen, ciphertext.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, activeKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(body)
        }

        override fun deleteMasterKey() {
            key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            simulateInvalidated = false
        }
    }

    @Test
    fun `generateIdentity builds valid 524-byte libmincrypt RSA pubkey and verifiable X509 cert`() {
        val identity = AdbCryptoMaterial.generateIdentity()
        val cert = identity.loadCertificate()
        cert.verify(cert.publicKey)

        val b64Part = identity.adbPublicKeyAscii.substringBefore(' ')
        val structBytes = Base64.getDecoder().decode(b64Part)
        assertEquals(524, structBytes.size)
        val buf = ByteBuffer.wrap(structBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buf.getInt(0))
        assertEquals(65537, buf.getInt(520))
        assertEquals(64, AdbCryptoMaterial.sha256Fingerprint(cert).length)
    }

    @Test
    fun `AdbKeyVault persists TOFU peer, endpoint cache, detects invalidation, and resets cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cipher = InMemoryAesGcmVaultCipher()
        val vault = AdbKeyVault(context = context, cipher = cipher)
        vault.rotateAndResetVault()

        assertFalse(vault.readSnapshot().isPaired)

        val creds = vault.getOrCreateCredentials()
        assertTrue(creds.adbPublicKeyAscii.contains("cover-screen-os@local"))

        val fakePeerSha = "ab".repeat(32)
        vault.recordPairedPeer(
            peerCertSha256 = fakePeerSha,
            deviceLabel = "Galaxy Z Flip",
            host = "127.0.0.1",
            connectPort = 41234
        )
        assertTrue(vault.isPeerTrusted(fakePeerSha))

        val snapshot = vault.readSnapshot()
        assertTrue(snapshot.isPaired)
        assertEquals("127.0.0.1", snapshot.lastHost)
        assertEquals(41234, snapshot.lastConnectPort)

        // Simulate hardware Keystore invalidation on a cold vault instance.
        cipher.simulateInvalidated = true
        val coldVault = AdbKeyVault(context = context, cipher = cipher)
        val invalidatedSnapshot = coldVault.readSnapshot()
        assertTrue(invalidatedSnapshot.keystoreInvalidated)
        assertFalse(invalidatedSnapshot.isPaired)

        // getOrCreateCredentials must NOT silently overwrite vault.enc when Keystore is invalidated.
        var threwInvalidated = false
        try {
            coldVault.getOrCreateCredentials()
        } catch (_: AdbKeystoreInvalidatedException) {
            threwInvalidated = true
        }
        assertTrue(threwInvalidated)

        coldVault.rotateAndResetVault()
        assertFalse(coldVault.readSnapshot().keystoreInvalidated)
        assertFalse(coldVault.isPeerTrusted(fakePeerSha))
    }

    @Test
    fun `singleIdentityKeyManager returns alias for Conscrypt SSLEngine mTLS`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cipher = InMemoryAesGcmVaultCipher()
        val vault = AdbKeyVault(context = context, cipher = cipher)
        val creds = runBlocking {
            vault.rotateAndResetVault()
            vault.getOrCreateCredentials()
        }
        val km = com.tyejaedon.coverscreenos.adb.pairing.AdbPairingClient.singleIdentityKeyManager(creds)
        val alias = km.chooseEngineClientAlias(arrayOf("RSA"), null, null)
        assertEquals("csos-adb-client", alias)
        assertEquals(creds.privateKey, km.getPrivateKey(alias))
    }
}
