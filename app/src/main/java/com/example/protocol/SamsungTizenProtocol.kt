package com.example.protocol

import com.example.model.RemoteAction
import com.example.util.Base64Codec
import org.json.JSONObject

/**
 * Pure-Kotlin protocol codec for **Samsung Tizen Smart TV Remote Control WebSocket API**.
 *
 * Transport: `wss://<TV_IP>:8002/api/v2/channels/samsung.remote.control?name=<Base64>&token=<token>`
 * (Legacy Tizen 2014–2015 models may listen on `ws://<TV_IP>:8001`.)
 */
object SamsungTizenProtocol {

    const val PORT_SECURE = 8002
    const val PORT_LEGACY = 8001
    private const val CHANNEL_PATH = "/api/v2/channels/samsung.remote.control"

    sealed interface ServerEvent {
        data class Connected(val token: String?) : ServerEvent
        data object Unauthorized : ServerEvent
        data class Error(val message: String) : ServerEvent
        data object Ignored : ServerEvent
    }

    /**
     * Builds the Samsung Smart TV Remote Control WebSocket URL using RFC 4648 Base64 (API 24+ safe).
     */
    fun buildSocketUrl(
        host: String,
        appName: String = "RC",
        token: String? = null,
        secure: Boolean = true,
        port: Int = if (secure) PORT_SECURE else PORT_LEGACY,
    ): String {
        val cleanHost = host.trim().let {
            if (it.contains(':') && !it.startsWith("[")) "[$it]" else it
        }
        val safePort = port.coerceIn(1, 65535)
        val scheme = if (secure) "wss" else "ws"
        val encodedName = Base64Codec.encode(appName.toByteArray(Charsets.UTF_8))
            .replace("+", "%2B")
            .replace("/", "%2F")
            .replace("=", "%3D")
        val tokenPart = token?.trim()?.takeIf { it.isNotEmpty() }?.let { t ->
            val safeToken = t.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            if (safeToken.isNotEmpty()) "&token=$safeToken" else ""
        }.orEmpty()
        return "$scheme://$cleanHost:$safePort$CHANNEL_PATH?name=$encodedName$tokenPart"
    }

    /** Encodes a single remote key click frame for Samsung Tizen TVs. */
    fun encodeKeyCommand(keyCode: String): String {
        val params = JSONObject()
            .put("Cmd", "Click")
            .put("DataOfCode", keyCode)
            .put("Option", "false")
            .put("TypeOfRemote", "SendRemoteKey")
        return JSONObject()
            .put("method", "ms.remote.control")
            .put("params", params)
            .toString()
    }

    /** Encodes text input for Samsung TV on-screen input fields (Base64 payload). */
    fun encodeTextInput(text: String): String {
        val b64 = Base64Codec.encode(text.toByteArray(Charsets.UTF_8))
        val params = JSONObject()
            .put("Cmd", b64)
            .put("DataOfCode", "base64")
            .put("TypeOfRemote", "SendInputString")
        return JSONObject()
            .put("method", "ms.remote.control")
            .put("params", params)
            .toString()
    }

    /** Maps an RC [RemoteAction] to the Samsung Tizen `KEY_*` code. */
    fun remoteActionToKeyCode(action: RemoteAction): String? = when (action) {
        RemoteAction.POWER -> "KEY_POWER"
        RemoteAction.UP -> "KEY_UP"
        RemoteAction.DOWN -> "KEY_DOWN"
        RemoteAction.LEFT -> "KEY_LEFT"
        RemoteAction.RIGHT -> "KEY_RIGHT"
        RemoteAction.OK -> "KEY_ENTER"
        RemoteAction.BACK -> "KEY_RETURN"
        RemoteAction.HOME -> "KEY_HOME"
        RemoteAction.MENU -> "KEY_MENU"
        RemoteAction.SETTINGS -> "KEY_TOOLS"
        RemoteAction.INFO -> "KEY_INFO"
        RemoteAction.SEARCH -> "KEY_SEARCH"
        RemoteAction.VOICE -> null
        RemoteAction.SOURCE -> "KEY_SOURCE"
        RemoteAction.VOLUME_UP -> "KEY_VOLUP"
        RemoteAction.VOLUME_DOWN -> "KEY_VOLDOWN"
        RemoteAction.MUTE -> "KEY_MUTE"
        RemoteAction.CHANNEL_UP -> "KEY_CHUP"
        RemoteAction.CHANNEL_DOWN -> "KEY_CHDOWN"
        RemoteAction.PLAY_PAUSE -> "KEY_PLAY"
        RemoteAction.STOP -> "KEY_STOP"
        RemoteAction.NEXT -> "KEY_FF"
        RemoteAction.PREVIOUS -> "KEY_REWIND"
        RemoteAction.FAST_FORWARD -> "KEY_FF"
        RemoteAction.REWIND -> "KEY_REWIND"
        RemoteAction.NUM_0 -> "KEY_0"
        RemoteAction.NUM_1 -> "KEY_1"
        RemoteAction.NUM_2 -> "KEY_2"
        RemoteAction.NUM_3 -> "KEY_3"
        RemoteAction.NUM_4 -> "KEY_4"
        RemoteAction.NUM_5 -> "KEY_5"
        RemoteAction.NUM_6 -> "KEY_6"
        RemoteAction.NUM_7 -> "KEY_7"
        RemoteAction.NUM_8 -> "KEY_8"
        RemoteAction.NUM_9 -> "KEY_9"
        RemoteAction.RED -> "KEY_RED"
        RemoteAction.GREEN -> "KEY_GREEN"
        RemoteAction.YELLOW -> "KEY_YELLOW"
        RemoteAction.BLUE -> "KEY_BLUE"
    }

    /** Parses an incoming JSON event pushed by the Samsung TV WebSocket endpoint. */
    fun parseServerEvent(rawJson: String): ServerEvent {
        return runCatching {
            val obj = JSONObject(rawJson)
            when (obj.optString("event")) {
                "ms.channel.connect" -> {
                    val token = obj.optJSONObject("data")?.optString("token")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ServerEvent.Connected(token)
                }
                "ms.channel.unauthorized" -> ServerEvent.Unauthorized
                "ms.error" -> {
                    val msg = obj.optJSONObject("data")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: "Samsung TV returned an error"
                    ServerEvent.Error(msg)
                }
                else -> ServerEvent.Ignored
            }
        }.getOrElse { ServerEvent.Ignored }
    }
}
