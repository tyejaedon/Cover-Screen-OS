package com.tyejaedon.coverscreenos.adb

import android.content.ComponentName
import com.tyejaedon.coverscreenos.launch.CoverLaunchRequest
import com.tyejaedon.coverscreenos.launch.PrivilegedCoverCapabilities
import com.tyejaedon.coverscreenos.launch.ShizukuLaunchTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdbWireProtocolAndNsdTest {

    @Test
    fun `encodeAdbPacket and readAdbPacket roundtrip header magic and payload`() {
        val payload = "shell,v2,TERM=dumb:\u0000".toByteArray(Charsets.US_ASCII)
        val raw = AdbPersistentShellSession.encodeAdbPacket(
            command = AdbPersistentShellSession.A_OPEN,
            arg0 = 42,
            arg1 = 0,
            payload = payload
        )

        val decoded = AdbPersistentShellSession.readAdbPacket(DataInputStream(ByteArrayInputStream(raw)))
        assertEquals(AdbPersistentShellSession.A_OPEN, decoded.command)
        assertEquals(42, decoded.arg0)
        assertEquals(0, decoded.arg1)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun `drainShellV2SubPackets handles split chunks across STDOUT and STDERR`() {
        val pkt1 = AdbPersistentShellSession.encodeShellV2Packet(
            AdbPersistentShellSession.SHELL_V2_ID_STDOUT,
            "Success\n".toByteArray(Charsets.UTF_8)
        )
        val pkt2 = AdbPersistentShellSession.encodeShellV2Packet(
            AdbPersistentShellSession.SHELL_V2_ID_STDERR,
            "warn\n".toByteArray(Charsets.UTF_8)
        )
        val combined = pkt1 + pkt2
        val splitPoint = pkt1.size + 3

        val buffer = ByteArrayOutputStream()
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        buffer.write(combined, 0, splitPoint)
        assertTrue(AdbPersistentShellSession.drainShellV2SubPackets(buffer, stdout, stderr))
        assertEquals("Success\n", stdout.toString("UTF-8"))
        assertEquals("", stderr.toString("UTF-8"))

        buffer.write(combined, splitPoint, combined.size - splitPoint)
        assertTrue(AdbPersistentShellSession.drainShellV2SubPackets(buffer, stdout, stderr))
        assertEquals("warn\n", stderr.toString("UTF-8"))
    }

    @Test
    fun `selectBestLocalAddress accepts loopback or local interface and rejects foreign LAN host`() {
        val foreign = InetAddress.getByName("192.168.1.99")
        val localWifi = InetAddress.getByName("192.168.1.42")
        val loopback = InetAddress.getByName("127.0.0.1")

        assertNull(
            AdbNsdDiscoveryManager.selectBestLocalAddress(
                candidates = listOf(foreign),
                localInterfaceAddresses = setOf(localWifi)
            )
        )
        assertEquals(
            loopback,
            AdbNsdDiscoveryManager.selectBestLocalAddress(
                candidates = listOf(foreign, localWifi, loopback),
                localInterfaceAddresses = setOf(localWifi)
            )
        )
    }

    @Test
    fun `parseInternalSecondaryDisplayId ignores primary and virtual displays`() {
        val sampleDumpsys = """
            Display 0 (HWC display 0):
              mDisplayId=0
              DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", type=INTERNAL}
            Display 2 (virtual):
              mDisplayId=2
              DisplayDeviceInfo{"DeX": type=VIRTUAL}
            Display 1 (HWC display 1):
              mDisplayId=1
              DisplayDeviceInfo{"Built-in Screen": uniqueId="local:1", type=INTERNAL}
        """.trimIndent()

        assertEquals(1, PrivilegedCoverCapabilities.parseInternalSecondaryDisplayId(sampleDumpsys))
    }

    @Test
    fun `buildStartActivityShellCommand targets exact user, display, component, and task flag`() {
        val req = CoverLaunchRequest(
            packageName = "com.whatsapp",
            componentName = ComponentName("com.whatsapp", "com.whatsapp.Main"),
            userId = 95,
            targetDisplayId = 1,
            useMultipleTask = true
        )
        val cmd = ShizukuLaunchTransport.buildStartActivityShellCommand(req, req.componentName)
        assertEquals(
            "cmd activity start-activity --user 95 --display 1 -a android.intent.action.MAIN " +
                "-c android.intent.category.LAUNCHER -n 'com.whatsapp/.Main' --activity-new-task --activity-multiple-task",
            cmd
        )
    }

    @Test
    fun `drainShellV2SubPacketsWithExit returns unsigned exit code from SHELL_V2_ID_EXIT`() {
        val outPkt = AdbPersistentShellSession.encodeShellV2Packet(
            AdbPersistentShellSession.SHELL_V2_ID_STDOUT,
            "ok\n".toByteArray(Charsets.UTF_8)
        )
        val exitPkt = AdbPersistentShellSession.encodeShellV2Packet(
            AdbPersistentShellSession.SHELL_V2_ID_EXIT,
            byteArrayOf(0x7F.toByte())
        )
        val buffer = ByteArrayOutputStream().apply {
            write(outPkt)
            write(exitPkt)
        }
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        val exitCode = AdbPersistentShellSession.drainShellV2SubPacketsWithExit(buffer, stdout, stderr)
        assertEquals(127, exitCode)
        assertEquals("ok\n", stdout.toString("UTF-8"))
        assertEquals(0, buffer.size())
    }

    @Test
    fun `parseInternalSecondaryDisplayId matches real AOSP type INTERNAL format`() {
        val realAospDumpsys = """
            Display 0:
              mDisplayId=0
              DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", type INTERNAL}
            Display 1:
              mDisplayId=1
              DisplayDeviceInfo{"Cover Display": uniqueId="local:1", type INTERNAL}
        """.trimIndent()

        assertEquals(1, PrivilegedCoverCapabilities.parseInternalSecondaryDisplayId(realAospDumpsys))
    }

    @Test
    fun `shell validation rejects injection characters and quotes safely`() {
        assertTrue(PrivilegedCoverCapabilities.isValidPackageName("com.tyejaedon.coverscreenos"))
        assertTrue(!PrivilegedCoverCapabilities.isValidPackageName("com.evil; id"))
        assertTrue(PrivilegedCoverCapabilities.isValidComponentName("com.tyejaedon.coverscreenos/.ime.CoverT9InputMethodService"))
        assertTrue(!PrivilegedCoverCapabilities.isValidComponentName("com.evil/.Ime && id"))
        assertEquals("'a'\"'\"'b'", PrivilegedCoverCapabilities.shellQuote("a'b"))
    }
}
