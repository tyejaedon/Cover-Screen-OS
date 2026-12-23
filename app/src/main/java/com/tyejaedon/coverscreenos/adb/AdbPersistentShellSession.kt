package com.tyejaedon.coverscreenos.adb

import android.annotation.SuppressLint
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.util.Log
import com.tyejaedon.coverscreenos.adb.pairing.AdbPairingClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Persistent ADB-over-TLS 1.3 client keeping one encrypted `A_CNXN` session open while the cover
 * launcher is active and opening clean per-command `shell,v2,raw:<cmd>` streams over it.
 *
 * Security model (aligned with AOSP `adbd` and `WADB` blueprint):
 * - AOSP `adbd` generates an ephemeral self-signed TLS cert for `_adb-tls-connect._tcp` that is
 *   separate from `_adb-tls-pairing._tcp` and rotates on Wireless Debugging restarts.
 * - Mutual TLS proves Cover-Screen-OS owns the paired RSA-2048 key in `/data/misc/adb/adb_keys`.
 * - After `A_CNXN`, [verifyLocalAdbdPeer] opens a `localabstract:` stream to an app-owned
 *   [LocalServerSocket], verifies the kernel-enforced `SO_PEERCRED` UID is `SHELL_UID` or `0`,
 *   and validates a random challenge over the ADB stream to rule out localhost port-squatting MITM.
 *
 * Using per-command `shell,v2,raw:` streams eliminates PTY echo, `\r\n` translation, prompt bleed,
 * sentinel collisions, and framing drift between pipelined commands.
 */
