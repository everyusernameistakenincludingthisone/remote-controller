package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.FullscreenInputMode
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.PanelElementId
import com.example.model.PreferredMediaPlayer
import com.example.model.RcSettings
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.defaultAllGamepadPlacements
import com.example.model.defaultAllPanelPlacements
import com.example.model.defaultAllPortraitGamepadPlacements
import com.example.model.defaultAllPortraitPanelPlacements
import com.example.model.defaultPanelPlacements
import com.example.model.defaultPlacementsForStyle
import com.example.model.defaultPortraitPanelPlacements
import com.example.model.defaultPortraitPlacementsForStyle
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.rcDataStore: DataStore<Preferences> by preferencesDataStore(name = "rc_settings")

class RcPreferencesRepository(private val context: Context) {

    private object Keys {
        val ACCENT = stringPreferencesKey("accent_palette")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val TARGET_PROFILE = stringPreferencesKey("target_profile")
        val REMOTE_LAYOUT = stringPreferencesKey("remote_layout")
        val GAMEPAD_LAYOUT = stringPreferencesKey("gamepad_layout")
        val HAPTICS = booleanPreferencesKey("haptics_enabled")
        val SENSITIVITY = floatPreferencesKey("pointer_sensitivity")
        val DEADZONE = floatPreferencesKey("stick_deadzone")
        val POLLING_HZ = intPreferencesKey("polling_rate_hz")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val LAST_HOST_IP = stringPreferencesKey("last_host_ip")
        val LAST_HOST_PORT = intPreferencesKey("last_host_port")
        val LAST_FCAST_HOST = stringPreferencesKey("last_fcast_host")
        val LAST_DRONE_HOST = stringPreferencesKey("last_drone_host")
        val LAST_DRONE_PORT = intPreferencesKey("last_drone_port")
        val ONBOARDING_COMPLETE = booleanPreferencesKey("onboarding_complete")
        val I2P_ONLY_MODE = booleanPreferencesKey("i2p_only_mode")
        val BATTERY_SAVER = booleanPreferencesKey("battery_saver")
        val KILL_GUARD_NOTIF = booleanPreferencesKey("kill_guard_notification")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val APP_LOCK_BIOMETRIC = booleanPreferencesKey("app_lock_biometric")
        val APP_LOCK_TIMEOUT_SEC = intPreferencesKey("app_lock_timeout_sec")
        val APP_LOCK_PIN_HASH = stringPreferencesKey("app_lock_pin_hash")
        val APP_LOCK_PIN_SALT = stringPreferencesKey("app_lock_pin_salt")
        val I2CP_HOST = stringPreferencesKey("i2cp_host")
        val I2CP_PORT = intPreferencesKey("i2cp_port")
        val I2P_PROXY_HOST = stringPreferencesKey("i2p_proxy_host")
        val I2P_PROXY_PORT = intPreferencesKey("i2p_proxy_port")
        val GAMEPAD_PLACEMENTS_V2 = stringPreferencesKey("gamepad_placements_by_style_v3")
        val PANEL_PLACEMENTS_V1 = stringPreferencesKey("panel_placements_by_mode_v2")
        val GAMEPAD_PLACEMENTS_PORTRAIT_V1 = stringPreferencesKey("gamepad_placements_portrait_v2")
        val PANEL_PLACEMENTS_PORTRAIT_V1 = stringPreferencesKey("panel_placements_portrait_v2")
        val PREFERRED_MEDIA_PLAYER = stringPreferencesKey("preferred_media_player")
    }

