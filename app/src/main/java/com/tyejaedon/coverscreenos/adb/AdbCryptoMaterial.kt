package com.tyejaedon.coverscreenos.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin cryptographic helper generating ADB-compatible RSA-2048 keys, Android `libmincrypt`
 * binary public-key structs, and DER-encoded self-signed X.509 v3 client certificates with zero
 * native `.so` or BouncyCastle bloat.
 */
object AdbCryptoMaterial {

    private const val RSA_KEY_SIZE_BITS = 2048
    private const val RSA_WORDS = 64 // 2048 / 32
    private const val ADB_RSA_STRUCT_BYTES = 524 // 4 + 4 + 256 + 256 + 4
    private const val CLIENT_KEY_COMMENT = "cover-screen-os@local"

    data class GeneratedIdentity(
        val privateKeyPkcs8: ByteArray,
        val certificateDer: ByteArray,
        val adbPublicKeyAscii: String
    ) {
        fun loadPrivateKey(): PrivateKey =
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privateKeyPkcs8))

        fun loadCertificate(): X509Certificate =
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certificateDer)) as X509Certificate

        fun zeroizePrivateKey() {
            privateKeyPkcs8.fill(0)
        }
    }

    /** Generates a fresh RSA-2048 keypair, self-signed X.509 v3 certificate, and ADB pubkey string. */
    fun generateIdentity(
        nowEpochMs: Long = System.currentTimeMillis(),
        validityDays: Long = 3650L
    ): GeneratedIdentity {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(
            RSAKeyGenParameterSpec(RSA_KEY_SIZE_BITS, RSAKeyGenParameterSpec.F4),
            SecureRandom()
        )
        val keyPair = generator.generateKeyPair()
        val rsaPub = keyPair.public as RSAPublicKey
        val adbStruct = encodeAdbMincryptPublicKey(rsaPub)
        val adbPublicKeyAscii = Base64.getEncoder().encodeToString(adbStruct) + " $CLIENT_KEY_COMMENT"
        val certDer = buildSelfSignedX509Der(
            publicKeyEncoded = keyPair.public.encoded,
            privateKey = keyPair.private,
            notBeforeMs = nowEpochMs - 86_400_000L,
            notAfterMs = nowEpochMs + validityDays * 86_400_000L
        )
        return GeneratedIdentity(
            privateKeyPkcs8 = keyPair.private.encoded,
            certificateDer = certDer,
            adbPublicKeyAscii = adbPublicKeyAscii
        )
    }

    /**
     * Encodes an RSA-2048 public key into Android `libmincrypt`'s 524-byte little-endian `RSAPublicKey`
     * wire structure (`len`, `n0inv`, `n[64]`, `rr[64]`, `exponent`).
     */
    internal fun encodeAdbMincryptPublicKey(publicKey: RSAPublicKey): ByteArray {
        val modulus = publicKey.modulus
        require(modulus.bitLength() == RSA_KEY_SIZE_BITS) {
            "ADB requires RSA-2048 public key, got ${modulus.bitLength()} bits"
        }

        val wordBase = BigInteger.ONE.shiftLeft(32)
        val n0inv = wordBase.subtract(modulus.mod(wordBase).modInverse(wordBase)).toInt()

        val r = BigInteger.ONE.shiftLeft(RSA_KEY_SIZE_BITS)
        val rr = r.multiply(r).mod(modulus)

        val buf = ByteBuffer.allocate(ADB_RSA_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(RSA_WORDS)
        buf.putInt(n0inv)
        putBigIntWordsLittleEndian(buf, modulus, RSA_WORDS)
        putBigIntWordsLittleEndian(buf, rr, RSA_WORDS)
        buf.putInt(publicKey.publicExponent.toInt())
        return buf.array()
    }

    /** Computes uppercase colon-free SHA-256 hex fingerprint of an X.509 certificate DER encoding. */
    fun sha256Fingerprint(certificate: X509Certificate): String =
        sha256Hex(certificate.encoded)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString(separator = "") { b -> "%02x".format(b.toInt() and 0xFF) }
    }

    private fun putBigIntWordsLittleEndian(buf: ByteBuffer, value: BigInteger, words: Int) {
        val mask = BigInteger.valueOf(0xFFFF_FFFFL)
        var remaining = value
        repeat(words) {
            buf.putInt(remaining.and(mask).toInt())
            remaining = remaining.shiftRight(32)
        }
    }

    private fun buildSelfSignedX509Der(
        publicKeyEncoded: ByteArray,
        privateKey: PrivateKey,
        notBeforeMs: Long,
        notAfterMs: Long
    ): ByteArray {
        val serialBytes = ByteArray(8).also { SecureRandom().nextBytes(it) }
        serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
        if (serialBytes[0].toInt() == 0) serialBytes[0] = 0x01

        val versionTag = derTagged(0xA0, derInteger(byteArrayOf(0x02))) // v3 = 2
        val serialDer = derInteger(serialBytes)
        val sigAlgDer = derSequence(
            derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)), // sha256WithRSAEncryption
            byteArrayOf(0x05, 0x00)
        )
        val nameDer = derSequence(
            derSet(
                derSequence(
                    derOid(byteArrayOf(0x55, 0x04, 0x03)), // CN
                    derUtf8String("Cover-Screen-OS")
                )
            )
        )
        val validityDer = derSequence(
            derGeneralizedTime(notBeforeMs),
            derGeneralizedTime(notAfterMs)
        )
        val basicConstraintsExt = derTagged(
            0xA3,
            derSequence(
                derSequence(
                    derOid(byteArrayOf(0x55, 0x1D, 0x13)), // basicConstraints
                    derOctetString(derSequence())
                )
            )
        )

        val tbsCertificate = derSequence(
            versionTag,
            serialDer,
            sigAlgDer,
            nameDer,
            validityDer,
            nameDer,
            publicKeyEncoded,
            basicConstraintsExt
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(tbsCertificate)
        val signatureBytes = signer.sign()
        val sigBitString = derBitString(signatureBytes)

        return derSequence(tbsCertificate, sigAlgDer, sigBitString)
    }

    private fun derSequence(vararg items: ByteArray): ByteArray = derWrap(0x30, concat(*items))
    private fun derSet(vararg items: ByteArray): ByteArray = derWrap(0x31, concat(*items))
    private fun derTagged(tag: Int, content: ByteArray): ByteArray = derWrap(tag, content)
    private fun derOid(bytes: ByteArray): ByteArray = derWrap(0x06, bytes)
    private fun derOctetString(bytes: ByteArray): ByteArray = derWrap(0x04, bytes)
    private fun derUtf8String(text: String): ByteArray = derWrap(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derInteger(positiveMagnitude: ByteArray): ByteArray {
        val padded = if ((positiveMagnitude[0].toInt() and 0x80) != 0) {
            byteArrayOf(0x00) + positiveMagnitude
        } else {
            positiveMagnitude
        }
        return derWrap(0x02, padded)
    }

    private fun derBitString(bytes: ByteArray): ByteArray =
        derWrap(0x03, byteArrayOf(0x00) + bytes)

    private fun derGeneralizedTime(epochMs: Long): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derWrap(0x18, fmt.format(Date(epochMs)).toByteArray(Charsets.US_ASCII))
    }

    private fun derWrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (a in arrays) {
            System.arraycopy(a, 0, out, offset, a.size)
            offset += a.size
        }
        return out
    }
}
