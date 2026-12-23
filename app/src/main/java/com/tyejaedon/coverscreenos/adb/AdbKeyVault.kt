package com.tyejaedon.coverscreenos.adb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.PrivateKey
import java.security.UnrecoverableKeyException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.security.KeyFactory
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Trusted local `adbd` endpoint pinned via Trust-On-First-Use during TLS+SPAKE2+ pairing. */
data class AdbTrustedPeer(
    val peerCertSha256: String,
    val deviceLabel: String,
    val pairedAtEpochMs: Long,
    val lastConnectedAtEpochMs: Long
)

/** Snapshot of encrypted ADB credentials and endpoint cache (secrets excluded from logs/backups). */
data class AdbVaultSnapshot(
    val hasIdentity: Boolean = false,
    val keyVersion: Int = 1,
    val lastHost: String? = null,
    val lastConnectPort: Int? = null,
    val trustedPeers: List<AdbTrustedPeer> = emptyList(),
    val keystoreInvalidated: Boolean = false
) {
    val isPaired: Boolean get() = hasIdentity && trustedPeers.isNotEmpty() && !keystoreInvalidated
}

/** Envelope cipher abstracting hardware-backed Android Keystore AES-GCM for testability. */
interface AdbVaultCipher {
    @Throws(GeneralSecurityException::class)
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray

    @Throws(GeneralSecurityException::class)
    fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray

    fun deleteMasterKey()
}

class AdbKeystoreInvalidatedException(message: String, cause: Throwable? = null) :
    GeneralSecurityException(message, cause)

