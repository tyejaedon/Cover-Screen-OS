package com.tyejaedon.coverscreenos.adb.pairing

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin implementation of BoringSSL's SPAKE2 over Edwards25519 (`crypto/curve25519/spake25519.cc`)
 * and AOSP ADB Wireless Pairing's HKDF-SHA256 + AES-128-GCM session cipher (`adb/pairing_auth`).
 *
 * All curve points, cofactor-clearing `password_scalar` reductions, and transcript length prefixes
 * match BoringSSL / AOSP `adbd` byte-for-byte with zero native `.so` dependencies.
 */
internal class Spake25519Context(
    private val role: Role,
    private val myNameWithNull: ByteArray = if (role == Role.CLIENT) CLIENT_NAME_BYTES else SERVER_NAME_BYTES,
    private val theirNameWithNull: ByteArray = if (role == Role.CLIENT) SERVER_NAME_BYTES else CLIENT_NAME_BYTES,
    private val random: SecureRandom = SecureRandom()
) {
    enum class Role { CLIENT, SERVER }

    private var privateScalar: BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var passwordScalar: BigInteger? = null
    private var myMsg: ByteArray? = null
    private var consumed = false

    /** Generates this peer's 32-byte blinded SPAKE2 public message (`P* = x*B + w*M/N`). */
    fun generateMessage(password: ByteArray): ByteArray {
        check(myMsg == null) { "generateMessage already called" }

        val privBytes = ByteArray(64).also { random.nextBytes(it) }
        val x = fromLittleEndianUnsigned(privBytes).mod(L).multiply(EIGHT)
        privBytes.fill(0)
        privateScalar = x

        val p = Ed25519.scalarMult(Ed25519.B, x)

        val digest = MessageDigest.getInstance("SHA-512").digest(password)
        passwordHash = digest
        var w = fromLittleEndianUnsigned(digest).mod(L)
        // Replicate BoringSSL's cofactor-clearing hack on password_scalar (add L/2L/4L so (w & 7) == 0).
        if (w.testBit(0)) w = w.add(L)
        if (w.testBit(1)) w = w.add(L.shiftLeft(1))
        if (w.testBit(2)) w = w.add(L.shiftLeft(2))
        require(w.mod(EIGHT) == BigInteger.ZERO)
        passwordScalar = w

        val maskPoint = if (role == Role.CLIENT) Ed25519.M else Ed25519.N
        val mask = Ed25519.scalarMult(maskPoint, w)
        val pStar = Ed25519.add(p, mask)
        val encoded = Ed25519.encodePoint(pStar)
        myMsg = encoded
        return encoded.copyOf()
    }

    /** Processes the peer's 32-byte SPAKE2 message and returns the 64-byte shared key material. */
    fun processMessage(theirMsg: ByteArray): ByteArray {
        check(!consumed) { "SPAKE2 context already consumed" }
        consumed = true
        val ourMsg = checkNotNull(myMsg) { "Call generateMessage before processMessage" }
        val x = checkNotNull(privateScalar)
        val w = checkNotNull(passwordScalar)
        val pHash = checkNotNull(passwordHash)

        require(theirMsg.size == 32) { "Expected 32-byte SPAKE2 peer message, got ${theirMsg.size}" }
        val qStar = Ed25519.decodePoint(theirMsg)
        val peerMaskPoint = if (role == Role.CLIENT) Ed25519.N else Ed25519.M
        val peerMask = Ed25519.scalarMult(peerMaskPoint, w)
        val q = Ed25519.add(qStar, Ed25519.negate(peerMask))
        val dhShared = Ed25519.scalarMult(q, x)
        val dhSharedEncoded = Ed25519.encodePoint(dhShared)

        val sha = MessageDigest.getInstance("SHA-512")
        if (role == Role.CLIENT) {
            updateWithLengthPrefix(sha, myNameWithNull)
            updateWithLengthPrefix(sha, theirNameWithNull)
            updateWithLengthPrefix(sha, ourMsg)
            updateWithLengthPrefix(sha, theirMsg)
        } else {
            updateWithLengthPrefix(sha, theirNameWithNull)
            updateWithLengthPrefix(sha, myNameWithNull)
            updateWithLengthPrefix(sha, theirMsg)
            updateWithLengthPrefix(sha, ourMsg)
        }
        updateWithLengthPrefix(sha, dhSharedEncoded)
        updateWithLengthPrefix(sha, pHash)

        val result = sha.digest()
        zeroize()
        return result
    }

    fun zeroize() {
        privateScalar = null
        passwordScalar = null
        passwordHash?.fill(0)
        passwordHash = null
    }

    private fun updateWithLengthPrefix(sha: MessageDigest, data: ByteArray) {
        val lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(data.size.toLong())
            .array()
        sha.update(lenBytes)
        sha.update(data)
    }

    companion object {
        // C strings in AOSP pairing_auth.cpp use sizeof(kClientName) / sizeof(kServerName) including trailing '\0' (16 bytes).
        internal val CLIENT_NAME_BYTES = "adb pair client\u0000".toByteArray(Charsets.US_ASCII)
        internal val SERVER_NAME_BYTES = "adb pair server\u0000".toByteArray(Charsets.US_ASCII)

        private val EIGHT = BigInteger.valueOf(8L)
        private val L = BigInteger.ONE.shiftLeft(252)
            .add(BigInteger("27742317777372353535851937790883648493"))

        internal fun fromLittleEndianUnsigned(bytes: ByteArray): BigInteger {
            val be = ByteArray(bytes.size)
            for (i in bytes.indices) {
                be[i] = bytes[bytes.size - 1 - i]
            }
            return BigInteger(1, be)
        }
    }
}