class AdbPersistentShellSession(
    private val keyVault: AdbKeyVault
) {
    private val sessionMutex = Mutex()
    private val nextStreamId = AtomicInteger(1)

    @Volatile
    private var rawSocket: Socket? = null
    @Volatile
    private var tlsSocket: SSLSocket? = null
    @Volatile
    private var input: DataInputStream? = null
    @Volatile
    private var output: DataOutputStream? = null
    @Volatile
    private var maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD
    @Volatile
    private var activeEndpoint: AdbEndpoint? = null

    val isConnected: Boolean
        get() = rawSocket?.isClosed == false && input != null && output != null && activeEndpoint != null

    val currentEndpoint: AdbEndpoint?
        get() = activeEndpoint

    /** Opens TLS 1.3 ADB session and verifies the local `adbd` peer UID if not already connected. */
    suspend fun connect(
        host: String,
        port: Int,
        tcpTimeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS
    ): Boolean = sessionMutex.withLock {
        if (isConnected && activeEndpoint?.host == host && activeEndpoint?.port == port) {
            return@withLock true
        }
        closeLocked()
        connectInternal(host, port, tcpTimeoutMs)
    }

    /** Executes [command] over a clean `shell,v2,raw:` stream, reconnecting once if the socket closed. */
    suspend fun executePipelined(
        command: String,
        timeoutMs: Int = DEFAULT_COMMAND_TIMEOUT_MS,
        reconnectOnFailure: (suspend () -> AdbEndpoint?)? = null
    ): Pair<Int, String>? = sessionMutex.withLock {
        if (isConnected) {
            val firstAttempt = withContext(Dispatchers.IO) {
                runCatching { executeCommandStreamLocked(command, timeoutMs) }
            }
            if (firstAttempt.isSuccess) {
                return@withLock firstAttempt.getOrNull()
            }
            Log.w(LOG_TAG, "ADB shell,v2,raw stream failed (${firstAttempt.exceptionOrNull()?.message}); reconnecting")
            withContext(Dispatchers.IO) { closeLocked() }
        }

        val endpoint = reconnectOnFailure?.invoke() ?: return@withLock null
        val reconnected = connectInternal(endpoint.host, endpoint.port, DEFAULT_TCP_TIMEOUT_MS)
        if (!reconnected) return@withLock null

        withContext(Dispatchers.IO) {
            runCatching {
                executeCommandStreamLocked(command, timeoutMs)
            }.onFailure { error ->
                Log.w(LOG_TAG, "ADB shell,v2,raw command failed after reconnect: ${error.message}")
                closeLocked()
            }.getOrNull()
        }
    }

    /** Closes the persistent TLS socket cleanly (e.g., on screen-off/unfold). */
    suspend fun closeGracefully() = sessionMutex.withLock {
        withContext(Dispatchers.IO) {
            closeLocked()
        }
    }

    private suspend fun connectInternal(host: String, port: Int, tcpTimeoutMs: Int): Boolean {
        val credentials = try {
            keyVault.getOrCreateCredentials()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "ADB vault credentials unavailable (${e.javaClass.simpleName}): ${e.message}")
            return false
        }
        return withContext(Dispatchers.IO) {
            try {
                val socket = Socket().apply {
                    tcpNoDelay = true
                    soTimeout = DEFAULT_HANDSHAKE_TIMEOUT_MS
                    connect(InetSocketAddress(host, port), tcpTimeoutMs)
                }
                rawSocket = socket
                var inStream = DataInputStream(socket.inputStream)
                var outStream = DataOutputStream(socket.outputStream)

                // Send initial CNXN banner.
                writeAdbPacket(
                    out = outStream,
                    command = A_CNXN,
                    arg0 = A_VERSION,
                    arg1 = DEFAULT_MAX_PAYLOAD,
                    payload = CNXN_BANNER
                )

                var response = readAdbPacket(inStream)
                if (response.command == A_STLS) {
                    writeAdbPacket(outStream, A_STLS, A_STLS_VERSION, 0, ByteArray(0))
                    val ssl = upgradeToTls13(socket, host, port, credentials)
                    tlsSocket = ssl
                    inStream = DataInputStream(ssl.inputStream)
                    outStream = DataOutputStream(ssl.outputStream)
                    response = readAdbPacket(inStream)
                }

                var authAttempts = 0
                var sentPublicKey = false
                while (response.command == A_AUTH && authAttempts < MAX_AUTH_ATTEMPTS) {
                    authAttempts++
                    if (response.arg0 == AUTH_TOKEN) {
                        if (!sentPublicKey && authAttempts == 1) {
                            val sig = signAuthToken(credentials.privateKey, response.payload)
                            writeAdbPacket(outStream, A_AUTH, AUTH_SIGNATURE, 0, sig)
                            response = readAdbPacket(inStream)
                        } else if (!sentPublicKey) {
                            sentPublicKey = true
                            val pubPayload = (credentials.adbPublicKeyAscii + "\u0000").toByteArray(Charsets.US_ASCII)
                            writeAdbPacket(outStream, A_AUTH, AUTH_RSAPUBLICKEY, 0, pubPayload)
                            response = readAdbPacket(inStream)
                        } else {
                            break
                        }
                    } else {
                        break
                    }
                }

                if (response.command != A_CNXN) {
                    closeLocked()
                    return@withContext false
                }

                maxPayloadBytes = response.arg1.coerceIn(4096, DEFAULT_MAX_PAYLOAD)
                input = inStream
                output = outStream

                if (!verifyLocalAdbdPeer(inStream, outStream, tlsSocket ?: socket)) {
                    Log.w(LOG_TAG, "Rejected ADB peer: SO_PEERCRED verification failed")
                    closeLocked()
                    return@withContext false
                }

                activeEndpoint = AdbEndpoint(host = host, port = port, serviceName = "connected")
                true
            } catch (e: Exception) {
                Log.w(LOG_TAG, "ADB TLS connect failed (${e.javaClass.simpleName}): ${e.message}")
                closeLocked()
                false
            }
        }
    }

    private fun upgradeToTls13(
        socket: Socket,
        host: String,
        port: Int,
        credentials: AdbKeyVault.ClientCredentials
    ): SSLSocket {
        // AOSP adbd uses separate ephemeral self-signed certs for pairing vs connect; peer identity
        // is verified immediately post-handshake via kernel SO_PEERCRED + random challenge in
        // verifyLocalAdbdPeer() while adbd validates our client RSA cert via mTLS.
        @SuppressLint("CustomX509TrustManager")
        val ephemeralAdbdTrustManager = object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) {
                    throw CertificateException("Missing adbd TLS certificate")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLSv1.3")
        sslContext.init(
            arrayOf<KeyManager>(AdbPairingClient.singleIdentityKeyManager(credentials)),
            arrayOf<TrustManager>(ephemeralAdbdTrustManager),
            SecureRandom()
        )
        return (sslContext.socketFactory.createSocket(socket, host, port, true) as SSLSocket).apply {
            enabledProtocols = arrayOf("TLSv1.3")
            useClientMode = true
            soTimeout = DEFAULT_HANDSHAKE_TIMEOUT_MS
            startHandshake()
        }
    }

    /**
     * Proves the connected TLS endpoint is the local Android `adbd` daemon (UID `SHELL_UID` or `0`)
     * by asking it to connect to a one-shot app-owned abstract Unix domain socket and echo a random
     * challenge back through the ADB stream.
     */
    private fun verifyLocalAdbdPeer(
        inStream: DataInputStream,
        outStream: DataOutputStream,
        sock: Socket
    ): Boolean {
        val random = SecureRandom()
        val nonceBytes = ByteArray(16).also(random::nextBytes)
        val challenge = ByteArray(32).also(random::nextBytes)
        val socketName = "csos_adb_" + nonceBytes.joinToString("") { "%02x".format(it) }

        val serverSocket = try {
            LocalServerSocket(socketName)
        } catch (e: IOException) {
            Log.w(LOG_TAG, "Unable to bind localabstract verification socket: ${e.message}")
            return false
        }

        val acceptDone = CountDownLatch(1)
        val peerVerified = AtomicReference<Boolean>(false)
        val receivedChallenge = AtomicReference<ByteArray?>(null)
        val acceptThread = Thread {
            var accepted: LocalSocket? = null
            try {
                accepted = serverSocket.accept()
                val uid = accepted.peerCredentials.uid
                if (uid != Process.SHELL_UID && uid != 0) {
                    Log.w(LOG_TAG, "Unexpected localabstract peer uid=$uid")
                    peerVerified.set(false)
                    return@Thread
                }
                peerVerified.set(true)
                accepted.outputStream.write(challenge)
                accepted.outputStream.flush()
                receivedChallenge.set(challenge)
            } catch (_: Exception) {
                // Handled by caller timeout / result check.
            } finally {
                runCatching { accepted?.close() }
                acceptDone.countDown()
            }
        }.apply {
            isDaemon = true
            name = "adb-peercred-check"
            start()
        }

        val localId = nextStreamId.getAndIncrement()
        var remoteId = 0
        try {
            sock.soTimeout = PEER_VERIFY_TIMEOUT_MS
            val destination = "localabstract:$socketName\u0000".toByteArray(Charsets.US_ASCII)
            writeAdbPacket(outStream, A_OPEN, localId, 0, destination)

            val received = ByteArrayOutputStream()
            while (received.size() < challenge.size) {
                val pkt = readAdbPacket(inStream)
                when (pkt.command) {
                    A_OKAY -> if (pkt.arg1 == localId) remoteId = pkt.arg0
                    A_WRTE -> if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                        writeAdbPacket(outStream, A_OKAY, localId, remoteId, ByteArray(0))
                        received.write(pkt.payload)
                    }
                    A_CLSE -> if (pkt.arg1 == localId) {
                        break
                    }
                }
            }

            if (remoteId != 0) {
                runCatching { writeAdbPacket(outStream, A_CLSE, localId, remoteId, ByteArray(0)) }
            }
            if (!acceptDone.await(PEER_VERIFY_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)) {
                return false
            }
            val expected = receivedChallenge.get() ?: return false
            return peerVerified.get() == true && received.toByteArray().contentEquals(expected)
        } finally {
            runCatching { serverSocket.close() }
            acceptThread.interrupt()
        }
    }

    private fun executeCommandStreamLocked(command: String, timeoutMs: Int): Pair<Int, String> {
        val inStream = input ?: throw IOException("ADB input stream closed")
        val outStream = output ?: throw IOException("ADB output stream closed")
        val sock = tlsSocket ?: rawSocket ?: throw IOException("ADB socket closed")

        val localId = nextStreamId.getAndIncrement()
        val destination = "$SHELL_V2_RAW_PREFIX$command\u0000".toByteArray(Charsets.UTF_8)
        require(destination.size <= maxPayloadBytes) {
            "ADB command exceeds maxPayloadBytes ($maxPayloadBytes)"
        }

        sock.soTimeout = timeoutMs
        writeAdbPacket(outStream, A_OPEN, localId, 0, destination)

        var remoteId = 0
        var exitCode: Int? = null
        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()
        val v2Remainder = ByteArrayOutputStream()

        while (true) {
            val pkt = readAdbPacket(inStream)
            when (pkt.command) {
                A_OKAY -> {
                    if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                    }
                }
                A_WRTE -> {
                    if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                        writeAdbPacket(outStream, A_OKAY, localId, remoteId, ByteArray(0))
                        v2Remainder.write(pkt.payload)
                        val parsedExit = drainShellV2SubPacketsWithExit(v2Remainder, stdoutBuf, stderrBuf)
                        if (parsedExit != null) {
                            exitCode = parsedExit
                        }
                    }
                }
                A_CLSE -> {
                    if (pkt.arg1 == localId) {
                        if (remoteId != 0) {
                            runCatching { writeAdbPacket(outStream, A_CLSE, localId, remoteId, ByteArray(0)) }
                        }
                        val outStr = stdoutBuf.toString(Charsets.UTF_8.name()).trimEnd()
                        val errStr = stderrBuf.toString(Charsets.UTF_8.name()).trim()
                        val combined = when {
                            errStr.isEmpty() -> outStr
                            outStr.isEmpty() -> errStr
                            else -> "$outStr\n$errStr"
                        }
                        if (exitCode == null && remoteId == 0) {
                            throw EOFException("adbd refused shell,v2,raw stream open")
                        }
                        return (exitCode ?: 0) to combined
                    }
                }
            }
        }
    }

    private fun closeLocked() {
        activeEndpoint = null
        input = null
        output = null
        runCatching { tlsSocket?.close() }
        runCatching { rawSocket?.close() }
        tlsSocket = null
        rawSocket = null
    }

    internal data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray
    )

    companion object {
        private const val LOG_TAG = "AdbPersistentShell"
        private const val DEFAULT_TCP_TIMEOUT_MS = 400
        private const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 3_000
        private const val PEER_VERIFY_TIMEOUT_MS = 2_000
        private const val DEFAULT_COMMAND_TIMEOUT_MS = 2_500
        private const val DEFAULT_MAX_PAYLOAD = 256 * 1024
        private const val MAX_AUTH_ATTEMPTS = 2

        internal const val A_SYNC = 0x434e5953
        internal const val A_CNXN = 0x4e584e43
        internal const val A_AUTH = 0x48545541
        internal const val A_OPEN = 0x4e45504f
        internal const val A_OKAY = 0x59414b4f
        internal const val A_CLSE = 0x45534c43
        internal const val A_WRTE = 0x45545257
        internal const val A_STLS = 0x534c5453

        internal const val A_VERSION = 0x01000001
        internal const val A_STLS_VERSION = 0x01000000

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3

        internal const val SHELL_V2_ID_STDIN: Byte = 0
        internal const val SHELL_V2_ID_STDOUT: Byte = 1
        internal const val SHELL_V2_ID_STDERR: Byte = 2
        internal const val SHELL_V2_ID_EXIT: Byte = 3

        internal const val SHELL_V2_RAW_PREFIX = "shell,v2,raw:"

        private val CNXN_BANNER = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,fixed_push_symlink_timestamp,abb_exec,remount_shell,track_app,sendrecv_v2,sendrecv_v2_brotli,sendrecv_v2_lz4,sendrecv_v2_zstd,sendrecv_v2_dry_run_send,openscreen_mdns\u0000"
            .toByteArray(Charsets.US_ASCII)

        internal fun encodeAdbPacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray): ByteArray {
            val crc = payloadChecksum(payload)
            return ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command)
                .putInt(arg0)
                .putInt(arg1)
                .putInt(payload.size)
                .putInt(crc)
                .putInt(command xor -1)
                .put(payload)
                .array()
        }

        internal fun writeAdbPacket(
            out: DataOutputStream,
            command: Int,
            arg0: Int,
            arg1: Int,
            payload: ByteArray
        ) {
            out.write(encodeAdbPacket(command, arg0, arg1, payload))
            out.flush()
        }

        internal fun readAdbPacket(input: DataInputStream): AdbPacket {
            val header = ByteArray(24)
            input.readFully(header)
            val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buf.getInt()
            val arg0 = buf.getInt()
            val arg1 = buf.getInt()
            val len = buf.getInt()
            buf.getInt() // data_crc32
            val magic = buf.getInt()
            require(magic == (command xor -1)) { "Invalid ADB packet magic" }
            require(len in 0..(1024 * 1024)) { "Invalid ADB packet length: $len" }
            val payload = ByteArray(len)
            if (len > 0) input.readFully(payload)
            return AdbPacket(command = command, arg0 = arg0, arg1 = arg1, payload = payload)
        }

        internal fun encodeShellV2Packet(id: Byte, payload: ByteArray): ByteArray {
            return ByteBuffer.allocate(5 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(id)
                .putInt(payload.size)
                .put(payload)
                .array()
        }

        internal fun drainShellV2SubPackets(
            buffer: ByteArrayOutputStream,
            stdoutOut: ByteArrayOutputStream,
            stderrOut: ByteArrayOutputStream
        ): Boolean {
            val beforeStdout = stdoutOut.size()
            val beforeStderr = stderrOut.size()
            drainShellV2SubPacketsWithExit(buffer, stdoutOut, stderrOut)
            return stdoutOut.size() > beforeStdout || stderrOut.size() > beforeStderr
        }

        /**
         * Drains complete `shell,v2:` sub-packets from [buffer] into [stdoutOut]/[stderrOut],
         * retaining any partial trailing sub-packet bytes and returning the unsigned exit code
         * when a `SHELL_V2_ID_EXIT` frame is parsed.
         */
        internal fun drainShellV2SubPacketsWithExit(
            buffer: ByteArrayOutputStream,
            stdoutOut: ByteArrayOutputStream,
            stderrOut: ByteArrayOutputStream
        ): Int? {
            val bytes = buffer.toByteArray()
            var offset = 0
            var exitCode: Int? = null
            while (offset + 5 <= bytes.size) {
                val id = bytes[offset]
                val len = ByteBuffer.wrap(bytes, offset + 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (len < 0 || offset + 5 + len > bytes.size) {
                    break
                }
                val start = offset + 5
                when (id) {
                    SHELL_V2_ID_STDOUT -> stdoutOut.write(bytes, start, len)
                    SHELL_V2_ID_STDERR -> stderrOut.write(bytes, start, len)
                    SHELL_V2_ID_EXIT -> if (len >= 1) {
                        exitCode = bytes[start].toInt() and 0xFF
                    }
                }
                offset += 5 + len
            }
            if (offset > 0) {
                buffer.reset()
                if (offset < bytes.size) {
                    buffer.write(bytes, offset, bytes.size - offset)
                }
            }
            return exitCode
        }

        internal fun payloadChecksum(payload: ByteArray): Int {
            var sum = 0
            for (b in payload) {
                sum += b.toInt() and 0xFF
            }
            return sum
        }

        // Classic ADB AUTH_SIGNATURE uses PKCS#1 v1.5 SHA-1 DigestInfo over the 20-byte token.
        private fun signAuthToken(privateKey: java.security.PrivateKey, token: ByteArray): ByteArray {
            val sha1DigestInfoPrefix = byteArrayOf(
                0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
                0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
            )
            val paddedInput = sha1DigestInfoPrefix + token
            val sig = Signature.getInstance("NONEwithRSA")
            sig.initSign(privateKey)
            sig.update(paddedInput)
            return sig.sign()
        }
    }
}
