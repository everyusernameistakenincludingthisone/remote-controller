package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import com.example.model.FullscreenInputMode
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.PreferredMediaPlayer
import com.example.model.RcSettings
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.defaultPanelPlacements
import com.example.model.defaultPlacementsForStyle
import com.example.model.defaultPortraitPanelPlacements
import com.example.model.defaultPortraitPlacementsForStyle
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import com.example.util.Base64Codec
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONObject

enum class BackupScope(val id: String, val label: String, val description: String) {
    FULL("full", "Full Backup", "All settings, theme, targets, and every gamepad layout"),
    GAMEPAD_LAYOUTS("gamepad_layouts", "Gamepad Layouts", "Custom button positions and sizes for Standard, Retro & Arrows"),
    SETTINGS("settings", "Settings Only", "Palette, theme mode, haptics, sensitivity, deadzone, polling rate & hosts"),
}

data class BackupImportResult(
    val settings: RcSettings,
    val scope: BackupScope,
    val exportedAt: String,
    val summary: String,
)

/**
 * Versioned JSON Schema Draft 2020-12 envelope (`rc.backup.v1`) for
 * spec-structured Import/Export with SHA-256 integrity verification,
 * compact GZIP QR URLs (`rc://backup/<base64url>`), SAF persistence,
 * and FileProvider sharing for backups and the installed APK.
 */
object BackupManager {

    const val FORMAT_ID = "rc.backup.v1"
    const val SCHEMA_URI = "https://json-schema.org/draft/2020-12/schema"
    const val SCHEMA_VERSION = 1
    const val QR_SCHEME_PREFIX = "rc://backup/"
    private const val MAX_IMPORT_BYTES = 1024 * 1024 // 1 MiB safety limit
    private const val MAX_QR_URL_CHARS = 2600
    private const val SHARE_DIR_NAME = "share"

    fun exportJson(
        settings: RcSettings,
        scope: BackupScope,
        pretty: Boolean = true,
        exportedAtIso: String = isoNowUtc(),
    ): String {
        val data = JSONObject()

        if (scope == BackupScope.FULL || scope == BackupScope.SETTINGS) {
            data.put(
                "settings",
                JSONObject()
                    .put("accentPalette", settings.accentPalette.name)
                    .put("themeMode", settings.themeMode.name)
                    .put("targetProfile", settings.targetProfile.name)
                    .put("remoteLayoutStyle", settings.remoteLayoutStyle.name)
                    .put("preferredMediaPlayer", settings.preferredMediaPlayer.name)
                    .put("gamepadLayoutStyle", settings.gamepadLayoutStyle.name)
                    .put("hapticsEnabled", settings.hapticsEnabled)
                    .put("pointerSensitivity", settings.pointerSensitivity.toDouble())
                    .put("stickDeadzone", settings.stickDeadzone.toDouble())
                    .put("pollingRateHz", settings.pollingRateHz)
                    .put("keepScreenOn", settings.keepScreenOn)
                    .put("lastHostIp", settings.lastHostIp.trim().take(128))
                    .put("lastHostPort", settings.lastHostPort.coerceIn(1, 65535))
                    .put("lastFCastHost", settings.lastFCastHost.trim().take(128))
                    .put("lastDroneHost", settings.lastDroneHost.trim().take(128))
                    .put("lastDronePort", settings.lastDronePort.coerceIn(1, 65535))
                    .put("i2pOnlyMode", settings.i2pOnlyMode)
                    .put("batterySaver", settings.batterySaver)
                    .put("killGuardNotification", settings.killGuardNotification)
                    .put("appLockTimeoutSec", settings.appLockTimeoutSec)
                    .put("i2cpHost", settings.i2cpHost.trim().take(128))
                    .put("i2cpPort", settings.i2cpPort.coerceIn(1, 65535))
                    .put("i2pProxyHost", settings.i2pProxyHost.trim().take(128))
                    .put("i2pProxyPort", settings.i2pProxyPort.coerceIn(1, 65535)),
            )
        }

        if (scope == BackupScope.FULL || scope == BackupScope.GAMEPAD_LAYOUTS) {
            val layoutsObj = JSONObject()
            settings.gamepadPlacementsByStyle.forEach { (style, placements) ->
                val styleObj = JSONObject()
                placements.forEach { (id, p) ->
                    styleObj.put(
                        id.name,
                        JSONObject()
                            .put("x", round4(p.xFraction))
                            .put("y", round4(p.yFraction))
                            .put("s", round4(p.scale)),
                    )
                }
                layoutsObj.put(style.name, styleObj)
            }
            data.put("gamepadPlacementsByStyle", layoutsObj)

            val panelsObj = JSONObject()
            settings.panelPlacementsByMode.forEach { (mode, placements) ->
                val modeObj = JSONObject()
                placements.forEach { (id, p) ->
                    modeObj.put(
                        id.name,
                        JSONObject()
                            .put("x", round4(p.xFraction))
                            .put("y", round4(p.yFraction))
                            .put("s", round4(p.scale)),
                    )
                }
                panelsObj.put(mode.name, modeObj)
            }
            data.put("panelPlacementsByMode", panelsObj)

            val gpPortraitObj = JSONObject()
            settings.gamepadPlacementsPortrait.forEach { (style, placements) ->
                val styleObj = JSONObject()
                placements.forEach { (id, p) ->
                    styleObj.put(
                        id.name,
                        JSONObject()
                            .put("x", round4(p.xFraction))
                            .put("y", round4(p.yFraction))
                            .put("s", round4(p.scale)),
                    )
                }
                gpPortraitObj.put(style.name, styleObj)
            }
            data.put("gamepadPlacementsPortrait", gpPortraitObj)

            val panelsPortraitObj = JSONObject()
            settings.panelPlacementsPortrait.forEach { (mode, placements) ->
                val modeObj = JSONObject()
                placements.forEach { (id, p) ->
                    modeObj.put(
                        id.name,
                        JSONObject()
                            .put("x", round4(p.xFraction))
                            .put("y", round4(p.yFraction))
                            .put("s", round4(p.scale)),
                    )
                }
                panelsPortraitObj.put(mode.name, modeObj)
            }
            data.put("panelPlacementsPortrait", panelsPortraitObj)
        }

        val canonicalData = data.toString()
        val checksum = sha256Hex(canonicalData.toByteArray(Charsets.UTF_8))

        val envelope = JSONObject()
            .put("\$schema", SCHEMA_URI)
            .put("format", FORMAT_ID)
            .put("schemaVersion", SCHEMA_VERSION)
            .put("app", "RC")
            .put("scope", scope.id)
            .put("exportedAt", exportedAtIso)
            .put("checksumSha256", checksum)
            .put("data", data)

        return if (pretty) envelope.toString(2) else envelope.toString()
    }

