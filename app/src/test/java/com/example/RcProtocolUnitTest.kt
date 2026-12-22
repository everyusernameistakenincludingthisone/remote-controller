package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.model.GamepadState
import com.example.model.RemoteAction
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

        // 4. ProgressChanged / VolumeChanged / PlaybackStateChanged / SpeedChanged / StopPlayback
        val decProg = fb.decodeFlatBufMessage(fb.encodeProgressChanged(45.25, 180.5))!!
        assertEquals(fb.MSG_PROGRESS_CHANGED, decProg.type)
        assertEquals(45.25, org.json.JSONObject(decProg.jsonPayload).getDouble("time"), 0.001)
        assertEquals(180.5, org.json.JSONObject(decProg.jsonPayload).getDouble("duration"), 0.001)

        val decVol = fb.decodeFlatBufMessage(fb.encodeVolumeChanged(0.65))!!
        assertEquals(fb.MSG_VOLUME_CHANGED, decVol.type)
        assertEquals(0.65, org.json.JSONObject(decVol.jsonPayload).getDouble("volume"), 0.001)

        val decState = fb.decodeFlatBufMessage(fb.encodePlaybackStateChanged(FCastProtocol.STATE_PLAYING))!!
        assertEquals(fb.MSG_PLAYBACK_STATE_CHANGED, decState.type)
        assertEquals(FCastProtocol.STATE_PLAYING, org.json.JSONObject(decState.jsonPayload).getInt("state"))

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
            assertFalse("${spec.title} must not reference FCast v3", spec.details.contains("v3", ignoreCase = true))
            assertFalse("${spec.title} version must not reference v3", spec.version.contains("v3", ignoreCase = true))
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
        assertTrue(HidDescriptors.SPEC_CATALOG.none { it.details.contains("v3", ignoreCase = true) })
    }
}
