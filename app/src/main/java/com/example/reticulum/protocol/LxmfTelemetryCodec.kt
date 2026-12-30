package com.example.reticulum.protocol

/**
 * Pure-Kotlin codec for Sideband / LXMF compact `FIELD_TELEMETRY` (`0x02`) MsgPack maps.
 * Supports timestamp (`SID_TIME`), GPS location (`SID_LOCATION`), barometric pressure (`SID_PRESSURE`),
 * battery status (`SID_BATTERY`), and RF link quality (`SID_PHYSICAL_LINK`).
 */
object LxmfTelemetryCodec {

    const val SID_TIME = 0x01
    const val SID_LOCATION = 0x02
    const val SID_PRESSURE = 0x03
    const val SID_BATTERY = 0x04
    const val SID_PHYSICAL_LINK = 0x05

    data class LocationFix(
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Double = 0.0,
        val speedMps: Double = 0.0,
        val bearingDeg: Double = 0.0,
        val accuracyMeters: Double = 0.0,
        val lastUpdateSec: Long = System.currentTimeMillis() / 1000L,
    )

    data class BatteryStatus(
        val percent: Int,
        val charging: Boolean = false,
        val temperatureC: Float? = null,
    )

    data class PhysicalLinkStatus(
        val rssiDbm: Int? = null,
        val snrDb: Float? = null,
        val qualityPercent: Int? = null,
    )

    data class TelemetrySnapshot(
        val timestampSec: Long? = null,
        val location: LocationFix? = null,
        val pressureMbar: Float? = null,
        val battery: BatteryStatus? = null,
        val physicalLink: PhysicalLinkStatus? = null,
    )

    fun encode(snapshot: TelemetrySnapshot): ByteArray {
        val map = linkedMapOf<Any?, Any?>()
        snapshot.timestampSec?.let { map[SID_TIME] = it }
        snapshot.location?.let { loc ->
            map[SID_LOCATION] = listOf<Any?>(
                (loc.latitude * 1_000_000.0).toInt(),
                (loc.longitude * 1_000_000.0).toInt(),
                (loc.altitudeMeters * 100.0).toInt(),
                (loc.speedMps * 100.0).toInt(),
                (loc.bearingDeg * 100.0).toInt(),
                (loc.accuracyMeters * 100.0).toInt(),
                loc.lastUpdateSec,
            )
        }
        snapshot.pressureMbar?.let { map[SID_PRESSURE] = it }
        snapshot.battery?.let { bat ->
            map[SID_BATTERY] = listOf<Any?>(
                bat.percent.coerceIn(0, 100),
                bat.charging,
                bat.temperatureC,
            )
        }
        snapshot.physicalLink?.let { link ->
            map[SID_PHYSICAL_LINK] = listOf<Any?>(
                link.rssiDbm,
                link.snrDb,
                link.qualityPercent?.coerceIn(0, 100),
            )
        }
        return MsgPackCodec.encode(map)
    }

    fun decode(bytes: ByteArray): TelemetrySnapshot? = runCatching {
        if (bytes.isEmpty()) return null
        val map = MsgPackCodec.decode(bytes) as? Map<*, *> ?: return null
        val ts = (map[SID_TIME] as? Number)?.toLong()
        val loc = (map[SID_LOCATION] as? List<*>)?.let { l ->
            if (l.size < 2) null else {
                val lat = ((l.getOrNull(0) as? Number)?.toDouble() ?: return@let null) / 1_000_000.0
                val lon = ((l.getOrNull(1) as? Number)?.toDouble() ?: return@let null) / 1_000_000.0
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@let null
                LocationFix(
                    latitude = lat,
                    longitude = lon,
                    altitudeMeters = ((l.getOrNull(2) as? Number)?.toDouble() ?: 0.0) / 100.0,
                    speedMps = ((l.getOrNull(3) as? Number)?.toDouble() ?: 0.0) / 100.0,
                    bearingDeg = ((l.getOrNull(4) as? Number)?.toDouble() ?: 0.0) / 100.0,
                    accuracyMeters = ((l.getOrNull(5) as? Number)?.toDouble() ?: 0.0) / 100.0,
                    lastUpdateSec = (l.getOrNull(6) as? Number)?.toLong() ?: (ts ?: 0L),
                )
            }
        }
        val pressure = (map[SID_PRESSURE] as? Number)?.toFloat()
        val bat = (map[SID_BATTERY] as? List<*>)?.let { b ->
            val pct = (b.getOrNull(0) as? Number)?.toInt() ?: return@let null
            BatteryStatus(
                percent = pct.coerceIn(0, 100),
                charging = b.getOrNull(1) as? Boolean ?: false,
                temperatureC = (b.getOrNull(2) as? Number)?.toFloat(),
            )
        }
        val link = (map[SID_PHYSICAL_LINK] as? List<*>)?.let { p ->
            PhysicalLinkStatus(
                rssiDbm = (p.getOrNull(0) as? Number)?.toInt(),
                snrDb = (p.getOrNull(1) as? Number)?.toFloat(),
                qualityPercent = (p.getOrNull(2) as? Number)?.toInt()?.coerceIn(0, 100),
            )
        }
        if (ts == null && loc == null && pressure == null && bat == null && link == null) null
        else TelemetrySnapshot(ts, loc, pressure, bat, link)
    }.getOrNull()

    data class StreamEntry(
        val peerHash: ByteArray,
        val timestampSec: Long,
        val snapshot: TelemetrySnapshot,
    )

    /** Decodes canonical `FIELD_TELEMETRY_STREAM` (`0x03`) raw entries into typed snapshots. */
    fun decodeStream(entries: List<LxmfCodec.RawTelemetryStreamEntry>): List<StreamEntry> =
        entries.mapNotNull { raw ->
            val snap = decode(raw.telemetryBytes) ?: return@mapNotNull null
            StreamEntry(raw.peerHash, raw.timestampSec, snap)
        }

    /** Compact single-line human summary for incoming LXMF telemetry attachments. */
    fun formatSummary(snapshot: TelemetrySnapshot): String = buildList {
        snapshot.battery?.let { b ->
            val chg = if (b.charging) "+" else ""
            add("Bat ${b.percent}%$chg")
        }
        snapshot.location?.let { l ->
            val coords = String.format(java.util.Locale.US, "%.4f,%.4f", l.latitude, l.longitude)
            val grid = GeoCoordCodec.toMaidenhead(l.latitude, l.longitude)
            val mgrs = GeoCoordCodec.toMgrs(l.latitude, l.longitude)
            val plus = GeoCoordCodec.toPlusCode(l.latitude, l.longitude)
            val tags = listOfNotNull(grid, plus, mgrs).joinToString(" | ")
            add(if (tags.isNotEmpty()) "$coords ($tags)" else coords)
        }
        snapshot.pressureMbar?.let { p ->
            add("${p.toInt()}mbar")
        }
        snapshot.physicalLink?.let { r ->
            r.rssiDbm?.let { add("${it}dBm") }
            r.snrDb?.let { add(String.format(java.util.Locale.US, "SNR %.1f", it)) }
        }
    }.joinToString(" • ").ifBlank { "Telemetry" }

    fun formatStreamSummary(entries: List<StreamEntry>): String =
        if (entries.isEmpty()) "Telemetry stream"
        else "Stream: ${entries.size} peer(s) • ${formatSummary(entries.first().snapshot)}"
}
