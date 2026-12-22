package com.tyejaedon.coverscreenos.adb.pairing

import android.annotation.SuppressLint
import android.net.ssl.SSLSockets
import android.os.Build
import com.tyejaedon.coverscreenos.adb.AdbCryptoMaterial
import com.tyejaedon.coverscreenos.adb.AdbKeyVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Pure-Kotlin Android 11+ Wireless Debugging Pairing Client (`TLS 1.3 + exportKeyingMaterial +
 * SPAKE2+ Ed25519 + AES-128-GCM PeerInfo exchange`).
 */
class AdbPairingClient(
    private val keyVault: AdbKeyVault
) {
    sealed interface PairingResult {
        data class Paired(val peerCertSha256: String, val deviceLabel: String) : PairingResult
        data class Failed(val reason: String, val cause: Throwable? = null) : PairingResult
    }

    suspend fun pair(
        host: String,
        port: Int,
        pairingPin: String,
        connectTimeoutMs: Int = 5_000
    ): PairingResult = withContext(Dispatchers.IO) {
        val cleanPin = pairingPin.trim()
        if (cleanPin.length != 6 || !cleanPin.all { it.isDigit() }) {
            return@withContext PairingResult.Failed("Enter the 6-digit Wireless Debugging pairing code.")
        }

        val credentials = keyVault.getOrCreateCredentials()
        val pinBytes = cleanPin.toByteArray(Charsets.UTF_8)
        var rawSocket: Socket? = null
        var tlsSocket: SSLSocket? = null
        var spakeCtx: Spake25519Context? = null
        var gcmCipher: AdbPairingAesGcm? = null
        var exportedKey: ByteArray? = null
        var passwordBytes: ByteArray? = null
        var sharedKeyMaterial: ByteArray? = null

        try {
            var capturedPeerCertSha256: String? = null
            // Intentionally captures adbd's self-signed TLS 1.3 leaf cert for SPAKE2+ key binding and TOFU pinning.
            @SuppressLint("CustomX509TrustManager")
            val trustCapturingManager = object : X509TrustManager {
                @SuppressLint("TrustAllX509TrustManager")
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw java.security.cert.CertificateException("Peer certificate missing")
                    capturedPeerCertSha256 = AdbCryptoMaterial.sha256Fingerprint(leaf)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }

            val sslContext = SSLContext.getInstance("TLSv1.3")
            sslContext.init(
                arrayOf<KeyManager>(singleIdentityKeyManager(credentials)),
                arrayOf<TrustManager>(trustCapturingManager),
                SecureRandom()
            )

            rawSocket = Socket().apply {
                soTimeout = 10_000
                connect(InetSocketAddress(host, port), connectTimeoutMs)
            }

            tlsSocket = (sslContext.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket).apply {
                enabledProtocols = arrayOf("TLSv1.3")
                useClientMode = true
                soTimeout = 10_000
                startHandshake()
            }

            val peerSha256 = capturedPeerCertSha256
                ?: tlsSocket.session.peerCertificates.firstOrNull()?.let { cert ->
                    (cert as? X509Certificate)?.let(AdbCryptoMaterial::sha256Fingerprint)
                }
                ?: return@withContext PairingResult.Failed("Unable to verify peer TLS certificate")

            exportedKey = SSLSockets.exportKeyingMaterial(
                tlsSocket,
                EXPORTED_KEY_LABEL,
                null,
                EXPORTED_KEY_SIZE
            ) ?: return@withContext PairingResult.Failed("TLS keying material export unavailable")

            passwordBytes = pinBytes + exportedKey
            spakeCtx = Spake25519Context(Spake25519Context.Role.CLIENT)
            val ourSpakeMsg = spakeCtx.generateMessage(passwordBytes)

            val input = DataInputStream(tlsSocket.inputStream)
            val output = DataOutputStream(tlsSocket.outputStream)

            // Phase 1: Exchange SPAKE2 messages.
            writePacket(output, PACKET_TYPE_SPAKE2_MSG, ourSpakeMsg)
            val peerSpakePacket = readPacket(input, expectedType = PACKET_TYPE_SPAKE2_MSG)
            sharedKeyMaterial = spakeCtx.processMessage(peerSpakePacket)

            // Phase 2: Encrypt and exchange 8192-byte PeerInfo structures over AES-128-GCM.
            gcmCipher = AdbPairingAesGcm(sharedKeyMaterial)
            val ourPeerInfo = buildRsaPeerInfo(credentials.adbPublicKeyAscii)
            val encryptedOurPeerInfo = gcmCipher.encrypt(ourPeerInfo)
            writePacket(output, PACKET_TYPE_PEER_INFO, encryptedOurPeerInfo)

            val encryptedTheirPeerInfo = readPacket(input, expectedType = PACKET_TYPE_PEER_INFO)
            val theirPeerInfo = gcmCipher.decrypt(encryptedTheirPeerInfo)
            val deviceLabel = extractPeerLabel(theirPeerInfo)

            keyVault.recordPairedPeer(
                peerCertSha256 = peerSha256,
                deviceLabel = deviceLabel,
                host = host
            )

            PairingResult.Paired(peerCertSha256 = peerSha256, deviceLabel = deviceLabel)
        } catch (e: Exception) {
            PairingResult.Failed(
                reason = e.message ?: "Wireless ADB pairing failed (${e.javaClass.simpleName})",
                cause = e
            )
        } finally {
            pinBytes.fill(0)
            exportedKey?.fill(0)
            passwordBytes?.fill(0)
            sharedKeyMaterial?.fill(0)
            spakeCtx?.zeroize()
            gcmCipher?.zeroize()
            runCatching { tlsSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    companion object {
        // Matches AOSP tls_connection.cpp: sizeof("adb-label") == 10 bytes (with trailing '\0').
        private const val EXPORTED_KEY_LABEL = "adb-label\u0000"
        private const val EXPORTED_KEY_SIZE = 64

        private const val PACKET_HEADER_VERSION: Byte = 1
        private const val PACKET_TYPE_SPAKE2_MSG: Byte = 0
        private const val PACKET_TYPE_PEER_INFO: Byte = 1

        private const val MAX_PEER_INFO_SIZE = 8192
        private const val MAX_PACKET_PAYLOAD = MAX_PEER_INFO_SIZE * 2
        private const val PEER_INFO_TYPE_RSA_PUB_KEY: Byte = 0

        internal fun buildRsaPeerInfo(adbPublicKeyAscii: String): ByteArray {
            val out = ByteArray(MAX_PEER_INFO_SIZE)
            out[0] = PEER_INFO_TYPE_RSA_PUB_KEY
            val keyBytes = adbPublicKeyAscii.toByteArray(Charsets.US_ASCII)
            val copyLen = minOf(keyBytes.size, MAX_PEER_INFO_SIZE - 2)
            System.arraycopy(keyBytes, 0, out, 1, copyLen)
            out[1 + copyLen] = 0
            return out
        }

        internal fun extractPeerLabel(peerInfoBytes: ByteArray): String {
            if (peerInfoBytes.size <= 1) return Build.MODEL ?: "This Device"
            var end = 1
            while (end < peerInfoBytes.size && peerInfoBytes[end] != 0.toByte()) {
                end++
            }
            val raw = String(peerInfoBytes, 1, end - 1, Charsets.UTF_8).trim()
            return raw.ifEmpty { Build.MODEL ?: "This Device" }
        }

        internal fun writePacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
            val header = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
                .put(PACKET_HEADER_VERSION)
                .put(type)
                .putInt(payload.size)
                .array()
            out.write(header)
            out.write(payload)
            out.flush()
        }

        internal fun readPacket(input: DataInputStream, expectedType: Byte): ByteArray {
            val headerBytes = ByteArray(6)
            input.readFully(headerBytes)
            val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
            val version = buf.get()
            require(version == PACKET_HEADER_VERSION) { "Unsupported pairing packet version: $version" }
            val type = buf.get()
            require(type == expectedType) { "Unexpected pairing packet type=$type (expected $expectedType)" }
            val size = buf.getInt()
            require(size in 1..MAX_PACKET_PAYLOAD) { "Unsafe pairing packet payload size=$size" }
            return ByteArray(size).also { input.readFully(it) }
        }

        internal fun singleIdentityKeyManager(credentials: AdbKeyVault.ClientCredentials): X509ExtendedKeyManager {
            return object : X509ExtendedKeyManager() {
                private val alias = "csos-adb-client"
                override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)
                override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: java.net.Socket?): String = alias
                override fun chooseEngineClientAlias(
                    keyType: Array<out String>?,
                    issuers: Array<out Principal>?,
                    engine: javax.net.ssl.SSLEngine?
                ): String = alias
                override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
                override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: java.net.Socket?): String? = null
                override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(credentials.certificate)
                override fun getPrivateKey(alias: String?): PrivateKey = credentials.privateKey
            }
        }
    }
}