    /**
     * Parses, verifies SHA-256 checksum, validates schema & clamps every field
     * onto [current], leaving untouched fields intact for partial scopes.
     */
    fun importJson(raw: String, current: RcSettings): Result<BackupImportResult> = runCatching {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Backup data is empty." }
        require(trimmed.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) {
            "Backup file exceeds 1 MiB safety limit."
        }

        val envelope = JSONObject(trimmed)
        val format = envelope.optString("format")
        require(format == FORMAT_ID) {
            "Unsupported backup format: ${format.ifBlank { "unknown" }}"
        }
        val version = envelope.optInt("schemaVersion", -1)
        require(version == SCHEMA_VERSION) {
            "Unsupported backup schema version: $version"
        }

        val data = envelope.optJSONObject("data")
            ?: throw IllegalArgumentException("Backup is missing 'data' payload.")

        val expectedChecksum = envelope.optString("checksumSha256")
        require(expectedChecksum.length == 64) { "Backup checksum is missing or invalid." }
        val actualChecksum = sha256Hex(data.toString().toByteArray(Charsets.UTF_8))
        val matches = MessageDigest.isEqual(
            expectedChecksum.lowercase(Locale.US).toByteArray(Charsets.US_ASCII),
            actualChecksum.lowercase(Locale.US).toByteArray(Charsets.US_ASCII),
        )
        require(matches) { "Backup integrity check failed (file was altered or corrupted)." }

        val scopeId = envelope.optString("scope", BackupScope.FULL.id)
        val scope = BackupScope.entries.firstOrNull { it.id == scopeId }
            ?: throw IllegalArgumentException("Unknown backup scope: $scopeId")

        var next = current
        val appliedParts = mutableListOf<String>()

        data.optJSONObject("settings")?.let { s ->
            next = next.copy(
                accentPalette = s.optString("accentPalette").let { name ->
                    AccentPalette.entries.firstOrNull { it.name == name } ?: next.accentPalette
                },
                themeMode = s.optString("themeMode").let { name ->
                    ThemeMode.entries.firstOrNull { it.name == name } ?: next.themeMode
                },
                targetProfile = s.optString("targetProfile").let { name ->
                    TargetProfile.entries.firstOrNull { it.name == name } ?: next.targetProfile
                },
                remoteLayoutStyle = s.optString("remoteLayoutStyle").let { name ->
                    RemoteLayoutStyle.entries.firstOrNull { it.name == name } ?: next.remoteLayoutStyle
                },
                preferredMediaPlayer = s.optString("preferredMediaPlayer").let { name ->
                    PreferredMediaPlayer.entries.firstOrNull { it.name == name } ?: next.preferredMediaPlayer
                },
                gamepadLayoutStyle = s.optString("gamepadLayoutStyle").let { name ->
                    GamepadLayoutStyle.entries.firstOrNull { it.name == name } ?: next.gamepadLayoutStyle
                },
                hapticsEnabled = if (s.has("hapticsEnabled")) s.optBoolean("hapticsEnabled", next.hapticsEnabled) else next.hapticsEnabled,
                pointerSensitivity = s.optDouble("pointerSensitivity", next.pointerSensitivity.toDouble())
                    .toFloat().coerceIn(0.4f, 4.0f),
                stickDeadzone = s.optDouble("stickDeadzone", next.stickDeadzone.toDouble())
                    .toFloat().coerceIn(0.0f, 0.30f),
                pollingRateHz = s.optInt("pollingRateHz", next.pollingRateHz).let { hz ->
                    if (hz in setOf(30, 60, 120, 125)) hz else next.pollingRateHz
                },
                keepScreenOn = if (s.has("keepScreenOn")) s.optBoolean("keepScreenOn", next.keepScreenOn) else next.keepScreenOn,
                lastHostIp = sanitizeHost(s.optString("lastHostIp", next.lastHostIp)),
                lastHostPort = s.optInt("lastHostPort", next.lastHostPort).coerceIn(1, 65535),
                lastFCastHost = sanitizeHost(s.optString("lastFCastHost", next.lastFCastHost)),
                lastDroneHost = sanitizeHost(s.optString("lastDroneHost", next.lastDroneHost)),
                lastDronePort = s.optInt("lastDronePort", next.lastDronePort).coerceIn(1, 65535),
                i2pOnlyMode = if (s.has("i2pOnlyMode")) s.optBoolean("i2pOnlyMode", next.i2pOnlyMode) else next.i2pOnlyMode,
                batterySaver = if (s.has("batterySaver")) s.optBoolean("batterySaver", next.batterySaver) else next.batterySaver,
                killGuardNotification = if (s.has("killGuardNotification")) s.optBoolean("killGuardNotification", next.killGuardNotification) else next.killGuardNotification,
                appLockTimeoutSec = s.optInt("appLockTimeoutSec", next.appLockTimeoutSec).let { t ->
                    if (t in setOf(-1, 0, 30, 60, 300, 900)) t else next.appLockTimeoutSec
                },
                i2cpHost = sanitizeHost(s.optString("i2cpHost", next.i2cpHost)).ifBlank { "127.0.0.1" },
                i2cpPort = s.optInt("i2cpPort", next.i2cpPort).coerceIn(1, 65535),
                i2pProxyHost = sanitizeHost(s.optString("i2pProxyHost", next.i2pProxyHost)).ifBlank { "127.0.0.1" },
                i2pProxyPort = s.optInt("i2pProxyPort", next.i2pProxyPort).coerceIn(1, 65535),
            )
            appliedParts.add("settings")
        }

        data.optJSONObject("gamepadPlacementsByStyle")?.let { layoutsObj ->
            val updated = next.gamepadPlacementsByStyle.toMutableMap()
            var count = 0
            GamepadLayoutStyle.entries.forEach { style ->
                val styleObj = layoutsObj.optJSONObject(style.name) ?: return@forEach
                val base = (updated[style] ?: defaultPlacementsForStyle(style)).toMutableMap()
                base.keys.toList().forEach { id ->
                    val item = styleObj.optJSONObject(id.name) ?: return@forEach
                    val def = base[id] ?: return@forEach
                    val x = item.optDouble("x", def.xFraction.toDouble()).toFloat()
                    val y = item.optDouble("y", def.yFraction.toDouble()).toFloat()
                    val sc = item.optDouble("s", def.scale.toDouble()).toFloat()
                    if (x.isFinite() && y.isFinite() && sc.isFinite()) {
                        base[id] = GamepadElementPlacement(
                            xFraction = x.coerceIn(0.06f, 0.94f),
                            yFraction = y.coerceIn(0.08f, 0.92f),
                            scale = sc.coerceIn(0.70f, 1.45f),
                        )
                        count++
                    }
                }
                updated[style] = base
            }
            next = next.copy(gamepadPlacementsByStyle = updated)
            appliedParts.add("$count gamepad elements")
        }

        data.optJSONObject("panelPlacementsByMode")?.let { panelsObj ->
            val updated = next.panelPlacementsByMode.toMutableMap()
            var count = 0
            FullscreenInputMode.entries
                .filter { it != FullscreenInputMode.GAMEPAD && it != FullscreenInputMode.REMOTE_DESKTOP }
                .forEach { mode ->
                    val modeObj = panelsObj.optJSONObject(mode.name) ?: return@forEach
                    val base = (updated[mode] ?: defaultPanelPlacements(mode)).toMutableMap()
                    base.keys.toList().forEach { id ->
                        val item = modeObj.optJSONObject(id.name) ?: return@forEach
                        val def = base[id] ?: return@forEach
                        val x = item.optDouble("x", def.xFraction.toDouble()).toFloat()
                        val y = item.optDouble("y", def.yFraction.toDouble()).toFloat()
                        val sc = item.optDouble("s", def.scale.toDouble()).toFloat()
                        if (x.isFinite() && y.isFinite() && sc.isFinite()) {
                            base[id] = GamepadElementPlacement(
                                xFraction = x.coerceIn(0.06f, 0.94f),
                                yFraction = y.coerceIn(0.08f, 0.92f),
                                scale = sc.coerceIn(0.70f, 1.45f),
                            )
                            count++
                        }
                    }
                    updated[mode] = base
                }
            next = next.copy(panelPlacementsByMode = updated)
            appliedParts.add("$count landscape elements")
        }

        data.optJSONObject("gamepadPlacementsPortrait")?.let { layoutsObj ->
            val updated = next.gamepadPlacementsPortrait.toMutableMap()
            GamepadLayoutStyle.entries.forEach { style ->
                val styleObj = layoutsObj.optJSONObject(style.name) ?: return@forEach
                val base = (updated[style] ?: defaultPortraitPlacementsForStyle(style)).toMutableMap()
                base.keys.toList().forEach { id ->
                    val item = styleObj.optJSONObject(id.name) ?: return@forEach
                    val def = base[id] ?: return@forEach
                    val x = item.optDouble("x", def.xFraction.toDouble()).toFloat()
                    val y = item.optDouble("y", def.yFraction.toDouble()).toFloat()
                    val sc = item.optDouble("s", def.scale.toDouble()).toFloat()
                    if (x.isFinite() && y.isFinite() && sc.isFinite()) {
                        base[id] = GamepadElementPlacement(
                            xFraction = x.coerceIn(0.06f, 0.94f),
                            yFraction = y.coerceIn(0.08f, 0.92f),
                            scale = sc.coerceIn(0.70f, 1.45f),
                        )
                    }
                }
                updated[style] = base
            }
            next = next.copy(gamepadPlacementsPortrait = updated)
            appliedParts.add("portrait gamepad layouts")
        }

        data.optJSONObject("panelPlacementsPortrait")?.let { panelsObj ->
            val updated = next.panelPlacementsPortrait.toMutableMap()
            FullscreenInputMode.entries
                .filter { it != FullscreenInputMode.GAMEPAD && it != FullscreenInputMode.REMOTE_DESKTOP }
                .forEach { mode ->
                    val modeObj = panelsObj.optJSONObject(mode.name) ?: return@forEach
                    val base = (updated[mode] ?: defaultPortraitPanelPlacements(mode)).toMutableMap()
                    base.keys.toList().forEach { id ->
                        val item = modeObj.optJSONObject(id.name) ?: return@forEach
                        val def = base[id] ?: return@forEach
                        val x = item.optDouble("x", def.xFraction.toDouble()).toFloat()
                        val y = item.optDouble("y", def.yFraction.toDouble()).toFloat()
                        val sc = item.optDouble("s", def.scale.toDouble()).toFloat()
                        if (x.isFinite() && y.isFinite() && sc.isFinite()) {
                            base[id] = GamepadElementPlacement(
                                xFraction = x.coerceIn(0.06f, 0.94f),
                                yFraction = y.coerceIn(0.08f, 0.92f),
                                scale = sc.coerceIn(0.70f, 1.45f),
                            )
                        }
                    }
                    updated[mode] = base
                }
            next = next.copy(panelPlacementsPortrait = updated)
            appliedParts.add("portrait layouts")
        }

        require(appliedParts.isNotEmpty()) { "Backup contained no recognized sections." }

        BackupImportResult(
            settings = next,
            scope = scope,
            exportedAt = envelope.optString("exportedAt", "unknown"),
            summary = "Restored ${appliedParts.joinToString(" & ")}",
        )
    }

