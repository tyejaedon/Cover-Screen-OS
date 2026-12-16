package com.tyejaedon.coverscreenos.adb

import android.annotation.SuppressLint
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
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Persistent ADB-over-TLS 1.3 client keeping one encrypted connection and one interactive
 * `shell,v2:` `/system/bin/sh` stream open while the cover launcher is active.
 *
 * Pipelining commands over an open `shell,v2:` stream avoids spawning new TLS handshakes or
 * `am` ART processes per app tap, bringing warm cover-launch latency down to ~40–60 ms.
 */
class AdbPersistentShellSession(
    private val keyVault: AdbKeyVault
) {
    private val connectMutex = Mutex()
    private val commandMutex = Mutex()
    private val commandSeq = AtomicInteger(1)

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
    private var localStreamId: Int = 1
    @Volatile
    private var remoteStreamId: Int = 0
    @Volatile
    private var activeEndpoint: AdbEndpoint? = null

    val isConnected: Boolean
        get() = rawSocket?.isClosed == false && output != null && remoteStreamId != 0

    val currentEndpoint: AdbEndpoint?
        get() = activeEndpoint

    /** Opens TLS 1.3 ADB session + persistent `shell,v2:` stream if not already connected. */
    suspend fun connect(
        host: String,
        port: Int,
        tcpTimeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS
    ): Boolean = connectMutex.withLock {
        if (isConnected && activeEndpoint?.host == host && activeEndpoint?.port == port) {
            return@withLock true
        }
        closeLocked()
        withContext(Dispatchers.IO) {
            connectInternal(host, port, tcpTimeoutMs)
        }
    }

    /** Executes [command] over the warm `shell,v2:` pipe, reconnecting once if the pipe closed. */
    suspend fun executePipelined(
        command: String,
        timeoutMs: Int = DEFAULT_COMMAND_TIMEOUT_MS,
        reconnectOnFailure: (suspend () -> AdbEndpoint?)? = null
    ): Pair<Int, String>? = commandMutex.withLock {
        withContext(Dispatchers.IO) {
            if (isConnected) {
                val firstAttempt = runCatching {
                    executeOverActiveStream(command, timeoutMs)
                }
                if (firstAttempt.isSuccess) {
                    return@withContext firstAttempt.getOrNull()
                }
                Log.w(LOG_TAG, "Active shell,v2 pipe failed (${firstAttempt.exceptionOrNull()?.message}); reconnecting")
                connectMutex.withLock { closeLocked() }
            }

            val endpoint = reconnectOnFailure?.invoke() ?: return@withContext null
            val reconnected = connectMutex.withLock {
                connectInternal(endpoint.host, endpoint.port, DEFAULT_TCP_TIMEOUT_MS)
            }
            if (!reconnected) return@withContext null

            runCatching {
                executeOverActiveStream(command, timeoutMs)
            }.onFailure { error ->
                Log.w(LOG_TAG, "Pipelined shell command failed after reconnect: ${error.message}")
                connectMutex.withLock { closeLocked() }
            }.getOrNull()
        }
    }

    /** Closes the `shell,v2:` stream and underlying TLS socket cleanly (e.g., on screen-off/unfold). */
    suspend fun closeGracefully() = connectMutex.withLock {
        withContext(Dispatchers.IO) {
            closeLocked()
        }
    }

    private fun connectInternal(host: String, port: Int, tcpTimeoutMs: Int): Boolean {
        return try {
            val credentials = kotlinx.coroutines.runBlocking { keyVault.getOrCreateCredentials() }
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

            while (response.command == A_AUTH) {
                if (response.arg0 == AUTH_TOKEN) {
                    val sig = signAuthToken(credentials.privateKey, response.payload)
                    writeAdbPacket(outStream, A_AUTH, AUTH_SIGNATURE, 0, sig)
                    response = readAdbPacket(inStream)
                    if (response.command == A_AUTH && response.arg0 == AUTH_TOKEN) {
                        val pubPayload = (credentials.adbPublicKeyAscii + "\u0000").toByteArray(Charsets.US_ASCII)
                        writeAdbPacket(outStream, A_AUTH, AUTH_RSAPUBLICKEY, 0, pubPayload)
                        response = readAdbPacket(inStream)
                    }
                } else {
                    break
                }
            }

            if (response.command != A_CNXN) {
                closeLocked()
                return false
            }

            maxPayloadBytes = response.arg1.coerceIn(4096, DEFAULT_MAX_PAYLOAD)
            input = inStream
            output = outStream

            val streamId = localStreamId++
            writeAdbPacket(
                out = outStream,
                command = A_OPEN,
                arg0 = streamId,
                arg1 = 0,
                payload = SHELL_V2_SERVICE
            )

            while (true) {
                val openReply = readAdbPacket(inStream)
                if (openReply.command == A_OKAY && openReply.arg1 == streamId) {
                    remoteStreamId = openReply.arg0
                    break
                } else if (openReply.command == A_CLSE && openReply.arg1 == streamId) {
                    closeLocked()
                    return false
                }
            }

            activeEndpoint = AdbEndpoint(host = host, port = port, serviceName = "connected")
            true
        } catch (e: Exception) {
            Log.w(LOG_TAG, "ADB TLS connect failed (${e.javaClass.simpleName}): ${e.message}")
            closeLocked()
            false
        }
    }

    private fun upgradeToTls13(
        socket: Socket,
        host: String,
        port: Int,
        credentials: AdbKeyVault.ClientCredentials
    ): SSLSocket {
        // Verifies adbd's self-signed TLS 1.3 leaf cert strictly against TOFU SHA-256 fingerprints in AdbKeyVault.
        @SuppressLint("CustomX509TrustManager")
        val tofuTrustManager = object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Missing adbd TLS certificate")
                val sha = AdbCryptoMaterial.sha256Fingerprint(leaf)
                val trusted = kotlinx.coroutines.runBlocking { keyVault.isPeerTrusted(sha) }
                if (!trusted) {
                    throw CertificateException("adbd certificate fingerprint not in TOFU vault")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLSv1.3")
        sslContext.init(
            arrayOf<KeyManager>(AdbPairingClient.singleIdentityKeyManager(credentials)),
            arrayOf<TrustManager>(tofuTrustManager),
            SecureRandom()
        )
        return (sslContext.socketFactory.createSocket(socket, host, port, true) as SSLSocket).apply {
            enabledProtocols = arrayOf("TLSv1.3")
            useClientMode = true
            soTimeout = DEFAULT_HANDSHAKE_TIMEOUT_MS
            startHandshake()
        }
    }

    private fun executeOverActiveStream(command: String, timeoutMs: Int): Pair<Int, String> {
        val inStream = input ?: throw IOException("ADB input stream closed")
        val outStream = output ?: throw IOException("ADB output stream closed")
        val sock = tlsSocket ?: rawSocket ?: throw IOException("ADB socket closed")
        val rId = remoteStreamId
        val lId = localStreamId - 1
        if (rId == 0) throw IOException("shell,v2 stream not open")

        val seq = commandSeq.getAndIncrement()
        val sentinelPrefix = "__CSOS_CMD:$seq:EXIT:"
        val fullLine = "$command; echo \"${sentinelPrefix}$?__\"\n"
        val stdinPacket = encodeShellV2Packet(SHELL_V2_ID_STDIN, fullLine.toByteArray(Charsets.UTF_8))

        sock.soTimeout = timeoutMs
        writeAdbPacket(outStream, A_WRTE, lId, rId, stdinPacket)

        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()
        val v2Remainder = ByteArrayOutputStream()
        var ackedOurWrite = false

        while (true) {
            val pkt = readAdbPacket(inStream)
            when (pkt.command) {
                A_OKAY -> {
                    if (pkt.arg1 == lId) {
                        ackedOurWrite = true
                    }
                }
                A_WRTE -> {
                    if (pkt.arg1 == lId) {
                        // Send immediate flow-control OKAY back to adbd.
                        writeAdbPacket(outStream, A_OKAY, lId, rId, ByteArray(0))
                        v2Remainder.write(pkt.payload)
                        val parsed = drainShellV2SubPackets(v2Remainder, stdoutBuf, stderrBuf)
                        if (parsed) {
                            val stdoutStr = stdoutBuf.toString(Charsets.UTF_8.name())
                            val match = Regex("""${Regex.escape(sentinelPrefix)}(\d+)__""").find(stdoutStr)
                            if (match != null) {
                                val exitCode = match.groupValues[1].toIntOrNull() ?: 0
                                val cleanedOut = stdoutStr.substring(0, match.range.first).trimEnd()
                                val errStr = stderrBuf.toString(Charsets.UTF_8.name()).trim()
                                val combined = if (errStr.isEmpty()) cleanedOut else "$cleanedOut\n$errStr".trim()
                                return exitCode to combined
                            }
                        }
                    }
                }
                A_CLSE -> {
                    if (pkt.arg1 == lId) {
                        throw EOFException("adbd closed shell,v2 stream (acked=$ackedOurWrite)")
                    }
                }
            }
        }
    }

    private fun closeLocked() {
        val out = output
        val lId = localStreamId - 1
        val rId = remoteStreamId
        if (out != null && rId != 0) {
            runCatching { writeAdbPacket(out, A_CLSE, lId, rId, ByteArray(0)) }
        }
        remoteStreamId = 0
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
        private const val DEFAULT_TCP_TIMEOUT_MS = 120
        private const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 3_000
        private const val DEFAULT_COMMAND_TIMEOUT_MS = 2_500
        private const val DEFAULT_MAX_PAYLOAD = 256 * 1024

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

        private val CNXN_BANNER = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,fixed_push_symlink_timestamp,abb_exec,remount_shell,track_app,sendrecv_v2,sendrecv_v2_brotli,sendrecv_v2_lz4,sendrecv_v2_zstd,sendrecv_v2_dry_run_send,openscreen_mdns\u0000"
            .toByteArray(Charsets.US_ASCII)
        private val SHELL_V2_SERVICE = "shell,v2,TERM=dumb:\u0000".toByteArray(Charsets.US_ASCII)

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
            val bytes = buffer.toByteArray()
            var offset = 0
            var appended = false
            while (offset + 5 <= bytes.size) {
                val id = bytes[offset]
                val len = ByteBuffer.wrap(bytes, offset + 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (len < 0 || offset + 5 + len > bytes.size) {
                    break
                }
                val start = offset + 5
                when (id) {
                    SHELL_V2_ID_STDOUT -> {
                        stdoutOut.write(bytes, start, len)
                        appended = true
                    }
                    SHELL_V2_ID_STDERR -> {
                        stderrOut.write(bytes, start, len)
                        appended = true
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
            return appended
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
