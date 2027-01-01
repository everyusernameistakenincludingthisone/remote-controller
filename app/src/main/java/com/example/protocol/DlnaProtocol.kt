package com.example.protocol

import java.net.URI
import java.util.Locale

/**
 * Pure Kotlin helpers for **DLNA / UPnP AV 1.0** (SSDP + SOAP 1.1 AVTransport & RenderingControl).
 *
 * Includes strict host-matching URL resolution (prevents SSRF from spoofed SSDP responses)
 * and XML entity escaping for SOAP payloads.
 */
object DlnaProtocol {

    const val SSDP_MULTICAST_ADDR = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val ST_MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val ST_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val SERVICE_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val SERVICE_RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

    data class SsdpResponse(
        val location: String,
        val server: String,
        val st: String,
        val usn: String,
    )

    data class MediaRenderer(
        val udn: String,
        val friendlyName: String,
        val host: String,
        val locationUrl: String,
        val avTransportControlUrl: String,
        val renderingControlUrl: String?,
        val manufacturer: String = "",
    )

    data class PositionInfo(
        val trackDurationSec: Double,
        val relTimeSec: Double,
    )

    fun buildMSearchPacket(searchTarget: String = ST_MEDIA_RENDERER, mxSeconds: Int = 2): ByteArray {
        val mx = mxSeconds.coerceIn(1, 5)
        val raw = "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $SSDP_MULTICAST_ADDR:$SSDP_PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $mx\r\n" +
            "ST: $searchTarget\r\n" +
            "\r\n"
        return raw.toByteArray(Charsets.US_ASCII)
    }

