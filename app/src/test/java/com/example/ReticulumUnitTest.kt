package com.example

import com.example.reticulum.audio.LxstAudioEngine
import com.example.reticulum.data.LxstVoiceProfile
import com.example.reticulum.data.normalizeRoomName
import com.example.reticulum.protocol.CborCodec
import com.example.reticulum.protocol.GeoCoordCodec
import com.example.reticulum.protocol.LxmfCodec
import com.example.reticulum.protocol.LxmfStamper
import com.example.reticulum.protocol.LxmfTelemetryCodec
import com.example.reticulum.protocol.MbtilesReader
import com.example.reticulum.protocol.MicronParser
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.ReticulumOutboxManager
import com.example.reticulum.protocol.RnsBufferCodec
import com.example.reticulum.protocol.RnsChannelCodec
import com.example.reticulum.protocol.RnsPacketCodec
import com.example.reticulum.protocol.RnsRatchetStore
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.reticulum.protocol.RrcWireProtocol
import com.example.security.AppSecurityManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReticulumUnitTest {

    @Test
    fun msgPackPreservesIntegerMapKeys() {
        val original = linkedMapOf<Any?, Any?>(
            0 to "lxmf.msg",
            1 to "deadbeef".toByteArray(Charsets.UTF_8),
            2 to 1700000000L,
            3 to "hello reticulum",
            4 to listOf(1, -5, true, null, 3.5),
            -1 to "neg-key",
        )
        val encoded = MsgPackCodec.encode(original)
        val decoded = MsgPackCodec.decode(encoded) as Map<*, *>

        assertEquals("lxmf.msg", decoded[0])
        assertArrayEquals("deadbeef".toByteArray(Charsets.UTF_8), decoded[1] as ByteArray)
        assertEquals(1700000000, decoded[2])
        assertEquals("hello reticulum", decoded[3])
        assertEquals("neg-key", decoded[-1])
        val list = decoded[4] as List<*>
        assertEquals(5, list.size)
        assertEquals(1, list[0])
        assertEquals(-5, list[1])
        assertEquals(true, list[2])
        assertEquals(null, list[3])
        assertEquals(3.5, list[4])
    }

    @Test
    fun cborRoundTripPreservesIntegerMapKeys() {
        val original = linkedMapOf<Any?, Any?>(
            0 to 1,
            1 to 20,
            2 to byteArrayOf(0x01, 0x02, 0x03),
            3 to 1700000000L,
            5 to "#general",
            6 to "hello cbor",
            7 to "cyber",
            -2 to false,
        )
        val encoded = CborCodec.encode(original)
        val decoded = CborCodec.decode(encoded) as Map<*, *>
        assertEquals(1, decoded[0])
        assertEquals(20, decoded[1])
        assertArrayEquals(byteArrayOf(0x01, 0x02, 0x03), decoded[2] as ByteArray)
        assertEquals(1700000000, decoded[3])
        assertEquals("#general", decoded[5])
        assertEquals("hello cbor", decoded[6])
        assertEquals("cyber", decoded[7])
        assertEquals(false, decoded[-2])
    }

    @Test
    fun rrcEnvelopeAndSlashCommandsWork() {
        val env = RrcWireProtocol.RrcEnvelope(
            type = RrcWireProtocol.T_MSG,
            sourceHash = RnsPacketCodec.hexToDestHash("0123456789abcdef0123456789abcdef"),
            room = "Mesh Ops",
            body = "ping!",
            nick = "runner",
        )
        val decoded = RrcWireProtocol.decode(RrcWireProtocol.encode(env))
        assertNotNull(decoded)
        assertEquals(RrcWireProtocol.T_MSG, decoded!!.type)
        assertEquals("#mesh-ops", decoded.room)
        assertEquals("ping!", decoded.body)
        assertEquals("runner", decoded.nick)

        assertTrue(RrcWireProtocol.parseSlashCommand("/join Radio Room") is RrcWireProtocol.SlashCommand.Join)
        assertEquals("#radio-room", (RrcWireProtocol.parseSlashCommand("/join Radio Room") as RrcWireProtocol.SlashCommand.Join).room)
        assertTrue(RrcWireProtocol.parseSlashCommand("/part") is RrcWireProtocol.SlashCommand.Part)
        assertTrue(RrcWireProtocol.parseSlashCommand("/nick edge") is RrcWireProtocol.SlashCommand.Nick)
        assertTrue(RrcWireProtocol.parseSlashCommand("/topic news") is RrcWireProtocol.SlashCommand.Topic)
        assertTrue(RrcWireProtocol.parseSlashCommand("/me waves") is RrcWireProtocol.SlashCommand.Action)
        assertTrue(RrcWireProtocol.parseSlashCommand("/msg deadbeef hi there") is RrcWireProtocol.SlashCommand.DirectMsg)
        assertTrue(RrcWireProtocol.parseSlashCommand("/clear") is RrcWireProtocol.SlashCommand.Clear)
        assertTrue(RrcWireProtocol.parseSlashCommand("/help") is RrcWireProtocol.SlashCommand.Help)
    }

    @Test
    fun rnsPacketHeader1Header2AndAnnounceRoundTrip() {
        val dest = RnsPacketCodec.hexToDestHash("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val transport = RnsPacketCodec.hexToDestHash("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")

        val p1 = RnsPacketCodec.RnsPacket(
            headerType = RnsPacketCodec.HEADER_1,
            destinationType = RnsPacketCodec.DEST_SINGLE,
            packetType = RnsPacketCodec.PKT_DATA,
            hops = 3,
            destinationHash = dest,
            context = RnsPacketCodec.CTX_NONE,
            data = "payload".toByteArray(),
        )
        val d1 = RnsPacketCodec.decode(RnsPacketCodec.encode(p1))
        assertNotNull(d1)
        assertEquals(RnsPacketCodec.HEADER_1, d1!!.headerType)
        assertEquals(3, d1.hops)
        assertArrayEquals(dest, d1.destinationHash)
        assertArrayEquals("payload".toByteArray(), d1.data)

        val p2 = RnsPacketCodec.RnsPacket(
            headerType = RnsPacketCodec.HEADER_2,
            propagationType = RnsPacketCodec.PROP_TRANSPORT,
            packetType = RnsPacketCodec.PKT_DATA,
            hops = 5,
            transportId = transport,
            destinationHash = dest,
            data = byteArrayOf(9, 8, 7),
        )
        val d2 = RnsPacketCodec.decode(RnsPacketCodec.encode(p2))
        assertNotNull(d2)
        assertEquals(RnsPacketCodec.HEADER_2, d2!!.headerType)
        assertArrayEquals(transport, d2.transportId)
        assertArrayEquals(dest, d2.destinationHash)

        val appData = RnsPacketCodec.encodeDisplayNameAppData("NodeAlpha")
        val annBytes = RnsPacketCodec.encodeAnnouncePayload(
            publicKeyBytes = ByteArray(64) { 0x42 },
            aspectName = "lxmf.delivery",
            appData = appData,
            signer = { ByteArray(64) { 0x11 } },
        )
        val ann = RnsPacketCodec.decodeAnnouncePayload(annBytes)
        assertNotNull(ann)
        assertEquals("NodeAlpha", RnsPacketCodec.decodeDisplayNameAppData(ann!!.appData))
    }

    @Test
    fun lxmfWireRoundTripAndPathTraversalSanitizer() {
        val dest = RnsPacketCodec.hexToDestHash("11111111111111111111111111111111")
        val src = RnsPacketCodec.hexToDestHash("22222222222222222222222222222222")
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = dest,
            sourceHash = src,
            title = "Alert",
            content = "See attachments",
            fileAttachments = listOf(LxmfCodec.FileAttachment("../../evil/notes.txt", "abc".toByteArray())),
            image = LxmfCodec.ImageAttachment("png", byteArrayOf(1, 2, 3)),
            audio = LxmfCodec.AudioAttachment(16, byteArrayOf(4, 5)),
        )
        val wire = LxmfCodec.encode(msg) { ByteArray(64) { 0x55 } }
        val decoded = LxmfCodec.decode(wire)
        assertNotNull(decoded)
        assertEquals("Alert", decoded!!.title)
        assertEquals("See attachments", decoded.content)
        assertEquals("notes.txt", decoded.fileAttachments.first().fileName)
        assertEquals("png", decoded.image?.extension)
        assertEquals(16, decoded.audio?.mode)
    }

    @Test
    fun lxstAudioFramePackUnpackAndRms() {
        val pcm = byteArrayOf(0, 0x10, 0, 0x10, 0, 0x10, 0, 0x10)
        val packed = LxstAudioEngine.packAudioFrame(LxstVoiceProfile.CODEC2_ULTRA, 42, pcm)
        val unpacked = LxstAudioEngine.unpackAudioFrame(packed)
        assertNotNull(unpacked)
        assertEquals(LxstVoiceProfile.CODEC2_ULTRA, unpacked!!.first)
        assertEquals(42, unpacked.second)
        assertArrayEquals(pcm, unpacked.third)
        assertTrue(LxstAudioEngine.computePcm16RmsNormalized(pcm, pcm.size) > 0f)
    }

    @Test
    fun hdlcEscapeAndUnescapeRoundTrip() {
        val raw = byteArrayOf(0x01, 0x7E, 0x02, 0x7D, 0x7E, 0x7D, 0x42)
        val framed = RnsSharedInstanceClient.hdlcEscape(raw)
        assertEquals(0x7E.toByte(), framed.first())
        assertEquals(0x7E.toByte(), framed.last())
        assertArrayEquals(raw, RnsSharedInstanceClient.hdlcUnescape(framed))
    }

    @Test
    fun micronParserHandlesFullSpecElements() {
        val mu = """
            # comment ignored
            > Title
            >> Sub
            -
            Check [Submit`local://submit.mu`user|agree] now
            <24|user`guest>
            <?|agree|*>Accept Terms
            <?|mode|fast>Fast
            `=
            `!not bold inside literal`!
            `=
            | Col A | Col B |
            | --- | --- |
            | 1 | 2 |
        """.trimIndent()
        val nodes = MicronParser.parse(mu)
        assertTrue(nodes.any { it is MicronParser.Node.Heading && it.level == 1 })
        assertTrue(nodes.any { it is MicronParser.Node.LiteralBlock && it.text.contains("`!not bold") })
        assertTrue(nodes.any { it is MicronParser.Node.FormField && it.name == "user" && it.defaultValue == "guest" && it.width == 24 })
        assertTrue(nodes.any { it is MicronParser.Node.Checkbox && it.name == "agree" && it.checkedByDefault })
        assertTrue(nodes.any { it is MicronParser.Node.RadioOption && it.group == "mode" && it.value == "fast" })
        assertTrue(nodes.any { it is MicronParser.Node.TableRow && it.cells == listOf("Col A", "Col B") })
        val linkSpan = nodes.filterIsInstance<MicronParser.Node.Paragraph>()
            .flatMap { it.spans }
            .firstOrNull { it.linkUrl == "local://submit.mu" }
        assertNotNull(linkSpan)
        assertEquals(listOf("user", "agree"), linkSpan!!.linkFields)
        assertEquals(2, MicronParser.countMatches("Hello hello world", "hello"))
    }

    @Test
    fun roomNameNormalizationIsConsistent() {
        assertEquals("#general", normalizeRoomName("  #General!! "))
        assertEquals("#mesh-ops", normalizeRoomName("Mesh   Ops"))
        assertEquals("#general", normalizeRoomName("   "))
        assertEquals("#radio_1", normalizeRoomName("#Radio_1"))
    }

    @Test
    fun progressiveLockoutScalesCorrectly() {
        assertEquals(0L, AppSecurityManager.computeLockoutDurationMs(0))
        assertEquals(0L, AppSecurityManager.computeLockoutDurationMs(2))
        assertEquals(5_000L, AppSecurityManager.computeLockoutDurationMs(3))
        assertEquals(15_000L, AppSecurityManager.computeLockoutDurationMs(4))
        assertEquals(30_000L, AppSecurityManager.computeLockoutDurationMs(5))
        assertEquals(300_000L, AppSecurityManager.computeLockoutDurationMs(12))
    }

    @Test
    fun linkIdentifyPayloadRoundTripSignsLinkIdAndPublicKey() {
        val linkId = RnsPacketCodec.hexToDestHash("0102030405060708090a0b0c0d0e0f10")
        val pubKey = ByteArray(RnsPacketCodec.PUBLIC_KEY_BYTES) { (it + 7).toByte() }
        var capturedSignable: ByteArray? = null
        val encoded = RnsPacketCodec.encodeLinkIdentifyPayload(
            linkId = linkId,
            publicKeyBytes = pubKey,
            signer = { signable ->
                capturedSignable = signable
                ByteArray(RnsPacketCodec.SIGNATURE_BYTES) { 0x3C }
            },
        )
        val signable = capturedSignable
        assertNotNull(signable)
        assertEquals(RnsPacketCodec.TRUNCATED_HASH_BYTES + RnsPacketCodec.PUBLIC_KEY_BYTES, signable!!.size)
        assertArrayEquals(linkId, signable.copyOfRange(0, RnsPacketCodec.TRUNCATED_HASH_BYTES))
        assertArrayEquals(pubKey, signable.copyOfRange(RnsPacketCodec.TRUNCATED_HASH_BYTES, signable.size))

        val decoded = RnsPacketCodec.decodeLinkIdentifyPayload(encoded)
        assertNotNull(decoded)
        assertArrayEquals(pubKey, decoded!!.publicKey)
        assertArrayEquals(ByteArray(RnsPacketCodec.SIGNATURE_BYTES) { 0x3C }, decoded.signature)

        val packet = RnsPacketCodec.RnsPacket(
            destinationType = RnsPacketCodec.DEST_LINK,
            packetType = RnsPacketCodec.PKT_DATA,
            destinationHash = linkId,
            context = RnsPacketCodec.CTX_LINKIDENTIFY,
            data = encoded,
        )
        val decodedPacket = RnsPacketCodec.decode(RnsPacketCodec.encode(packet))
        assertNotNull(decodedPacket)
        assertEquals(0xFB, decodedPacket!!.context)
        assertArrayEquals(encoded, decodedPacket.data)
    }

    @Test
    fun propagationAnnounceRoundTripAndMobileStampCap() {
        val ann = LxmfCodec.PropagationNodeAnnounce(
            legacySupport = true,
            timestampSec = 1735000000L,
            nodeState = true,
            perTransferLimitKb = 512,
            perSyncLimitKb = 2048,
            stampCost = 24, // preserved above mobile cap so UI warns accurately
            metadata = mapOf(1 to "hub-eu"),
            stampFlexibility = 3,
            peeringCost = 18,
        )
        val encoded = LxmfCodec.encodePropagationAnnounce(ann)
        val decoded = LxmfCodec.decodePropagationAnnounce(encoded)
        assertNotNull(decoded)
        assertEquals(true, decoded!!.legacySupport)
        assertEquals(1735000000L, decoded.timestampSec)
        assertEquals(true, decoded.nodeState)
        assertEquals(512, decoded.perTransferLimitKb)
        assertEquals(2048, decoded.perSyncLimitKb)
        assertEquals(24, decoded.stampCost)
        assertTrue(decoded.exceedsMobileCap)
        assertEquals(3, decoded.stampFlexibility)
        assertEquals(18, decoded.peeringCost)
        assertEquals("hub-eu", decoded.metadata[1])
    }

    @Test
    fun propagationStampPowSatisfiesLeadingZeroBits() {
        val payload = "lxmf-propagation-test-message".toByteArray(Charsets.UTF_8)
        val nonce = LxmfCodec.generateStampNonce(payload, requiredBits = 8, maxIterations = 50_000)
        assertNotNull(nonce)
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(payload)
        val digest = md.digest(nonce!!)
        assertTrue(LxmfCodec.hasLeadingZeroBits(digest, 8))
        assertEquals(0.toByte(), digest[0])
    }

    @Test
    fun fastHexAndBoundedAudioFramePackWork() {
        assertEquals("000a7fff", com.example.reticulum.protocol.RnsIdentityCrypto.toHex(byteArrayOf(0x00, 0x0A, 0x7F, 0xFF.toByte())))
        assertEquals(
            com.example.reticulum.protocol.RnsIdentityCrypto.sha256Hex("rc-test"),
            com.example.reticulum.protocol.RnsIdentityCrypto.sha256Hex("rc-test".toByteArray(Charsets.UTF_8)),
        )
        val buf = byteArrayOf(1, 2, 3, 4, 99, 99, 99)
        val packed = LxstAudioEngine.packAudioFrame(LxstVoiceProfile.OPUS_VOICE, 7, buf, length = 4)
        val unpacked = LxstAudioEngine.unpackAudioFrame(packed)
        assertNotNull(unpacked)
        assertEquals(7, unpacked!!.second)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), unpacked.third)
    }

    @Test
    fun aspectLabelsAreDistinctAndRrcIsUppercase() {
        assertEquals("RRC", com.example.reticulum.data.ReticulumModule.RRC.label)
        assertEquals("LXMF", com.example.reticulum.data.aspectDisplayLabel("lxmf.delivery"))
        assertEquals("Propagation", com.example.reticulum.data.aspectDisplayLabel("lxmf.propagation"))
        assertEquals("LXST", com.example.reticulum.data.aspectDisplayLabel("lxst.telephony"))
        assertEquals("NomadNet", com.example.reticulum.data.aspectDisplayLabel("nomadnetwork.node"))
        assertEquals("RRC", com.example.reticulum.data.aspectDisplayLabel("rrc.hub"))
        assertEquals("PartyLine", com.example.reticulum.data.aspectDisplayLabel("partyline"))
        assertEquals("Radio", com.example.reticulum.data.aspectDisplayLabel("radio.lxst"))
        assertEquals("RetiBBS", com.example.reticulum.data.aspectDisplayLabel("retibbs"))
    }

    @Test
    fun extractPropagationNodeNameReadsCanonicalAndStringKeys() {
        val fromInt = LxmfCodec.PropagationNodeAnnounce(metadata = mapOf(1 to "Relay Berlin"))
        assertEquals("Relay Berlin", LxmfCodec.extractPropagationNodeName(fromInt))

        val fromBytes = LxmfCodec.PropagationNodeAnnounce(metadata = mapOf("name" to "Mesh Tokyo".toByteArray(Charsets.UTF_8)))
        assertEquals("Mesh Tokyo", LxmfCodec.extractPropagationNodeName(fromBytes))

        val fromEmpty = LxmfCodec.PropagationNodeAnnounce(metadata = emptyMap())
        assertEquals(null, LxmfCodec.extractPropagationNodeName(fromEmpty))
    }

    @Test
    fun resolveAspectFromNameHashMatchesAllAspects() {
        val aspects = com.example.reticulum.data.RETICULUM_ASPECTS
        aspects.forEach { aspect ->
            val hash = RnsPacketCodec.computeNameHash(aspect)
            assertEquals(aspect, RnsPacketCodec.resolveAspectFromNameHash(hash, aspects))
        }
        assertEquals(null, RnsPacketCodec.resolveAspectFromNameHash(ByteArray(3), aspects))
        assertEquals(null, RnsPacketCodec.resolveAspectFromNameHash(ByteArray(10) { 0xFF.toByte() }, aspects))
    }

    @Test
    fun destHashToHexMatchesFastToHex() {
        val sample = ByteArray(16) { (it * 17 + 3).toByte() }
        assertEquals(
            com.example.reticulum.protocol.RnsIdentityCrypto.toHex(sample),
            RnsPacketCodec.destHashToHex(sample),
        )
    }

    @Test
    fun micronParserHandlesMultipleFieldsAndSpacesInDefaults() {
        val mu = """
            <16|first`Jane Doe>   <20|role`Field Agent>
        """.trimIndent()
        val fields = MicronParser.parse(mu).filterIsInstance<MicronParser.Node.FormField>()
        assertEquals(2, fields.size)
        assertEquals("first", fields[0].name)
        assertEquals("Jane Doe", fields[0].defaultValue)
        assertEquals(16, fields[0].width)
        assertEquals("role", fields[1].name)
        assertEquals("Field Agent", fields[1].defaultValue)
        assertEquals(20, fields[1].width)
    }

    @Test
    fun rrcDirectMessageSlashCommandPreservesFullText() {
        val cmd = RrcWireProtocol.parseSlashCommand("/msg deadbeef hello world from mesh")
        assertTrue(cmd is RrcWireProtocol.SlashCommand.DirectMsg)
        val dm = cmd as RrcWireProtocol.SlashCommand.DirectMsg
        assertEquals("deadbeef", dm.peer)
        assertEquals("hello world from mesh", dm.text)
    }

    @Test
    fun normalizeBtihHandlesHexAndBase32WithFastHex() {
        val hex40 = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(hex40, com.example.protocol.BencodeAndTorrent.normalizeBtih(hex40.uppercase()))
        // Base32 of 20 bytes of 0x00 is 32 'a' chars
        assertEquals("0".repeat(40), com.example.protocol.BencodeAndTorrent.normalizeBtih("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        assertEquals(null, com.example.protocol.BencodeAndTorrent.normalizeBtih("not-a-hash"))
    }

    @Test
    fun micronParserHandlesUnderlineColorAndMultiFieldSubmitLink() {
        val mu = """
            `_Note`_ `F0f0ONLINE`f
            [Submit Entry`local://guestbook.mu`name|note|notify]
        """.trimIndent()
        val nodes = MicronParser.parse(mu).filterIsInstance<MicronParser.Node.Paragraph>()
        val spans = nodes.flatMap { it.spans }
        assertTrue(spans.any { it.underline && it.text == "Note" })
        assertTrue(spans.any { it.fgHex == "0f0" && it.text == "ONLINE" })
        val submit = spans.firstOrNull { it.linkUrl == "local://guestbook.mu" }
        assertNotNull(submit)
        assertEquals(listOf("name", "note", "notify"), submit!!.linkFields)
    }

    @Test
    fun announceRateGuardEnforcesAutoBlockCooldownBudgetAndDedup() {
        val guard = com.example.reticulum.protocol.AnnounceRateGuard(
            inboundDedupWindowMs = 10_000L,
            pathRequestCooldownMs = 60_000L,
        )
        val t0 = 1_000_000L

        // Auto-announce blocked in MANUAL_ONLY and in BATTERY_SAVER
        assertTrue(
            guard.canSendOutbound("lxmf.delivery", com.example.reticulum.protocol.AnnouncePolicy.MANUAL_ONLY, isAuto = true, batterySaver = false, nowMs = t0)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Blocked,
        )
        assertTrue(
            guard.canSendOutbound("lxmf.delivery", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = true, batterySaver = true, nowMs = t0)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Blocked,
        )

        // Manual cooldown blocks immediate re-announce of same aspect
        assertTrue(
            guard.canSendOutbound("lxmf.delivery", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = false, batterySaver = false, nowMs = t0)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Allowed,
        )
        guard.recordOutbound("lxmf.delivery", t0)
        assertTrue(
            guard.canSendOutbound("lxmf.delivery", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = false, batterySaver = false, nowMs = t0 + 10_000L)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Blocked,
        )
        assertTrue(
            guard.canSendOutbound("lxmf.delivery", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = false, batterySaver = false, nowMs = t0 + 61_000L)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Allowed,
        )

        // Hourly budget enforced (6/hr for CONSERVATIVE_1H) and expires after 1 hour
        for (i in 1..5) {
            guard.recordOutbound("aspect.$i", t0 + i * 1_000L)
        }
        assertEquals(6, guard.usedLastHour(t0 + 10_000L))
        assertTrue(
            guard.canSendOutbound("other.aspect", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = false, batterySaver = false, nowMs = t0 + 10_000L)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Blocked,
        )
        assertTrue(
            guard.canSendOutbound("other.aspect", com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H, isAuto = false, batterySaver = false, nowMs = t0 + com.example.reticulum.protocol.AnnounceRateGuard.HOUR_MS + 10_000L)
                is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Allowed,
        )

        // Inbound duplicate suppression inside 10s window
        assertTrue(guard.shouldAcceptInbound("abcd1234", "lxmf.delivery", t0))
        assertFalse(guard.shouldAcceptInbound("ABCD1234", "lxmf.delivery", t0 + 5_000L))
        assertEquals(1L, guard.suppressedInboundCount())
        assertTrue(guard.shouldAcceptInbound("abcd1234", "lxmf.delivery", t0 + 10_000L))

        // Path request per-target cooldown
        assertTrue(guard.canSendPathRequest("deadbeef", t0) is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Allowed)
        guard.recordPathRequest("deadbeef", t0)
        assertTrue(guard.canSendPathRequest("deadbeef", t0 + 30_000L) is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Blocked)
        assertTrue(guard.canSendPathRequest("deadbeef", t0 + 61_000L) is com.example.reticulum.protocol.AnnounceRateGuard.Decision.Allowed)
    }

    @Test
    fun announceSanitizerAndAppDataCapProtectPeersAndLoRa() {
        val messy = "  Alice\n\r\tBob\u0007   " + "X".repeat(80)
        val clean = com.example.reticulum.protocol.AnnounceRateGuard.sanitizeDisplayName(messy)
        assertFalse(clean.contains('\n'))
        assertFalse(clean.contains('\r'))
        assertFalse(clean.contains('\u0007'))
        assertTrue(clean.length <= 48)
        assertTrue(clean.startsWith("Alice Bob "))

        val huge = ByteArray(300) { it.toByte() }
        val capped = com.example.reticulum.protocol.AnnounceRateGuard.capAppData(huge)
        assertEquals(128, capped.size)
        assertEquals(huge[127], capped[127])
    }

    @Test
    fun buildPathRequestPacketMatchesCanonicalRnsSpec() {
        val target = ByteArray(16) { (0x10 + it).toByte() }
        val tag = ByteArray(16) { (0xA0 + it).toByte() }
        val pkt = RnsPacketCodec.buildPathRequestPacket(target, tag)
        assertEquals(RnsPacketCodec.HEADER_1, pkt.headerType)
        assertEquals(RnsPacketCodec.DEST_PLAIN, pkt.destinationType)
        assertEquals(RnsPacketCodec.PKT_DATA, pkt.packetType)
        assertEquals(32, pkt.data.size)
        assertTrue(pkt.data.copyOfRange(0, 16).contentEquals(target))
        assertTrue(pkt.data.copyOfRange(16, 32).contentEquals(tag))

        val expectedDest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(RnsPacketCodec.computeNameHash(RnsPacketCodec.PATH_REQUEST_ASPECT))
            .copyOfRange(0, 16)
        assertTrue(pkt.destinationHash.contentEquals(expectedDest))
        val decodedReq = RnsPacketCodec.decodePathRequestPacket(pkt)
        assertNotNull(decodedReq)
        assertTrue(decodedReq!!.first.contentEquals(target))
        assertTrue(decodedReq.second.contentEquals(tag))
    }

    @Test
    fun lxmfPreservesStampValidatesNonceAndComputesMessageId() {
        val dest = ByteArray(16) { 0x11 }
        val src = ByteArray(16) { 0x22 }
        val stamp = ByteArray(8) { (it + 1).toByte() }
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = dest,
            sourceHash = src,
            title = "Stamp Test",
            content = "Hello mesh",
            stamp = stamp,
        )
        val wire = LxmfCodec.encode(msg)
        val decoded = LxmfCodec.decode(wire)
        assertNotNull(decoded)
        assertArrayEquals(stamp, decoded!!.stamp)

        val msgId = LxmfCodec.computeMessageId(dest, src, "payload".toByteArray())
        assertEquals(32, msgId.size)
        val nonce = LxmfCodec.generateStampNonce(msgId, requiredBits = 6, maxIterations = 20_000)
        assertNotNull(nonce)
        assertTrue(LxmfCodec.validateStampNonce(msgId, nonce!!, 6))
    }

    @Test
    fun rrcParsesNewRrcdCommandsAndOmitsBlankRoom() {
        assertTrue(RrcWireProtocol.parseSlashCommand("/notice maintenance") is RrcWireProtocol.SlashCommand.Notice)
        assertTrue(RrcWireProtocol.parseSlashCommand("/who") is RrcWireProtocol.SlashCommand.Who)
        assertTrue(RrcWireProtocol.parseSlashCommand("/list") is RrcWireProtocol.SlashCommand.ListRooms)
        assertTrue(RrcWireProtocol.parseSlashCommand("/stats") is RrcWireProtocol.SlashCommand.Stats)
        assertTrue(RrcWireProtocol.parseSlashCommand("/ping") is RrcWireProtocol.SlashCommand.Ping)

        val env = RrcWireProtocol.RrcEnvelope(type = RrcWireProtocol.T_PING, room = "   ", body = 123L)
        val decoded = RrcWireProtocol.decode(RrcWireProtocol.encode(env))
        assertNotNull(decoded)
        assertEquals(null, decoded!!.room)
    }

    @Test
    fun lxstSoftAgcBoostsQuietSpeechWithoutClippingOrBoostingSilence() {
        val silence = ByteArray(64)
        LxstAudioEngine.applySoftAgcInPlace(silence, silence.size)
        assertTrue(silence.all { it == 0.toByte() })

        val quiet = ByteArray(64)
        for (i in 0 until 32) {
            val s = 1200 // quiet speech sample
            quiet[i * 2] = (s and 0xFF).toByte()
            quiet[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        val before = LxstAudioEngine.computePcm16RmsNormalized(quiet, quiet.size)
        LxstAudioEngine.applySoftAgcInPlace(quiet, quiet.size)
        val after = LxstAudioEngine.computePcm16RmsNormalized(quiet, quiet.size)
        assertTrue("Expected AGC to boost quiet speech ($before -> $after)", after > before)
    }

    @Test
    fun lxmfStamperWorkblockAsyncStampAndTicketWork() = kotlinx.coroutines.runBlocking {
        val material = "lxmf-workblock-test-id-0123456789".toByteArray(Charsets.UTF_8)
        val wb1 = com.example.reticulum.protocol.LxmfStamper.stampWorkblock(material, expandRounds = 4)
        val wb2 = com.example.reticulum.protocol.LxmfStamper.stampWorkblock(material, expandRounds = 4)
        assertEquals(4 * 256, wb1.size)
        assertArrayEquals(wb1, wb2)

        val result = com.example.reticulum.protocol.LxmfStamper.generateStampAsync(
            material = material,
            targetCost = 5,
            expandRounds = 4,
            maxAttempts = 10_000,
        )
        assertNotNull(result)
        assertEquals(com.example.reticulum.protocol.LxmfStamper.STAMP_SIZE, result!!.stamp.size)
        assertTrue(result.value >= 5)
        assertTrue(com.example.reticulum.protocol.LxmfStamper.isStampValid(wb1, result.stamp, 5))

        val (exp, ticket) = com.example.reticulum.protocol.LxmfStamper.createTicket("secret".toByteArray(), nowSec = 1000L, ttlSec = 60L)
        assertTrue(com.example.reticulum.protocol.LxmfStamper.isTicketValid(exp, ticket, nowSec = 1030L))
        assertFalse(com.example.reticulum.protocol.LxmfStamper.isTicketValid(exp, ticket, nowSec = 1061L))
    }

    @Test
    fun outboxBackoffAndStuckSyncGuardWorkCorrectly() {
        val outbox = com.example.reticulum.protocol.ReticulumOutboxManager(maxRetries = 3, syncTimeoutMs = 1_000L)
        assertEquals(30_000L, com.example.reticulum.protocol.ReticulumOutboxManager.backoffDelayMs(1))
        assertEquals(60_000L, com.example.reticulum.protocol.ReticulumOutboxManager.backoffDelayMs(2))
        assertEquals(600_000L, com.example.reticulum.protocol.ReticulumOutboxManager.backoffDelayMs(99))

        val item = outbox.enqueue("addr1", "Alice\n", "Hi", "Body", nowMs = 100L)
        assertEquals("Alice", item.peerName)
        assertTrue(outbox.dueItems(nowMs = 10_000L).isEmpty())
        assertEquals(1, outbox.dueItems(nowMs = 31_000L).size)

        outbox.markRetryOrFail(item.id, "timeout", nowMs = 31_000L)
        outbox.markRetryOrFail(item.id, "timeout", nowMs = 62_000L)
        outbox.markRetryOrFail(item.id, "timeout", nowMs = 123_000L)
        assertEquals(
            com.example.reticulum.protocol.ReticulumOutboxManager.OutboxStatus.FAILED,
            outbox.items.value.first().status,
        )

        val reqId = outbox.beginSync("pn1", "Hub1", nowMs = 1_000L)
        assertFalse(outbox.resetIfStuckOrForRequest(nowMs = 1_500L))
        assertTrue(outbox.resetIfStuckOrForRequest(nowMs = 2_500L))
        assertTrue(outbox.syncState.value is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.TimedOut)
        val reqId2 = outbox.beginSync("pn1", "Hub1", nowMs = 3_000L)
        assertTrue(outbox.resetIfStuckOrForRequest(requestId = reqId2, nowMs = 3_100L))
        assertTrue(reqId.isNotBlank())
    }

    @Test
    fun lxmfExtendedFieldsMtuAndRadioBandwidthBudgetWork() {
        val threadId = ByteArray(16) { 0x33 }
        val groupId = ByteArray(16) { 0x44 }
        val ticket = ByteArray(16) { 0x55 }
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = ByteArray(16) { 0x11 },
            sourceHash = ByteArray(16) { 0x22 },
            title = "Micron Note",
            content = "Hello",
            threadId = threadId,
            groupId = groupId,
            ticketExpiresAtSec = 1750000000L,
            ticketBytes = ticket,
            renderer = LxmfCodec.RENDERER_MICRON,
        )
        val wire = LxmfCodec.encode(msg)
        val decoded = LxmfCodec.decode(wire)
        assertNotNull(decoded)
        assertArrayEquals(threadId, decoded!!.threadId)
        assertArrayEquals(groupId, decoded.groupId)
        assertEquals(1750000000L, decoded.ticketExpiresAtSec)
        assertArrayEquals(ticket, decoded.ticketBytes)
        assertEquals(LxmfCodec.RENDERER_MICRON, decoded.renderer)
        assertFalse(LxmfCodec.exceedsSinglePacketMdu(wire))
        assertTrue(LxmfCodec.exceedsSinglePacketMdu(ByteArray(400)))

        val smallPkt = RnsPacketCodec.RnsPacket(
            destinationHash = ByteArray(16),
            data = ByteArray(100),
        )
        val bigPkt = RnsPacketCodec.RnsPacket(
            destinationHash = ByteArray(16),
            data = ByteArray(490),
        )
        assertTrue(RnsPacketCodec.isWithinMtu(smallPkt))
        assertFalse(RnsPacketCodec.isWithinMtu(bigPkt))
        assertTrue(RnsPacketCodec.estimateAirtimeMs(300, 1_200) >= 2_000L)

        val station = com.example.reticulum.data.RadioStation(name = "LoFi", bitrateKbps = 28, maxListeners = 5)
        assertEquals(140, station.estimatedBandwidthKbps)
    }

    @Test
    fun rnsResourceCodecSegmentsWindowAndVerifiesSha256() {
        val codec = com.example.reticulum.protocol.RnsResourceCodec
        assertTrue(codec.recommendedWindowForBitrate(1_200, hops = 1) <= 2)
        assertEquals(4, codec.recommendedWindowForBitrate(9_600, hops = 2))
        assertTrue(codec.recommendedWindowForBitrate(1_000_000, hops = 1) >= 16)
        assertTrue(codec.recommendedWindowForBitrate(1_000_000, hops = 5) <= 2)

        val t1 = codec.recommendedTimeoutMs(partCount = 5, bitrateBps = 1_200, hops = 1)
        val t4 = codec.recommendedTimeoutMs(partCount = 5, bitrateBps = 1_200, hops = 4)
        assertTrue(t4 > t1)

        val payload = ByteArray(1_200) { (it * 31 + 7).toByte() }
        val (ad, parts) = codec.segmentPayload(payload, partSize = codec.MAX_PART_SIZE, bitrateBps = 1_200, hops = 2)
        assertTrue(ad.partSize <= RnsPacketCodec.LINK_MDU)
        assertEquals(3, parts.size)
        assertEquals(3, ad.partCount)

        val reasm = com.example.reticulum.protocol.RnsResourceCodec.ResourceReassembler(ad)
        assertTrue(reasm.addPart(0, parts[0]))
        assertFalse(reasm.addPart(0, parts[0])) // duplicate ignored
        assertFalse(reasm.addPart(9, parts[0])) // out-of-bounds ignored
        assertFalse(reasm.addPart(1, ByteArray(codec.MAX_PART_SIZE + 10))) // oversized ignored
        assertEquals(listOf(1, 2), reasm.missingPartIndices())
        assertEquals(null, reasm.assembleAndVerify())

        assertTrue(reasm.addPart(2, parts[2]))
        assertEquals(listOf(1), reasm.missingPartIndices())
        assertTrue(reasm.addPart(1, parts[1]))
        assertTrue(reasm.isComplete())
        assertArrayEquals(payload, reasm.assembleAndVerify())

        val badReasm = com.example.reticulum.protocol.RnsResourceCodec.ResourceReassembler(ad)
        badReasm.addPart(0, parts[0].copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() })
        badReasm.addPart(1, parts[1])
        badReasm.addPart(2, parts[2])
        assertEquals(null, badReasm.assembleAndVerify()) // SHA-256 mismatch rejected

        val (emptyAd, emptyParts) = codec.segmentPayload(ByteArray(0))
        assertEquals(0, emptyParts.size)
        assertArrayEquals(ByteArray(0), com.example.reticulum.protocol.RnsResourceCodec.ResourceReassembler(emptyAd).assembleAndVerify())
    }

    @Test
    fun retiBbsGuardExemptsShortRepliesAndBlocksLongSpam() {
        val guard = com.example.reticulum.protocol.RetiBbsGuard(
            duplicateWindowMs = 300_000L,
            authorCooldownMs = 5_000L,
        )
        val longPost = "Buy cheap mesh antennas right now at this shady mirror link!"

        assertTrue(guard.checkAndRecord("alice", longPost, isReply = false, nowMs = 1_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)
        // Cooldown blocks immediate second post
        assertTrue(guard.checkAndRecord("alice", "Another post", isReply = false, nowMs = 2_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Rejected)
        // Different author repeating same long post inside 5-min window is blocked
        assertTrue(guard.checkAndRecord("bob", "  BUY CHEAP mesh antennas right now at this shady mirror link! ", isReply = false, nowMs = 10_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Rejected)
        // Allowed again after duplicate window expires
        assertTrue(guard.checkAndRecord("bob", longPost, isReply = false, nowMs = 305_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)

        // Short replies like "+1" and "ok" are exempt from duplicate-hash blocking
        assertTrue(guard.checkAndRecord("alice", "+1", isReply = true, nowMs = 310_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)
        assertTrue(guard.checkAndRecord("carol", "+1", isReply = true, nowMs = 311_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)
        assertTrue(guard.checkAndRecord("dave", "thanks", isReply = true, nowMs = 312_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)
        assertTrue(guard.checkAndRecord("eve", "thanks", isReply = true, nowMs = 313_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Allowed)
        // Blank rejected
        assertTrue(guard.checkAndRecord("eve", "   ", isReply = true, nowMs = 320_000L) is com.example.reticulum.protocol.RetiBbsGuard.CheckResult.Rejected)
    }

    @Test
    fun micronParserUriClassificationAndAlignmentWork() {
        val hash = "0123456789abcdef0123456789abcdef"
        val fileUri = "$hash:/file/manual.pdf"
        val pageUri = "$hash:/page/index.mu"

        assertTrue(MicronParser.isFileDownloadUri(fileUri))
        assertFalse(MicronParser.isPageUri(fileUri))
        assertEquals(hash, MicronParser.extractNodeHashFromUri(fileUri))
        assertEquals("/file/manual.pdf", MicronParser.extractRelativePath(fileUri))

        assertTrue(MicronParser.isPageUri(pageUri))
        assertFalse(MicronParser.isFileDownloadUri(pageUri))
        assertEquals(hash, MicronParser.extractNodeHashFromUri(pageUri))
        assertEquals("/page/index.mu", MicronParser.extractRelativePath(pageUri))

        assertTrue(MicronParser.isFileDownloadUri("local:///file/test.bin"))
        assertEquals(null, MicronParser.extractNodeHashFromUri("local://welcome.mu"))

        val mu = """
            `cCentered heading
            `rRight line
            `aLeft reset
            `=
            `!not bold literal`!
            `=
        """.trimIndent()
        val nodes = MicronParser.parse(mu)
        assertEquals(4, nodes.size)
        assertEquals(MicronParser.Align.CENTER, (nodes[0] as MicronParser.Node.Paragraph).align)
        assertEquals(MicronParser.Align.RIGHT, (nodes[1] as MicronParser.Node.Paragraph).align)
        assertEquals(MicronParser.Align.LEFT, (nodes[2] as MicronParser.Node.Paragraph).align)
        assertEquals("`!not bold literal`!", (nodes[3] as MicronParser.Node.LiteralBlock).text)
    }

    @Test
    fun hdlcDeframerHandlesSplitFramesAbortAndOverflowDrop() {
        val deframer = RnsSharedInstanceClient.HdlcDeframer(maxFrameBytes = 10)
        val emitted = mutableListOf<ByteArray>()

        // Valid frame containing FLAG (0x7E) and ESC (0x7D), split across two chunks
        val payload = byteArrayOf(0x01, 0x7E, 0x02, 0x7D, 0x03)
        val escaped = RnsSharedInstanceClient.hdlcEscape(payload)
        deframer.feed(escaped.copyOfRange(0, 4)) { emitted += it }
        assertEquals(0, emitted.size)
        deframer.feed(escaped.copyOfRange(4, escaped.size)) { emitted += it }
        assertEquals(1, emitted.size)
        assertArrayEquals(payload, emitted[0])

        // RFC 1662 abort sequence (0x7D followed by 0x7E) must discard partial frame
        val aborted = byteArrayOf(0x7E, 0x11, 0x22, 0x7D, 0x7E)
        deframer.feed(aborted) { emitted += it }
        assertEquals(1, emitted.size)
        assertEquals(1L, deframer.droppedFrames)

        // Oversized frame (> maxFrameBytes=10) must be dropped instead of truncated & emitted
        val tooBig = RnsSharedInstanceClient.hdlcEscape(ByteArray(15) { 0x42 })
        deframer.feed(tooBig) { emitted += it }
        assertEquals(1, emitted.size)
        assertEquals(2L, deframer.droppedFrames)

        // Subsequent normal frame still decodes cleanly
        val small = byteArrayOf(0x0A, 0x0B)
        deframer.feed(RnsSharedInstanceClient.hdlcEscape(small)) { emitted += it }
        assertEquals(2, emitted.size)
        assertArrayEquals(small, emitted[1])
    }

    @Test
    fun announceCapLinkCloseAndPnMetaWork() {
        // 300B @ 1200bps = 2000ms airtime -> at 2% cap requires 100,000ms cooldown
        assertEquals(2_000L, RnsPacketCodec.estimateAirtimeMs(300, 1_200))
        assertEquals(100_000L, RnsPacketCodec.computeAnnounceCapDelayMs(300, 1_200, 0.02))

        val linkId = ByteArray(16) { 0x7A }
        val closePkt = RnsPacketCodec.decode(RnsPacketCodec.encode(RnsPacketCodec.buildLinkClosePacket(linkId)))
        assertNotNull(closePkt)
        assertEquals(RnsPacketCodec.CTX_LINKCLOSE, closePkt!!.context)
        assertEquals(RnsPacketCodec.DEST_LINK, closePkt.destinationType)
        assertArrayEquals(linkId, closePkt.data)

        val ann = LxmfCodec.PropagationNodeAnnounce(
            nodeState = true,
            perTransferLimitKb = 256,
            perSyncLimitKb = 1024,
            stampCost = 16,
            metadata = mapOf(
                LxmfCodec.PN_META_VERSION to "0.9.4".toByteArray(Charsets.UTF_8),
                LxmfCodec.PN_META_NAME to "AlphaPN".toByteArray(Charsets.UTF_8),
                LxmfCodec.PN_META_SYNC_STRATUM to 2,
                LxmfCodec.PN_META_UTIL_PRESSURE to 0.85,
            ),
        )
        val decodedAnn = LxmfCodec.decodePropagationAnnounce(LxmfCodec.encodePropagationAnnounce(ann))
        assertNotNull(decodedAnn)
        val meta = LxmfCodec.extractPropagationNodeMeta(decodedAnn!!)
        assertEquals("AlphaPN", meta.name)
        assertEquals("0.9.4", meta.version)
        assertEquals(2, meta.syncStratum)
        assertTrue((meta.utilPressure ?: 0f) > 0.84f)
    }

    @Test
    fun lxmfPaperUriToleratesWhitespaceAndPadding() {
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = ByteArray(16) { 0x12 },
            sourceHash = ByteArray(16) { 0x34 },
            title = "QR",
            content = "Resilient scan",
        )
        val uri = LxmfCodec.encodePaperUri(msg)
        val dirty = uri.chunked(24).joinToString("\n ") + "=="
        val decoded = LxmfCodec.decodePaperUri(dirty)
        assertNotNull(decoded)
        assertEquals("QR", decoded!!.title)
        assertEquals("Resilient scan", decoded.content)
    }

    @Test
    fun lxstJitterBufferReordersDropsDuplicatesAndWraps16BitSeq() {
        assertTrue(LxstAudioEngine.DEFAULT_LINK_FRAME_BYTES + 3 <= RnsPacketCodec.LINK_MDU)
        val jb = LxstAudioEngine.LxstJitterBuffer(windowSize = 3)
        val p: (Int) -> ByteArray = { byteArrayOf(it.toByte()) }

        // Normal start near 16-bit wrap boundary
        assertEquals(listOf(0xFF.toByte()), jb.pushAndPop(65534, p(0xFF)).map { it[0] })
        // Out-of-order: 0 arrives before 65535
        assertTrue(jb.pushAndPop(0, p(0x00)).isEmpty())
        assertEquals(1L, jb.reorderedCount)
        // Duplicate of 65534 dropped
        assertTrue(jb.pushAndPop(65534, p(0xFF)).isEmpty())
        assertEquals(1L, jb.droppedDuplicatesOrStale)
        // 65535 arrives -> emits 65535 then buffered 0 in exact order!
        assertEquals(listOf(0xFE.toByte(), 0x00.toByte()), jb.pushAndPop(65535, p(0xFE)).map { it[0] })
        // Force overflow flush across gap (seq 1 lost)
        assertTrue(jb.pushAndPop(2, p(2)).isEmpty())
        assertTrue(jb.pushAndPop(3, p(3)).isEmpty())
        assertTrue(jb.pushAndPop(4, p(4)).isEmpty())
        val flushed = jb.pushAndPop(5, p(5)).map { it[0] }
        assertEquals(listOf(2.toByte()), flushed)
        assertEquals(1L, jb.lostCount)
    }

    @Test
    fun auditFixesCborStrictIndefiniteRrcCapsAndSyncGuard() {
        // CBOR indefinite byte string (0x5F) containing a text chunk (0x61 'a') must fail
        val badIndefinite = byteArrayOf(0x5F, 0x61, 0x61, 0xFF.toByte())
        val failed = runCatching { CborCodec.decode(badIndefinite) }.isFailure
        assertTrue(failed)

        // Valid CBOR indefinite byte string (0x5F) containing byte chunks (0x41 0x01, 0x41 0x02, 0xFF)
        val goodIndefinite = byteArrayOf(0x5F, 0x41, 0x01, 0x41, 0x02, 0xFF.toByte())
        assertArrayEquals(byteArrayOf(0x01, 0x02), CborCodec.decode(goodIndefinite) as ByteArray)

        // RRC K_CAPS (key 8) round-trip
        val env = RrcWireProtocol.RrcEnvelope(
            type = RrcWireProtocol.T_WELCOME,
            body = "Welcome",
            caps = listOf("topics", "ping", "notice"),
        )
        val decoded = RrcWireProtocol.decode(RrcWireProtocol.encode(env))
        assertNotNull(decoded)
        assertEquals(listOf("topics", "ping", "notice"), decoded!!.caps)

        // Outbox completeSync must not stomp an active RequestSent for a different node
        val outbox = com.example.reticulum.protocol.ReticulumOutboxManager(syncTimeoutMs = 60_000L)
        outbox.beginSync("nodeA", "Alpha", nowMs = 1_000L)
        outbox.completeSync("nodeB", "Beta", nowMs = 2_000L)
        assertTrue(outbox.syncState.value is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.RequestSent)
        outbox.completeSync("nodeA", "Alpha", nowMs = 3_000L)
        assertTrue(outbox.syncState.value is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.Completed)
    }

    @Test
    fun ratchetAnnouncePreservesRatchetSignatureAndAppData() {
        val pubKey = ByteArray(RnsPacketCodec.PUBLIC_KEY_BYTES) { (it + 1).toByte() }
        val rand10 = ByteArray(10) { (0xA0 + it).toByte() }
        val ratchet = ByteArray(RnsPacketCodec.RATCHET_BYTES) { (0x50 + it).toByte() }
        val appData = RnsPacketCodec.encodeDisplayNameAppData("RatchetPeer", stampCost = 14)
        var capturedSignedBody: ByteArray? = null
        val fakeSig = ByteArray(RnsPacketCodec.SIGNATURE_BYTES) { (0xC0 + (it % 16)).toByte() }

        val encoded = RnsPacketCodec.encodeAnnouncePayload(
            publicKeyBytes = pubKey,
            aspectName = "lxmf.delivery",
            appData = appData,
            signer = { body -> capturedSignedBody = body; fakeSig },
            randomHash = rand10,
            ratchet = ratchet,
        )
        // Signed body must contain pubKey(64) + nameHash(10) + rand(10) + ratchet(32) + appData
        assertEquals(64 + 10 + 10 + 32 + appData.size, capturedSignedBody?.size)
        assertArrayEquals(ratchet, capturedSignedBody?.copyOfRange(84, 116))

        val decoded = RnsPacketCodec.decodeAnnouncePayload(encoded, hasRatchet = true)
        assertNotNull(decoded)
        assertArrayEquals(pubKey, decoded!!.publicKey)
        assertArrayEquals(rand10, decoded.randomHash)
        assertArrayEquals(ratchet, decoded.ratchet)
        assertArrayEquals(fakeSig, decoded.signature)
        assertArrayEquals(appData, decoded.appData)

        // Ensure decoding with hasRatchet = false on a non-ratchet announce returns null ratchet
        val plainEncoded = RnsPacketCodec.encodeAnnouncePayload(
            publicKeyBytes = pubKey,
            aspectName = "lxmf.delivery",
            appData = appData,
            signer = { fakeSig },
            randomHash = rand10,
        )
        val plainDecoded = RnsPacketCodec.decodeAnnouncePayload(plainEncoded, hasRatchet = false)
        assertNotNull(plainDecoded)
        assertNull(plainDecoded!!.ratchet)
        assertArrayEquals(fakeSig, plainDecoded.signature)
        assertArrayEquals(appData, plainDecoded.appData)
    }

    @Test
    fun lxmfDeliveryAppDataDecodesDisplayNameAndStampCost() {
        val withCost = RnsPacketCodec.encodeDisplayNameAppData("MeshNode", stampCost = 16)
        assertEquals("MeshNode" to 16, RnsPacketCodec.decodeLxmfDeliveryAppData(withCost))

        val withoutCost = RnsPacketCodec.encodeDisplayNameAppData("NoStampNode", stampCost = null)
        assertEquals("NoStampNode" to null, RnsPacketCodec.decodeLxmfDeliveryAppData(withoutCost))

        val outOfRangeCost = MsgPackCodec.encode(listOf("OverCost".toByteArray(Charsets.UTF_8), 999))
        assertEquals("OverCost" to null, RnsPacketCodec.decodeLxmfDeliveryAppData(outOfRangeCost))

        assertEquals("LegacyUtf8" to null, RnsPacketCodec.decodeLxmfDeliveryAppData("LegacyUtf8".toByteArray(Charsets.UTF_8)))
        assertEquals(null to null, RnsPacketCodec.decodeLxmfDeliveryAppData(ByteArray(0)))
    }

    @Test
    fun lxmfIconAppearanceAndTelemetryCodecRoundTrip() {
        val snap = LxmfTelemetryCodec.TelemetrySnapshot(
            timestampSec = 1_735_000_000L,
            location = LxmfTelemetryCodec.LocationFix(
                latitude = 37.7749,
                longitude = -122.4194,
                altitudeMeters = 15.5,
                speedMps = 1.2,
                bearingDeg = 180.0,
                accuracyMeters = 4.5,
                lastUpdateSec = 1_735_000_000L,
            ),
            pressureMbar = 1013.25f,
            battery = LxmfTelemetryCodec.BatteryStatus(percent = 87, charging = true, temperatureC = 31.5f),
            physicalLink = LxmfTelemetryCodec.PhysicalLinkStatus(rssiDbm = -72, snrDb = 8.5f, qualityPercent = 91),
        )
        val teleBytes = LxmfTelemetryCodec.encode(snap)
        val decodedSnap = LxmfTelemetryCodec.decode(teleBytes)
        assertNotNull(decodedSnap)
        val snapVal = checkNotNull(decodedSnap)
        val loc = checkNotNull(snapVal.location)
        val bat = checkNotNull(snapVal.battery)
        val link = checkNotNull(snapVal.physicalLink)
        assertEquals(1_735_000_000L, snapVal.timestampSec)
        assertEquals(37.7749, loc.latitude, 1e-5)
        assertEquals(-122.4194, loc.longitude, 1e-5)
        assertEquals(15.5, loc.altitudeMeters, 0.05)
        assertEquals(1013.25f, checkNotNull(snapVal.pressureMbar), 0.05f)
        assertEquals(87, bat.percent)
        assertTrue(bat.charging)
        assertEquals(-72, link.rssiDbm)
        assertEquals(8.5f, checkNotNull(link.snrDb), 0.05f)
        assertEquals(91, link.qualityPercent)

        val summary = LxmfTelemetryCodec.formatSummary(snapVal)
        assertTrue(summary.contains("Bat 87%+"))
        assertTrue(summary.contains("37.7749,-122.4194"))
        assertTrue(summary.contains("CM87ss"))
        assertTrue(summary.contains("1013mbar"))
        assertTrue(summary.contains("-72dBm"))
        assertTrue(summary.contains("SNR 8.5"))

        // Out-of-range GPS coordinates must be discarded rather than emitting corrupt location
        val badCoords = MsgPackCodec.encode(mapOf(LxmfTelemetryCodec.SID_LOCATION to listOf(95_000_000, -200_000_000)))
        assertNull(LxmfTelemetryCodec.decode(badCoords))

        // LXMF IconAppearance (0x04) + Telemetry (0x02) round-trip
        val fg = byteArrayOf(0x00, 0xFF.toByte(), 0xFF.toByte())
        val bg = byteArrayOf(0x00, 0x00, 0x00)
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = ByteArray(16) { 0x11 },
            sourceHash = ByteArray(16) { 0x22 },
            title = "Beacon",
            content = "Telemetry ping",
            telemetryBytes = teleBytes,
            iconAppearance = LxmfCodec.IconAppearance("radio-tower", fg, bg),
        )
        val decodedMsg = checkNotNull(LxmfCodec.decode(LxmfCodec.encode(msg)))
        val icon = checkNotNull(decodedMsg.iconAppearance)
        assertEquals("radio-tower", icon.iconName)
        assertArrayEquals(fg, icon.fgColor)
        assertArrayEquals(bg, icon.bgColor)
        assertArrayEquals(teleBytes, decodedMsg.telemetryBytes)
    }

    @Test
    fun lxmfFieldIdsReactionAudioModesRendererAndStreamMatchSpec() {
        // Verify corrected upstream field IDs
        assertEquals(0x0A, LxmfCodec.FIELD_RESULTS)
        assertEquals(0x0B, LxmfCodec.FIELD_GROUP)
        assertEquals(0x0C, LxmfCodec.FIELD_TICKET)
        assertEquals(0x0D, LxmfCodec.FIELD_EVENT)
        assertEquals(0x0E, LxmfCodec.FIELD_RNR_REFS)
        assertEquals(0x0F, LxmfCodec.FIELD_RENDERER)
        assertEquals(0x40, LxmfCodec.FIELD_REACTION)
        assertEquals(0xFE, LxmfCodec.FIELD_NON_SPECIFIC)
        assertEquals(0xFF, LxmfCodec.FIELD_DEBUG)

        // Unknown renderer must fall back to RENDERER_PLAIN per spec
        assertEquals(LxmfCodec.RENDERER_PLAIN, LxmfCodec.normalizeRenderer(0x7F))
        assertEquals(null, LxmfCodec.rendererLabel(0x7F))
        assertEquals("Micron", LxmfCodec.rendererLabel(LxmfCodec.RENDERER_MICRON))
        assertEquals("Markdown", LxmfCodec.rendererLabel(LxmfCodec.RENDERER_MARKDOWN))
        assertEquals("BBCode", LxmfCodec.rendererLabel(LxmfCodec.RENDERER_BBCODE))

        // AM_* audio mode mapping
        assertEquals("codec2_1200" to "c2", LxmfCodec.audioModeInfo(LxmfCodec.AM_CODEC2_1200))
        assertEquals("opus_ogg" to "ogg", LxmfCodec.audioModeInfo(LxmfCodec.AM_OPUS_OGG))
        assertEquals("opus_ptt" to "opus", LxmfCodec.audioModeInfo(LxmfCodec.AM_OPUS_PTT))
        assertEquals("audio" to "bin", LxmfCodec.audioModeInfo(0xEE))

        // FIELD_REACTION (0x40) round-trip
        val targetHash = ByteArray(32) { (it + 7).toByte() }
        val rxMsg = LxmfCodec.LxmfMessage(
            destinationHash = ByteArray(16) { 0x01 },
            sourceHash = ByteArray(16) { 0x02 },
            content = "",
            reaction = LxmfCodec.LxmfReaction(targetHash, "👍"),
            renderer = LxmfCodec.RENDERER_MARKDOWN,
        )
        val decodedRx = checkNotNull(LxmfCodec.decode(LxmfCodec.encode(rxMsg)))
        val rx = checkNotNull(decodedRx.reaction)
        assertArrayEquals(targetHash, rx.targetMessageHash)
        assertEquals("👍", rx.content)
        assertEquals(LxmfCodec.RENDERER_MARKDOWN, decodedRx.renderer)

        // FIELD_REACTION with wrong target hash length must be rejected
        val badRxMsg = LxmfCodec.LxmfMessage(
            destinationHash = ByteArray(16) { 0x01 },
            sourceHash = ByteArray(16) { 0x02 },
            reaction = LxmfCodec.LxmfReaction(ByteArray(16), "👍"),
        )
        assertNull(checkNotNull(LxmfCodec.decode(LxmfCodec.encode(badRxMsg))).reaction)

        // FIELD_TELEMETRY_STREAM (0x03) raw entry decoding via manual MsgPack envelope
        val teleBytes = LxmfTelemetryCodec.encode(
            LxmfTelemetryCodec.TelemetrySnapshot(battery = LxmfTelemetryCodec.BatteryStatus(percent = 64)),
        )
        val peerHash = ByteArray(16) { 0x3A }
        val payload = listOf<Any?>(
            1_735_000_100.0,
            ByteArray(0),
            ByteArray(0),
            mapOf<Any?, Any?>(
                LxmfCodec.FIELD_TELEMETRY_STREAM to listOf(
                    listOf<Any?>(peerHash, 1_735_000_100L, teleBytes, null),
                ),
                LxmfCodec.FIELD_RESULTS to listOf("ok"),
                LxmfCodec.FIELD_EVENT to mapOf("kind" to "alert"),
            ),
        )
        val wire = ByteArray(16) { 0x01 } + ByteArray(16) { 0x02 } + ByteArray(64) + MsgPackCodec.encode(payload)
        val decodedStreamMsg = checkNotNull(LxmfCodec.decode(wire))
        assertEquals(1, decodedStreamMsg.resultsCount)
        assertTrue(decodedStreamMsg.hasEvent)
        assertEquals(1, decodedStreamMsg.telemetryStreamCount)
        val stream = LxmfTelemetryCodec.decodeStream(decodedStreamMsg.telemetryStreamEntries)
        assertEquals(1, stream.size)
        assertArrayEquals(peerHash, stream[0].peerHash)
        assertEquals(64, checkNotNull(stream[0].snapshot.battery).percent)
        assertTrue(LxmfTelemetryCodec.formatStreamSummary(stream).contains("Stream: 1 peer(s)"))
    }

    @Test
    fun geoCoordCodecEncodesMaidenheadAndPlusCode() {
        // San Francisco City Hall
        val grid6 = checkNotNull(GeoCoordCodec.toMaidenhead(37.7793, -122.4193, precision = 6))
        assertEquals("CM87ss", grid6)
        val center = checkNotNull(GeoCoordCodec.fromMaidenhead(grid6))
        assertEquals(37.7793, center.first, 0.05)
        assertEquals(-122.4193, center.second, 0.05)

        val plus = checkNotNull(GeoCoordCodec.toPlusCode(37.7793, -122.4193))
        assertTrue(plus.startsWith("849V"))
        assertEquals(11, plus.length)
        assertEquals('+', plus[8])

        // Reject out-of-range and non-finite coordinates
        assertNull(GeoCoordCodec.toMaidenhead(91.0, 0.0))
        assertNull(GeoCoordCodec.toMaidenhead(Double.NaN, 0.0))
        assertNull(GeoCoordCodec.toPlusCode(0.0, 181.0))
        assertNull(GeoCoordCodec.fromMaidenhead("ZZ99"))
    }

    @Test
    fun rnsContextBytesKeepaliveEchoChannelCodecAndPnErrorsMatchSpec() {
        // Verify fixed CTX_COMMAND (0x0C) no longer collides with CTX_RESOURCE_PRF (0x05)
        assertEquals(0x02, RnsPacketCodec.CTX_RESOURCE_ADV)
        assertEquals(0x03, RnsPacketCodec.CTX_RESOURCE_REQ)
        assertEquals(0x04, RnsPacketCodec.CTX_RESOURCE_HMU)
        assertEquals(0x05, RnsPacketCodec.CTX_RESOURCE_PRF)
        assertEquals(0x06, RnsPacketCodec.CTX_RESOURCE_ICL)
        assertEquals(0x07, RnsPacketCodec.CTX_RESOURCE_RCL)
        assertEquals(0x08, RnsPacketCodec.CTX_CACHE_REQUEST)
        assertEquals(0x0B, RnsPacketCodec.CTX_PATH_RESPONSE)
        assertEquals(0x0C, RnsPacketCodec.CTX_COMMAND)
        assertEquals(0x0D, RnsPacketCodec.CTX_COMMAND_STATUS)

        // Keepalive request (0xFF) vs response (0xFE)
        val linkId = ByteArray(16) { 0x44 }
        val req = RnsPacketCodec.buildKeepalivePacket(linkId)
        val rsp = RnsPacketCodec.buildKeepaliveResponsePacket(linkId)
        assertEquals(RnsPacketCodec.KEEPALIVE_REQUEST, req.data[0])
        assertEquals(RnsPacketCodec.KEEPALIVE_RESPONSE, rsp.data[0])

        // RNS/Channel.py >HHH 6-byte envelope round-trip + length check
        val env = RnsChannelCodec.Envelope(msgType = 0x1234, sequence = 0xFFFF, payload = "hi".toByteArray(Charsets.UTF_8))
        val wire = RnsChannelCodec.encode(env)
        assertEquals(8, wire.size)
        val decoded = checkNotNull(RnsChannelCodec.decode(wire))
        assertEquals(0x1234, decoded.msgType)
        assertEquals(0xFFFF, decoded.sequence)
        assertArrayEquals("hi".toByteArray(Charsets.UTF_8), decoded.payload)
        assertNull(RnsChannelCodec.decode(wire.copyOf(wire.size - 1)))

        // Sequence tracker handles 16-bit wraparound and rejects duplicates/stale packets
        val tracker = RnsChannelCodec.SequenceTracker()
        assertTrue(tracker.accept(65534))
        assertTrue(tracker.accept(65535))
        assertFalse(tracker.accept(65534))
        assertTrue(tracker.accept(0))
        assertFalse(tracker.accept(65535))

        // LXMF Propagation Node error codes (LXMPeer.py)
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_NO_IDENTITY))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_NO_ACCESS))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_INVALID_KEY))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_INVALID_DATA))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_INVALID_STAMP))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_THROTTLED))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_NOT_FOUND))
        assertNotNull(LxmfCodec.describePropagationError(LxmfCodec.PN_ERROR_TIMEOUT))
        assertNull(LxmfCodec.describePropagationError(0x00))
    }

    @Test
    fun micronCanonicalRadioBacktickFieldsDividerAndSchemeWork() {
        val mu = """
            `-
            `<20|nick`anon>
            `<?|agree|*`Accept>
            `<^|tier|fast`*`Fast Mode>
            `!bold`aPlain after reset
        """.trimIndent()
        val nodes = MicronParser.parse(mu)
        assertTrue(nodes[0] is MicronParser.Node.Divider)
        val field = nodes[1] as MicronParser.Node.FormField
        assertEquals("nick", field.name)
        assertEquals("anon", field.defaultValue)
        val check = nodes[2] as MicronParser.Node.Checkbox
        assertEquals("agree", check.name)
        assertTrue(check.checkedByDefault)
        val radio = nodes[3] as MicronParser.Node.RadioOption
        assertEquals("tier", radio.group)
        assertEquals("fast", radio.value)
        assertTrue(radio.selectedByDefault)
        val para = nodes[4] as MicronParser.Node.Paragraph
        assertTrue(para.spans.first().bold)
        assertFalse(para.spans.last().bold)

        val hash = "0123456789abcdef0123456789abcdef"
        assertEquals(hash, MicronParser.extractNodeHashFromUri("nomadnetwork://$hash:/page/index.mu"))
        assertEquals("/page/index.mu", MicronParser.extractRelativePath("nomadnetwork://$hash:/page/index.mu"))
    }

    @Test
    fun hdlcDeframerRecoversImmediatelyOnSharedDelimiterAfterAbortAndOverflow() {
        val valid = byteArrayOf(0x01, 0x02, 0x7E, 0x7D, 0x05)
        val escapedValid = RnsSharedInstanceClient.hdlcEscape(valid)
        // Drop the leading 0x7E of escapedValid so the abort's trailing 0x7E is shared as the next frame's start delimiter
        val validWithoutLeadingFlag = escapedValid.copyOfRange(1, escapedValid.size)

        // 1) RFC 1662 abort sequence (0x7D 0x7E) immediately followed by valid frame sharing that 0x7E
        val abortStream = byteArrayOf(0x7E, 0x0A, 0x0B, 0x7D) + byteArrayOf(0x7E) + validWithoutLeadingFlag
        val deframerAbort = RnsSharedInstanceClient.HdlcDeframer(maxFrameBytes = 16)
        val abortFrames = mutableListOf<ByteArray>()
        deframerAbort.feed(abortStream) { abortFrames.add(it) }
        assertEquals(1L, deframerAbort.droppedFrames)
        assertEquals(1, abortFrames.size)
        assertArrayEquals(valid, abortFrames[0])

        // 2) Oversized frame immediately followed by valid frame sharing the single closing 0x7E delimiter
        val oversized = byteArrayOf(0x7E) + ByteArray(20) { 0x42 } + byteArrayOf(0x7E) + validWithoutLeadingFlag
        val deframerOverflow = RnsSharedInstanceClient.HdlcDeframer(maxFrameBytes = 8)
        val overflowFrames = mutableListOf<ByteArray>()
        deframerOverflow.feed(oversized) { overflowFrames.add(it) }
        assertEquals(1L, deframerOverflow.droppedFrames)
        assertEquals(1, overflowFrames.size)
        assertArrayEquals(valid, overflowFrames[0])
    }

    @Test
    fun outboxResetIfStuckExpiresReceivingStateOnlyAfterTimeout() {
        val outbox = ReticulumOutboxManager(syncTimeoutMs = 45_000L)
        val reqId = outbox.beginSync(nodeId = "node-1", nodeName = "Hub", nowMs = 1_000L)
        outbox.markSyncReceiving(reqId, count = 3, nowMs = 2_000L)

        // Before timeout: should stay in Receiving
        assertFalse(outbox.resetIfStuckOrForRequest(nowMs = 46_999L))
        assertTrue(outbox.syncState.value is ReticulumOutboxManager.SyncState.Receiving)

        // At timeout: should transition to TimedOut
        assertTrue(outbox.resetIfStuckOrForRequest(nowMs = 47_000L))
        assertTrue(outbox.syncState.value is ReticulumOutboxManager.SyncState.TimedOut)
    }

    @Test
    fun msgPackFloatAndDoubleRoundTripEdgeValues() {
        val floats = listOf(0.0f, -1.5f, 3.1415927f, Float.MAX_VALUE)
        for (v in floats) {
            val decoded = MsgPackCodec.decode(MsgPackCodec.encode(v))
            assertTrue(decoded is Float)
            assertEquals(v, decoded as Float, 0.0f)
        }

        val doubles = listOf(0.0, -1.5, 3.141592653589793, Double.MAX_VALUE)
        for (v in doubles) {
            val decoded = MsgPackCodec.decode(MsgPackCodec.encode(v))
            assertTrue(decoded is Double)
            assertEquals(v, decoded as Double, 0.0)
        }
    }

    @Test
    fun lxmfStamperCountLeadingZeroBitsHandlesAllEdgePatterns() {
        assertEquals(20, LxmfStamper.countLeadingZeroBits(byteArrayOf(0x00, 0x00, 0x0F)))
        assertEquals(0, LxmfStamper.countLeadingZeroBits(byteArrayOf(0x80.toByte())))
        assertEquals(7, LxmfStamper.countLeadingZeroBits(byteArrayOf(0x01)))
        assertEquals(24, LxmfStamper.countLeadingZeroBits(byteArrayOf(0x00, 0x00, 0x00)))
    }

    @Test
    fun rnsBufferStreamDataMessageAndReassemblerFollowSpec() {
        assertEquals(0xFF00, RnsBufferCodec.SMT_STREAM_DATA)
        val hdr = RnsBufferCodec.packHeader(streamId = 42, compressed = true, eof = true)
        assertEquals(0xC02A, hdr)

        val payload = ByteArray(900) { (it * 7 and 0xFF).toByte() }
        val chunks = RnsBufferCodec.chunkPayload(streamId = 42, data = payload)
        assertTrue(chunks.size >= 3)
        assertFalse(chunks.first().eof)
        assertTrue(chunks.last().eof)

        val reassembler = RnsBufferCodec.StreamReassembler(streamId = 42)
        chunks.forEachIndexed { idx, msg ->
            val env = RnsBufferCodec.encodeChannelEnvelope(msg, sequence = idx)
            val wire = RnsChannelCodec.encode(env)
            val decodedEnv = checkNotNull(RnsChannelCodec.decode(wire))
            assertTrue(reassembler.accept(decodedEnv))
        }
        assertTrue(reassembler.eofReceived)
        assertArrayEquals(payload, reassembler.assembledOrNull())

        // Duplicate sequence or post-EOF frame must be rejected
        val extraEnv = RnsBufferCodec.encodeChannelEnvelope(chunks.last(), sequence = chunks.lastIndex)
        assertFalse(reassembler.accept(extraEnv))

        // Compressed (0x4000) chunk must be rejected cleanly instead of returning corrupt plaintext
        val compReassembler = RnsBufferCodec.StreamReassembler(streamId = 7)
        val compMsg = RnsBufferCodec.StreamDataMessage(streamId = 7, data = byteArrayOf(0x42, 0x5A), eof = true, compressed = true)
        val compEnv = RnsBufferCodec.encodeChannelEnvelope(compMsg, sequence = 0)
        assertFalse(compReassembler.accept(compEnv))
        assertTrue(compReassembler.unsupportedCompression)
        assertNull(compReassembler.assembledOrNull())
    }

    @Test
    fun rnsLinkSignallingTrailerAndLrProofBindMtuAndMode() {
        val packed = RnsPacketCodec.packLinkSignalling(mtu = 500, mode = RnsPacketCodec.LINK_MODE_AES256_CBC)
        assertEquals(3, packed.size)
        val unpacked = checkNotNull(RnsPacketCodec.unpackLinkSignalling(packed))
        assertEquals(500, unpacked.mtu)
        assertEquals(RnsPacketCodec.LINK_MODE_AES256_CBC, unpacked.mode)

        // High 21-bit MTU boundary check
        val maxMtuPacked = RnsPacketCodec.packLinkSignalling(mtu = RnsPacketCodec.LINK_MTU_BYTEMASK, mode = 0x07)
        val maxMtuUnpacked = checkNotNull(RnsPacketCodec.unpackLinkSignalling(maxMtuPacked))
        assertEquals(RnsPacketCodec.LINK_MTU_BYTEMASK, maxMtuUnpacked.mtu)
        assertEquals(0x07, maxMtuUnpacked.mode)

        val pub = ByteArray(64) { (it + 1).toByte() }
        val reqBytes = RnsPacketCodec.buildLinkRequestPayload(pub, mtu = 1400, mode = RnsPacketCodec.LINK_MODE_AES256_CBC)
        val reqDecoded = checkNotNull(RnsPacketCodec.decodeLinkRequestPayload(reqBytes))
        assertArrayEquals(pub, reqDecoded.ephemeralPublicKey)
        assertEquals(1400, reqDecoded.signalling?.mtu)

        val linkId = ByteArray(16) { 0xAB.toByte() }
        var capturedSignedLen = 0
        val proofBytes = RnsPacketCodec.encodeLrProofPayload(
            linkId = linkId,
            responderPublicKey = pub,
            mtu = 1400,
            mode = RnsPacketCodec.LINK_MODE_AES256_CBC,
            signer = { signed ->
                capturedSignedLen = signed.size
                ByteArray(64) { 0xCD.toByte() }
            },
        )
        // Signed data must include linkId(16) + pub(64) + signalling(3) = 83 bytes
        assertEquals(83, capturedSignedLen)
        // Canonical RNS/Link.py LRPROOF wire size: sig(64) + x25519Pub(32) + signalling(3) = 99 bytes
        assertEquals(99, proofBytes.size)
        val proofDecoded = checkNotNull(RnsPacketCodec.decodeLrProofPayload(proofBytes))
        assertEquals(32, proofDecoded.ephemeralPublicKey.size)
        assertArrayEquals(pub.copyOfRange(0, 32), proofDecoded.ephemeralPublicKey)
        assertEquals(1400, proofDecoded.signalling?.mtu)
        assertEquals(RnsPacketCodec.LINK_MODE_AES256_CBC, proofDecoded.signalling?.mode)

        // Legacy 131-byte LRPROOF (64B pub + 3B signalling) still decodes safely
        val legacyProof = ByteArray(64) { 0xCD.toByte() } + pub + RnsPacketCodec.packLinkSignalling(500, RnsPacketCodec.LINK_MODE_AES128_CBC)
        val legacyDecoded = checkNotNull(RnsPacketCodec.decodeLrProofPayload(legacyProof))
        assertEquals(64, legacyDecoded.ephemeralPublicKey.size)
        assertEquals(500, legacyDecoded.signalling?.mtu)
        assertEquals(RnsPacketCodec.LINK_MODE_AES128_CBC, legacyDecoded.signalling?.mode)
    }

    @Test
    fun rnsRatchetStoreEnforcesExpiryRotationJsonAndWipe() {
        val store = RnsRatchetStore()
        val dest = "0123456789abcdef0123456789abcdef"
        val peerKey = ByteArray(32) { it.toByte() }
        assertTrue(store.remember(dest, peerKey, nowSec = 10_000L))
        assertArrayEquals(peerKey, store.recall(dest, nowSec = 10_000L + RnsRatchetStore.RATCHET_EXPIRY_SEC - 1L))
        // Expires at exactly 30 days
        assertNull(store.recall(dest, nowSec = 10_000L + RnsRatchetStore.RATCHET_EXPIRY_SEC))

        // Outbound rotation respects 30-minute interval
        val r1 = store.currentOrRotateOutbound(dest, nowSec = 50_000L)
        val r2 = store.currentOrRotateOutbound(dest, nowSec = 50_000L + RnsRatchetStore.RATCHET_INTERVAL_SEC - 1L)
        val r3 = store.currentOrRotateOutbound(dest, nowSec = 50_000L + RnsRatchetStore.RATCHET_INTERVAL_SEC)
        assertArrayEquals(r1.publicKeyBytes, r2.publicKeyBytes)
        assertFalse(r1.publicKeyBytes.contentEquals(r3.publicKeyBytes))

        // JSON export/import round-trip & wipe
        store.remember(dest, peerKey, nowSec = 60_000L)
        val json = store.exportPeerRatchetsJson(nowSec = 60_100L)
        val restored = RnsRatchetStore()
        assertEquals(1, restored.importPeerRatchetsJson(json, nowSec = 60_200L))
        assertArrayEquals(peerKey, restored.recall(dest, nowSec = 60_200L))
        restored.clear()
        assertEquals(0, restored.peerRatchetCount(nowSec = 60_200L))
    }

    @Test
    fun lxmfStructuredCommandsAndResultsRoundTripCorrectly() {
        val dest = ByteArray(16) { 0x11 }
        val src = ByteArray(16) { 0x22 }
        val cmd = LxmfCodec.buildTelemetryRequestCommand(timebaseSec = 1_700_000_000L, isCollectorRequest = true)
        val msg = LxmfCodec.LxmfMessage(
            destinationHash = dest,
            sourceHash = src,
            structuredCommands = listOf(cmd),
        )
        val wire = LxmfCodec.encode(msg)
        val decoded = checkNotNull(LxmfCodec.decode(wire))
        assertEquals(1, decoded.structuredCommands.size)
        val args = decoded.structuredCommands[0][LxmfCodec.CMD_TELEMETRY_REQUEST] as List<*>
        assertEquals(1_700_000_000L, (args[0] as Number).toLong())
        assertEquals(true, args[1])

        // Verify FIELD_RESULTS (0x0A) decoding
        val packedPayload = MsgPackCodec.encode(
            listOf<Any?>(
                1_700_000_001.0,
                ByteArray(0),
                ByteArray(0),
                linkedMapOf<Any?, Any?>(LxmfCodec.FIELD_RESULTS to listOf("OK".toByteArray(Charsets.UTF_8), 42)),
            ),
        )
        val rawWithResults = dest + src + ByteArray(64) + packedPayload
        val decResults = checkNotNull(LxmfCodec.decode(rawWithResults))
        assertEquals(2, decResults.resultsCount)
        assertEquals(listOf("OK", "42"), decResults.results)

        // Canonical wire hash helper must match computeMessageId and reject truncated buffers
        assertArrayEquals(
            LxmfCodec.computeMessageId(dest, src, packedPayload),
            LxmfCodec.computeMessageIdFromWire(rawWithResults),
        )
        assertNull(LxmfCodec.computeMessageIdFromWire(ByteArray(96)))
    }

    @Test
    fun geoCoordUtmMgrsAndMbtilesRowFlipAreSpecCompliant() {
        // San Francisco City Hall ~ 37.7793° N, 122.4193° W -> UTM zone 10S
        val utm = checkNotNull(GeoCoordCodec.toUtm(37.7793, -122.4193))
        assertEquals(10, utm.zone)
        assertEquals('S', utm.band)
        assertTrue(utm.easting in 550_000.0..553_000.0)
        assertTrue(utm.northing in 4_180_000.0..4_183_000.0)

        val mgrs = checkNotNull(GeoCoordCodec.toMgrs(37.7793, -122.4193, precision = 5))
        assertTrue(mgrs.startsWith("10SEG"))
        assertEquals(15, mgrs.length)

        // Norway special zone exception: Bergen (60.39°N, 5.32°E) -> zone 32V (not 31V)
        val bergen = checkNotNull(GeoCoordCodec.toUtm(60.39, 5.32))
        assertEquals(32, bergen.zone)
        assertEquals('V', bergen.band)

        // Svalbard special zone exception: Longyearbyen (78.22°N, 15.63°E) -> zone 33X
        val svalbard = checkNotNull(GeoCoordCodec.toUtm(78.22, 15.63))
        assertEquals(33, svalbard.zone)
        assertEquals('X', svalbard.band)

        // Antimeridian (+180°) wraps cleanly to zone 1
        val antimeridian = checkNotNull(GeoCoordCodec.toUtm(0.0, 180.0))
        assertEquals(1, antimeridian.zone)

        val all = GeoCoordCodec.formatAll(37.7793, -122.4193)
        assertEquals(5, all.size)

        // MBTiles 1.3 XYZ-to-TMS flip: z=0 -> 0; z=2, y=0 -> 3; z=2, y=3 -> 0
        assertEquals(0, MbtilesReader.xyzToTmsRow(0, 0))
        assertEquals(3, MbtilesReader.xyzToTmsRow(2, 0))
        assertEquals(0, MbtilesReader.xyzToTmsRow(2, 3))
    }
}