/**
 * AOSP `adb/pairing_auth/aes_128_gcm.cpp` symmetric tunnel cipher derived via HKDF-SHA256.
 */
internal class AdbPairingAesGcm(keyMaterial: ByteArray) {
    private val keyBytes: ByteArray = hkdfSha256(
        ikm = keyMaterial,
        info = HKDF_INFO,
        outputLen = 16
    )
    private val keySpec = SecretKeySpec(keyBytes, "AES")
    private var encSequence = 0L
    private var decSequence = 0L

    fun encrypt(plaintext: ByteArray): ByteArray {
        val nonce = buildSequenceNonce(encSequence)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        val sealed = cipher.doFinal(plaintext)
        encSequence++
        return sealed
    }

    fun decrypt(ciphertext: ByteArray): ByteArray {
        val nonce = buildSequenceNonce(decSequence)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        val plain = cipher.doFinal(ciphertext)
        decSequence++
        return plain
    }

    fun zeroize() {
        keyBytes.fill(0)
    }

    private fun buildSequenceNonce(seq: Long): ByteArray {
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(seq)
            .putInt(0)
            .array()
    }

    companion object {
        private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)

        internal fun hkdfSha256(ikm: ByteArray, info: ByteArray, outputLen: Int): ByteArray {
            val extractMac = Mac.getInstance("HmacSHA256")
            extractMac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
            val prk = extractMac.doFinal(ikm)

            val expandMac = Mac.getInstance("HmacSHA256")
            expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
            val out = ByteArray(outputLen)
            var t = ByteArray(0)
            var offset = 0
            var counter = 1
            while (offset < outputLen) {
                expandMac.reset()
                expandMac.update(t)
                expandMac.update(info)
                expandMac.update(counter.toByte())
                t = expandMac.doFinal()
                val copyLen = minOf(t.size, outputLen - offset)
                System.arraycopy(t, 0, out, offset, copyLen)
                offset += copyLen
                counter++
            }
            prk.fill(0)
            return out
        }
    }
}

