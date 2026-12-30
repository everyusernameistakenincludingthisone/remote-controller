package com.example.reticulum.protocol

import kotlin.math.floor

/**
 * Pure-Kotlin offline coordinate converters implementing open geospatial specifications:
 * - Maidenhead Grid Locator (IARU Region 1 QTH standard, 4/6/8 character precision)
 * - Open Location Code / Plus Code (Apache-2.0 OLC 10-character full code)
 */
object GeoCoordCodec {

    private const val OLC_ALPHABET = "23456789CFGHJMPQRVWX"
    private const val OLC_BASE = 20

    /** Encodes WGS84 latitude/longitude into a Maidenhead QTH locator (e.g. `CM87ss`). */
    fun toMaidenhead(lat: Double, lon: Double, precision: Int = 6): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val p = when {
            precision >= 8 -> 8
            precision >= 6 -> 6
            else -> 4
        }

        // Clamp strictly at +90/+180 to stay inside valid grid indices
        var adjLon = (lon + 180.0).coerceIn(0.0, 359.999999)
        var adjLat = (lat + 90.0).coerceIn(0.0, 179.999999)

        val fieldLon = floor(adjLon / 20.0).toInt().coerceIn(0, 17)
        val fieldLat = floor(adjLat / 10.0).toInt().coerceIn(0, 17)
        adjLon -= fieldLon * 20.0
        adjLat -= fieldLat * 10.0

        val sqLon = floor(adjLon / 2.0).toInt().coerceIn(0, 9)
        val sqLat = floor(adjLat / 1.0).toInt().coerceIn(0, 9)
        adjLon -= sqLon * 2.0
        adjLat -= sqLat * 1.0

        val sb = StringBuilder(p)
        sb.append(('A'.code + fieldLon).toChar())
        sb.append(('A'.code + fieldLat).toChar())
        sb.append(('0'.code + sqLon).toChar())
        sb.append(('0'.code + sqLat).toChar())