    /**
     * Compacts a backup JSON into a `rc://backup/<base64url>` QR-friendly URL using GZIP.
     * Returns null if even compressed payload exceeds safe single-QR capacity.
     */
    fun encodeQrBackupUrl(settings: RcSettings, scope: BackupScope): String? {
        val compactJson = exportJson(settings, scope, pretty = false)
        val gz = gzipBytes(compactJson.toByteArray(Charsets.UTF_8))
        val encoded = base64UrlEncode(gz)
        val url = "$QR_SCHEME_PREFIX$encoded"
        return if (url.length <= MAX_QR_URL_CHARS) url else null
    }

    fun decodeQrOrRawBackup(raw: String): Result<String> = runCatching {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(QR_SCHEME_PREFIX, ignoreCase = true)) {
            return@runCatching trimmed
        }
        val b64 = trimmed.substring(QR_SCHEME_PREFIX.length).trim()
        require(b64.isNotEmpty()) { "Empty RC backup QR payload." }
        val compressed = base64UrlDecode(b64)
        require(compressed.size <= MAX_IMPORT_BYTES) { "QR backup payload too large." }
        val decompressed = gunzipBytesWithLimit(compressed, MAX_IMPORT_BYTES)
        String(decompressed, Charsets.UTF_8)
    }

    fun suggestedFileName(scope: BackupScope): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "rc-${scope.id}-$stamp.json"
    }

    fun writeTextToUri(context: Context, uri: Uri, text: String): Result<Unit> = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: throw IllegalStateException("Could not open destination file.")
    }

    fun readTextFromUri(context: Context, uri: Uri): Result<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                total += n
                require(total <= MAX_IMPORT_BYTES) { "Selected file exceeds 1 MiB safety limit." }
                buf.write(chunk, 0, n)
            }
            buf.toString(Charsets.UTF_8.name())
        } ?: throw IllegalStateException("Could not read selected file.")
    }

    fun shareBackupFile(context: Context, scope: BackupScope, jsonContent: String): Result<Unit> = runCatching {
        val dir = File(context.cacheDir, SHARE_DIR_NAME).apply { mkdirs() }
        // Clean previous backup files so cache stays tidy
        dir.listFiles { f -> f.name.startsWith("rc-") && f.name.endsWith(".json") }
            ?.forEach { it.delete() }
        val file = File(dir, suggestedFileName(scope))
        file.writeText(jsonContent, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "RC ${scope.label}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${scope.label}"))
    }

    fun copyInstalledApkToUri(context: Context, destUri: Uri): Result<Long> = runCatching {
        val sourceApk = File(context.applicationInfo.sourceDir)
        require(sourceApk.exists() && sourceApk.canRead()) {
            "Installed APK is not readable on this device."
        }
        var bytes = 0L
        sourceApk.inputStream().use { input ->
            context.contentResolver.openOutputStream(destUri)?.use { output ->
                bytes = input.copyTo(output, bufferSize = 64 * 1024)
                output.flush()
            } ?: throw IllegalStateException("Could not open destination for APK.")
        }
        bytes
    }

    fun shareInstalledApk(context: Context): Result<Unit> = runCatching {
        val sourceApk = File(context.applicationInfo.sourceDir)
        require(sourceApk.exists() && sourceApk.canRead()) {
            "Installed APK is not readable on this device."
        }
        val dir = File(context.cacheDir, SHARE_DIR_NAME).apply { mkdirs() }
        val outFile = File(dir, apkFileName(context))
        sourceApk.inputStream().use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "RC Universal Remote (arm64-v8a)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share RC App APK"))
    }

    fun apkFileName(context: Context): String {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "1.0" }
        return "RC-v${versionName}-arm64-v8a.apk"
    }

    private fun sanitizeHost(raw: String): String {
        return raw.trim()
            .filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' || it == '[' || it == ']' }
            .take(128)
    }

    private fun round4(v: Float): Double = Math.round(v.toDouble() * 10000.0) / 10000.0

    private fun isoNowUtc(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    private fun gzipBytes(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }

    private fun gunzipBytesWithLimit(input: ByteArray, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        GZIPInputStream(input.inputStream()).use { gz ->
            while (true) {
                val n = gz.read(buf)
                if (n < 0) break
                total += n
                require(total <= maxBytes) { "Decompressed backup exceeds 1 MiB safety limit." }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun base64UrlEncode(bytes: ByteArray): String =
        Base64Codec.encodeUrlNoPadding(bytes)

    private fun base64UrlDecode(text: String): ByteArray =
        Base64Codec.decodeUrl(text)
}