    val settingsFlow: Flow<RcSettings> = context.rcDataStore.data.map { prefs ->
        RcSettings(
            accentPalette = prefs[Keys.ACCENT]?.let { runCatching { AccentPalette.valueOf(it) }.getOrNull() }
                ?: AccentPalette.CYAN,
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.DARK,
            targetProfile = prefs[Keys.TARGET_PROFILE]?.let { runCatching { TargetProfile.valueOf(it) }.getOrNull() }
                ?: TargetProfile.TV,
            remoteLayoutStyle = prefs[Keys.REMOTE_LAYOUT]?.let { runCatching { RemoteLayoutStyle.valueOf(it) }.getOrNull() }
                ?: RemoteLayoutStyle.SWIPE_TOUCHPAD,
            preferredMediaPlayer = prefs[Keys.PREFERRED_MEDIA_PLAYER]?.let { runCatching { PreferredMediaPlayer.valueOf(it) }.getOrNull() }
                ?: PreferredMediaPlayer.MPV_BUILT_IN,
            gamepadLayoutStyle = prefs[Keys.GAMEPAD_LAYOUT]?.let { runCatching { GamepadLayoutStyle.valueOf(it) }.getOrNull() }
                ?: GamepadLayoutStyle.STANDARD,
            hapticsEnabled = prefs[Keys.HAPTICS] ?: true,
            pointerSensitivity = prefs[Keys.SENSITIVITY] ?: 1.6f,
            stickDeadzone = prefs[Keys.DEADZONE] ?: 0.08f,
            pollingRateHz = prefs[Keys.POLLING_HZ] ?: 60,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            lastHostIp = prefs[Keys.LAST_HOST_IP] ?: "",
            lastHostPort = prefs[Keys.LAST_HOST_PORT] ?: 8765,
            lastFCastHost = prefs[Keys.LAST_FCAST_HOST] ?: "",
            lastDroneHost = prefs[Keys.LAST_DRONE_HOST] ?: "192.168.4.1",
            lastDronePort = prefs[Keys.LAST_DRONE_PORT] ?: 14550,
            onboardingComplete = prefs[Keys.ONBOARDING_COMPLETE] ?: false,
            i2pOnlyMode = prefs[Keys.I2P_ONLY_MODE] ?: false,
            batterySaver = prefs[Keys.BATTERY_SAVER] ?: false,
            killGuardNotification = prefs[Keys.KILL_GUARD_NOTIF] ?: false,
            appLockEnabled = prefs[Keys.APP_LOCK_ENABLED] ?: false,
            appLockBiometric = prefs[Keys.APP_LOCK_BIOMETRIC] ?: true,
            appLockTimeoutSec = prefs[Keys.APP_LOCK_TIMEOUT_SEC] ?: 60,
            i2cpHost = prefs[Keys.I2CP_HOST] ?: "127.0.0.1",
            i2cpPort = prefs[Keys.I2CP_PORT] ?: 7654,
            i2pProxyHost = prefs[Keys.I2P_PROXY_HOST] ?: "127.0.0.1",
            i2pProxyPort = prefs[Keys.I2P_PROXY_PORT] ?: 4444,
            gamepadPlacementsByStyle = decodePlacementsByStyle(prefs[Keys.GAMEPAD_PLACEMENTS_V2], portrait = false),
            panelPlacementsByMode = decodePanelPlacements(prefs[Keys.PANEL_PLACEMENTS_V1], portrait = false),
            gamepadPlacementsPortrait = decodePlacementsByStyle(prefs[Keys.GAMEPAD_PLACEMENTS_PORTRAIT_V1], portrait = true),
            panelPlacementsPortrait = decodePanelPlacements(prefs[Keys.PANEL_PLACEMENTS_PORTRAIT_V1], portrait = true),
        )
    }

    val pinCredentialFlow: Flow<Pair<String, String>?> = context.rcDataStore.data.map { prefs ->
        val hash = prefs[Keys.APP_LOCK_PIN_HASH]
        val salt = prefs[Keys.APP_LOCK_PIN_SALT]
        if (!hash.isNullOrBlank() && !salt.isNullOrBlank()) hash to salt else null
    }