        if (p >= 6) {
            val subLon = floor(adjLon * 12.0).toInt().coerceIn(0, 23)
            val subLat = floor(adjLat * 24.0).toInt().coerceIn(0, 23)
            adjLon -= subLon / 12.0
            adjLat -= subLat / 24.0
            sb.append(('a'.code + subLon).toChar())
            sb.append(('a'.code + subLat).toChar())

            if (p == 8) {
                val extLon = floor(adjLon * 120.0).toInt().coerceIn(0, 9)
                val extLat = floor(adjLat * 240.0).toInt().coerceIn(0, 9)
                sb.append(('0'.code + extLon).toChar())
                sb.append(('0'.code + extLat).toChar())
            }
        }
        return sb.toString()
    }

    /** Decodes a 4, 6, or 8 character Maidenhead locator to its cell center `(lat, lon)`. */
    fun fromMaidenhead(locator: String): Pair<Double, Double>? {
        val s = locator.trim()
        if (s.length != 4 && s.length != 6 && s.length != 8) return null
        val fLon = s[0].uppercaseChar() - 'A'
        val fLat = s[1].uppercaseChar() - 'A'
        val sLon = s[2] - '0'
        val sLat = s[3] - '0'
        if (fLon !in 0..17 || fLat !in 0..17 || sLon !in 0..9 || sLat !in 0..9) return null

        var lon = fLon * 20.0 - 180.0 + sLon * 2.0
        var lat = fLat * 10.0 - 90.0 + sLat * 1.0
        var cellLon = 2.0
        var cellLat = 1.0

        if (s.length >= 6) {
            val subLon = s[4].lowercaseChar() - 'a'
            val subLat = s[5].lowercaseChar() - 'a'
            if (subLon !in 0..23 || subLat !in 0..23) return null
            cellLon = 2.0 / 24.0
            cellLat = 1.0 / 24.0
            lon += subLon * cellLon
            lat += subLat * cellLat

            if (s.length == 8) {
                val eLon = s[6] - '0'
                val eLat = s[7] - '0'
                if (eLon !in 0..9 || eLat !in 0..9) return null
                cellLon /= 10.0
                cellLat /= 10.0
                lon += eLon * cellLon
                lat += eLat * cellLat
            }
        }
        return (lat + cellLat / 2.0) to (lon + cellLon / 2.0)
    }

    /** Encodes WGS84 coordinates into a full 10-character Open Location Code (Plus Code). */
    fun toPlusCode(lat: Double, lon: Double): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null

        // OLC clips +90° slightly inward so it lands inside the final grid cell
        var adjLat = (lat + 90.0).coerceIn(0.0, 179.9999999)
        var adjLon = (lon + 180.0) % 360.0
        if (adjLon < 0.0) adjLon += 360.0

        var latVal = floor(adjLat * 8_000.0).toLong().coerceIn(0L, 180L * 8_000L - 1L)
        var lonVal = floor(adjLon * 8_000.0).toLong().coerceIn(0L, 360L * 8_000L - 1L)

        val digits = CharArray(10)
        for (i in 4 downTo 0) {
            digits[i * 2] = OLC_ALPHABET[(latVal % OLC_BASE).toInt()]
            digits[i * 2 + 1] = OLC_ALPHABET[(lonVal % OLC_BASE).toInt()]
            latVal /= OLC_BASE
            lonVal /= OLC_BASE
        }
        return String(digits, 0, 8) + "+" + String(digits, 8, 2)
    }

    data class UtmCoord(
        val zone: Int,
        val band: Char,
        val easting: Double,
        val northing: Double,
        val northernHemisphere: Boolean,
    ) {
        fun formatted(): String =
            "${zone}${band} ${Math.round(easting)}E ${Math.round(northing)}N"
    }

    private const val UTM_BANDS = "CDEFGHJKLMNPQRSTUVWXX"
    private const val MGRS_COL_SET_1 = "ABCDEFGH"
    private const val MGRS_COL_SET_2 = "JKLMNPQR"
    private const val MGRS_COL_SET_3 = "STUVWXYZ"
    private const val MGRS_ROW_ODD = "ABCDEFGHJKLMNPQRSTUV"
    private const val MGRS_ROW_EVEN = "FGHJKLMNPQRSTUVABCDE"

    private const val WGS84_A = 6_378_137.0
    private const val WGS84_F = 1.0 / 298.257223563
    private const val UTM_K0 = 0.9996

    /**
     * Converts WGS84 latitude/longitude (`-80°..84°`) to UTM coordinates,
     * including standard Norway (`32V`) and Svalbard (`31X/33X/35X/37X`) zone rules.
     */
    fun toUtm(lat: Double, lon: Double): UtmCoord? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat < -80.0 || lat > 84.0 || lon !in -180.0..180.0) return null

        val normLon = if (lon == 180.0) -180.0 else lon
        var zone = floor((normLon + 180.0) / 6.0).toInt() + 1
        if (lat in 56.0..<64.0 && normLon in 3.0..<12.0) {
            zone = 32
        } else if (lat in 72.0..84.0) {
            zone = when {
                normLon in 0.0..<9.0 -> 31
                normLon in 9.0..<21.0 -> 33
                normLon in 21.0..<33.0 -> 35
                normLon in 33.0..<42.0 -> 37
                else -> zone
            }
        }
        zone = zone.coerceIn(1, 60)

        val bandIdx = floor((lat + 80.0) / 8.0).toInt().coerceIn(0, UTM_BANDS.lastIndex)
        val band = UTM_BANDS[bandIdx]

        val e2 = 2.0 * WGS84_F - WGS84_F * WGS84_F
        val ep2 = e2 / (1.0 - e2)
        val latRad = Math.toRadians(lat)
        val lon0Rad = Math.toRadians((zone - 1) * 6.0 - 180.0 + 3.0)
        val lonDiff = Math.toRadians(normLon) - lon0Rad

        val sinLat = Math.sin(latRad)
        val cosLat = Math.cos(latRad)
        val tanLat = Math.tan(latRad)

        val n = WGS84_A / Math.sqrt(1.0 - e2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = ep2 * cosLat * cosLat
        val a = cosLat * lonDiff

        val e4 = e2 * e2
        val e6 = e4 * e2
        val m = WGS84_A * (
            (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * latRad -
                (3.0 * e2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * Math.sin(2.0 * latRad) +
                (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * Math.sin(4.0 * latRad) -
                (35.0 * e6 / 3072.0) * Math.sin(6.0 * latRad)
            )

        val a2 = a * a
        val a3 = a2 * a
        val a4 = a3 * a
        val a5 = a4 * a
        val a6 = a5 * a

        val easting = UTM_K0 * n * (
            a + (1.0 - t + c) * a3 / 6.0 +
                (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * ep2) * a5 / 120.0
            ) + 500_000.0

        var northing = UTM_K0 * (
            m + n * tanLat * (
                a2 / 2.0 +
                    (5.0 - t + 9.0 * c + 4.0 * c * c) * a4 / 24.0 +
                    (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * ep2) * a6 / 720.0
                )
            )
        val northern = lat >= 0.0
        if (!northern) northing += 10_000_000.0

        return UtmCoord(zone = zone, band = band, easting = easting, northing = northing, northernHemisphere = northern)
    }

    /**
     * Converts WGS84 latitude/longitude (`-80°..84°`) to an MGRS grid reference
     * (e.g. `10SEG5261882480` at default `precision = 5` / 1m accuracy).
     */
    fun toMgrs(lat: Double, lon: Double, precision: Int = 5): String? {
        val utm = toUtm(lat, lon) ?: return null
        val p = precision.coerceIn(1, 5)
        val setIndex = (utm.zone - 1) % 6

        val colSet = when (setIndex % 3) {
            0 -> MGRS_COL_SET_1
            1 -> MGRS_COL_SET_2
            else -> MGRS_COL_SET_3
        }
        val colIdx = (floor(utm.easting / 100_000.0).toInt() - 1).coerceIn(0, colSet.lastIndex)
        val colLetter = colSet[colIdx]

        val rowSet = if (utm.zone % 2 == 1) MGRS_ROW_ODD else MGRS_ROW_EVEN
        val rowIdx = floor(utm.northing / 100_000.0).toInt() % 20
        val rowLetter = rowSet[rowIdx]

        val eastMod = (utm.easting % 100_000.0).let { if (it < 0) it + 100_000.0 else it }
        val northMod = (utm.northing % 100_000.0).let { if (it < 0) it + 100_000.0 else it }

        val divisor = when (p) {
            1 -> 10_000.0
            2 -> 1_000.0
            3 -> 100.0
            4 -> 10.0
            else -> 1.0
        }
        val eDigits = floor(eastMod / divisor).toInt().toString().padStart(p, '0').takeLast(p)
        val nDigits = floor(northMod / divisor).toInt().toString().padStart(p, '0').takeLast(p)
        return "${utm.zone}${utm.band}${colLetter}${rowLetter}${eDigits}${nDigits}"
    }

    /** Returns formatted open geospatial representations suitable for copyable telemetry cards. */
    fun formatAll(lat: Double, lon: Double): List<Pair<String, String>> = buildList {
        add("WGS84" to String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon))
        toMaidenhead(lat, lon)?.let { add("Maidenhead" to it) }
        toPlusCode(lat, lon)?.let { add("Plus Code" to it) }
        toUtm(lat, lon)?.let { add("UTM" to it.formatted()) }
        toMgrs(lat, lon)?.let { add("MGRS" to it) }
    }
}
