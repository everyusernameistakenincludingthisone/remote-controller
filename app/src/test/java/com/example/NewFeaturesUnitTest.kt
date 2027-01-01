package com.example

import com.example.model.RemoteAction
import com.example.protocol.DialProtocol
import com.example.protocol.DlnaProtocol
import com.example.protocol.HlsProtocol
import com.example.protocol.IrProtocol
import com.example.security.AppSecurityManager
import com.example.util.ArchiveEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NewFeaturesUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ==================== IrProtocol ====================

    @Test
    fun irProtocol_encodesStandardFrames() {
        val nec = IrProtocol.encodeNec(address = 0x04, command = 0x08)
        assertEquals(38_000, nec.carrierHz)
        assertEquals(68, nec.patternUs.size) // 2 leader + 32*2 bits + 2 stop/gap
        assertEquals(9000, nec.patternUs[0])
        assertEquals(4500, nec.patternUs[1])

        val samsung = IrProtocol.encodeSamsung32(address = 0x07, command = 0x02)
        assertEquals(38_000, samsung.carrierHz)
        assertEquals(68, samsung.patternUs.size)
        assertEquals(4500, samsung.patternUs[0])

        val sony = IrProtocol.encodeSonySirc(command = 0x15, address = 0x01, bits = 12)
        assertEquals(40_000, sony.carrierHz)
        assertEquals(26, sony.patternUs.size) // 2 leader + 12*2
        assertEquals(2400, sony.patternUs[0])

        val rc5 = IrProtocol.encodeRc5(address = 0x00, command = 0x0C, toggle = true)
        assertEquals(36_000, rc5.carrierHz)
        assertTrue(rc5.patternUs.isNotEmpty())
        assertTrue(rc5.patternUs.all { it > 0 })
        assertEquals(0, rc5.patternUs.size % 2)

        assertNotNull(IrProtocol.encodeAction(IrProtocol.IrPreset.LG_TV, RemoteAction.POWER))
        assertNotNull(IrProtocol.encodeAction(IrProtocol.IrPreset.SAMSUNG_TV, RemoteAction.VOLUME_UP))
        assertNotNull(IrProtocol.encodeAction(IrProtocol.IrPreset.SONY_TV, RemoteAction.MUTE))
        assertNotNull(IrProtocol.encodeAction(IrProtocol.IrPreset.RC5_TV, RemoteAction.POWER))
        assertNotNull(IrProtocol.encodeAction(IrProtocol.IrPreset.NEC_GENERIC, RemoteAction.OK))
    }

    @Test
    fun irProtocol_prontoHex_validAndInvalid() {
        val valid = "0000 006D 0002 0000 0016 0016 0016 0041"
        val parsed = IrProtocol.parseProntoHex(valid)
        assertTrue(parsed.isSuccess)
        val frame = parsed.getOrThrow()
        assertTrue(frame.carrierHz in 37_000..39_000)
        assertEquals(4, frame.patternUs.size)

        // Rejects non-raw (0100), truncated, and bad hex
        assertTrue(IrProtocol.parseProntoHex("0100 006D 0001 0000 0016 0016").isFailure)
        assertTrue(IrProtocol.parseProntoHex("0000 006D 0004 0000 0016 0016").isFailure)
        assertTrue(IrProtocol.parseProntoHex("0000 ZZZZ 0001 0000 0016 0016").isFailure)
    }

    // ==================== DlnaProtocol ====================

    @Test
    fun dlnaProtocol_ssdpAndSsrfGuard() {
        val raw = "HTTP/1.1 200 OK\r\n" +
            "LOCATION: http://192.168.1.42:8080/desc.xml\r\n" +
            "ST: ${DlnaProtocol.ST_MEDIA_RENDERER}\r\n" +
            "USN: uuid:1234\r\n" +
            "SERVER: Linux UPnP/1.0\r\n\r\n"
        val resp = DlnaProtocol.parseSsdpResponse(raw)
        assertNotNull(resp)
        assertEquals("http://192.168.1.42:8080/desc.xml", resp!!.location)
        assertEquals("uuid:1234", resp.usn)

        // Relative URL on same host resolves cleanly
        assertEquals(
            "http://192.168.1.42:8080/ctl/AVTransport",
            DlnaProtocol.resolveSafeSameHostUrl("http://192.168.1.42:8080/desc.xml", "/ctl/AVTransport"),
        )
        // Cross-host SSRF blocked
        assertNull(
            DlnaProtocol.resolveSafeSameHostUrl("http://192.168.1.42:8080/desc.xml", "http://10.0.0.99/evil"),
        )
        // Non-http scheme blocked
        assertNull(
            DlnaProtocol.resolveSafeSameHostUrl("http://192.168.1.42:8080/desc.xml", "file:///etc/passwd"),
        )
    }

    @Test
    fun dlnaProtocol_soapEscapingDescriptionAndTime() {
        val soap = DlnaProtocol.buildSetAvTransportUriSoap(
            mediaUrl = "http://192.168.1.10/video?a=1&b=2",
            title = "Tom & Jerry <HD>",
            mimeType = "video/mp4",
        )
        assertTrue(soap.contains("a=1&amp;b=2"))
        assertTrue(soap.contains("Tom &amp;amp; Jerry")) // doubly escaped inside DIDL-Lite XML
        assertTrue(soap.contains("SetAVTransportURI"))

        val xml = """
            <root>
              <device>
                <friendlyName>Living Room TV</friendlyName>
                <UDN>uuid:tv-001</UDN>
                <manufacturer>RC Labs</manufacturer>
                <serviceList>
                  <service>
                    <serviceType>${DlnaProtocol.SERVICE_AV_TRANSPORT}</serviceType>
                    <controlURL>/upnp/control/avt</controlURL>
                  </service>
                  <service>
                    <serviceType>${DlnaProtocol.SERVICE_RENDERING_CONTROL}</serviceType>
                    <controlURL>http://attacker.invalid/rc</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val renderer = DlnaProtocol.parseDeviceDescriptionXml("http://192.168.1.50:9197/dmr", xml)
        assertNotNull(renderer)
        assertEquals("Living Room TV", renderer!!.friendlyName)
        assertEquals("http://192.168.1.50:9197/upnp/control/avt", renderer.avTransportControlUrl)
        assertNull(renderer.renderingControlUrl) // cross-host rejected

        assertEquals("01:02:03", DlnaProtocol.formatUpnpTime(3723.0))
        assertEquals(3723.0, DlnaProtocol.parseUpnpTime("01:02:03.45"), 0.001)
    }

    // ==================== DialProtocol ====================

    @Test
    fun dialProtocol_validatesUrlAndParsesAppXml() {
        assertEquals(
            "http://192.168.1.20:8008/apps/",
            DialProtocol.validateApplicationUrl("http://192.168.1.20:8008/ssdp/device-desc.xml", "http://192.168.1.20:8008/apps"),
        )
        assertNull(
            DialProtocol.validateApplicationUrl("http://192.168.1.20:8008/ssdp/device-desc.xml", "http://evil.example/apps/"),
        )
        assertEquals("http://192.168.1.20:8008/apps/YouTube", DialProtocol.buildAppUrl("http://192.168.1.20:8008/apps/", "YouTube"))
        assertNull(DialProtocol.buildAppUrl("http://192.168.1.20:8008/apps/", "bad/app?x=1"))

        val xml = """
            <service xmlns="urn:dial-multiscreen-org:schemas:dial">
              <name>YouTube</name>
              <options allowStop="true"/>
              <state>running</state>
              <link rel="run" href="run"/>
            </service>
        """.trimIndent()
        val info = DialProtocol.parseAppInfoXml("YouTube", "http://192.168.1.20:8008/apps/", xml)
        assertEquals(DialProtocol.DialAppState.RUNNING, info.state)
        assertTrue(info.allowStop)
        assertEquals("http://192.168.1.20:8008/apps/YouTube/run", info.instanceUrl)
    }

    // ==================== HlsProtocol ====================

    @Test
    fun hlsProtocol_liveAndVodRoundTrip() {
        val segs = listOf(
            HlsProtocol.HlsSegment(index = 10, durationSec = 2.0, uri = "mirror/seg_10.ts", title = "s10"),
            HlsProtocol.HlsSegment(index = 11, durationSec = 2.5, uri = "mirror/seg_11.ts", title = "s11"),
        )
        val liveM3u8 = HlsProtocol.buildLiveMediaPlaylist(targetDurationSec = 3, mediaSequence = 10, segments = segs)
        val parsedLive = HlsProtocol.parsePlaylist(liveM3u8)
        assertTrue(parsedLive.isValid)
        assertFalse(parsedLive.isVod)
        assertFalse(parsedLive.isMaster)
        assertEquals(3, parsedLive.targetDurationSec)
        assertEquals(10L, parsedLive.mediaSequence)
        assertEquals(2, parsedLive.segments.size)
        assertEquals("mirror/seg_10.ts", parsedLive.segments[0].uri)
        assertEquals(11L, parsedLive.segments[1].index)

        val vodM3u8 = HlsProtocol.buildVodPlaylist(targetDurationSec = 3, segments = segs)
        val parsedVod = HlsProtocol.parsePlaylist(vodM3u8)
        assertTrue(parsedVod.isValid)
        assertTrue(parsedVod.isVod)
        assertEquals(2, parsedVod.segments.size)

        assertTrue(HlsProtocol.isHlsUrl("http://192.168.1.10:8080/mirror.m3u8?token=abc"))
        assertFalse(HlsProtocol.isHlsUrl("http://192.168.1.10:8080/movie.mp4"))
    }

    // ==================== ArchiveEngine ====================

    @Test
    fun archiveEngine_detectsCompleteAndIncompleteSplitGroups() {
        val dir = tempFolder.newFolder("splits")
        val z01 = File(dir, "movie.z01").apply { writeBytes(ByteArray(10)) }
        val zZip = File(dir, "movie.zip").apply { writeBytes(ByteArray(10)) }
        val n001 = File(dir, "backup.zip.001").apply { writeBytes(ByteArray(10)) }
        val n003 = File(dir, "backup.zip.003").apply { writeBytes(ByteArray(10)) }
        val r1 = File(dir, "pack.part1.rar").apply { writeBytes(ByteArray(10)) }
        val r2 = File(dir, "pack.part2.rar").apply { writeBytes(ByteArray(10)) }

        val groups = ArchiveEngine.detectSplitGroups(listOf(z01, zZip, n001, n003, r1, r2))
        assertEquals(3, groups.size)

        val pkGroup = groups.first { it.kind == ArchiveEngine.SplitKind.PKZIP_Z_SPLIT }
        assertTrue(pkGroup.isComplete)
        assertEquals(2, pkGroup.parts.size)

        val numGroup = groups.first { it.kind == ArchiveEngine.SplitKind.NUMERIC_DOT }
        assertFalse(numGroup.isComplete)
        assertTrue(numGroup.missingParts.any { it.endsWith(".002") })

        val rarGroup = groups.first { it.kind == ArchiveEngine.SplitKind.PART_RAR }
        assertTrue(rarGroup.isComplete)
        assertEquals(2, rarGroup.parts.size)
    }

    @Test
    fun archiveEngine_combinesNumericSplitZipAndVerifies() {
        val srcDir = tempFolder.newFolder("src_num")
        val payloadA = "Hello Split Zip! ".repeat(2_000).toByteArray(Charsets.UTF_8)
        val payloadB = ByteArray(140_000) { (it * 31 % 251).toByte() }
        val fileA = File(srcDir, "alpha.txt").apply { writeBytes(payloadA) }
        val fileB = File(srcDir, "beta.bin").apply { writeBytes(payloadB) }

        val outDir = tempFolder.newFolder("out_num")
        val zipBase = File(outDir, "bundle.zip")
        val createRes = ArchiveEngine.createZip(
            sources = listOf(fileA, fileB),
            outputZipFile = zipBase,
            compressionLevel = 0, // force large enough size to split into multiple volumes
            splitSizeBytes = 64 * 1024L,
        )
        assertTrue(createRes.isSuccess)

        val createdParts = outDir.listFiles()?.toList().orEmpty()
        assertTrue("Expected >= 2 split parts, got ${createdParts.map { it.name }}", createdParts.size >= 2)

        val groups = ArchiveEngine.detectSplitGroups(createdParts)
        assertEquals(1, groups.size)
        val group = groups.first()
        assertTrue(group.isComplete)

        val mergedZip = File(outDir, "merged.zip")
        assertTrue(ArchiveEngine.combineSplitArchive(group, mergedZip).isSuccess)
        assertTrue(ArchiveEngine.verifyZip(mergedZip).getOrThrow().warnings.isEmpty())

        val extractDir = tempFolder.newFolder("extract_num")
        val extRes = ArchiveEngine.extractArchive(mergedZip, extractDir)
        assertTrue(extRes.isSuccess)
        assertEquals(String(payloadA, Charsets.UTF_8), File(extractDir, "alpha.txt").readText())
        assertTrue(payloadB.contentEquals(File(extractDir, "beta.bin").readBytes()))
    }

    @Test
    fun archiveEngine_combinesPkzipSpannedZ01AndZip() {
        // Construct a synthetic valid 2-disk PKZIP spanned archive (data.z01 + data.zip):
        // - disk 0 (data.z01): PK\x07\x08 marker + Local File Header #1 + entry1 data
        // - disk 1 (data.zip): Local File Header #2 + entry2 data + Central Directory + EOCD
        val content1 = "First file stored on disk 0 (.z01)".toByteArray(Charsets.UTF_8)
        val content2 = "Second file stored on disk 1 (.zip)".toByteArray(Charsets.UTF_8)
        val name1 = "disk0.txt".toByteArray(Charsets.UTF_8)
        val name2 = "disk1.txt".toByteArray(Charsets.UTF_8)
        val crc1 = CRC32().apply { update(content1) }.value.toInt()
        val crc2 = CRC32().apply { update(content2) }.value.toInt()

        fun localHeader(name: ByteArray, data: ByteArray, crc: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val bb = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0x04034B50) // sig
            bb.putShort(20)       // version needed
            bb.putShort(0)        // flags
            bb.putShort(0)        // method: STORE
            bb.putShort(0)        // mod time
            bb.putShort(0)        // mod date
            bb.putInt(crc)
            bb.putInt(data.size)
            bb.putInt(data.size)
            bb.putShort(name.size.toShort())
            bb.putShort(0)        // extra len
            out.write(bb.array())
            out.write(name)
            out.write(data)
            return out.toByteArray()
        }

        fun cdHeader(name: ByteArray, dataLen: Int, crc: Int, diskStart: Int, localOffset: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val bb = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0x02014B50) // sig
            bb.putShort(20)       // version made by
            bb.putShort(20)       // version needed
            bb.putShort(0)        // flags
            bb.putShort(0)        // method: STORE
            bb.putShort(0)        // mod time
            bb.putShort(0)        // mod date
            bb.putInt(crc)
            bb.putInt(dataLen)
            bb.putInt(dataLen)
            bb.putShort(name.size.toShort())
            bb.putShort(0)        // extra len
            bb.putShort(0)        // comment len
            bb.putShort(diskStart.toShort())
            bb.putShort(0)        // internal attrs
            bb.putInt(0)          // external attrs
            bb.putInt(localOffset)
            out.write(bb.array())
            out.write(name)
            return out.toByteArray()
        }

        val lfh1 = localHeader(name1, content1, crc1)
        val z01Bytes = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x50, 0x4B, 0x07, 0x08)) // PK\x07\x08 split marker
            write(lfh1)
        }.toByteArray()

        val lfh2 = localHeader(name2, content2, crc2)
        val cd1 = cdHeader(name1, content1.size, crc1, diskStart = 0, localOffset = 4) // after PK\x07\x08
        val cd2 = cdHeader(name2, content2.size, crc2, diskStart = 1, localOffset = 0)
        val cdBytes = cd1 + cd2
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x06054B50)
            putShort(1) // this disk
            putShort(1) // cd start disk
            putShort(2) // entries on this disk
            putShort(2) // total entries
            putInt(cdBytes.size)
            putInt(lfh2.size) // cd offset relative to disk 1
            putShort(0)
        }.array()

        val dir = tempFolder.newFolder("pkzip_span")
        val z01File = File(dir, "data.z01").apply { writeBytes(z01Bytes) }
        val zZipFile = File(dir, "data.zip").apply { writeBytes(lfh2 + cdBytes + eocd) }

        val groups = ArchiveEngine.detectSplitGroups(listOf(z01File, zZipFile))
        assertEquals(1, groups.size)
        val group = groups.first()
        assertEquals(ArchiveEngine.SplitKind.PKZIP_Z_SPLIT, group.kind)
        assertTrue(group.isComplete)

        val combined = File(dir, "combined.zip")
        val mergeRes = ArchiveEngine.combineSplitArchive(group, combined)
        assertTrue("Merge failed: ${mergeRes.exceptionOrNull()}", mergeRes.isSuccess)
        val verifyRes = ArchiveEngine.verifyZip(combined)
        assertTrue("Verify failed: ${verifyRes.exceptionOrNull()}", verifyRes.isSuccess)
        assertTrue("Unexpected warnings: ${verifyRes.getOrThrow().warnings}", verifyRes.getOrThrow().warnings.isEmpty())

        val outDir = tempFolder.newFolder("pkzip_out")
        assertTrue(ArchiveEngine.extractArchive(combined, outDir).isSuccess)
        assertEquals("First file stored on disk 0 (.z01)", File(outDir, "disk0.txt").readText())
        assertEquals("Second file stored on disk 1 (.zip)", File(outDir, "disk1.txt").readText())
    }

    @Test
    fun archiveEngine_blocksZipSlipAndRoundTripsTarGz() {
        val dir = tempFolder.newFolder("sec")
        val evilZip = File(dir, "evil.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../escaped.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }
        val extractDir = tempFolder.newFolder("safe_dest")
        val res = ArchiveEngine.extractArchive(evilZip, extractDir)
        assertTrue("Expected safe skip result", res.isSuccess)
        val op = res.getOrThrow()
        assertEquals(0, op.filesProcessed)
        assertTrue("Zip-Slip must be warned & blocked", op.warnings.any { it.contains("Blocked unsafe path") })
        assertFalse(File(extractDir.parentFile?.parentFile, "escaped.txt").exists())

        val srcFile = File(dir, "note.txt").apply { writeText("tar gz roundtrip payload") }
        val tgz = File(dir, "archive.tar.gz")
        assertTrue(ArchiveEngine.createTarGz(listOf(srcFile), tgz).isSuccess)
        val tarOut = tempFolder.newFolder("tar_out")
        assertTrue(ArchiveEngine.extractArchive(tgz, tarOut).isSuccess)
        assertEquals("tar gz roundtrip payload", File(tarOut, "note.txt").readText())
    }

    // ==================== AppSecurityManager ====================

    @Test
    fun appSecurityManager_hardenedHostValidation() {
        assertTrue(AppSecurityManager.isI2pHost("stats.i2p"))
        assertTrue(AppSecurityManager.isI2pHost("example123.b32.i2p"))
        assertFalse(AppSecurityManager.isI2pHost("foo@bar.i2p"))
        assertFalse(AppSecurityManager.isI2pHost("foo:80.i2p"))
        assertFalse(AppSecurityManager.isI2pHost(".i2p"))
        assertFalse(AppSecurityManager.isI2pHost("foo..bar.i2p"))
        assertFalse(AppSecurityManager.isI2pHost("example.com"))

        assertTrue(AppSecurityManager.isLoopbackOrLanHost("127.0.0.1"))
        assertTrue(AppSecurityManager.isLoopbackOrLanHost("192.168.1.10"))
        assertTrue(AppSecurityManager.isLoopbackOrLanHost("10.2.3.4"))
        assertTrue(AppSecurityManager.isLoopbackOrLanHost("172.16.0.5"))
        assertTrue(AppSecurityManager.isLoopbackOrLanHost("fd00::1"))
        assertTrue(AppSecurityManager.isLoopbackOrLanHost("fe80::1"))
        assertFalse(AppSecurityManager.isLoopbackOrLanHost("fdfoo:80"))
        assertFalse(AppSecurityManager.isLoopbackOrLanHost("8.8.8.8"))
    }

    @Test
    fun regression_boundedRead_ipv6Origin_archiveEdgeCases_andSubtitles() {
        // 1. Bounded HTTP stream read stops at maxBytes
        val oversized = java.io.ByteArrayInputStream("A".repeat(10_000).toByteArray(Charsets.UTF_8))
        val bounded = com.example.transport.DialCastTransport.readStreamUtf8Bounded(oversized, 128)
        assertEquals(128, bounded.length)

        // 2. IPv6 WebSocket Origin validation
        assertTrue(com.example.transport.LanAndWebCompanion.isAllowedWsOrigin("http://[::1]:8765", "[::1]:8765"))
        assertFalse(com.example.transport.LanAndWebCompanion.isAllowedWsOrigin("http://evil.example", "[::1]:8765"))

        // 3. Uppercase .GZ extraction strips extension cleanly without self-overwrite
        val gzDir = tempFolder.newFolder("gz_case")
        val gzFile = File(gzDir, "hello.txt.GZ")
        java.util.zip.GZIPOutputStream(FileOutputStream(gzFile)).use {
            it.write("gzip payload".toByteArray(Charsets.UTF_8))
        }
        val gzOut = tempFolder.newFolder("gz_out")
        assertTrue(ArchiveEngine.extractArchive(gzFile, gzOut).isSuccess)
        assertEquals("gzip payload", File(gzOut, "hello.txt").readText())

        // 4. createZip skips output archive when placed inside source folder
        val selfDir = tempFolder.newFolder("self_zip")
        File(selfDir, "a.txt").writeText("ok")
        val insideZip = File(selfDir, "bundle.zip")
        assertTrue(ArchiveEngine.createZip(listOf(selfDir), insideZip).isSuccess)
        val entries = ArchiveEngine.inspectArchive(insideZip).getOrThrow().map { it.name }
        assertTrue(entries.none { it.endsWith("bundle.zip") })

        // 5. createTarGz preserves >100-char paths via POSIX USTAR prefix
        val deepDir = tempFolder.newFolder("tar_deep")
        val nested = File(deepDir, "segment_alpha_12345/segment_beta_12345/segment_gamma_12345/segment_delta_12345/segment_epsilon_12345")
        assertTrue(nested.mkdirs())
        File(nested, "deep_note.txt").writeText("deep ustar")
        val deepTgz = File(deepDir, "deep.tar.gz")
        assertTrue(ArchiveEngine.createTarGz(listOf(nested.parentFile!!.parentFile!!.parentFile!!), deepTgz).isSuccess)
        val deepOut = tempFolder.newFolder("tar_deep_out")
        assertTrue(ArchiveEngine.extractArchive(deepTgz, deepOut).isSuccess)
        val foundDeep = deepOut.walkTopDown().firstOrNull { it.isFile && it.name == "deep_note.txt" }
        assertNotNull(foundDeep)
        assertEquals("deep ustar", foundDeep!!.readText())

        // 6. SubtitleParser handles SRT tags + CR-only ASS lines
        val ass = "[Script Info]\rDialogue: 0,0:00:01.00,0:00:04.50,Default,,0,0,0,,{\\b1}Hello\\NWorld\r"
        val cues = com.example.util.SubtitleParser.parse(ass)
        assertEquals(1, cues.size)
        assertEquals("Hello\nWorld", com.example.util.SubtitleParser.cueAt(cues, 2_000L))
        assertNull(com.example.util.SubtitleParser.cueAt(cues, 5_000L))

        val srt = "1\r\n00:00:01,000 --> 00:00:03,000\r\n<i>Hi {\\i1}there</i>\r\n\r\n"
        val srtCues = com.example.util.SubtitleParser.parse(srt)
        assertEquals(1, srtCues.size)
        assertEquals("Hi there", srtCues[0].text)
    }
}