    suspend fun setAccentPalette(palette: AccentPalette) {
        context.rcDataStore.edit { it[Keys.ACCENT] = palette.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.rcDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setTargetProfile(profile: TargetProfile) {
        context.rcDataStore.edit { it[Keys.TARGET_PROFILE] = profile.name }
    }

    suspend fun setRemoteLayoutStyle(style: RemoteLayoutStyle) {
        context.rcDataStore.edit { it[Keys.REMOTE_LAYOUT] = style.name }
    }

    suspend fun setPreferredMediaPlayer(player: PreferredMediaPlayer) {
        context.rcDataStore.edit { it[Keys.PREFERRED_MEDIA_PLAYER] = player.name }
    }

    suspend fun setGamepadLayoutStyle(style: GamepadLayoutStyle) {
        context.rcDataStore.edit { it[Keys.GAMEPAD_LAYOUT] = style.name }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.HAPTICS] = enabled }
    }

    suspend fun setPointerSensitivity(value: Float) {
        context.rcDataStore.edit { it[Keys.SENSITIVITY] = value.coerceIn(0.4f, 4.0f) }
    }

    suspend fun setStickDeadzone(value: Float) {
        context.rcDataStore.edit { it[Keys.DEADZONE] = value.coerceIn(0.0f, 0.30f) }
    }