    fun parseSsdpResponse(rawPacket: String): SsdpResponse? {
        val lines = rawPacket.split("\r\n", "\n")
        if (lines.isEmpty()) return null
        if (!lines[0].contains("200 OK", ignoreCase = true)) return null
        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim().lowercase(Locale.US)
            val value = line.substring(colon + 1).trim()
            headers[key] = value
        }
        val location = headers["location"]?.takeIf { it.isNotBlank() } ?: return null
        val st = headers["st"].orEmpty()
        return SsdpResponse(
            location = location,
            server = headers["server"].orEmpty(),
            st = st,
            usn = headers["usn"].orEmpty(),
        )
    }

    /**
     * Resolves a relative or absolute UPnP control URL against [baseLocationUrl] and
     * strictly verifies it stays on the exact same `http`/`https` host (prevents SSRF).
     */
    fun resolveSafeSameHostUrl(baseLocationUrl: String, candidateUrl: String): String? = runCatching {
        val base = URI(baseLocationUrl.trim())
        val baseScheme = base.scheme?.lowercase(Locale.US) ?: return null
        if (baseScheme != "http" && baseScheme != "https") return null
        val baseHost = base.host?.lowercase(Locale.US) ?: return null
        val resolved = base.resolve(candidateUrl.trim())
        val resScheme = resolved.scheme?.lowercase(Locale.US) ?: return null
        if (resScheme != "http" && resScheme != "https") return null
        val resHost = resolved.host?.lowercase(Locale.US) ?: return null
        if (resHost != baseHost) return null
        resolved.toASCIIString()
    }.getOrNull()

    fun escapeXml(input: String): String = buildString(input.length + 16) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun buildSoapEnvelope(serviceType: String, action: String, bodyXml: String): String =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:$action xmlns:u=\"$serviceType\">$bodyXml</u:$action></s:Body>" +
            "</s:Envelope>"

    fun buildSetAvTransportUriSoap(mediaUrl: String, title: String = "RC Media", mimeType: String = "video/mp4"): String {
        val safeUrl = escapeXml(mediaUrl.trim())
        val safeTitle = escapeXml(title.ifBlank { "RC Media" }.take(120))
        val safeMime = escapeXml(mimeType.ifBlank { "video/mp4" })
        val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>$safeTitle</dc:title>" +
            "<upnp:class>${if (safeMime.startsWith("audio/")) "object.item.audioItem.musicTrack" else if (safeMime.startsWith("image/")) "object.item.imageItem.photo" else "object.item.videoItem"}</upnp:class>" +
            "<res protocolInfo=\"http-get:*:$safeMime:*\">$safeUrl</res>" +
            "</item></DIDL-Lite>"
        val body = "<InstanceID>0</InstanceID>" +
            "<CurrentURI>$safeUrl</CurrentURI>" +
            "<CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>"
        return buildSoapEnvelope(SERVICE_AV_TRANSPORT, "SetAVTransportURI", body)
    }

    fun buildPlaySoap(): String = buildSoapEnvelope(
        SERVICE_AV_TRANSPORT,
        "Play",
        "<InstanceID>0</InstanceID><Speed>1</Speed>",
    )

    fun buildPauseSoap(): String = buildSoapEnvelope(
        SERVICE_AV_TRANSPORT,
        "Pause",
        "<InstanceID>0</InstanceID>",
    )

    fun buildStopSoap(): String = buildSoapEnvelope(
        SERVICE_AV_TRANSPORT,
        "Stop",
        "<InstanceID>0</InstanceID>",
    )

    fun buildSeekSoap(targetSeconds: Double): String = buildSoapEnvelope(
        SERVICE_AV_TRANSPORT,
        "Seek",
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatUpnpTime(targetSeconds)}</Target>",
    )

    fun buildGetPositionInfoSoap(): String = buildSoapEnvelope(
        SERVICE_AV_TRANSPORT,
        "GetPositionInfo",
        "<InstanceID>0</InstanceID>",
    )

    fun buildSetVolumeSoap(volumePercent: Int): String = buildSoapEnvelope(
        SERVICE_RENDERING_CONTROL,
        "SetVolume",
        "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>${volumePercent.coerceIn(0, 100)}</DesiredVolume>",
    )

    fun buildSetMuteSoap(muted: Boolean): String = buildSoapEnvelope(
        SERVICE_RENDERING_CONTROL,
        "SetMute",
        "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>${if (muted) "1" else "0"}</DesiredMute>",
    )

    fun formatUpnpTime(seconds: Double): String {
        val safe = if (seconds.isFinite()) seconds.coerceAtLeast(0.0).toLong() else 0L
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    fun parseUpnpTime(text: String?): Double {
        if (text.isNullOrBlank()) return 0.0
        val parts = text.trim().substringBefore('.').split(':')
        if (parts.size != 3) return 0.0
        val h = parts[0].toLongOrNull() ?: return 0.0
        val m = parts[1].toLongOrNull() ?: return 0.0
        val s = parts[2].toLongOrNull() ?: return 0.0
        return (h * 3600 + m * 60 + s).toDouble()
    }

    /** Lightweight XML device-description parser safe on JVM tests and Android without DTD/XXE. */
    fun parseDeviceDescriptionXml(locationUrl: String, xml: String): MediaRenderer? {
        val host = runCatching { URI(locationUrl).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val friendlyName = extractTagText(xml, "friendlyName")?.take(80) ?: "DLNA Renderer ($host)"
        val udn = extractTagText(xml, "UDN") ?: locationUrl
        val manufacturer = extractTagText(xml, "manufacturer").orEmpty().take(60)
        val avControlRaw = extractServiceControlUrl(xml, SERVICE_AV_TRANSPORT) ?: return null
        val avControlUrl = resolveSafeSameHostUrl(locationUrl, avControlRaw) ?: return null
        val rcControlUrl = extractServiceControlUrl(xml, SERVICE_RENDERING_CONTROL)
            ?.let { resolveSafeSameHostUrl(locationUrl, it) }
        return MediaRenderer(
            udn = udn,
            friendlyName = friendlyName,
            host = host,
            locationUrl = locationUrl,
            avTransportControlUrl = avControlUrl,
            renderingControlUrl = rcControlUrl,
            manufacturer = manufacturer,
        )
    }

    fun parsePositionInfoXml(xml: String): PositionInfo = PositionInfo(
        trackDurationSec = parseUpnpTime(extractTagText(xml, "TrackDuration")),
        relTimeSec = parseUpnpTime(extractTagText(xml, "RelTime")),
    )

    private val serviceBlockRegex = Regex(
        "<(?:[\\w.-]+:)?service\\b[^>]*>([\\s\\S]*?)</(?:[\\w.-]+:)?service>",
        RegexOption.IGNORE_CASE,
    )
    private val tagRegexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    private fun extractTagText(xml: String, tag: String): String? {
        val regex = tagRegexCache.computeIfAbsent(tag) {
            Regex("<(?:[\\w.-]+:)?$it(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[\\w.-]+:)?$it>", RegexOption.IGNORE_CASE)
        }
        return regex.find(xml)?.groupValues?.getOrNull(1)?.let(::unescapeXml)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractServiceControlUrl(xml: String, serviceType: String): String? {
        for (match in serviceBlockRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val type = extractTagText(block, "serviceType") ?: continue
            if (type.equals(serviceType, ignoreCase = true)) {
                return extractTagText(block, "controlURL")
            }
        }
        return null
    }

    private fun unescapeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
}
