package com.example.protocol

import java.net.URI
import java.util.Locale

/**
 * Pure Kotlin helpers for **DIAL v2.2.1** (Discovery and Launch) open specification.
 *
 * Used by Smart TVs and streaming boxes to discover, query, launch, and stop TV apps
 * (such as YouTube, Netflix, PrimeVideo, etc.) over SSDP + HTTP REST.
 */
object DialProtocol {

    const val SSDP_ST_DIAL = "urn:dial-multiscreen-org:service:dial:1"

    val COMMON_APPS = listOf(
        "YouTube",
        "Netflix",
        "AmazonInstantVideo",
        "Plex",
        "Kodi",
        "Spotify",
        "Twitch",
    )

    data class DialDevice(
        val usn: String,
        val friendlyName: String,
        val host: String,
        val locationUrl: String,
        val applicationUrl: String,
    )

    enum class DialAppState { RUNNING, STOPPED, INSTALLABLE, HIDDEN, UNKNOWN }

    data class DialAppInfo(
        val name: String,
        val state: DialAppState,
        val instanceUrl: String? = null,
        val allowStop: Boolean = false,
    )

    fun buildMSearchPacket(mxSeconds: Int = 2): ByteArray =
        DlnaProtocol.buildMSearchPacket(searchTarget = SSDP_ST_DIAL, mxSeconds = mxSeconds)

    fun extractHeader(rawHttpHeaders: String, headerName: String): String? {
        for (line in rawHttpHeaders.split("\r\n", "\n")) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            if (key.equals(headerName, ignoreCase = true)) {
                return line.substring(colon + 1).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    /** Ensures the DIAL `Application-URL` stays on `http`/`https` and the exact same host as SSDP `Location`. */
    fun validateApplicationUrl(locationUrl: String, applicationUrl: String): String? {
        val safe = DlnaProtocol.resolveSafeSameHostUrl(locationUrl, applicationUrl) ?: return null
        return if (safe.endsWith("/")) safe else "$safe/"
    }

    fun parseAppInfoXml(appName: String, applicationUrl: String, xml: String): DialAppInfo {
        val stateRaw = Regex("<(?:[\\w.-]+:)?state\\b[^>]*>([^<]+)</", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.getOrNull(1)?.trim()?.lowercase(Locale.US).orEmpty()
        val state = when {
            stateRaw == "running" -> DialAppState.RUNNING
            stateRaw == "stopped" -> DialAppState.STOPPED
            stateRaw == "hidden" -> DialAppState.HIDDEN
            stateRaw.startsWith("installable") -> DialAppState.INSTALLABLE
            else -> DialAppState.UNKNOWN
        }
        val allowStop = Regex("allowStop\\s*=\\s*\"true\"", RegexOption.IGNORE_CASE).containsMatchIn(xml)
        val href = Regex("<(?:[\\w.-]+:)?link\\b[^>]*rel\\s*=\\s*\"run\"[^>]*href\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.getOrNull(1)?.trim()
        val instanceUrl = if (href != null) {
            val appBase = runCatching {
                val base = if (applicationUrl.endsWith("/")) applicationUrl else "$applicationUrl/"
                URI(base + appName.trim() + "/").toASCIIString()
            }.getOrNull() ?: applicationUrl
            DlnaProtocol.resolveSafeSameHostUrl(appBase, href)
        } else {
            null
        }
        return DialAppInfo(
            name = appName,
            state = state,
            instanceUrl = instanceUrl,
            allowStop = allowStop,
        )
    }

    fun buildAppUrl(applicationUrl: String, appName: String): String? {
        val cleanName = appName.trim()
        if (cleanName.isEmpty() || !cleanName.all { it.isLetterOrDigit() || it in "._-" }) return null
        val base = if (applicationUrl.endsWith("/")) applicationUrl else "$applicationUrl/"
        return base + cleanName
    }
}
