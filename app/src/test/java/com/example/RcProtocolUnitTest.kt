package com.example

import com.example.model.GamepadState
import com.example.model.RemoteAction
import com.example.protocol.AtvRemoteProtocol
import com.example.protocol.FCastProtocol
import com.example.protocol.HidDescriptors
import com.example.protocol.RcWireProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
class RcProtocolUnitTest {

    @Test
    fun compositeHidDescriptor_startsWithGenericDesktopKeyboardAndEndsCollection() {
        val map = HidDescriptors.COMPOSITE_REPORT_MAP
        assertTrue(map.size > 120)
        assertEquals(0x05.toByte(), map[0]) // Usage Page
        assertEquals(0x01.toByte(), map[1]) // Generic Desktop
        assertEquals(0xC0.toByte(), map.last()) // End Collection
    }

    @Test
    fun keyboardReport_encodesModifiersAndSixKeys() {
        val report = HidDescriptors.encodeKeyboardReport(
            modifiers = HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_LSHIFT,
            keyUsages = listOf(0x04, 0x05, 0x06),
        )
        assertEquals(8, report.size)
        assertEquals((HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_LSHIFT).toByte(), report[0])
        assertEquals(0.toByte(), report[1])
        assertEquals(0x04.toByte(), report[2])
        assertEquals(0x05.toByte(), report[3])
        assertEquals(0x06.toByte(), report[4])
        assertEquals(0.toByte(), report[5])
    }

    @Test
    fun mouseReport_clampsRelativeDeltasAndButtons() {
        val report = HidDescriptors.encodeMouseReport(
            buttons = HidDescriptors.MOUSE_LEFT or HidDescriptors.MOUSE_RIGHT,
            dx = 250,
            dy = -300,
            wheel = 5,
        )
        assertEquals(4, report.size)
        assertEquals(0x03.toByte(), report[0])
        assertEquals(127.toByte(), report[1])
        assertEquals((-127).toByte(), report[2])
        assertEquals(5.toByte(), report[3])
    }

    @Test
    fun gamepadReport_encodesStandardMappingAxesAndTriggers() {
        val state = GamepadState(
            buttons = GamepadState.BTN_A or GamepadState.BTN_GUIDE,
            hat = 2,
            leftX = 1f,
            leftY = -1f,
            rightX = 0f,
            rightY = 0f,
            leftTrigger = 1f,
            rightTrigger = 0.5f,
        )
        val report = HidDescriptors.encodeGamepadReport(state)
        assertEquals(9, report.size)
        assertEquals(1.toByte(), report[0]) // BTN_A
        assertEquals(0x10.toByte(), report[1]) // BTN_GUIDE (bit 12 -> bit 4 of high byte)
        assertEquals(2.toByte(), report[2]) // Hat East
        assertEquals(127.toByte(), report[3])
        assertEquals((-127).toByte(), report[4])
        assertEquals(0xFF.toByte(), report[7]) // Full LT
    }

    @Test
    fun charToHidUsage_mapsLettersAndShiftedSymbols() {
        val lowerA = HidDescriptors.charToHidUsage('a')
        val upperA = HidDescriptors.charToHidUsage('A')
        assertNotNull(lowerA)
        assertNotNull(upperA)
        assertEquals(0, lowerA!!.first)
        assertEquals(HidDescriptors.MOD_LSHIFT, upperA!!.first)
        assertEquals(0x04.toByte(), lowerA.second)
        assertEquals(0x04.toByte(), upperA.second)
    }

    @Test
    fun atvRemoteProtocol_framesAndReadsDelimitedKeyInject() {
        val framed = AtvRemoteProtocol.encodeRemoteKeyInject(RemoteAction.HOME.atvKeyCode)
        val payload = AtvRemoteProtocol.readDelimitedMessage(ByteArrayInputStream(framed))
        assertNotNull(payload)
        assertEquals(10, AtvRemoteProtocol.extractFirstFieldNumber(payload!!))
    }

    @Test
    fun atvRemoteProtocol_computesSha256PairingChallenge() {
        val digest = AtvRemoteProtocol.computePairingChallenge(
            clientModulus = BigInteger("1234567890ABCDEF", 16),
            clientExponent = BigInteger.valueOf(65537),
            serverModulus = BigInteger("FEDCBA0987654321", 16),
            serverExponent = BigInteger.valueOf(65537),
            pinHex = "A1B2C3",
        )
        assertEquals(32, digest.size)
    }

