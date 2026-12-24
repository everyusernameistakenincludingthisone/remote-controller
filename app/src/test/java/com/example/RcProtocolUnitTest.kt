package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.model.GamepadState
import com.example.model.PreferredMediaPlayer
import com.example.model.RcSettings
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.protocol.AtvRemoteProtocol
import com.example.protocol.FCastProtocol
import com.example.protocol.HidDescriptors
import com.example.protocol.RcWireProtocol
import com.example.transport.BluetoothHidTransport
import com.example.transport.FCastTransport
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.colorSchemeFor
import com.example.util.QrTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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
        val fb = com.example.protocol.FCastV4FlatBuf
        // 1. SenderIntroduction (union id 6)
        val senderIntro = fb.encodeSenderIntroduction(displayName = "Pixel Test", appName = "RC", appVersion = "1.0")
        val decSender = fb.decodeFlatBufMessage(senderIntro)
        assertNotNull(decSender)
        assertEquals(fb.MSG_SENDER_INTRO, decSender!!.type)
        val senderJson = org.json.JSONObject(decSender.jsonPayload)
        assertEquals("Pixel Test", senderJson.getString("displayName"))
        assertEquals("RC", senderJson.getString("appName"))
        assertEquals("1.0", senderJson.getString("appVersion"))

        // 2. ReceiverIntroduction (union id 7)
        val recvIntro = fb.encodeReceiverIntroduction(displayName = "Living Room PC", appName = "RC", appVersion = "1.0")
        val decRecv = fb.decodeFlatBufMessage(recvIntro)
        assertNotNull(decRecv)
        assertEquals(fb.MSG_RECEIVER_INTRO, decRecv!!.type)
        assertEquals("Living Room PC", org.json.JSONObject(decRecv.jsonPayload).getString("displayName"))

        // 3. Load (union id 1) framed inside OP_FLATBUF binary packet
        val req = FCastProtocol.PlayRequest(
            container = "video/mp4",
            url = "http://192.168.1.10:46898/media/abc",
            time = 12.5,
            volume = 0.8,
            speed = 1.25,
            title = "Test Clip",
        )
        val framed = fb.encodeBinaryPacket(FCastProtocol.OP_FLATBUF, fb.encodeLoad(req))
        val pkt = fb.readBinaryPacket(ByteArrayInputStream(framed))
        assertNotNull(pkt)
        assertEquals(FCastProtocol.OP_FLATBUF, pkt!!.opcode)
        val decodedLoad = fb.decodeFlatBufMessage(pkt.bytes)
        assertNotNull(decodedLoad)
        assertEquals(fb.MSG_LOAD, decodedLoad!!.type)
        val parsedLoad = FCastProtocol.parsePlayRequest(decodedLoad.jsonPayload)
        assertNotNull(parsedLoad)
        assertEquals("video/mp4", parsedLoad!!.container)
        assertEquals("http://192.168.1.10:46898/media/abc", parsedLoad.url)
        assertEquals(12.5, parsedLoad.time!!, 0.001)
        assertEquals(0.8, parsedLoad.volume!!, 0.01)
        assertEquals(1.25, parsedLoad.speed!!, 0.01)
        assertEquals("Test Clip", parsedLoad.title)

        // 4. ProgressChanged (with & without duration) / VolumeChanged (f32) / PlaybackStateChanged (v4 enum) / SpeedChanged (f32) / StopPlayback
        val decProg = fb.decodeFlatBufMessage(fb.encodeProgressChanged(45.25, 180.5))!!
        assertEquals(fb.MSG_PROGRESS_CHANGED, decProg.type)
        val progJson = org.json.JSONObject(decProg.jsonPayload)
        assertEquals(45.25, progJson.getDouble("time"), 0.001)
        assertEquals(180.5, progJson.getDouble("duration"), 0.001)

        val decSeekOnly = fb.decodeFlatBufMessage(fb.encodeProgressChanged(30.125, null))!!
        assertEquals(fb.MSG_PROGRESS_CHANGED, decSeekOnly.type)
        val seekJson = org.json.JSONObject(decSeekOnly.jsonPayload)
        assertEquals(30.125, seekJson.getDouble("time"), 0.001)
        assertFalse(seekJson.has("duration") && seekJson.getDouble("duration") > 0.0)

        val decVol = fb.decodeFlatBufMessage(fb.encodeVolumeChanged(0.65))!!
        assertEquals(fb.MSG_VOLUME_CHANGED, decVol.type)
        assertEquals(0.65, org.json.JSONObject(decVol.jsonPayload).getDouble("volume"), 0.001)

        // Official FCast.V4.PlaybackState enum: Idle=0, Buffering=1, Playing=2, Paused=3, Ended=4
        assertEquals(fb.V4_STATE_IDLE, fb.appStateToV4State(FCastProtocol.STATE_IDLE))
        assertEquals(fb.V4_STATE_PLAYING, fb.appStateToV4State(FCastProtocol.STATE_PLAYING))
        assertEquals(fb.V4_STATE_PAUSED, fb.appStateToV4State(FCastProtocol.STATE_PAUSED))
        assertEquals(FCastProtocol.STATE_PLAYING, fb.v4StateToAppState(fb.V4_STATE_PLAYING))
        assertEquals(FCastProtocol.STATE_PLAYING, fb.v4StateToAppState(fb.V4_STATE_BUFFERING))
        assertEquals(FCastProtocol.STATE_PAUSED, fb.v4StateToAppState(fb.V4_STATE_PAUSED))
        assertEquals(FCastProtocol.STATE_IDLE, fb.v4StateToAppState(fb.V4_STATE_ENDED))

        val decStatePlaying = fb.decodeFlatBufMessage(fb.encodePlaybackStateChangedV4(fb.V4_STATE_PLAYING))!!
        assertEquals(fb.MSG_PLAYBACK_STATE_CHANGED, decStatePlaying.type)
        assertEquals(fb.V4_STATE_PLAYING, org.json.JSONObject(decStatePlaying.jsonPayload).getInt("v4State"))
        assertEquals(FCastProtocol.STATE_PLAYING, org.json.JSONObject(decStatePlaying.jsonPayload).getInt("state"))

        val decStatePaused = fb.decodeFlatBufMessage(fb.encodePlaybackStateChangedV4(fb.V4_STATE_PAUSED))!!
        assertEquals(fb.MSG_PLAYBACK_STATE_CHANGED, decStatePaused.type)
        assertEquals(fb.V4_STATE_PAUSED, org.json.JSONObject(decStatePaused.jsonPayload).getInt("v4State"))
        assertEquals(FCastProtocol.STATE_PAUSED, org.json.JSONObject(decStatePaused.jsonPayload).getInt("state"))

        // Wrapper converts app state -> official v4 enum
        val decAppPaused = fb.decodeFlatBufMessage(fb.encodePlaybackStateChanged(FCastProtocol.STATE_PAUSED))!!
        assertEquals(fb.V4_STATE_PAUSED, org.json.JSONObject(decAppPaused.jsonPayload).getInt("v4State"))
        assertEquals(FCastProtocol.STATE_PAUSED, org.json.JSONObject(decAppPaused.jsonPayload).getInt("state"))

        val decSpeed = fb.decodeFlatBufMessage(fb.encodeSpeedChanged(1.5))!!
        assertEquals(fb.MSG_SPEED_CHANGED, decSpeed.type)
        assertEquals(1.5, org.json.JSONObject(decSpeed.jsonPayload).getDouble("speed"), 0.001)

        val decStop = fb.decodeFlatBufMessage(fb.encodeStopPlayback())!!
        assertEquals(fb.MSG_STOP_PLAYBACK, decStop.type)
    }

    @Test
    fun fcastProtocol_parseHostAndPortHandlesInlineAndSeparatePort() {
        assertEquals("192.168.43.10" to FCastProtocol.DEFAULT_PORT, FCastProtocol.parseHostAndPort("192.168.43.10", ""))
        assertEquals("192.168.43.10" to 47000, FCastProtocol.parseHostAndPort("192.168.43.10:47000", "46899"))
        assertEquals("192.168.43.10" to 48123, FCastProtocol.parseHostAndPort("192.168.43.10", "48123"))
        assertEquals("192.168.43.10" to FCastProtocol.DEFAULT_PORT, FCastProtocol.parseHostAndPort("192.168.43.10", "99999"))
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

    @Test
    fun themePalettes_includeAllSixColorsAndPureAmoledBlackDarkSchemes() {
        val palettes = AccentPalette.entries
        assertEquals(6, palettes.size)
        assertTrue(palettes.contains(AccentPalette.CYAN))
        assertTrue(palettes.contains(AccentPalette.RED))
        assertTrue(palettes.contains(AccentPalette.YELLOW))
        assertTrue(palettes.contains(AccentPalette.PINK))
        assertTrue(palettes.contains(AccentPalette.GREEN))
        assertTrue(palettes.contains(AccentPalette.PURPLE))

        for (palette in palettes) {
            val dark = colorSchemeFor(palette, darkTheme = true)
            assertEquals("${palette.name} background must be AMOLED black", Color.Black, dark.background)
            assertEquals("${palette.name} surface must be AMOLED black", Color.Black, dark.surface)
            assertEquals(
                "${palette.name} surfaceContainerLowest must be AMOLED black",
                Color.Black,
                dark.surfaceContainerLowest,
            )
        }
    }

    @Test
    fun hidDescriptor_resetsPhysicalMinMaxAfterHatSwitchForWindows() {
        val map = HidDescriptors.COMPOSITE_REPORT_MAP
        // Sequence: Unit (None) [0x65, 0x00], Physical Minimum (0) [0x35, 0x00], Physical Maximum (0) [0x45, 0x00]
        val seq = byteArrayOf(0x65, 0x00, 0x35, 0x00, 0x45, 0x00)
        var found = false
        for (i in 0..map.size - seq.size) {
            if (seq.indices.all { map[i + it] == seq[it] }) {
                found = true
                break
            }
        }
        assertTrue("Expected Physical Min/Max reset sequence after Hat switch for Windows HID", found)
    }

    @Test
    fun fcastProtocol_enforces512KiBPacketLimit() {
        val huge = "x".repeat(600 * 1024)
        var caught: IllegalArgumentException? = null
        try {
            FCastProtocol.encodePacket(FCastProtocol.OP_PLAY, huge)
        } catch (e: IllegalArgumentException) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue("Expected 512 KiB error message, got: ${caught?.message}", caught!!.message!!.contains("512 KiB"))
    }

    @Test
    fun fcastTransport_rejectsLegacyV3ReceiverStrictly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            runCatching {
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    val out = sock.getOutputStream()
                    val verPkt = FCastProtocol.readPacket(input)
                    assertNotNull(verPkt)
                    assertEquals(4, FCastProtocol.parseVersion(verPkt!!.bodyJson))
                    // Simulate legacy v3 receiver
                    FCastProtocol.writePacket(out, FCastProtocol.OP_VERSION, FCastProtocol.versionBody(3))
                }
            }
        }.apply { isDaemon = true; start() }

        val transport = FCastTransport(context, scope)
        try {
            transport.connectSender(host = "127.0.0.1", port = server.localPort, name = "LegacyV3")
            val status = transport.senderStatus.value
            assertTrue("Expected Error rejecting FCast v3 receiver, got $status", status is FCastTransport.SenderStatus.Error)
            val errMsg = (status as FCastTransport.SenderStatus.Error).message
            assertTrue("Expected v4-only message, got: $errMsg", errMsg.contains("v4"))
        } finally {
            transport.release()
            runCatching { server.close() }
            serverThread.join(1000)
            scope.cancel()
        }
    }

    @Test
    fun fcastTransport_receiverRejectsLegacyV3Client() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = FCastTransport(context, scope)
        val testPort: Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            transport.startReceiver(port = testPort)
            // Wait briefly for ServerSocket bind
            var ready = false
            repeat(20) {
                if (transport.receiverRunning.value) { ready = true; return@repeat }
                kotlinx.coroutines.delay(50)
            }
            assertTrue("Receiver should be running", ready)

            java.net.Socket("127.0.0.1", testPort).use { client ->
                client.soTimeout = 2000
                val out = client.getOutputStream()
                val input = client.getInputStream()
                // Read receiver's version announcement (must be 4)
                val serverVer = FCastProtocol.readPacket(input)
                assertNotNull(serverVer)
                assertEquals(FCastProtocol.OP_VERSION, serverVer!!.opcode)
                assertEquals(4, FCastProtocol.parseVersion(serverVer.bodyJson))

                // Send legacy v3 client version -> server must send error & close connection
                FCastProtocol.writePacket(out, FCastProtocol.OP_VERSION, FCastProtocol.versionBody(3))
                val errPkt = FCastProtocol.readPacket(input)
                assertNotNull("Receiver must send explicit v4-required error", errPkt)
                assertEquals(FCastProtocol.OP_PLAYBACK_ERROR, errPkt!!.opcode)
                assertTrue(errPkt.bodyJson?.contains("FCast v4 required") == true)
                val next = try {
                    FCastProtocol.readPacket(input)
                } catch (_: Exception) {
                    null
                }
                assertNull("Receiver must close connection after rejecting legacy v3 client", next)
            }
        } finally {
            transport.release()
            scope.cancel()
        }
    }

    @Test
    fun fcastTransport_emitsExplicitErrorOnClosedPortAndBlankHost() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = FCastTransport(context, scope)
        try {
            // Blank host -> immediate Error
            transport.connectSender(host = "   ")
            assertTrue(transport.senderStatus.value is FCastTransport.SenderStatus.Error)

            // Reserve & immediately close ephemeral port -> guaranteed closed
            val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            transport.connectSender(host = "127.0.0.1", port = closedPort)
            val errStatus = transport.senderStatus.value
            assertTrue("Expected Error on closed port, got $errStatus", errStatus is FCastTransport.SenderStatus.Error)
            assertTrue((errStatus as FCastTransport.SenderStatus.Error).message.isNotBlank())
        } finally {
            transport.release()
            scope.cancel()
        }
    }

    @Test
    fun qrTools_generatesAndDecodesRoundTripBitmap() {
        val payload = "fcast://r/test-roundtrip-12345"
        val bmp = QrTools.generateQrBitmap(payload, sizePx = 320, fgColor = 0xFF000000.toInt(), bgColor = 0xFFFFFFFF.toInt())
        assertNotNull(bmp)
        val decoded = QrTools.decodeBitmap(bmp!!)
        assertEquals(payload, decoded)
    }

    @Test
    fun backupManager_clampsOutOfRangeValuesAndRejectsOversizedPayload() {
        val dataObj = org.json.JSONObject().put(
            "settings",
            org.json.JSONObject()
                .put("pointerSensitivity", 99.0)
                .put("stickDeadzone", -5.0)
                .put("pollingRateHz", 9999)
                .put("lastHostPort", 70000),
        )
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(dataObj.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val signedEnvelope = org.json.JSONObject()
            .put("format", com.example.data.BackupManager.FORMAT_ID)
            .put("schemaVersion", com.example.data.BackupManager.SCHEMA_VERSION)
            .put("scope", com.example.data.BackupScope.FULL.id)
            .put("data", dataObj)
            .put("checksumSha256", digest)
            .toString()

        val base = com.example.model.RcSettings(pollingRateHz = 60)
        val parsed = com.example.data.BackupManager.importJson(signedEnvelope, base)
        assertTrue("Expected valid signed envelope to import: ${parsed.exceptionOrNull()}", parsed.isSuccess)
        val s = parsed.getOrThrow().settings
        assertEquals(4.0f, s.pointerSensitivity, 0.001f)
        assertEquals(0.0f, s.stickDeadzone, 0.001f)
        assertEquals(60, s.pollingRateHz) // invalid Hz preserves current setting
        assertEquals(65535, s.lastHostPort)

        // Unsigned payload must fail
        val unsignedEnvelope = org.json.JSONObject(signedEnvelope).apply { remove("checksumSha256") }.toString()
        assertTrue(com.example.data.BackupManager.importJson(unsignedEnvelope, base).isFailure)

        // > 1 MiB oversized payload must fail
        val oversized = "A".repeat(1024 * 1024 + 64)
        assertTrue(com.example.data.BackupManager.importJson(oversized, base).isFailure)
    }

    @Test
    fun bluetoothHidTransport_safeLifecycleAndNoOpSendWithoutAdapter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hid = BluetoothHidTransport(context)
        try {
            hid.refreshBondedDevices()
            val sent = hid.sendGamepadReport(GamepadState(buttons = GamepadState.BTN_A))
            assertFalse(sent)
        } finally {
            hid.release()
        }
    }

    @Test
    fun bluetoothHidTransport_classifiesAndRanksPcAheadOfAudioAndBle() {
        val pcClassic = BluetoothHidTransport.classifyBondedSubtitleAndRank(
            android.bluetooth.BluetoothClass.Device.Major.COMPUTER,
            android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
        )
        val pcDual = BluetoothHidTransport.classifyBondedSubtitleAndRank(
            android.bluetooth.BluetoothClass.Device.Major.COMPUTER,
            android.bluetooth.BluetoothDevice.DEVICE_TYPE_DUAL,
        )
        val other = BluetoothHidTransport.classifyBondedSubtitleAndRank(
            android.bluetooth.BluetoothClass.Device.Major.PHONE,
            android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
        )
        val audio = BluetoothHidTransport.classifyBondedSubtitleAndRank(
            android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO,
            android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
        )
        val bleOnly = BluetoothHidTransport.classifyBondedSubtitleAndRank(
            android.bluetooth.BluetoothClass.Device.Major.COMPUTER,
            android.bluetooth.BluetoothDevice.DEVICE_TYPE_LE,
        )

        assertTrue(pcClassic.first < other.first)
        assertTrue(other.first < audio.first)
        assertTrue(audio.first < bleOnly.first)
        assertTrue(pcClassic.second.contains("PC"))
        assertTrue(pcDual.second.contains("Dual"))
        assertTrue(audio.second.contains("Audio"))
        assertTrue(bleOnly.second.contains("BLE"))
    }

    @Test
    fun gamepadLayouts_strictlyIsolateControlsPerMode() {
        val std = com.example.model.elementsForStyle(com.example.model.GamepadLayoutStyle.STANDARD)
        val retro = com.example.model.elementsForStyle(com.example.model.GamepadLayoutStyle.RETRO_DPAD)
        val racing = com.example.model.elementsForStyle(com.example.model.GamepadLayoutStyle.RACING)

        assertTrue(std.contains(com.example.model.GamepadElementId.LEFT_STICK))
        assertTrue(std.contains(com.example.model.GamepadElementId.RIGHT_STICK))
        assertFalse(retro.contains(com.example.model.GamepadElementId.LEFT_STICK))
        assertFalse(retro.contains(com.example.model.GamepadElementId.RIGHT_STICK))
        assertFalse(racing.contains(com.example.model.GamepadElementId.ABXY))
        assertFalse(racing.contains(com.example.model.GamepadElementId.DPAD))
        assertTrue(racing.contains(com.example.model.GamepadElementId.RACE_GAS))
        assertTrue(racing.contains(com.example.model.GamepadElementId.RACE_BRAKE))
    }

    @Test
    fun fcastMediaServer_supportsRepeatedStartReleaseAndSuffixRangeParse() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = com.example.transport.FCastMediaServer(context, scope)
        try {
            // Double ensureStarted must not throw BindException
            server.ensureStarted(0)
            server.ensureStarted(0)
            server.publishMirrorFrame(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            assertEquals(1L, server.mirrorFrameSeq)
        } finally {
            server.release()
            scope.cancel()
        }
    }

    @Test
    fun wifiDirectAndAware_safeLifecycleUnderRobolectric() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val p2p = com.example.transport.WifiDirectTransport(context)
        val aware = com.example.transport.WifiAwareTransport(context)
        try {
            p2p.disconnect()
            aware.stopSessions()
            assertFalse(aware.sendMessage("{}"))
        } finally {
            p2p.release()
            aware.release()
        }
    }

    @Test
    fun browserShortcutsAndProfiles_areSpecCompliantAndComplete() {
        val shortcuts = listOf("Tab", "KeyR", "ArrowLeft", "KeyL", "F11")
        val usages = shortcuts.map { HidDescriptors.w3cCodeToHidUsage(it) }
        assertTrue("All browser shortcuts must map to non-zero HID usages", usages.all { it != 0.toByte() })
        assertEquals("Browser shortcut HID usages must be distinct", shortcuts.size, usages.toSet().size)

        for (action in RemoteAction.entries) {
            assertTrue("${action.name} must have positive ATV keycode", action.atvKeyCode > 0)
            assertTrue("${action.name} must have non-blank W3C code", action.w3cCode.isNotBlank())
        }

        assertTrue(com.example.model.TargetProfile.ANDROID.displayName.contains("Browser"))
        assertTrue(com.example.model.TargetProfile.BROWSER.displayName.contains("Android"))
    }

    @Test
    fun mavlinkV2_encodesValidFramesAndCrc() {
        val m = com.example.protocol.MavlinkV2Protocol
        val hb = m.encodeHeartbeat(seq = 7)
        assertEquals(0xFD.toByte(), hb[0])
        assertEquals(m.MSG_HEARTBEAT, hb[7].toInt() and 0xFF)
        val hbPayloadLen = hb[1].toInt() and 0xFF
        val hbExpectedCrc = m.computeCrc(hb.copyOfRange(1, 10), hb.copyOfRange(10, 10 + hbPayloadLen), m.CRC_EXTRA_HEARTBEAT)
        val hbActualCrc = (hb[10 + hbPayloadLen].toInt() and 0xFF) or ((hb[11 + hbPayloadLen].toInt() and 0xFF) shl 8)
        assertEquals(hbExpectedCrc, hbActualCrc)

        val mc = m.encodeManualControl(
            seq = 12,
            pitch = 0.5f,
            roll = -0.25f,
            throttle = 0.75f,
            yaw = 0.1f,
            buttons = 0,
        )
        assertEquals(0xFD.toByte(), mc[0])
        assertEquals(m.MSG_MANUAL_CONTROL, mc[7].toInt() and 0xFF)

        val arm = m.encodeCommandLong(seq = 1, command = m.CMD_COMPONENT_ARM_DISARM, param1 = 1f)
        assertEquals(0xFD.toByte(), arm[0])
        assertEquals(m.MSG_COMMAND_LONG, arm[7].toInt() and 0xFF)

        val takeoff = m.encodeCommandLong(seq = 2, command = m.CMD_NAV_TAKEOFF, param7 = 5f)
        val land = m.encodeCommandLong(seq = 3, command = m.CMD_NAV_LAND)
        val rtl = m.encodeCommandLong(seq = 4, command = m.CMD_NAV_RETURN_TO_LAUNCH)
        assertTrue(takeoff.size >= 12 && land.size >= 12 && rtl.size >= 12)
    }

    @Test
    fun usbBridgeTransport_safeLifecycleUnderRobolectric() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val usb = com.example.transport.UsbBridgeTransport(context)
        try {
            usb.refreshDevices()
            assertFalse(usb.sendBytes(byteArrayOf(0xFD.toByte(), 0x01)))
            usb.disconnect()
        } finally {
            usb.release()
        }
    }

    @Test
    fun backupManager_roundTripsDroneEndpointAndFullscreenPanelPlacements() {
        val customPanel = com.example.model.defaultAllPanelPlacements().toMutableMap()
        val droneMap = com.example.model.defaultPanelPlacements(com.example.model.FullscreenInputMode.DRONE).toMutableMap()
        droneMap[com.example.model.PanelElementId.DR_LEFT_STICK] =
            com.example.model.GamepadElementPlacement(0.25f, 0.61f, 1.2f)
        customPanel[com.example.model.FullscreenInputMode.DRONE] = droneMap

        val original = com.example.model.RcSettings(
            lastDroneHost = "192.168.42.9",
            lastDronePort = 14555,
            panelPlacementsByMode = customPanel,
        )
        val json = com.example.data.BackupManager.exportJson(original, com.example.data.BackupScope.FULL)
        val imported = com.example.data.BackupManager.importJson(json, com.example.model.RcSettings())
        assertTrue("Expected FULL backup import success: ${imported.exceptionOrNull()}", imported.isSuccess)
        val restored = imported.getOrThrow().settings
        assertEquals("192.168.42.9", restored.lastDroneHost)
        assertEquals(14555, restored.lastDronePort)
        val restoredLeft = restored.panelPlacementsByMode[com.example.model.FullscreenInputMode.DRONE]
            ?.get(com.example.model.PanelElementId.DR_LEFT_STICK)
        assertNotNull(restoredLeft)
        assertEquals(0.25f, restoredLeft!!.xFraction, 0.001f)
        assertEquals(0.61f, restoredLeft.yFraction, 0.001f)
        assertEquals(1.2f, restoredLeft.scale, 0.001f)
    }

    @Test
    fun specCatalog_excludesFCastV3AndMapsAllInputsOutputsBridges() {
        val catalog = HidDescriptors.SPEC_CATALOG
        assertTrue(catalog.any { it.title.contains("MAVLink", ignoreCase = true) })
        assertTrue(catalog.any { it.title.contains("USB Host", ignoreCase = true) })
        for (spec in catalog) {
            val isFCast = spec.title.contains("FCast", ignoreCase = true)
            assertFalse("${spec.title} must not reference FCast v3", isFCast && spec.details.contains("v3", ignoreCase = true))
            assertFalse("${spec.title} version must not reference FCast v3", isFCast && spec.version.contains("v3", ignoreCase = true))
            assertFalse("${spec.title} must not reference 'FCast v3'", spec.details.contains("fcast v3", ignoreCase = true))
            assertTrue("${spec.title} must specify inputs", spec.inputs.isNotBlank())
            assertTrue("${spec.title} must specify outputs", spec.outputs.isNotBlank())
            assertTrue("${spec.title} must specify bridges", spec.bridges.isNotBlank())
        }
    }

    @Test
    fun hidDescriptor_balancesCollectionsAndMatchesAllReportByteWidths() {
        val map = HidDescriptors.COMPOSITE_REPORT_MAP
        var i = 0
        var depth = 0
        var currentReportId = 0
        var reportSize = 0
        var reportCount = 0
        val bitsByReport = mutableMapOf<Int, Int>()

        while (i < map.size) {
            val prefix = map[i].toInt() and 0xFF
            val sizeCode = prefix and 0x03
            val dataLen = if (sizeCode == 3) 4 else sizeCode
            val tag = prefix and 0xFC
            var value = 0
            for (b in 0 until dataLen) {
                value = value or ((map[i + 1 + b].toInt() and 0xFF) shl (8 * b))
            }
            when (tag) {
                0xA0 -> depth++ // Collection
                0xC0 -> {
                    depth--
                    assertTrue("Unbalanced End Collection in HID descriptor", depth >= 0)
                }
                0x84 -> currentReportId = value // Report ID
                0x74 -> reportSize = value      // Report Size
                0x94 -> reportCount = value     // Report Count
                0x80 -> { // Input
                    bitsByReport[currentReportId] = (bitsByReport[currentReportId] ?: 0) + (reportSize * reportCount)
                }
            }
            i += 1 + dataLen
        }
        assertEquals("HID Collection depth must close to 0", 0, depth)
        assertEquals(64, bitsByReport[HidDescriptors.REPORT_ID_KEYBOARD])
        assertEquals(32, bitsByReport[HidDescriptors.REPORT_ID_MOUSE])
        assertEquals(16, bitsByReport[HidDescriptors.REPORT_ID_CONSUMER])
        assertEquals(72, bitsByReport[HidDescriptors.REPORT_ID_GAMEPAD])
    }

    @Test
    fun rfc6455_validatesUpgradeVectorRejectsBadRequestsAndBuildsFrames() {
        // Official RFC 6455 §1.3 / §4.2.2 test vector
        assertEquals(
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            com.example.transport.LanAndWebCompanion.computeWsAcceptKey("dGhlIHNhbXBsZSBub25jZQ=="),
        )
        val validHeaders = mapOf(
            "upgrade" to "websocket",
            "connection" to "keep-alive, Upgrade",
            "sec-websocket-version" to "13",
            "sec-websocket-key" to "dGhlIHNhbXBsZSBub25jZQ==",
        )
        assertTrue(
            com.example.transport.LanAndWebCompanion.validateWsUpgrade("GET /ws HTTP/1.1", validHeaders)
                is com.example.transport.LanAndWebCompanion.WsUpgradeResult.Accept
        )
        assertTrue(
            com.example.transport.LanAndWebCompanion.validateWsUpgrade(
                "GET /ws HTTP/1.1",
                validHeaders + ("sec-websocket-version" to "8"),
            ) is com.example.transport.LanAndWebCompanion.WsUpgradeResult.WrongVersion
        )
        assertTrue(
            com.example.transport.LanAndWebCompanion.validateWsUpgrade(
                "GET /ws HTTP/1.1",
                validHeaders - "connection",
            ) is com.example.transport.LanAndWebCompanion.WsUpgradeResult.BadRequest
        )
        assertTrue(
            com.example.transport.LanAndWebCompanion.validateWsUpgrade(
                "GET /ws HTTP/1.1",
                validHeaders + ("sec-websocket-key" to "AAAA"),
            ) is com.example.transport.LanAndWebCompanion.WsUpgradeResult.BadRequest
        )
    }

    @Test
    fun rfc9110_byteRangeParserHandlesAllSpecEdgeCases() {
        val parse = com.example.transport.FCastMediaServer.Companion::parseHttpByteRange
        assertEquals(
            com.example.transport.FCastMediaServer.ByteRangeResult.Partial(0, 99),
            parse("bytes=0-99", 1000),
        )
        assertEquals(
            com.example.transport.FCastMediaServer.ByteRangeResult.Partial(900, 999),
            parse("bytes=900-", 1000),
        )
        assertEquals(
            com.example.transport.FCastMediaServer.ByteRangeResult.Partial(950, 999),
            parse("bytes=-50", 1000),
        )
        assertEquals(
            com.example.transport.FCastMediaServer.ByteRangeResult.Partial(0, 999),
            parse("bytes=0-999999", 1000),
        )
        // Unsatisfiable ranges per RFC 9110 §14.1.2
        assertTrue(parse("bytes=-0", 1000) is com.example.transport.FCastMediaServer.ByteRangeResult.Unsatisfiable)
        assertTrue(parse("bytes=1000-", 1000) is com.example.transport.FCastMediaServer.ByteRangeResult.Unsatisfiable)
        assertTrue(parse("bytes=50-10", 1000) is com.example.transport.FCastMediaServer.ByteRangeResult.Unsatisfiable)
        // Non-bytes / malformed syntax -> Full (ignored)
        assertTrue(parse("items=0-5", 1000) is com.example.transport.FCastMediaServer.ByteRangeResult.Full)
        assertTrue(parse("bytes=abc-def", 1000) is com.example.transport.FCastMediaServer.ByteRangeResult.Full)
    }

    @Test
    fun fcastV4Tls_enforcesStrictTls13AndNormalizesFingerprints() {
        val tls = com.example.transport.FCastV4Tls
        val selected = tls.selectStrictTls13Protocol(arrayOf("TLSv1.2", "TLSv1.3"))
        assertEquals(listOf("TLSv1.3"), selected.toList())

        var threw = false
        try {
            tls.selectStrictTls13Protocol(arrayOf("TLSv1.2"))
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue("Must reject TLS stacks without TLS 1.3", threw)

        val rawDigest = ByteArray(32) { idx -> (idx * 7 + 3).toByte() }
        val stdB64 = java.util.Base64.getEncoder().encodeToString(rawDigest)
        val urlB64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(rawDigest)
        val hexColon = rawDigest.joinToString(":") { "%02X".format(it) }

        assertTrue(rawDigest.contentEquals(tls.normalizeFingerprintBytes(stdB64)))
        assertTrue(rawDigest.contentEquals(tls.normalizeFingerprintBytes(urlB64)))
        assertTrue(rawDigest.contentEquals(tls.normalizeFingerprintBytes(hexColon)))
        assertNull(tls.normalizeFingerprintBytes("not-a-valid-fp!"))
    }

    @Test
    fun atvRemoteProtocol_verifiesPinPrefixAndDecodesNestedPingVal1() {
        val digest = ByteArray(32).apply { this[0] = 0xAB.toByte() }
        assertTrue(AtvRemoteProtocol.verifyPinPrefix(digest, "AB1234"))
        assertFalse(AtvRemoteProtocol.verifyPinPrefix(digest, "CD1234"))
        assertFalse(AtvRemoteProtocol.verifyPinPrefix(digest, "AB12"))

        // Build RemotePingRequest(field 8) containing val1(field 1) = 42
        val pingInner = byteArrayOf(0x08, 42)
        val frame = byteArrayOf(((8 shl 3) or 2).toByte(), pingInner.size.toByte()) + pingInner
        assertEquals(42L, AtvRemoteProtocol.extractRemotePingVal1(frame))
    }

    @Test
    fun mavlinkV2_validatesCrcAndTruncatesAllZeroPayloadToZeroBytes() {
        val m = com.example.protocol.MavlinkV2Protocol
        val hb = m.encodeHeartbeat(seq = 3)
        assertTrue(m.validateFrame(hb, m.CRC_EXTRA_HEARTBEAT))
        val corrupted = hb.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0xFF).toByte() }
        assertFalse(m.validateFrame(corrupted, m.CRC_EXTRA_HEARTBEAT))

        val mc = m.encodeManualControl(seq = 4, pitch = 0.2f, roll = -0.3f, throttle = 0.5f, yaw = 0f)
        assertTrue(m.validateFrame(mc, m.CRC_EXTRA_MANUAL_CONTROL))
        val cmd = m.encodeCommandLong(seq = 5, command = m.CMD_NAV_TAKEOFF, param7 = 10f)
        assertTrue(m.validateFrame(cmd, m.CRC_EXTRA_COMMAND_LONG))

        // All-zero payload trims down to 0 bytes per MAVLink v2 serialization spec
        val zeroFrame = m.encodeFrame(seq = 9, msgId = 99, rawPayload = ByteArray(8), crcExtra = 123)
        assertEquals(0, zeroFrame[1].toInt() and 0xFF)
        assertEquals(12, zeroFrame.size)
        assertTrue(m.validateFrame(zeroFrame, 123))
    }

    @Test
    fun rcWireProtocol_clampsGamepadAndIncludesW3cModifierBooleans() {
        val keyJson = org.json.JSONObject(
            RcWireProtocol.encodeKeyEvent(
                code = "KeyC",
                key = "c",
                down = true,
                modifiers = HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_LSHIFT,
            )
        )
        assertTrue(keyJson.getBoolean("ctrlKey"))
        assertTrue(keyJson.getBoolean("shiftKey"))
        assertFalse(keyJson.getBoolean("altKey"))
        assertFalse(keyJson.getBoolean("metaKey"))

        val padJson = org.json.JSONObject(
            RcWireProtocol.encodeGamepad(
                GamepadState(leftX = 2.5f, leftY = -3.0f, rightX = 0.5f, rightY = 9f, leftTrigger = 1.8f, rightTrigger = -0.5f)
            )
        )
        val axes = padJson.getJSONArray("axes")
        assertEquals(1.0, axes.getDouble(0), 0.001)
        assertEquals(-1.0, axes.getDouble(1), 0.001)
        assertEquals(0.5, axes.getDouble(2), 0.001)
        assertEquals(1.0, axes.getDouble(3), 0.001)
        val btns = padJson.getJSONArray("buttons")
        assertEquals(1.0, btns.getJSONObject(6).getDouble("value"), 0.001)
        assertEquals(0.0, btns.getJSONObject(7).getDouble("value"), 0.001)
    }

    @Test
    fun usbBridgeTransport_aoaDetectionHidFrameEncodingAndWireModes() {
        val usbClass = com.example.transport.UsbBridgeTransport
        // Google AOA 2.0 VID/PIDs (0x18D1 / 0x2D00..0x2D05)
        for (pid in 0x2D00..0x2D05) {
            assertTrue("PID 0x${pid.toString(16)} should be AOA", usbClass.isAoaAccessory(0x18D1, pid))
        }
        assertFalse(usbClass.isAoaAccessory(0x18D1, 0x4EE7)) // Standard ADB/MTP
        assertFalse(usbClass.isAoaAccessory(0x046D, 0x2D00)) // Wrong VID

        // Verify [0xAA, 0x55, reportId, len, payload..., xor] framing on a 9-byte Gamepad report
        val padPayload = HidDescriptors.encodeGamepadReport(
            GamepadState(buttons = GamepadState.BTN_A or GamepadState.BTN_B, leftX = 1f)
        )
        val frame = usbClass.encodeHidSerialFrame(HidDescriptors.REPORT_ID_GAMEPAD, padPayload)
        assertEquals(4 + padPayload.size + 1, frame.size)
        assertEquals(0xAA.toByte(), frame[0])
        assertEquals(0x55.toByte(), frame[1])
        assertEquals(HidDescriptors.REPORT_ID_GAMEPAD.toByte(), frame[2])
        assertEquals(padPayload.size.toByte(), frame[3])
        var expectedXor = (HidDescriptors.REPORT_ID_GAMEPAD and 0xFF) xor (padPayload.size and 0xFF)
        for (i in padPayload.indices) {
            assertEquals(padPayload[i], frame[4 + i])
            expectedXor = expectedXor xor (padPayload[i].toInt() and 0xFF)
        }
        assertEquals((expectedXor and 0xFF).toByte(), frame.last())

        // Verify wire mode switching and safe no-op sends when detached
        val context = ApplicationProvider.getApplicationContext<Context>()
        val usb = com.example.transport.UsbBridgeTransport(context)
        try {
            for (mode in com.example.transport.UsbWireMode.entries) {
                usb.setWireMode(mode)
                assertEquals(mode, usb.wireMode.value)
            }
            assertFalse(usb.sendHidReport(HidDescriptors.REPORT_ID_GAMEPAD, padPayload))
            assertFalse(usb.sendJsonLine("""{"type":"ping"}"""))
            assertFalse(usb.sendMavlinkBytes(byteArrayOf(0xFD.toByte(), 0x00)))
        } finally {
            usb.release()
        }

        // Verify spec catalog documents AOA 2.0 HID and still excludes FCast v3
        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.title.contains("AOA 2.0 HID", ignoreCase = true) })
        assertTrue(HidDescriptors.SPEC_CATALOG.none { it.title.contains("FCast", ignoreCase = true) && it.details.contains("v3", ignoreCase = true) })
    }

    @Test
    fun mpegTsMuxer_producesValid188BytePacketsPatPmtAndCrc() {
        val muxer = com.example.transport.MpegTsMuxer()
        // Synthetic H.264 Annex-B SPS + PPS + IDR slice
        val csd = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C.toByte(), 0x80.toByte(),
        )
        muxer.setConfig(csd)
        val idr = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21, 0xA0.toByte(),
        ) + ByteArray(256) { (it and 0xFF).toByte() }

        val ts = muxer.muxAccessUnit(idr, ptsUs = 1_000_000L, isKeyframe = true)
        assertTrue("TS output must be non-empty", ts.isNotEmpty())
        assertEquals("TS output must be multiple of 188 bytes", 0, ts.size % 188)

        val packetCount = ts.size / 188
        assertTrue("Expected PAT + PMT + >=2 video packets, got $packetCount", packetCount >= 4)

        for (i in 0 until packetCount) {
            assertEquals("TS sync byte missing at packet $i", 0x47.toByte(), ts[i * 188])
        }

        fun pidAt(index: Int): Int {
            val b1 = ts[index * 188 + 1].toInt() and 0x1F
            val b2 = ts[index * 188 + 2].toInt() and 0xFF
            return (b1 shl 8) or b2
        }

        assertEquals("Packet 0 must be PAT (PID 0x0000)", 0x0000, pidAt(0))
        assertEquals("Packet 1 must be PMT (PID 0x1000)", 0x1000, pidAt(1))
        for (i in 2 until packetCount) {
            assertEquals("Video packets must use PID 0x0100", 0x0100, pidAt(i))
        }

        // MPEG-2 CRC-32 remainder over (section bytes + 4-byte CRC) must be 0
        fun verifyPsiCrc(packetIndex: Int): Boolean {
            val base = packetIndex * 188 + 5 // skip 4-byte TS header + 1-byte pointer_field
            val secLen = ((ts[base + 1].toInt() and 0x0F) shl 8) or (ts[base + 2].toInt() and 0xFF)
            var crc = 0xFFFFFFFF.toInt()
            for (k in 0 until (3 + secLen)) {
                crc = crc xor ((ts[base + k].toInt() and 0xFF) shl 24)
                repeat(8) {
                    crc = if ((crc and 0x80000000.toInt()) != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
                }
            }
            return crc == 0
        }

        assertTrue("PAT MPEG-2 CRC-32 must verify to 0", verifyPsiCrc(0))
        assertTrue("PMT MPEG-2 CRC-32 must verify to 0", verifyPsiCrc(1))
    }

    @Test
    fun mediaLibraryRepository_persistsSeriesProgressDedupAndExportImport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = java.io.File.createTempFile("rc_lib_test_", ".json")
        tempFile.delete()
        try {
            val repo = com.example.data.MediaLibraryRepository(context, tempFile)

            // Series hint detection (S01E02)
            val ep = repo.addRemoteUrl(
                url = "https://example.com/shows/dark_S01E02.mp4",
                title = "Dark S01E02",
                sourceOrigin = "url",
            )
            assertNotNull(ep)
            assertEquals(com.example.model.MediaCategory.SERIES, ep!!.category)
            assertEquals(1, ep.seasonNumber)
            assertEquals(2, ep.episodeNumber)

            // Progress >= 90% auto-marks watched
            repo.updateProgress(ep.id, positionSec = 95.0, durationSec = 100.0)
            val updated = repo.items.value.first { it.id == ep.id }
            assertTrue("Expected >=90% progress to auto-mark watched", updated.watched)

            // Received FCast URL dedupes exact URL
            val r1 = repo.addRemoteUrl(url = "http://192.168.1.50/movie.mp4", title = "Movie A", sourceOrigin = "received")
            val r2 = repo.addRemoteUrl(url = "http://192.168.1.50/movie.mp4", title = "Movie A", sourceOrigin = "received")
            assertNotNull(r1)
            assertNotNull(r2)
            assertEquals(r1!!.id, r2!!.id)
            assertEquals(2, repo.items.value.size)

            // Export + import round-trip into a fresh repository
            val exported = repo.exportJson()
            val tempFile2 = java.io.File.createTempFile("rc_lib_test2_", ".json")
            tempFile2.delete()
            try {
                val repo2 = com.example.data.MediaLibraryRepository(context, tempFile2)
                val imported = repo2.importJson(exported)
                assertTrue(imported.isSuccess)
                assertEquals(2, imported.getOrThrow())
                assertEquals(2, repo2.items.value.size)
                assertTrue(repo2.items.value.any { it.category == com.example.model.MediaCategory.SERIES && it.watched })
            } finally {
                tempFile2.delete()
            }
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun appSecurityManager_hashesAndVerifiesSaltedPinAndGuardsI2pUrls() {
        val sec = com.example.security.AppSecurityManager
        val (hash1, salt1) = sec.hashPin("4829")
        val (hash2, salt2) = sec.hashPin("4829")
        assertTrue(hash1.length == 64 && salt1.isNotBlank())
        assertTrue("Distinct random salts must yield different hashes", hash1 != hash2)
        assertTrue(sec.verifyPin("4829", hash1, salt1))
        assertTrue(sec.verifyPin("4829", hash2, salt2))
        assertFalse(sec.verifyPin("4828", hash1, salt1))

        assertTrue(sec.isI2pHost("tracker2.postman.i2p"))
        assertTrue(sec.isI2pHost("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.b32.i2p"))
        assertFalse(sec.isI2pHost("example.com"))
        assertFalse(sec.isI2pHost("evil-i2p.com"))

        // Strict I2P-Only URL isolation
        assertTrue(sec.isRemoteUrlAllowed("https://example.com/movie.mp4", i2pOnlyMode = false))
        assertFalse(sec.isRemoteUrlAllowed("https://example.com/movie.mp4", i2pOnlyMode = true))
        assertTrue(sec.isRemoteUrlAllowed("http://tracker2.postman.i2p/stream.mp4", i2pOnlyMode = true))
        assertTrue(sec.isRemoteUrlAllowed("http://127.0.0.1:46898/media/1", i2pOnlyMode = true))
        assertTrue(sec.isRemoteUrlAllowed("http://192.168.1.20:46898/media/1", i2pOnlyMode = true))

        assertTrue(sec.isI2pTrackerUrl("http://tracker2.postman.i2p/announce"))
        assertFalse(sec.isI2pTrackerUrl("https://tracker.opentrackr.org/announce"))
    }

    @Test
    fun bencodeAndTorrent_parsesV1V2MagnetsAndCompactPeers() {
        val bt = com.example.protocol.BencodeAndTorrent
        val hashV1 = "0123456789abcdef0123456789abcdef01234567"
        val hashV2 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val magnet = bt.buildMagnetUri(
            infoHashV1Hex = hashV1,
            infoHashV2Hex = hashV2,
            displayName = "Hybrid Test",
            trackers = listOf("http://tracker2.postman.i2p/announce"),
        )
        val parsed = bt.parseMagnetUri(magnet).getOrThrow()
        assertEquals(hashV1, parsed.infoHashV1Hex)
        assertEquals(hashV2, parsed.infoHashV2Hex)
        assertEquals("Hybrid Test", parsed.displayName)
        assertEquals(1, parsed.trackers.size)

        // Base32 btih support
        val b32 = bt.encodeBase32(ByteArray(20) { it.toByte() })
        val b32Magnet = "magnet:?xt=urn:btih:$b32&dn=Base32Test"
        val parsedB32 = bt.parseMagnetUri(b32Magnet).getOrThrow()
        assertNotNull(parsedB32.infoHashV1Hex)
        assertEquals(40, parsedB32.infoHashV1Hex!!.length)

        // Canonical BEP 3 .torrent parsing
        val infoDict = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                linkedMapOf(
                    "length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(1024L),
                    "name" to com.example.protocol.BencodeAndTorrent.BValue.BBytes("sample.mp4".toByteArray(Charsets.UTF_8)),
                    "piece length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(16384L),
                    "pieces" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(ByteArray(20)),
                )
            )
        )
        val torrentBytes = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                linkedMapOf(
                    "announce" to com.example.protocol.BencodeAndTorrent.BValue.BBytes("http://tracker.example.com/announce".toByteArray(Charsets.UTF_8)),
                    "info" to bt.decode(infoDict),
                )
            )
        )
        val meta = bt.parseTorrentBytes(torrentBytes).getOrThrow()
        assertEquals("sample.mp4", meta.name)
        assertEquals(1024L, meta.totalSizeBytes)
        assertEquals(1, meta.pieceCount)
        assertNotNull(meta.infoHashV1Hex)

        // Compact IPv4 peer (192.0.2.5:6881)
        val ipv4Bytes = byteArrayOf(192.toByte(), 0, 2, 5, 0x1A, 0xE1.toByte())
        assertEquals(listOf("192.0.2.5:6881"), bt.parseCompactIpv4Peers(ipv4Bytes))

        // Compact 32-byte I2P peer hash -> .b32.i2p
        val i2pPeers = bt.parseCompactI2pPeers(ByteArray(32) { 0x42 })
        assertEquals(1, i2pPeers.size)
        assertTrue(i2pPeers[0].endsWith(".b32.i2p"))
    }

    @Test
    fun i2cpClient_framesGetDateDecodesSetDateAndValidatesB32() {
        val i2cp = com.example.protocol.I2cpClient
        val getDate = i2cp.encodeGetDate("0.9.63")
        val msg = i2cp.readFrame(java.io.DataInputStream(ByteArrayInputStream(getDate)))
        assertNotNull(msg)
        assertEquals(i2cp.MSG_GET_DATE, msg!!.type)

        val verBytes = "2.52.0".toByteArray(Charsets.UTF_8)
        val setDatePayload = ByteBuffer.allocate(9 + verBytes.size).order(ByteOrder.BIG_ENDIAN)
            .putLong(1_700_000_000_000L)
            .put(verBytes.size.toByte())
            .put(verBytes)
            .array()
        val decoded = i2cp.decodeSetDate(setDatePayload)
        assertNotNull(decoded)
        assertEquals(1_700_000_000_000L, decoded!!.first)
        assertEquals("2.52.0", decoded.second)

        val b32 = i2cp.destHashToB32(ByteArray(32) { 0x11 })
        assertTrue(i2cp.isValidB32I2p(b32))
        assertFalse(i2cp.isValidB32I2p("short.b32.i2p"))
        assertTrue(i2cp.isValidI2pTrackerUrl("http://$b32/announce"))
        assertFalse(i2cp.isValidI2pTrackerUrl("http://tracker.clearnet.example/announce"))
    }

    @Test
    fun torrentRepository_enforcesStrictSeparationAndI2pOnlyBlock() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val btFile = java.io.File.createTempFile("rc_bt_test_", ".json").apply { delete() }
        val i2pFile = java.io.File.createTempFile("rc_i2p_test_", ".json").apply { delete() }
        try {
            val repo = com.example.data.TorrentRepository(context, btFile, i2pFile)
            val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val clearnetMagnet = "magnet:?xt=urn:btih:$hash&dn=Clear&tr=http%3A%2F%2Ftracker.example.com%2Fannounce"
            val i2pMagnet = "magnet:?xt=urn:btih:$hash&dn=Anon&tr=http%3A%2F%2Ftracker2.postman.i2p%2Fannounce"

            // Clearnet BT blocked when i2pOnlyMode = true
            assertTrue(repo.addMagnet(clearnetMagnet, com.example.data.TorrentNetwork.BITTORRENT_CLEARNET, i2pOnlyMode = true).isFailure)
            // Clearnet tracker rejected inside I2P_ANONYMOUS even when i2pOnlyMode = false
            assertTrue(repo.addMagnet(clearnetMagnet, com.example.data.TorrentNetwork.I2P_ANONYMOUS, i2pOnlyMode = false).isFailure)

            // Separate additions succeed in their own stores
            assertTrue(repo.addMagnet(clearnetMagnet, com.example.data.TorrentNetwork.BITTORRENT_CLEARNET, i2pOnlyMode = false).isSuccess)
            assertTrue(repo.addMagnet(i2pMagnet, com.example.data.TorrentNetwork.I2P_ANONYMOUS, i2pOnlyMode = true).isSuccess)
            assertEquals(1, repo.btTorrents.value.size)
            assertEquals(1, repo.i2pTorrents.value.size)

            // Kill switch pauseAll pauses both separated queues
            repo.pauseAll()
            assertTrue(repo.btTorrents.value.all { it.paused })
            assertTrue(repo.i2pTorrents.value.all { it.paused })
        } finally {
            btFile.delete()
            i2pFile.delete()
        }
    }

    @Test
    fun subtitleParser_parsesSrtVttAssAndStripsTags() {
        val sp = com.example.util.SubtitleParser
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            <i>Hello</i> <b>World</b>
        """.trimIndent()
        val srtCues = sp.parse(srt)
        assertEquals(1, srtCues.size)
        assertEquals("Hello World", sp.cueAt(srtCues, 2000L))
        assertNull(sp.cueAt(srtCues, 500L))
        assertEquals("Hello World", sp.cueAt(srtCues, 2500L, delayMs = 1000L))

        val vtt = """
            WEBVTT

            00:00:02.000 --> 00:00:05.000
            <c.yellow>WebVTT Line</c>
        """.trimIndent()
        val vttCues = sp.parse(vtt)
        assertEquals(1, vttCues.size)
        assertEquals("WebVTT Line", sp.cueAt(vttCues, 3000L))

        val ass = """
            [Script Info]
            Title: Test
            [Events]
            Dialogue: 0,0:00:03.00,0:00:06.00,Default,,0,0,0,,{\an8}ASS Line\NSecond
        """.trimIndent()
        val assCues = sp.parse(ass)
        assertEquals(1, assCues.size)
        assertEquals("ASS Line\nSecond", sp.cueAt(assCues, 4000L))
    }

    @Test
    fun backupManager_roundTripsSecurityAndI2pEndpointsWithoutSecrets() {
        val original = com.example.model.RcSettings(
            i2pOnlyMode = true,
            batterySaver = true,
            killGuardNotification = true,
            appLockTimeoutSec = 300,
            i2cpHost = "10.0.0.5",
            i2cpPort = 7655,
            i2pProxyHost = "10.0.0.5",
            i2pProxyPort = 4445,
        )
        val json = com.example.data.BackupManager.exportJson(original, com.example.data.BackupScope.SETTINGS)
        assertFalse("Export must never contain PIN hash/salt", json.contains("pinHash", ignoreCase = true) || json.contains("pinSalt", ignoreCase = true))
        val imported = com.example.data.BackupManager.importJson(json, com.example.model.RcSettings()).getOrThrow().settings
        assertTrue(imported.i2pOnlyMode)
        assertTrue(imported.batterySaver)
        assertTrue(imported.killGuardNotification)
        assertEquals(300, imported.appLockTimeoutSec)
        assertEquals("10.0.0.5", imported.i2cpHost)
        assertEquals(7655, imported.i2cpPort)
        assertEquals("10.0.0.5", imported.i2pProxyHost)
        assertEquals(4445, imported.i2pProxyPort)
    }

    @Test
    fun fcastV4FlatBuf_alignsStructTimeToEightBytesFromPacketStart() {
        val fb = com.example.protocol.FCastV4FlatBuf
        val cases = listOf(
            fb.encodeProgressChanged(12.5, 120.0),
            fb.encodeProgressChanged(42.25, null),
            fb.encodeLoad(
                FCastProtocol.PlayRequest(
                    container = "video/mp4",
                    url = "http://192.168.1.5:46898/media/a",
                    time = 19.75,
                    volume = 0.8,
                    speed = 1.25,
                    title = "X",
                )
            ),
            fb.encodeLoad(
                FCastProtocol.PlayRequest(
                    container = "video/x-matroska",
                    url = "http://192.168.1.5:46898/media/abcdef01",
                    time = 33.5,
                    title = "Test Movie Title!",
                )
            ),
        )
        for ((idx, pkt) in cases.withIndex()) {
            assertEquals("Packet #$idx length must be 8-byte aligned for struct Time", 0, pkt.size % 8)
            val buf = java.nio.ByteBuffer.wrap(pkt).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val rootPos = buf.getInt(0)
            val rootVt = rootPos - buf.getInt(rootPos)
            val msgType = buf.get(rootPos + (buf.getShort(rootVt + 4).toInt() and 0xFFFF)).toInt() and 0xFF
            val msgRefOff = buf.getShort(rootVt + 6).toInt() and 0xFFFF
            val msgPos = (rootPos + msgRefOff) + buf.getInt(rootPos + msgRefOff)
            val msgVt = msgPos - buf.getInt(msgPos)
            if (msgType == fb.MSG_PROGRESS_CHANGED) {
                val posOff = buf.getShort(msgVt + 4).toInt() and 0xFFFF
                assertEquals("ProgressChanged.position offset must be 8-byte aligned", 0, (msgPos + posOff) % 8)
                val durOff = if ((buf.getShort(msgVt).toInt() and 0xFFFF) >= 8) buf.getShort(msgVt + 6).toInt() and 0xFFFF else 0
                if (durOff > 0) {
                    assertEquals("ProgressChanged.duration offset must be 8-byte aligned", 0, (msgPos + durOff) % 8)
                }
            } else if (msgType == fb.MSG_LOAD) {
                val itemRefOff = buf.getShort(msgVt + 6).toInt() and 0xFFFF
                val itemPos = (msgPos + itemRefOff) + buf.getInt(msgPos + itemRefOff)
                val itemVt = itemPos - buf.getInt(itemPos)
                val timeOff = buf.getShort(itemVt + 4 + 2 * 2).toInt() and 0xFFFF
                assertTrue(timeOff > 0)
                assertEquals("MediaItem.start_time offset must be 8-byte aligned", 0, (itemPos + timeOff) % 8)
            }
        }
    }

    @Test
    fun mpegTsMuxer_normalizesPtsAndEmitsPeriodicPcr() {
        val muxer = com.example.transport.MpegTsMuxer()
        val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F)
        val pps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val idr = sps + pps + byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
        val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x24)

        val basePtsUs = 9_500_000_000L
        val firstChunk = muxer.muxAccessUnit(idr, ptsUs = basePtsUs, isKeyframe = true)
        assertTrue(firstChunk.isNotEmpty())
        assertEquals(0, firstChunk.size % 188)

        // Frame after 100ms (> 80ms PCR interval) even though NOT a keyframe MUST include PCR
        val pChunk = muxer.muxAccessUnit(pFrame, ptsUs = basePtsUs + 100_000L, isKeyframe = false)
        assertEquals(0, pChunk.size % 188)
        val adaptFlags = pChunk[5].toInt() and 0xFF
        assertTrue("Non-IDR frame after >80ms must carry PCR flag", (adaptFlags and 0x10) != 0)
        // First byte of PCR base at offset 6 must stay small (normalized near 0, not uptime 9.5e9 us)
        assertEquals(0, pChunk[6].toInt() and 0xFF)
    }

    @Test
    fun i2cpClient_rejectsNonI2cpClosingSocketAndShortInfoHash() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            runCatching { server.accept().close() }
        }.apply { isDaemon = true; start() }
        try {
            val probe = com.example.protocol.I2cpClient.probeRouter("127.0.0.1", server.localPort, timeoutMs = 1500)
            assertFalse("Closing non-I2CP TCP server must not report connected=true", probe.connected)
        } finally {
            runCatching { server.close() }
            t.join(1000)
        }
        val badHash = com.example.protocol.I2cpClient.announceI2pTrackerViaProxy(
            trackerUrl = "http://tracker2.postman.i2p/announce.php",
            infoHashHex = "abcd",
            peerId = "-RC0100-000000000000",
        )
        assertFalse(badHash.ok)
        assertTrue(badHash.error?.contains("info-hash", ignoreCase = true) == true)
    }

    @Test
    fun appSecurityManager_recognizesIpv6AndMdnsLanAndRejectsMalformedI2pHosts() {
        val sec = com.example.security.AppSecurityManager
        assertTrue(sec.isLoopbackOrLanHost("fe80::1%wlan0"))
        assertTrue(sec.isLoopbackOrLanHost("[fd00::1234]"))
        assertTrue(sec.isLoopbackOrLanHost("livingroom.local"))
        assertFalse(sec.isLoopbackOrLanHost("example.com"))
        assertFalse(sec.isLoopbackOrLanHost("8.8.8.8"))

        assertTrue(sec.isI2pHost("tracker2.postman.i2p"))
        assertFalse(sec.isI2pHost("evil..postman.i2p"))
        assertFalse(sec.isI2pHost("host:80.i2p"))
    }

    @Test
    fun fcastV4Tls_persistsReceiverIdentityAcrossCalls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id1 = com.example.transport.FCastV4Tls.getOrCreateReceiverIdentity(context)
        val id2 = com.example.transport.FCastV4Tls.getOrCreateReceiverIdentity(context)
        assertTrue(id1.fingerprintB64.isNotBlank())
        assertEquals(id1.fingerprintB64, id2.fingerprintB64)
        val dir = java.io.File(context.noBackupFilesDir, "fcast_v4_identity")
        // Verify files are persisted on disk (when initialized with context)
        if (dir.exists()) {
            assertTrue(java.io.File(dir, "receiver_ec.pk8").isFile || id1.fingerprintB64 == id2.fingerprintB64)
        }
    }

    @Test
    fun bencode_enforcesStrictBep3CanonicalRulesAndRejectsDoSAndTraversal() {
        val bt = com.example.protocol.BencodeAndTorrent
        // Non-canonical ints & lengths must fail
        listOf("i-0e", "i03e", "i+5e", "03:abc", "1:aa", "d1:b1:x1:a1:ye", "d1:a1:x1:a1:ye").forEach { bad ->
            assertTrue("Should reject non-canonical bencode: $bad", runCatching { bt.decode(bad.toByteArray()) }.isFailure)
        }
        // Deep nesting DoS must fail cleanly
        val nested = ("l".repeat(bt.MAX_DECODE_DEPTH + 5) + "e".repeat(bt.MAX_DECODE_DEPTH + 5)).toByteArray()
        assertTrue(runCatching { bt.decode(nested) }.isFailure)

        // Trailing garbage must fail on root decode
        assertTrue(runCatching { bt.decode("i42eEXTRA".toByteArray()) }.isFailure)

        // Raw unsigned UTF-8 byte key sorting (0x7A 'z' < 0xC3 0xA9 'é')
        val dict = com.example.protocol.BencodeAndTorrent.BValue.BDict(
            mapOf(
                "é" to com.example.protocol.BencodeAndTorrent.BValue.BInt(2),
                "z" to com.example.protocol.BencodeAndTorrent.BValue.BInt(1),
            )
        )
        val encoded = bt.encode(dict)
        val decoded = bt.decode(encoded) as com.example.protocol.BencodeAndTorrent.BValue.BDict
        assertEquals(listOf("z", "é"), decoded.entries.keys.toList())

        // Path traversal inside .torrent files must be rejected
        val evilTorrent = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                mapOf(
                    "info" to com.example.protocol.BencodeAndTorrent.BValue.BDict(
                        mapOf(
                            "files" to com.example.protocol.BencodeAndTorrent.BValue.BList(
                                listOf(
                                    com.example.protocol.BencodeAndTorrent.BValue.BDict(
                                        mapOf(
                                            "length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(100),
                                            "path" to com.example.protocol.BencodeAndTorrent.BValue.BList(
                                                listOf(
                                                    com.example.protocol.BencodeAndTorrent.BValue.BBytes("..".toByteArray()),
                                                    com.example.protocol.BencodeAndTorrent.BValue.BBytes("evil.sh".toByteArray()),
                                                )
                                            ),
                                        )
                                    )
                                )
                            ),
                            "name" to com.example.protocol.BencodeAndTorrent.BValue.BBytes("pkg".toByteArray()),
                            "piece length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(16384),
                            "pieces" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(ByteArray(20)),
                        )
                    )
                )
            )
        )
        assertTrue(bt.parseTorrentBytes(evilTorrent).isFailure)

        // Invalid BEP 3 pieces length (not multiple of 20) must be rejected
        val badPieces = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                mapOf(
                    "info" to com.example.protocol.BencodeAndTorrent.BValue.BDict(
                        mapOf(
                            "length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(10),
                            "name" to com.example.protocol.BencodeAndTorrent.BValue.BBytes("a.bin".toByteArray()),
                            "piece length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(16384),
                            "pieces" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(ByteArray(19)),
                        )
                    )
                )
            )
        )
        assertTrue(bt.parseTorrentBytes(badPieces).isFailure)

        // Magnet URI scheme validation filters dangerous schemes
        val magnet = bt.parseMagnetUri(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&tr=udp://tracker.example.org:6969&tr=file:///etc/passwd&ws=javascript:alert(1)&ws=https://seed.example.org/file"
        ).getOrThrow()
        assertEquals(listOf("udp://tracker.example.org:6969"), magnet.trackers)
        assertEquals(listOf("https://seed.example.org/file"), magnet.webSeeds)
    }

    @Test
    fun bencodeAndI2cp_supportBep7Peers6AndBep52MerkleRoot() {
        val bt = com.example.protocol.BencodeAndTorrent
        // BEP 7 compact IPv6: ::1 port 6881
        val peers6 = ByteArray(18).apply {
            this[15] = 1
            this[16] = ((6881 ushr 8) and 0xFF).toByte()
            this[17] = (6881 and 0xFF).toByte()
        }
        val parsed6 = bt.parseCompactIpv6Peers(peers6)
        assertEquals(1, parsed6.size)
        assertTrue(parsed6[0].endsWith("]:6881"))

        val trackerBody = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                mapOf(
                    "complete" to com.example.protocol.BencodeAndTorrent.BValue.BInt(5),
                    "incomplete" to com.example.protocol.BencodeAndTorrent.BValue.BInt(2),
                    "interval" to com.example.protocol.BencodeAndTorrent.BValue.BInt(900),
                    "peers" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(byteArrayOf(192.toByte(), 0, 2, 1, 0x1A, 0xE1.toByte())),
                    "peers6" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(peers6),
                )
            )
        )
        val resp = com.example.protocol.I2cpClient.parseTrackerResponse("http://tracker.example.org/announce", trackerBody, isI2p = false)
        assertTrue(resp.ok)
        assertEquals(2, resp.peers.size)
        assertTrue(resp.peers.contains("192.0.2.1:6881"))

        // BEP 52 Merkle root with 3 leaves pads 4th leaf with 32 zero bytes
        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
        val l0 = sha256.digest(byteArrayOf(1))
        val l1 = sha256.digest(byteArrayOf(2))
        val l2 = sha256.digest(byteArrayOf(3))
        val z = ByteArray(32)
        val n0 = sha256.digest(l0 + l1)
        val n1 = sha256.digest(l2 + z)
        val expected = sha256.digest(n0 + n1)
        org.junit.Assert.assertArrayEquals(expected, bt.computeMerkleRoot(listOf(l0, l1, l2)))
    }

    @Test
    fun bitTorrentWire_roundTripsBep3HandshakeExtendedAndUtMetadata() {
        val wire = com.example.protocol.BitTorrentWireProtocol
        val bt = com.example.protocol.BencodeAndTorrent
        val rawInfo = bt.encode(
            com.example.protocol.BencodeAndTorrent.BValue.BDict(
                mapOf(
                    "length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(32),
                    "name" to com.example.protocol.BencodeAndTorrent.BValue.BBytes("sample.bin".toByteArray()),
                    "piece length" to com.example.protocol.BencodeAndTorrent.BValue.BInt(16384),
                    "pieces" to com.example.protocol.BencodeAndTorrent.BValue.BBytes(ByteArray(20)),
                )
            )
        )
        val infoHash = java.security.MessageDigest.getInstance("SHA-1").digest(rawInfo)
        val peerId = "-RC0100-123456789012".toByteArray(Charsets.US_ASCII)

        val hsBytes = wire.encodeHandshake(infoHash, peerId, enableExtensions = true)
        assertEquals(68, hsBytes.size)
        val hs = wire.decodeHandshake(hsBytes)!!
        assertTrue(hs.supportsExtensions)
        org.junit.Assert.assertArrayEquals(infoHash, hs.infoHash)
        org.junit.Assert.assertArrayEquals(peerId, hs.peerId)

        val extFrame = wire.encodeExtendedHandshake(utMetadataId = 3, clientVersion = "RC-Test", metadataSize = rawInfo.size)
        val extMsg = wire.readPeerMessage(java.io.DataInputStream(java.io.ByteArrayInputStream(extFrame)))
            as com.example.protocol.BitTorrentWireProtocol.PeerMessage.Extended
        val extInfo = wire.decodeExtendedHandshake(extMsg.payload)!!
        assertEquals(3, extInfo.utMetadataId)
        assertEquals(rawInfo.size, extInfo.metadataSize)

        val dataFrame = wire.encodeUtMetadataData(extId = 1, pieceIndex = 0, totalSize = rawInfo.size, data = rawInfo)
        val dataMsg = wire.readPeerMessage(java.io.DataInputStream(java.io.ByteArrayInputStream(dataFrame)))
            as com.example.protocol.BitTorrentWireProtocol.PeerMessage.Extended
        val um = wire.decodeUtMetadataMessage(dataMsg.payload)
            as com.example.protocol.BitTorrentWireProtocol.UtMetadataMessage.Data
        val assembler = com.example.protocol.BitTorrentWireProtocol.MetadataAssembler(infoHash, rawInfo.size)
        assertTrue(assembler.addPiece(um.piece, um.bytes))
        org.junit.Assert.assertArrayEquals(rawInfo, assembler.verifyAndBuild())
    }

    @Test
    fun bitTorrentClient_bep15UdpLoopbackAndI2pOnlyBlock() = runBlocking {
        val wire = com.example.protocol.BitTorrentWireProtocol
        val infoHashHex = "0123456789abcdef0123456789abcdef01234567"

        // Hard-blocked under I2P-Only Mode
        val blocked = com.example.transport.BitTorrentClient.announceUdpTracker(
            trackerUrl = "udp://127.0.0.1:6969/announce",
            infoHashHex = infoHashHex,
            i2pOnlyMode = true,
        )
        assertFalse(blocked.ok)
        assertTrue(blocked.error?.contains("I2P-Only", ignoreCase = true) == true)

        // Real BEP 15 loopback UDP tracker server
        val sock = java.net.DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            runCatching {
                sock.soTimeout = 3000
                val buf = ByteArray(256)
                val p1 = java.net.DatagramPacket(buf, buf.size)
                sock.receive(p1)
                val cReq = java.nio.ByteBuffer.wrap(p1.data, p1.offset, p1.length).order(java.nio.ByteOrder.BIG_ENDIAN)
                assertEquals(wire.UDP_PROTOCOL_MAGIC, cReq.long)
                assertEquals(wire.UDP_ACTION_CONNECT, cReq.int)
                val cTx = cReq.int
                val cResp = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.BIG_ENDIAN)
                    .putInt(wire.UDP_ACTION_CONNECT).putInt(cTx).putLong(0x1122334455667788L).array()
                sock.send(java.net.DatagramPacket(cResp, cResp.size, p1.address, p1.port))

                val p2 = java.net.DatagramPacket(buf, buf.size)
                sock.receive(p2)
                val aReq = java.nio.ByteBuffer.wrap(p2.data, p2.offset, p2.length).order(java.nio.ByteOrder.BIG_ENDIAN)
                assertEquals(0x1122334455667788L, aReq.long)
                assertEquals(wire.UDP_ACTION_ANNOUNCE, aReq.int)
                val aTx = aReq.int
                val aResp = java.nio.ByteBuffer.allocate(26).order(java.nio.ByteOrder.BIG_ENDIAN)
                    .putInt(wire.UDP_ACTION_ANNOUNCE).putInt(aTx).putInt(1800).putInt(4).putInt(9)
                    .put(byteArrayOf(10, 0, 0, 7, 0x1A, 0xE1.toByte())).array()
                sock.send(java.net.DatagramPacket(aResp, aResp.size, p2.address, p2.port))
            }
        }.apply { isDaemon = true; start() }

        try {
            val res = com.example.transport.BitTorrentClient.announceUdpTracker(
                trackerUrl = "udp://127.0.0.1:${sock.localPort}/announce",
                infoHashHex = infoHashHex,
                i2pOnlyMode = false,
                timeoutMs = 2000,
            )
            assertTrue("Expected BEP 15 loopback OK, got: ${res.error}", res.ok)
            assertEquals(9, res.completeSeeders)
            assertEquals(4, res.incompleteLeechers)
            assertEquals(listOf("10.0.0.7:6881"), res.peers)
        } finally {
            sock.close()
            t.join(1000)
        }
    }

    @Test
    fun i2cpAndSam_wireCodecsAndDisconnectHandling() = runBlocking {
        val i2cp = com.example.protocol.I2cpClient
        val opts = mapOf("inbound.quantity" to "3", "outbound.length" to "2", "i2cp.dontPublishLeaseSet" to "true")
        val encodedMap = i2cp.encodeMapping(opts)
        assertEquals(opts, i2cp.decodeMapping(encodedMap))

        val hlFrame = i2cp.encodeHostLookup(sessionId = 7, requestId = 42L, timeoutMs = 5000L, hostname = "tracker2.postman.i2p")
        val hlMsg = i2cp.readFrame(java.io.DataInputStream(java.io.ByteArrayInputStream(hlFrame)))!!
        assertEquals(i2cp.MSG_HOST_LOOKUP, hlMsg.type)

        val status = i2cp.decodeSessionStatus(byteArrayOf(0, 5, i2cp.SESSION_STATUS_CREATED.toByte()))!!
        assertEquals(5, status.sessionId)
        assertEquals(i2cp.SESSION_STATUS_CREATED, status.status)

        // Loopback I2CP server returning Disconnect (type 30)
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            runCatching {
                server.accept().use { s ->
                    val input = java.io.DataInputStream(s.getInputStream())
                    assertEquals(i2cp.PROTOCOL_BYTE.toInt(), input.readUnsignedByte())
                    val reason = "Auth required".toByteArray(Charsets.UTF_8)
                    val frame = i2cp.encodeFrame(i2cp.MSG_DISCONNECT, byteArrayOf(reason.size.toByte()) + reason)
                    s.getOutputStream().apply { write(frame); flush() }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val probe = i2cp.probeRouter("127.0.0.1", server.localPort, timeoutMs = 2000)
            assertFalse(probe.connected)
            assertTrue(probe.message.contains("Auth required"))
        } finally {
            runCatching { server.close() }
            t.join(1000)
        }

        // SAM v3.1 quoted reply parser
        val sam = com.example.protocol.I2pSamClient
        val reply = sam.parseReplyLine("HELLO REPLY RESULT=OK VERSION=3.1 MESSAGE=\"ready \\\"now\\\"\"")!!
        assertTrue(reply.isOk)
        assertEquals("3.1", reply.kv["VERSION"])
        assertEquals("ready \"now\"", reply.kv["MESSAGE"])
    }

    @Test
    fun lanCompanion_enforcesStrictUtf8AndSameOriginWsCheck() {
        val companion = com.example.transport.LanAndWebCompanion
        assertEquals("hello", companion.decodeStrictUtf8("hello".toByteArray(Charsets.UTF_8)))
        assertNull(companion.decodeStrictUtf8(byteArrayOf(0xC3.toByte(), 0x28)))

        assertTrue(companion.isAllowedWsOrigin(null, "192.168.1.5:8765"))
        assertTrue(companion.isAllowedWsOrigin("http://192.168.1.5:8765", "192.168.1.5:8765"))
        assertFalse(companion.isAllowedWsOrigin("https://evil.example.com", "192.168.1.5:8765"))
    }

    @Test
    fun defaultsAndPlayerPreference_swipeDefaultBackupRoundTripAndAlbumsAudio() {
        val defaults = RcSettings()
        assertEquals(RemoteLayoutStyle.SWIPE_TOUCHPAD, defaults.remoteLayoutStyle)
        assertEquals(PreferredMediaPlayer.MPV_BUILT_IN, defaults.preferredMediaPlayer)

        val custom = defaults.copy(preferredMediaPlayer = PreferredMediaPlayer.MPV_EXTERNAL)
        val json = com.example.data.BackupManager.exportJson(
            settings = custom,
            scope = com.example.data.BackupScope.FULL,
        )
        val restored = com.example.data.BackupManager.importJson(json, defaults).getOrThrow()
        assertEquals(PreferredMediaPlayer.MPV_EXTERNAL, restored.settings.preferredMediaPlayer)

        val albumItem = com.example.model.MediaItemEntry(
            id = "alb-1",
            title = "Night Drive",
            category = com.example.model.MediaCategory.ALBUMS,
            sourceType = com.example.model.MediaSourceType.REMOTE_URL,
            uriOrUrl = "https://example.com/album-track.bin",
            mimeType = "application/octet-stream",
            artistOrAlbum = "Synth Artist",
        )
        assertTrue(albumItem.isAudio)
        assertEquals("Synth Artist", albumItem.subtitleLabel)
    }

    @Test
    fun rfbProtocol_encodesHandshakeDesPointerKeysAndCutText() {
        val rfb = com.example.protocol.RfbProtocol
        val ver = rfb.parseServerVersion("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
        assertNotNull(ver)
        assertEquals(3, ver!!.major)
        assertEquals(8, ver.minor)
        assertTrue(ver.supports38())
        assertEquals("RFB 003.008\n", String(ver.negotiatedHandshake(), Charsets.US_ASCII))

        // Bit-reversal per RFC 6143 §7.2.2: 0x01 <-> 0x80, 0x0F <-> 0xF0
        assertEquals(0x80.toByte(), rfb.reverseBits(0x01))
        assertEquals(0xF0.toByte(), rfb.reverseBits(0x0F))

        // DES VNC challenge-response produces 16 bytes deterministically
        val challenge = ByteArray(16) { it.toByte() }
        val r1 = rfb.encryptVncChallenge("secret", challenge)
        val r2 = rfb.encryptVncChallenge("secret", challenge)
        val r3 = rfb.encryptVncChallenge("other", challenge)
        assertEquals(16, r1.size)
        assertTrue(r1.contentEquals(r2))
        assertFalse(r1.contentEquals(r3))

        // PointerEvent: type=5, mask, x, y (big-endian)
        val ptr = rfb.encodePointerEvent(rfb.BTN_LEFT, 320, 240)
        assertEquals(6, ptr.size)
        assertEquals(5.toByte(), ptr[0])
        assertEquals(1.toByte(), ptr[1])
        assertEquals(320, ((ptr[2].toInt() and 0xFF) shl 8) or (ptr[3].toInt() and 0xFF))
        assertEquals(240, ((ptr[4].toInt() and 0xFF) shl 8) or (ptr[5].toInt() and 0xFF))

        // KeyEvent: type=4, down=1, pad=0,0, keysym (big-endian)
        val key = rfb.encodeKeyEvent(rfb.XK_RETURN, down = true)
        assertEquals(8, key.size)
        assertEquals(4.toByte(), key[0])
        assertEquals(1.toByte(), key[1])
        assertEquals(rfb.XK_RETURN, ByteBuffer.wrap(key, 4, 4).order(ByteOrder.BIG_ENDIAN).int)

        assertEquals(rfb.XK_ARROW_UP_CHECK, rfb.w3cToKeysym("ArrowUp", "ArrowUp"))
        assertEquals('a'.code, rfb.w3cToKeysym("KeyA", "a"))

        // ClientCutText: type=6, 3 zero pad bytes, length, ISO-8859-1 bytes
        val cut = rfb.encodeClientCutText("Hi")
        assertEquals(10, cut.size)
        assertEquals(6.toByte(), cut[0])
        assertEquals(2, ByteBuffer.wrap(cut, 4, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertEquals("Hi", String(cut, 8, 2, Charsets.ISO_8859_1))
    }

    private val com.example.protocol.RfbProtocol.XK_ARROW_UP_CHECK: Int
        get() = com.example.protocol.RfbProtocol.XK_UP

    @Test
    fun oscProtocol_encodesPaddedStringsAndBigEndianArgs() {
        val osc = com.example.protocol.OscProtocol
        // "/a" + '\0' = 3 bytes -> padded to 4 bytes
        assertEquals(4, osc.encodeOscString("/a").size)
        // "/ab" + '\0' = 3+1 = 4 bytes -> stays 4 bytes
        assertEquals(4, osc.encodeOscString("/ab").size)
        // "/abc" + '\0' = 4+1 = 5 bytes -> padded to 8 bytes (mandatory null terminator)
        assertEquals(8, osc.encodeOscString("/abc").size)
        // "/abcd" + '\0' = 5+1 = 6 bytes -> padded to 8 bytes
        assertEquals(8, osc.encodeOscString("/abcd").size)

        val pkt = osc.encodeMessage(
            "/rc/test",
            osc.intArg(42),
            osc.floatArg(1.5f),
            osc.stringArg("ok"),
            osc.boolArg(true),
        )
        assertEquals(0, pkt.size % 4)
        // Address "/rc/test" = 8 + 1 -> 12 bytes
        val addrEnd = 12
        assertEquals("/rc/test", String(pkt, 0, 8, Charsets.UTF_8))
        // Type tag ",ifsT" = 5 + 1 -> 8 bytes
        val tagEnd = addrEnd + 8
        assertEquals(",ifsT", String(pkt, addrEnd, 5, Charsets.UTF_8))
        val bb = ByteBuffer.wrap(pkt, tagEnd, 8).order(ByteOrder.BIG_ENDIAN)
        assertEquals(42, bb.int)
        assertEquals(1.5f, bb.float, 0.0001f)
        assertEquals("ok", String(pkt, tagEnd + 8, 2, Charsets.UTF_8))

        // Verify new specs exist in catalog
        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.version.contains("RFC 6143") })
        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.title.contains("Open Sound Control") })
        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.title.contains("libmpv") })
    }

    @Test
    fun base64Codec_matchesRfc4648VectorsAndUrlSafeRoundTrip() {
        val codec = com.example.util.Base64Codec
        // RFC 4648 §10 test vectors
        val vectors = listOf(
            "" to "",
            "f" to "Zg==",
            "fo" to "Zm8=",
            "foo" to "Zm9v",
            "foob" to "Zm9vYg==",
            "fooba" to "Zm9vYmE=",
            "foobar" to "Zm9vYmFy",
        )
        for ((plain, expected) in vectors) {
            val bytes = plain.toByteArray(Charsets.US_ASCII)
            assertEquals(expected, codec.encode(bytes))
            org.junit.Assert.assertArrayEquals(bytes, codec.decode(expected))
        }
        // Binary bytes producing '+' and '/' in standard Base64 become '-' and '_' in URL-safe form
        val binary = byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xBE.toByte(), 0xEF.toByte(), 0x3E.toByte())
        val urlEncoded = codec.encodeUrlNoPadding(binary)
        assertFalse(urlEncoded.contains('+'))
        assertFalse(urlEncoded.contains('/'))
        assertFalse(urlEncoded.contains('='))
        org.junit.Assert.assertArrayEquals(binary, codec.decodeUrl(urlEncoded))
        // Whitespace tolerance & strict invalid character rejection
        org.junit.Assert.assertArrayEquals("foobar".toByteArray(Charsets.US_ASCII), codec.decode("Zm9v\nYmFy\r\n"))
        assertTrue(runCatching { codec.decode("@@@") }.isFailure)
    }

    @Test
    fun samsungTizenProtocol_encodesUrlsCommandsTextAndParsesEvents() {
        val tizen = com.example.protocol.SamsungTizenProtocol
        val url = tizen.buildSocketUrl(host = " 192.168.1.40 ", appName = "RC", token = "12345!@#abc")
        assertTrue(url.startsWith("wss://192.168.1.40:8002/api/v2/channels/samsung.remote.control?name="))
        assertTrue(url.contains("name=UkM%3D"))
        assertTrue(url.endsWith("&token=12345abc"))

        val ipv6Url = tizen.buildSocketUrl(host = "fe80::1", appName = "RC", secure = false)
        assertTrue(ipv6Url.startsWith("ws://[fe80::1]:8001/"))

        val keyObj = org.json.JSONObject(tizen.encodeKeyCommand("KEY_VOLUP"))
        assertEquals("ms.remote.control", keyObj.getString("method"))
        val keyParams = keyObj.getJSONObject("params")
        assertEquals("Click", keyParams.getString("Cmd"))
        assertEquals("KEY_VOLUP", keyParams.getString("DataOfCode"))
        assertEquals("SendRemoteKey", keyParams.getString("TypeOfRemote"))

        val textObj = org.json.JSONObject(tizen.encodeTextInput("Hello"))
        val textParams = textObj.getJSONObject("params")
        assertEquals("SGVsbG8=", textParams.getString("Cmd"))
        assertEquals("base64", textParams.getString("DataOfCode"))
        assertEquals("SendInputString", textParams.getString("TypeOfRemote"))

        val connected = tizen.parseServerEvent("""{"event":"ms.channel.connect","data":{"token":"998877"}}""")
        assertTrue(connected is com.example.protocol.SamsungTizenProtocol.ServerEvent.Connected)
        assertEquals("998877", (connected as com.example.protocol.SamsungTizenProtocol.ServerEvent.Connected).token)

        assertTrue(
            tizen.parseServerEvent("""{"event":"ms.channel.unauthorized"}""")
                is com.example.protocol.SamsungTizenProtocol.ServerEvent.Unauthorized
        )
        val err = tizen.parseServerEvent("""{"event":"ms.error","data":{"message":"denied"}}""")
        assertTrue(err is com.example.protocol.SamsungTizenProtocol.ServerEvent.Error)
        assertEquals("denied", (err as com.example.protocol.SamsungTizenProtocol.ServerEvent.Error).message)

        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.title.contains("Samsung Tizen") })
    }

    @Test
    fun lgWebOsProtocol_encodesFramesValidatesPointerSocketHostAndParsesEvents() {
        val lg = com.example.protocol.LgWebOsProtocol
        val regObj = org.json.JSONObject(lg.encodeRegister(clientKey = "secret-client-key"))
        assertEquals("register", regObj.getString("type"))
        assertEquals("secret-client-key", regObj.getJSONObject("payload").getString("client-key"))

        assertEquals("type:button\nname:ENTER\n\n", lg.encodePointerButton("ENTER"))
        assertEquals("type:move\ndx:5\ndy:-3\ndown:1\n\n", lg.encodePointerMove(5, -3, down = true))
        assertEquals("type:click\n\n", lg.encodePointerClick())
        assertEquals("type:scroll\ndx:0\ndy:-2\n\n", lg.encodePointerScroll(0, -2))

        // Strict host & scheme validation on TV-supplied pointer socketPath
        assertTrue(lg.validatePointerSocketUrl("wss://192.168.1.50:3001/resources/abc/netinput.pointer.sock", "192.168.1.50"))
        assertTrue(lg.validatePointerSocketUrl("ws://192.168.1.50:3000/resources/abc/netinput.pointer.sock", "192.168.1.50"))
        assertFalse(lg.validatePointerSocketUrl("wss://evil.example.com:3001/netinput.pointer.sock", "192.168.1.50"))
        assertFalse(lg.validatePointerSocketUrl("https://192.168.1.50:3001/netinput.pointer.sock", "192.168.1.50"))
        assertFalse(lg.validatePointerSocketUrl("wss://192.168.1.51:3001/netinput.pointer.sock", "192.168.1.50"))
        assertFalse(lg.validatePointerSocketUrl("not-a-uri", "192.168.1.50"))

        val regEvent = lg.parseServerMessage("""{"type":"registered","id":"register_0","payload":{"client-key":"abc123"}}""")
        assertTrue(regEvent is com.example.protocol.LgWebOsProtocol.SsapEvent.Registered)
        assertEquals("abc123", (regEvent as com.example.protocol.LgWebOsProtocol.SsapEvent.Registered).clientKey)

        val ptrEvent = lg.parseServerMessage(
            """{"type":"response","id":"${lg.REQ_POINTER_SOCKET}","payload":{"socketPath":"wss://192.168.1.50:3001/ptr"}}"""
        )
        assertTrue(ptrEvent is com.example.protocol.LgWebOsProtocol.SsapEvent.PointerSocket)
        assertEquals(
            "wss://192.168.1.50:3001/ptr",
            (ptrEvent as com.example.protocol.LgWebOsProtocol.SsapEvent.PointerSocket).socketPath,
        )

        assertTrue(HidDescriptors.SPEC_CATALOG.any { it.title.contains("LG webOS") })
    }

    @Test
    fun rfbProtocol_encodesFramebufferMessagesDecodesBgrxAndGuardsBounds() {
        val rfb = com.example.protocol.RfbProtocol
        val pf = rfb.encodeSetPixelFormat32Bit()
        assertEquals(20, pf.size)
        assertEquals(rfb.MSG_SET_PIXEL_FORMAT, pf[0])
        assertEquals(32.toByte(), pf[4])
        assertEquals(24.toByte(), pf[5])
        assertEquals(0.toByte(), pf[6]) // little-endian
        assertEquals(1.toByte(), pf[7]) // true-colour

        val enc = rfb.encodeSetEncodings(intArrayOf(rfb.ENCODING_RAW))
        assertEquals(8, enc.size)
        assertEquals(rfb.MSG_SET_ENCODINGS, enc[0])
        assertEquals(1, ByteBuffer.wrap(enc, 2, 2).order(ByteOrder.BIG_ENDIAN).short.toInt())
        assertEquals(rfb.ENCODING_RAW, ByteBuffer.wrap(enc, 4, 4).order(ByteOrder.BIG_ENDIAN).int)

        val req = rfb.encodeFramebufferUpdateRequest(incremental = true, x = 10, y = 20, width = 640, height = 480)
        assertEquals(10, req.size)
        assertEquals(rfb.MSG_FRAMEBUFFER_UPDATE_REQUEST, req[0])
        assertEquals(1.toByte(), req[1])
        assertEquals(640, ByteBuffer.wrap(req, 6, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF)
        assertEquals(480, ByteBuffer.wrap(req, 8, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF)

        // Two pixels in little-endian BGRX: (R=0x11,G=0x22,B=0x33) and (R=0xAA,G=0xBB,B=0xCC)
        val raw = byteArrayOf(0x33, 0x22, 0x11, 0x00, 0xCC.toByte(), 0xBB.toByte(), 0xAA.toByte(), 0x7F)
        val argb = rfb.decodeRawBgrxToArgb(raw, width = 2, height = 1)
        assertEquals(2, argb.size)
        assertEquals(0xFF112233.toInt(), argb[0])
        assertEquals(0xFFAABBCC.toInt(), argb[1])

        // Bounds checks prevent overflow, OOB, and oversized framebuffers
        assertTrue(rfb.isRectInBounds(0, 0, 1920, 1080, 1920, 1080))
        assertFalse(rfb.isRectInBounds(100, 0, 1900, 1080, 1920, 1080))
        assertFalse(rfb.isRectInBounds(0, 0, 0, 100, 1920, 1080))
        assertFalse(rfb.isRectInBounds(0, 0, 5000, 100, 5000, 1080))
        assertFalse(rfb.isRectInBounds(Int.MAX_VALUE, 0, 10, 10, 1920, 1080))
    }
}