/** Hardware-backed AES-256-GCM envelope cipher backed by Android Keystore. */
class AndroidKeystoreVaultCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : AdbVaultCipher {

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val secretKey = getOrCreateMasterKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        cipher.updateAAD(associatedData)
        val iv = cipher.iv
        val sealed = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(1 + iv.size + sealed.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(sealed)
            .array()
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        if (ciphertext.size < 14) throw AEADBadTagException("Corrupt ADB vault payload")
        val ivLen = ciphertext[0].toInt() and 0xFF
        if (ivLen !in 12..16 || ciphertext.size <= 1 + ivLen + 16) {
            throw AEADBadTagException("Malformed ADB vault IV")
        }
        val iv = ciphertext.copyOfRange(1, 1 + ivLen)
        val body = ciphertext.copyOfRange(1 + ivLen, ciphertext.size)
        val secretKey = getExistingMasterKey()
            ?: throw AdbKeystoreInvalidatedException("Android Keystore master key missing")
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(associatedData)
            cipher.doFinal(body)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw AdbKeystoreInvalidatedException("Android Keystore master key permanently invalidated", e)
        } catch (e: UnrecoverableKeyException) {
            throw AdbKeystoreInvalidatedException("Android Keystore master key unrecoverable", e)
        }
    }

    override fun deleteMasterKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) ks.deleteEntry(keyAlias)
        }
    }

    private fun getExistingMasterKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return try {
            ks.getKey(keyAlias, null) as? SecretKey
        } catch (e: UnrecoverableKeyException) {
            throw AdbKeystoreInvalidatedException("Keystore key unrecoverable", e)
        }
    }

    private fun getOrCreateMasterKey(): SecretKey {
        getExistingMasterKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "csos_adb_vault_master_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Hardware-encrypted repository for Cover-Screen-OS's Wireless ADB RSA-2048 identity, X.509
 * client certificate, TOFU-pinned peer `adbd` fingerprints, and cached connect ports.
 *
 * Stored in `filesDir/adb_vault/vault.enc` (explicitly excluded from Android Auto Backup and
 * device transfers in `backup_rules.xml` & `data_extraction_rules.xml`).
 */
class AdbKeyVault(
    context: Context,
    private val cipher: AdbVaultCipher = AndroidKeystoreVaultCipher(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val vaultDir = File(context.applicationContext.filesDir, VAULT_DIR_NAME)
    private val vaultFile = File(vaultDir, VAULT_FILE_NAME)
    private val mutex = Mutex()

    @Volatile
    private var cachedRecord: StoredVaultRecord? = null

    data class ClientCredentials(
        val privateKey: PrivateKey,
        val certificate: X509Certificate,
        val adbPublicKeyAscii: String,
        val certificatePem: String,
        val keyVersion: Int
    )

    private data class StoredVaultRecord(
        val keyVersion: Int,
        val privateKeyPkcs8Base64: String,
        val certificateDerBase64: String,
        val adbPublicKeyAscii: String,
        val lastHost: String?,
        val lastConnectPort: Int?,
        val trustedPeers: List<AdbTrustedPeer>
    ) {
        fun toSnapshot(): AdbVaultSnapshot = AdbVaultSnapshot(
            hasIdentity = privateKeyPkcs8Base64.isNotBlank() && certificateDerBase64.isNotBlank(),
            keyVersion = keyVersion,
            lastHost = lastHost,
            lastConnectPort = lastConnectPort,
            trustedPeers = trustedPeers,
            keystoreInvalidated = false
        )
    }

    /** Loads current vault state (distinguishing missing vault from Keystore invalidation). */
    suspend fun readSnapshot(): AdbVaultSnapshot = mutex.withLock {
        withContext(ioDispatcher) {
            try {
                readRecordInternal()?.toSnapshot() ?: AdbVaultSnapshot()
            } catch (e: AdbKeystoreInvalidatedException) {
                Log.w(LOG_TAG, "ADB vault invalidated by Keystore state change")
                AdbVaultSnapshot(keystoreInvalidated = true)
            } catch (e: GeneralSecurityException) {
                Log.w(LOG_TAG, "ADB vault decryption failed: ${e.javaClass.simpleName}")
                AdbVaultSnapshot(keystoreInvalidated = true)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "ADB vault read error: ${e.javaClass.simpleName}")
                AdbVaultSnapshot()
            }
        }
    }

    /** Returns or generates the encrypted RSA-2048 identity & X.509 client certificate. */
    suspend fun getOrCreateCredentials(): ClientCredentials = mutex.withLock {
        val existing = withContext(ioDispatcher) {
            readRecordInternal()
        }
        if (existing != null) {
            return@withLock decodeCredentials(existing)
        }

        val generated = withContext(cryptoDispatcher) {
            AdbCryptoMaterial.generateIdentity()
        }
        val nextRecord = try {
            StoredVaultRecord(
                keyVersion = 1,
                privateKeyPkcs8Base64 = Base64.getEncoder().encodeToString(generated.privateKeyPkcs8),
                certificateDerBase64 = Base64.getEncoder().encodeToString(generated.certificateDer),
                adbPublicKeyAscii = generated.adbPublicKeyAscii,
                lastHost = null,
                lastConnectPort = null,
                trustedPeers = emptyList()
            )
        } finally {
            generated.zeroizePrivateKey()
        }

        withContext(ioDispatcher) {
            writeRecordInternal(nextRecord)
        }
        decodeCredentials(nextRecord)
    }

    /** Records a successfully paired local `adbd` peer fingerprint (TOFU pinning). */
    suspend fun recordPairedPeer(
        peerCertSha256: String,
        deviceLabel: String,
        host: String? = null,
        connectPort: Int? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ) = mutex.withLock {
        withContext(ioDispatcher) {
            val current = readRecordInternal() ?: error("ADB identity missing when saving paired peer")
            val normalizedSha = peerCertSha256.lowercase()
            val updatedPeers = (current.trustedPeers.filterNot { it.peerCertSha256 == normalizedSha } +
                AdbTrustedPeer(
                    peerCertSha256 = normalizedSha,
                    deviceLabel = deviceLabel.ifBlank { "This Device" },
                    pairedAtEpochMs = nowEpochMs,
                    lastConnectedAtEpochMs = nowEpochMs
                )).takeLast(MAX_TRUSTED_PEERS)

            val hostChanged = host != null && current.lastHost != null && host != current.lastHost
            val nextPort = when {
                connectPort != null -> connectPort
                hostChanged -> null
                else -> current.lastConnectPort
            }

            writeRecordInternal(
                current.copy(
                    lastHost = host ?: current.lastHost,
                    lastConnectPort = nextPort,
                    trustedPeers = updatedPeers
                )
            )
        }
    }

    /** Updates cached `(host, connectPort)` after NSD resolution or successful TLS connect. */
    suspend fun updateLastEndpoint(host: String, port: Int, nowEpochMs: Long = System.currentTimeMillis()) =
        mutex.withLock {
            withContext(ioDispatcher) {
                val current = readRecordInternal() ?: return@withContext
                val updatedPeers = current.trustedPeers.mapIndexed { idx, peer ->
                    if (idx == current.trustedPeers.lastIndex) {
                        peer.copy(lastConnectedAtEpochMs = nowEpochMs)
                    } else {
                        peer
                    }
                }
                writeRecordInternal(
                    current.copy(
                        lastHost = host,
                        lastConnectPort = port,
                        trustedPeers = updatedPeers
                    )
                )
            }
        }

    /** Checks whether [peerCertSha256] matches a previously TOFU-pinned peer in the vault. */
    suspend fun isPeerTrusted(peerCertSha256: String): Boolean = mutex.withLock {
        withContext(ioDispatcher) {
            val normalized = peerCertSha256.lowercase()
            val record = runCatching { readRecordInternal() }.getOrNull() ?: return@withContext false
            record.trustedPeers.any { it.peerCertSha256 == normalized }
        }
    }

    /** Rotates client RSA/X.509 identity and clears prior TOFU trusts (user-initiated reset). */
    suspend fun rotateAndResetVault() = mutex.withLock {
        withContext(ioDispatcher) {
            cachedRecord = null
            if (vaultFile.exists()) vaultFile.delete()
            cipher.deleteMasterKey()
        }
    }

    private fun decodeCredentials(record: StoredVaultRecord): ClientCredentials {
        val pkBytes = Base64.getDecoder().decode(record.privateKeyPkcs8Base64)
        val certBytes = Base64.getDecoder().decode(record.certificateDerBase64)
        return try {
            val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkBytes))
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
            val certPem = buildString {
                append("-----BEGIN CERTIFICATE-----\n")
                append(Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(certBytes))
                append("\n-----END CERTIFICATE-----\n")
            }
            ClientCredentials(
                privateKey = priv,
                certificate = cert,
                adbPublicKeyAscii = record.adbPublicKeyAscii,
                certificatePem = certPem,
                keyVersion = record.keyVersion
            )
        } finally {
            pkBytes.fill(0)
        }
    }

    private fun readRecordInternal(): StoredVaultRecord? {
        cachedRecord?.let { return it }
        if (!vaultFile.exists() || vaultFile.length() == 0L) return null
        val ciphertext = vaultFile.readBytes()
        val plaintext = cipher.decrypt(ciphertext, VAULT_AAD)
        return try {
            val parsed = parseRecordJson(plaintext.decodeToString())
            cachedRecord = parsed
            parsed
        } finally {
            plaintext.fill(0)
        }
    }

    private fun writeRecordInternal(record: StoredVaultRecord) {
        if (!vaultDir.exists()) vaultDir.mkdirs()
        val plainBytes = serializeRecordJson(record).toByteArray(Charsets.UTF_8)
        val sealed = try {
            cipher.encrypt(plainBytes, VAULT_AAD)
        } finally {
            plainBytes.fill(0)
        }
        val tmpFile = File(vaultDir, "$VAULT_FILE_NAME.tmp")
        java.io.FileOutputStream(tmpFile).use { fos ->
            fos.write(sealed)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmpFile.renameTo(vaultFile)) {
            tmpFile.delete()
            throw java.io.IOException("Failed to atomically replace ADB vault file")
        }
        cachedRecord = record
    }

    private fun serializeRecordJson(record: StoredVaultRecord): String {
        val root = JSONObject()
        root.put("keyVersion", record.keyVersion)
        root.put("privateKeyPkcs8", record.privateKeyPkcs8Base64)
        root.put("certificateDer", record.certificateDerBase64)
        root.put("adbPublicKeyAscii", record.adbPublicKeyAscii)
        record.lastHost?.let { root.put("lastHost", it) }
        record.lastConnectPort?.let { root.put("lastConnectPort", it) }
        val peersArr = JSONArray()
        for (peer in record.trustedPeers) {
            peersArr.put(
                JSONObject().apply {
                    put("sha256", peer.peerCertSha256)
                    put("label", peer.deviceLabel)
                    put("pairedAt", peer.pairedAtEpochMs)
                    put("lastConnectedAt", peer.lastConnectedAtEpochMs)
                }
            )
        }
        root.put("trustedPeers", peersArr)
        return root.toString()
    }

    private fun parseRecordJson(raw: String): StoredVaultRecord {
        val root = JSONObject(raw)
        val peersArr = root.optJSONArray("trustedPeers") ?: JSONArray()
        val peers = buildList {
            for (i in 0 until peersArr.length()) {
                val obj = peersArr.optJSONObject(i) ?: continue
                val sha = obj.optString("sha256").trim()
                if (sha.isNotEmpty()) {
                    add(
                        AdbTrustedPeer(
                            peerCertSha256 = sha,
                            deviceLabel = obj.optString("label", "This Device"),
                            pairedAtEpochMs = obj.optLong("pairedAt", 0L),
                            lastConnectedAtEpochMs = obj.optLong("lastConnectedAt", 0L)
                        )
                    )
                }
            }
        }
        val port = if (root.has("lastConnectPort")) root.optInt("lastConnectPort", -1).takeIf { it in 1..65535 } else null
        return StoredVaultRecord(
            keyVersion = root.optInt("keyVersion", 1),
            privateKeyPkcs8Base64 = root.getString("privateKeyPkcs8"),
            certificateDerBase64 = root.getString("certificateDer"),
            adbPublicKeyAscii = root.getString("adbPublicKeyAscii"),
            lastHost = root.optString("lastHost").takeIf { it.isNotBlank() },
            lastConnectPort = port,
            trustedPeers = peers
        )
    }

    companion object {
        private const val LOG_TAG = "AdbKeyVault"
        private const val VAULT_DIR_NAME = "adb_vault"
        private const val VAULT_FILE_NAME = "vault.enc"
        private const val MAX_TRUSTED_PEERS = 4
        private val VAULT_AAD = "csos-adb-vault-v1".toByteArray(Charsets.UTF_8)
    }
}