    @Test
    fun rcWireProtocol_encodesAndSummarizesRemoteEvent() {
        val json = RcWireProtocol.encodeRemoteAction(RemoteAction.PLAY_PAUSE)
        val summary = RcWireProtocol.summarize(json)
        assertTrue(summary.contains("Play/Pause"))
    }

    @Test
    fun fcastProtocol_encodesLittleEndianLengthAndOpcodeHeader() {
        val body = FCastProtocol.versionBody(3)
        val packet = FCastProtocol.encodePacket(FCastProtocol.OP_VERSION, body)
        val sizeField = ByteBuffer.wrap(packet, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(1 + body.toByteArray(Charsets.UTF_8).size, sizeField)
        assertEquals(FCastProtocol.OP_VERSION, packet[4].toInt() and 0xFF)
    }

    @Test
    fun fcastProtocol_roundTripsPlayPacketAndMetadata() {
        val req = FCastProtocol.PlayRequest(
            container = "application/vnd.apple.mpegurl",
            url = "https://example.com/live/master.m3u8",
            time = 42.5,
            volume = 0.75,
            speed = 1.25,
            title = "Demo Stream",
        )
        val encoded = FCastProtocol.encodePacket(FCastProtocol.OP_PLAY, FCastProtocol.playBody(req))
        val decoded = FCastProtocol.readPacket(ByteArrayInputStream(encoded))
        assertNotNull(decoded)
        assertEquals(FCastProtocol.OP_PLAY, decoded!!.opcode)
        val parsed = FCastProtocol.parsePlayRequest(decoded.bodyJson)
        assertNotNull(parsed)
        assertEquals(req.container, parsed!!.container)
        assertEquals(req.url, parsed.url)
        assertEquals(42.5, parsed.time!!, 0.001)
        assertEquals(0.75, parsed.volume!!, 0.001)
        assertEquals(1.25, parsed.speed!!, 0.001)
        assertEquals("Demo Stream", parsed.title)
    }

    @Test
    fun fcastProtocol_parsesPlaybackUpdateAndGuessesMimeTypes() {
        val updateJson = FCastProtocol.playbackUpdateBody(
            FCastProtocol.PlaybackStateUpdate(
                state = FCastProtocol.STATE_PLAYING,
                time = 15.0,
                duration = 120.0,
                speed = 1.5,
            )
        )
        val parsed = FCastProtocol.parsePlaybackUpdate(updateJson)
        assertNotNull(parsed)
        assertEquals(FCastProtocol.STATE_PLAYING, parsed!!.state)
        assertEquals(15.0, parsed.time, 0.001)
        assertEquals(120.0, parsed.duration, 0.001)
        assertEquals(1.5, parsed.speed, 0.001)

        assertEquals("application/vnd.apple.mpegurl", FCastProtocol.guessMimeType("clip.m3u8"))
        assertEquals("application/dash+xml", FCastProtocol.guessMimeType("stream.mpd"))
        assertEquals("audio/mpeg", FCastProtocol.guessMimeType("track.mp3"))
        assertEquals("image/jpeg", FCastProtocol.guessMimeType("photo.jpg"))
        assertEquals("video/mp4", FCastProtocol.guessMimeType("video.mp4"))
    }

    @Test
    fun fcastV4_flatBufRoundTripsMessageAndPayload() {
        val sampleJson = """{"container":"video/mp4","url":"http://192.168.1.10:46898/media/abc"}"""
        val fb = com.example.protocol.FCastV4FlatBuf.encodeFlatBufMessage(
            com.example.protocol.FCastV4FlatBuf.MSG_LOAD,
            sampleJson,
        )
        val framed = com.example.protocol.FCastV4FlatBuf.encodeBinaryPacket(
            FCastProtocol.OP_FLATBUF,
            fb,
        )
        val pkt = com.example.protocol.FCastV4FlatBuf.readBinaryPacket(ByteArrayInputStream(framed))
        assertNotNull(pkt)
        assertEquals(FCastProtocol.OP_FLATBUF, pkt!!.opcode)
        val decoded = com.example.protocol.FCastV4FlatBuf.decodeFlatBufMessage(pkt.bytes)
        assertNotNull(decoded)
        assertEquals(com.example.protocol.FCastV4FlatBuf.MSG_LOAD, decoded!!.type)
        assertEquals(sampleJson, decoded.jsonPayload)
    }

    @Test
    fun fcastV4_resourcePacketRoundTripsBinaryPayload() {
        val payload = byteArrayOf(0x10, 0x20, 0x30, 0x7F, (-1).toByte())
        val framed = com.example.protocol.FCastV4FlatBuf.encodeResourcePacket(42, payload)
        val pkt = com.example.protocol.FCastV4FlatBuf.readBinaryPacket(ByteArrayInputStream(framed))
        assertNotNull(pkt)
        assertEquals(FCastProtocol.OP_RESOURCE, pkt!!.opcode)
        val decoded = com.example.protocol.FCastV4FlatBuf.decodeResourcePayload(pkt.bytes)
        assertNotNull(decoded)
        assertEquals(42, decoded!!.first)
        assertTrue(payload.contentEquals(decoded.second))
    }

    @Test
    fun fcastV4_connectionUrlRoundTripsFingerprintAndPort() {
        val info = com.example.protocol.FCastV4FlatBuf.ConnectionUrlInfo(
            name = "Living Room TV",
            addresses = listOf("192.168.1.55"),
            port = 46899,
            version = 4,
            fingerprint = "dGVzdC1zcGtpLWZpbmdlcnByaW50LTI1Ni1iaXQ=",
        )
        val url = com.example.protocol.FCastV4FlatBuf.buildConnectionUrl(info)
        assertTrue(url.startsWith("fcast://r/"))
        val parsed = com.example.protocol.FCastV4FlatBuf.parseConnectionUrl(url)
        assertNotNull(parsed)
        assertEquals("Living Room TV", parsed!!.name)
        assertEquals(listOf("192.168.1.55"), parsed.addresses)
        assertEquals(46899, parsed.port)
        assertEquals(4, parsed.version)
        assertEquals(info.fingerprint, parsed.fingerprint)
    }

    @Test
    fun backupManager_exportsImportsAndRejectsTampering() {
        val custom = com.example.model.RcSettings(
            accentPalette = com.example.ui.theme.AccentPalette.GREEN,
            themeMode = com.example.ui.theme.ThemeMode.LIGHT,
            pointerSensitivity = 2.4f,
            stickDeadzone = 0.14f,
            pollingRateHz = 120,
            lastHostIp = "192.168.1.25",
            lastHostPort = 8765,
        )
        val exported = com.example.data.BackupManager.exportJson(custom, com.example.data.BackupScope.FULL)
        val restored = com.example.data.BackupManager.importJson(exported, com.example.model.RcSettings())
        assertTrue(restored.isSuccess)
        val s = restored.getOrThrow().settings
        assertEquals(com.example.ui.theme.AccentPalette.GREEN, s.accentPalette)
        assertEquals(com.example.ui.theme.ThemeMode.LIGHT, s.themeMode)
        assertEquals(2.4f, s.pointerSensitivity, 0.01f)
        assertEquals(120, s.pollingRateHz)
        assertEquals("192.168.1.25", s.lastHostIp)

        // Tamper with a value without updating checksumSha256
        val tampered = exported.replace("GREEN", "RED")
        val failed = com.example.data.BackupManager.importJson(tampered, com.example.model.RcSettings())
        assertTrue(failed.isFailure)
    }

    @Test
    fun backupManager_qrBackupRoundTripsCompressedPayload() {
        val original = com.example.model.RcSettings(
            accentPalette = com.example.ui.theme.AccentPalette.PURPLE,
            pointerSensitivity = 1.9f,
        )
        val qrUrl = com.example.data.BackupManager.encodeQrBackupUrl(
            original,
            com.example.data.BackupScope.SETTINGS,
        )
        assertNotNull(qrUrl)
        assertTrue(qrUrl!!.startsWith(com.example.data.BackupManager.QR_SCHEME_PREFIX))
        val decodedJson = com.example.data.BackupManager.decodeQrOrRawBackup(qrUrl).getOrThrow()
        val imported = com.example.data.BackupManager.importJson(decodedJson, com.example.model.RcSettings()).getOrThrow()
        assertEquals(com.example.ui.theme.AccentPalette.PURPLE, imported.settings.accentPalette)
        assertEquals(1.9f, imported.settings.pointerSensitivity, 0.01f)
    }
}