    suspend fun setPollingRateHz(hz: Int) {
        context.rcDataStore.edit { it[Keys.POLLING_HZ] = hz }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setLastHost(ip: String, port: Int) {
        context.rcDataStore.edit {
            it[Keys.LAST_HOST_IP] = ip.trim()
            it[Keys.LAST_HOST_PORT] = port
        }
    }

    suspend fun setLastFCastHost(host: String) {
        context.rcDataStore.edit { it[Keys.LAST_FCAST_HOST] = host.trim() }
    }

    suspend fun setLastDroneEndpoint(host: String, port: Int) {
        context.rcDataStore.edit {
            it[Keys.LAST_DRONE_HOST] = host.trim().take(128)
            it[Keys.LAST_DRONE_PORT] = port.coerceIn(1, 65535)
        }
    }

    suspend fun setOnboardingComplete(complete: Boolean) {
        context.rcDataStore.edit { it[Keys.ONBOARDING_COMPLETE] = complete }
    }

    suspend fun setI2pOnlyMode(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.I2P_ONLY_MODE] = enabled }
    }

    suspend fun setBatterySaver(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.BATTERY_SAVER] = enabled }
    }

    suspend fun setKillGuardNotification(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.KILL_GUARD_NOTIF] = enabled }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockBiometric(enabled: Boolean) {
        context.rcDataStore.edit { it[Keys.APP_LOCK_BIOMETRIC] = enabled }
    }

    suspend fun setAppLockTimeoutSec(seconds: Int) {
        context.rcDataStore.edit { it[Keys.APP_LOCK_TIMEOUT_SEC] = seconds }
    }

    suspend fun setAppLockPinCredential(hashHex: String, saltBase64: String) {
        context.rcDataStore.edit {
            it[Keys.APP_LOCK_PIN_HASH] = hashHex
            it[Keys.APP_LOCK_PIN_SALT] = saltBase64
        }
    }

    suspend fun clearAppLockPin() {
        context.rcDataStore.edit {
            it.remove(Keys.APP_LOCK_PIN_HASH)
            it.remove(Keys.APP_LOCK_PIN_SALT)
            it[Keys.APP_LOCK_ENABLED] = false
        }
    }

    suspend fun setI2pEndpoints(i2cpHost: String, i2cpPort: Int, proxyHost: String, proxyPort: Int) {
        context.rcDataStore.edit {
            it[Keys.I2CP_HOST] = i2cpHost.trim().take(128).ifBlank { "127.0.0.1" }
            it[Keys.I2CP_PORT] = i2cpPort.coerceIn(1, 65535)
            it[Keys.I2P_PROXY_HOST] = proxyHost.trim().take(128).ifBlank { "127.0.0.1" }
            it[Keys.I2P_PROXY_PORT] = proxyPort.coerceIn(1, 65535)
        }
    }

    suspend fun applySettingsSnapshot(s: RcSettings) {
        val placementsJson = encodePlacementsByStyle(s.gamepadPlacementsByStyle)
        val panelJson = encodePanelPlacements(s.panelPlacementsByMode)
        val placementsPortraitJson = encodePlacementsByStyle(s.gamepadPlacementsPortrait)
        val panelPortraitJson = encodePanelPlacements(s.panelPlacementsPortrait)
        context.rcDataStore.edit {
            it[Keys.ACCENT] = s.accentPalette.name
            it[Keys.THEME_MODE] = s.themeMode.name
            it[Keys.TARGET_PROFILE] = s.targetProfile.name
            it[Keys.REMOTE_LAYOUT] = s.remoteLayoutStyle.name
            it[Keys.PREFERRED_MEDIA_PLAYER] = s.preferredMediaPlayer.name
            it[Keys.GAMEPAD_LAYOUT] = s.gamepadLayoutStyle.name
            it[Keys.HAPTICS] = s.hapticsEnabled
            it[Keys.SENSITIVITY] = s.pointerSensitivity.coerceIn(0.4f, 4.0f)
            it[Keys.DEADZONE] = s.stickDeadzone.coerceIn(0.0f, 0.30f)
            it[Keys.POLLING_HZ] = s.pollingRateHz
            it[Keys.KEEP_SCREEN_ON] = s.keepScreenOn
            it[Keys.LAST_HOST_IP] = s.lastHostIp.trim().take(128)
            it[Keys.LAST_HOST_PORT] = s.lastHostPort.coerceIn(1, 65535)
            it[Keys.LAST_FCAST_HOST] = s.lastFCastHost.trim().take(128)
            it[Keys.LAST_DRONE_HOST] = s.lastDroneHost.trim().take(128)
            it[Keys.LAST_DRONE_PORT] = s.lastDronePort.coerceIn(1, 65535)
            it[Keys.I2P_ONLY_MODE] = s.i2pOnlyMode
            it[Keys.BATTERY_SAVER] = s.batterySaver
            it[Keys.KILL_GUARD_NOTIF] = s.killGuardNotification
            it[Keys.APP_LOCK_TIMEOUT_SEC] = s.appLockTimeoutSec
            it[Keys.I2CP_HOST] = s.i2cpHost.trim().take(128).ifBlank { "127.0.0.1" }
            it[Keys.I2CP_PORT] = s.i2cpPort.coerceIn(1, 65535)
            it[Keys.I2P_PROXY_HOST] = s.i2pProxyHost.trim().take(128).ifBlank { "127.0.0.1" }
            it[Keys.I2P_PROXY_PORT] = s.i2pProxyPort.coerceIn(1, 65535)
            it[Keys.GAMEPAD_PLACEMENTS_V2] = placementsJson
            it[Keys.PANEL_PLACEMENTS_V1] = panelJson
            it[Keys.GAMEPAD_PLACEMENTS_PORTRAIT_V1] = placementsPortraitJson
            it[Keys.PANEL_PLACEMENTS_PORTRAIT_V1] = panelPortraitJson
        }
    }

    suspend fun setGamepadPlacementsByStyle(
        all: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>>,
        portrait: Boolean = false,
    ) {
        val encoded = encodePlacementsByStyle(all)
        context.rcDataStore.edit {
            it[if (portrait) Keys.GAMEPAD_PLACEMENTS_PORTRAIT_V1 else Keys.GAMEPAD_PLACEMENTS_V2] = encoded
        }
    }

    suspend fun setPanelPlacementsByMode(
        all: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>>,
        portrait: Boolean = false,
    ) {
        val encoded = encodePanelPlacements(all)
        context.rcDataStore.edit {
            it[if (portrait) Keys.PANEL_PLACEMENTS_PORTRAIT_V1 else Keys.PANEL_PLACEMENTS_V1] = encoded
        }
    }

    private fun encodePlacementsByStyle(
        all: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>>
    ): String {
        val root = JSONObject()
        all.forEach { (style, map) ->
            val styleObj = JSONObject()
            map.forEach { (id, p) ->
                styleObj.put(
                    id.name,
                    JSONObject()
                        .put("x", p.xFraction.toDouble())
                        .put("y", p.yFraction.toDouble())
                        .put("s", p.scale.toDouble()),
                )
            }
            root.put(style.name, styleObj)
        }
        return root.toString()
    }

    private fun decodePlacementsByStyle(
        raw: String?,
        portrait: Boolean,
    ): Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> {
        val result = (if (portrait) defaultAllPortraitGamepadPlacements() else defaultAllGamepadPlacements()).toMutableMap()
        if (raw.isNullOrBlank()) return result
        runCatching {
            val root = JSONObject(raw)
            GamepadLayoutStyle.entries.forEach { style ->
                val styleObj = root.optJSONObject(style.name) ?: return@forEach
                val defaults = (if (portrait) defaultPortraitPlacementsForStyle(style) else defaultPlacementsForStyle(style)).toMutableMap()
                defaults.keys.toList().forEach { id ->
                    val item = styleObj.optJSONObject(id.name) ?: return@forEach
                    val def = defaults[id] ?: return@forEach
                    defaults[id] = GamepadElementPlacement(
                        xFraction = item.optDouble("x", def.xFraction.toDouble()).toFloat().coerceIn(0.06f, 0.94f),
                        yFraction = item.optDouble("y", def.yFraction.toDouble()).toFloat().coerceIn(0.08f, 0.92f),
                        scale = item.optDouble("s", def.scale.toDouble()).toFloat().coerceIn(0.70f, 1.45f),
                    )
                }
                result[style] = defaults
            }
        }
        return result
    }

    private fun encodePanelPlacements(
        all: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>>
    ): String {
        val root = JSONObject()
        all.forEach { (mode, map) ->
            val modeObj = JSONObject()
            map.forEach { (id, p) ->
                modeObj.put(
                    id.name,
                    JSONObject()
                        .put("x", p.xFraction.toDouble())
                        .put("y", p.yFraction.toDouble())
                        .put("s", p.scale.toDouble()),
                )
            }
            root.put(mode.name, modeObj)
        }
        return root.toString()
    }

    private fun decodePanelPlacements(
        raw: String?,
        portrait: Boolean,
    ): Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> {
        val result = (if (portrait) defaultAllPortraitPanelPlacements() else defaultAllPanelPlacements()).toMutableMap()
        if (raw.isNullOrBlank()) return result
        runCatching {
            val root = JSONObject(raw)
            FullscreenInputMode.entries
                .filter { it != FullscreenInputMode.GAMEPAD && it != FullscreenInputMode.REMOTE_DESKTOP }
                .forEach { mode ->
                    val modeObj = root.optJSONObject(mode.name) ?: return@forEach
                    val defaults = (if (portrait) defaultPortraitPanelPlacements(mode) else defaultPanelPlacements(mode)).toMutableMap()
                    defaults.keys.toList().forEach { id ->
                        val item = modeObj.optJSONObject(id.name) ?: return@forEach
                        val def = defaults[id] ?: return@forEach
                        defaults[id] = GamepadElementPlacement(
                            xFraction = item.optDouble("x", def.xFraction.toDouble()).toFloat().coerceIn(0.06f, 0.94f),
                            yFraction = item.optDouble("y", def.yFraction.toDouble()).toFloat().coerceIn(0.08f, 0.92f),
                            scale = item.optDouble("s", def.scale.toDouble()).toFloat().coerceIn(0.70f, 1.45f),
                        )
                    }
                    result[mode] = defaults
                }
        }
        return result
    }
}
