package com.example

import com.example.reticulum.audio.LxstAudioEngine
import com.example.reticulum.data.LxstVoiceProfile
import com.example.reticulum.data.normalizeRoomName
import com.example.reticulum.protocol.CborCodec
import com.example.reticulum.protocol.LxmfCodec
import com.example.reticulum.protocol.MicronParser
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.RnsPacketCodec
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.reticulum.protocol.RrcWireProtocol
import com.example.security.AppSecurityManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
            stampCost = 24, // intentionally above mobile cap to verify clamp
            metadata = mapOf(1 to "hub-eu"),
        )
        val encoded = LxmfCodec.encodePropagationAnnounce(ann)
        val decoded = LxmfCodec.decodePropagationAnnounce(encoded)
        assertNotNull(decoded)
        assertEquals(true, decoded!!.legacySupport)
        assertEquals(1735000000L, decoded.timestampSec)
        assertEquals(true, decoded.nodeState)
        assertEquals(512, decoded.perTransferLimitKb)
        assertEquals(2048, decoded.perSyncLimitKb)
        assertEquals(LxmfCodec.STAMP_COST_CAP_MOBILE, decoded.stampCost)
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
        assertEquals(hex40, com.example.protocol.TorrentMetadata.normalizeBtih(hex40.uppercase()))
        // Base32 of 20 bytes of 0x00 is 32 'a' chars
        assertEquals("0".repeat(40), com.example.protocol.TorrentMetadata.normalizeBtih("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        assertEquals(null, com.example.protocol.TorrentMetadata.normalizeBtih("not-a-hash"))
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
}