/** Minimal constant-structure Twisted Edwards Ed25519 arithmetic over `BigInteger`. */
internal object Ed25519 {
    data class Point(val x: BigInteger, val y: BigInteger)

    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D: BigInteger = BigInteger("-121665")
        .multiply(BigInteger("121666").modInverse(P))
        .mod(P)
    private val TWO = BigInteger.valueOf(2L)
    private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P)
    private val P_MINUS_5_DIV_8 = P.subtract(BigInteger.valueOf(5)).divide(BigInteger.valueOf(8))

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE)

    val B = Point(
        x = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202"),
        y = BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")
    )

    // Exact BoringSSL spake25519.cc N and M constants.
    val N = Point(
        x = BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"),
        y = BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000")
    )

    val M = Point(
        x = BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"),
        y = BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")
    )

    fun isOnCurve(pt: Point): Boolean {
        val x2 = pt.x.multiply(pt.x).mod(P)
        val y2 = pt.y.multiply(pt.y).mod(P)
        val lhs = y2.subtract(x2).mod(P)
        val rhs = BigInteger.ONE.add(D.multiply(x2).mod(P).multiply(y2).mod(P)).mod(P)
        return lhs == rhs
    }

    fun negate(pt: Point): Point = Point(P.subtract(pt.x).mod(P), pt.y)

    fun add(a: Point, b: Point): Point {
        val x1x2 = a.x.multiply(b.x).mod(P)
        val y1y2 = a.y.multiply(b.y).mod(P)
        val x1y2 = a.x.multiply(b.y).mod(P)
        val y1x2 = a.y.multiply(b.x).mod(P)
        val dxy = D.multiply(x1x2).mod(P).multiply(y1y2).mod(P)
        val x3 = x1y2.add(y1x2).mod(P)
            .multiply(BigInteger.ONE.add(dxy).mod(P).modInverse(P))
            .mod(P)
        val y3 = y1y2.add(x1x2).mod(P)
            .multiply(BigInteger.ONE.subtract(dxy).mod(P).modInverse(P))
            .mod(P)
        return Point(x3, y3)
    }

    fun scalarMult(pt: Point, scalar: BigInteger): Point {
        if (scalar.signum() == 0) return IDENTITY
        var result = IDENTITY
        var base = pt
        val bits = scalar.bitLength()
        for (i in 0 until bits) {
            if (scalar.testBit(i)) {
                result = add(result, base)
            }
            base = add(base, base)
        }
        return result
    }

    fun encodePoint(pt: Point): ByteArray {
        val out = ByteArray(32)
        val yBytes = pt.y.mod(P).toByteArray()
        // Copy big-endian yBytes reversed into little-endian 32-byte buffer.
        for (i in yBytes.indices) {
            val leIndex = yBytes.size - 1 - i
            if (leIndex in 0 until 32) {
                out[leIndex] = yBytes[i]
            }
        }
        if (pt.x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        } else {
            out[31] = (out[31].toInt() and 0x7F).toByte()
        }
        return out
    }

    fun decodePoint(encoded: ByteArray): Point {
        require(encoded.size == 32) { "Ed25519 point must be 32 bytes" }
        val signBit = (encoded[31].toInt() and 0x80) != 0
        val yCopy = encoded.copyOf()
        yCopy[31] = (yCopy[31].toInt() and 0x7F).toByte()
        val y = Spake25519Context.fromLittleEndianUnsigned(yCopy)
        require(y < P) { "Non-canonical y coordinate" }

        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        // x = u * v^3 * (u * v^7)^((p-5)/8) mod p
        val v3 = v.modPow(BigInteger.valueOf(3), P)
        val v7 = v3.multiply(v3).mod(P).multiply(v).mod(P)
        var x = u.multiply(v3).mod(P)
            .multiply(u.multiply(v7).mod(P).modPow(P_MINUS_5_DIV_8, P))
            .mod(P)

        val check = v.multiply(x).mod(P).multiply(x).mod(P)
        if (check != u) {
            if (check == P.subtract(u).mod(P)) {
                x = x.multiply(SQRT_M1).mod(P)
            } else {
                throw IllegalArgumentException("Point is not on Ed25519 curve")
            }
        }
        if (x == BigInteger.ZERO && signBit) {
            throw IllegalArgumentException("Invalid negative zero x coordinate")
        }
        if (x.testBit(0) != signBit) {
            x = P.subtract(x).mod(P)
        }
        val pt = Point(x, y)
        require(isOnCurve(pt)) { "Decoded point failed curve equation" }
        return pt
    }
}
