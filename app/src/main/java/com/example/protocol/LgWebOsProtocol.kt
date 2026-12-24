package com.example.protocol

import com.example.model.RemoteAction
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Pure-Kotlin protocol codec for **LG webOS Smart TV SSAP (Simple Service Access Protocol)**.
 *
 * Transport:
 * - Main control WebSocket: `wss://<tv-ip>:3001` (newer firmware) or `ws://<tv-ip>:3000` (older firmware)
 * - Pointer/button input socket: URI returned by `ssap://com.webos.service.networkinput/getPointerInputSocket`,
 *   validated strictly to match the connected TV host and `ws`/`wss` scheme before connecting.
 */
object LgWebOsProtocol {

    const val PORT_SECURE = 3001
    const val PORT_LEGACY = 3000
    const val REQ_POINTER_SOCKET = "req_pointer_socket"
    const val REQ_REGISTER = "register_0"

    private val REGISTER_PERMISSIONS = listOf(
        "LAUNCH",
        "LAUNCH_WEBAPP",
        "APP_TO_APP",
        "CLOSE",
        "TEST_OPEN",
        "TEST_PROTECTED",
        "CONTROL_AUDIO",
        "CONTROL_DISPLAY",
        "CONTROL_INPUT_JOYSTICK",
        "CONTROL_INPUT_MEDIA_RECORDING",
        "CONTROL_INPUT_MEDIA_PLAYBACK",
        "CONTROL_INPUT_TV",
        "CONTROL_POWER",
        "CONTROL_MOUSE_AND_KEYBOARD",
        "READ_INSTALLED_APPS",
        "READ_POWER_STATE",
        "READ_RUNNING_APPS",
        "READ_INPUT_DEVICE_LIST",
        "WRITE_NOTIFICATION_TOAST",
    )

    sealed interface SsapEvent {
        data class Registered(val clientKey: String?) : SsapEvent
        data class PointerSocket(val socketPath: String) : SsapEvent
        data class Prompt(val message: String) : SsapEvent
        data class Error(val message: String) : SsapEvent
        data object Ignored : SsapEvent
    }

    fun buildMainSocketUrl(host: String, secure: Boolean = true, port: Int = if (secure) PORT_SECURE else PORT_LEGACY): String {
        val cleanHost = host.trim().let {
            if (it.contains(':') && !it.startsWith("[")) "[$it]" else it
        }
        val scheme = if (secure) "wss" else "ws"
        return "$scheme://$cleanHost:${port.coerceIn(1, 65535)}"
    }

    /** Encodes the initial SSAP `register` handshake frame with optional stored `client-key`. */
    fun encodeRegister(clientKey: String? = null): String {
        val permissions = JSONArray().apply {
            REGISTER_PERMISSIONS.forEach { put(it) }
        }
        val manifest = JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.0.0")
            .put("permissions", permissions)
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest)
        clientKey?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload.put("client-key", it)
        }
        return JSONObject()
            .put("type", "register")
            .put("id", REQ_REGISTER)
            .put("payload", payload)
            .toString()
    }

    /** Requests the dedicated plain-text pointer & button input WebSocket URL. */
    fun encodeGetPointerSocketRequest(): String = JSONObject()
        .put("type", "request")
        .put("id", REQ_POINTER_SOCKET)
        .put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
        .toString()

    /** Encodes an SSAP RPC request (used for power off, text insert, volume, mute, playback). */
    fun encodeSsapRequest(id: String, uri: String, payload: JSONObject? = null): String {
        val obj = JSONObject()
            .put("type", "request")
            .put("id", id)
            .put("uri", uri)
        if (payload != null) obj.put("payload", payload)
        return obj.toString()
    }

    fun encodeInsertText(id: String, text: String, replace: Int = 0): String =
        encodeSsapRequest(
            id = id,
            uri = "ssap://com.webos.service.ime/insertText",
            payload = JSONObject().put("text", text).put("replace", replace),
        )

    fun encodeDeleteCharacters(id: String, count: Int = 1): String =
        encodeSsapRequest(
            id = id,
            uri = "ssap://com.webos.service.ime/deleteCharacters",
            payload = JSONObject().put("count", count.coerceIn(1, 32)),
        )

    /** Plain-text pointer socket commands (must terminate with `\n\n`). */
    fun encodePointerButton(name: String): String = "type:button\nname:$name\n\n"
    fun encodePointerMove(dx: Int, dy: Int, down: Boolean = false): String =
        "type:move\ndx:$dx\ndy:$dy\ndown:${if (down) 1 else 0}\n\n"
    fun encodePointerClick(): String = "type:click\n\n"
    fun encodePointerScroll(dx: Int, dy: Int): String = "type:scroll\ndx:$dx\ndy:$dy\n\n"

    /** Maps an RC [RemoteAction] to a webOS pointer socket button name. */
    fun remoteActionToButtonName(action: RemoteAction): String? = when (action) {
        RemoteAction.UP -> "UP"
        RemoteAction.DOWN -> "DOWN"
        RemoteAction.LEFT -> "LEFT"
        RemoteAction.RIGHT -> "RIGHT"
        RemoteAction.OK -> "ENTER"
        RemoteAction.BACK -> "BACK"
        RemoteAction.HOME -> "HOME"
        RemoteAction.MENU -> "MENU"
        RemoteAction.INFO -> "INFO"
        RemoteAction.VOLUME_UP -> "VOLUMEUP"
        RemoteAction.VOLUME_DOWN -> "VOLUMEDOWN"
        RemoteAction.MUTE -> "MUTE"
        RemoteAction.CHANNEL_UP -> "CHANNELUP"
        RemoteAction.CHANNEL_DOWN -> "CHANNELDOWN"
        RemoteAction.PLAY_PAUSE -> "PLAY"
        RemoteAction.STOP -> "STOP"
        RemoteAction.FAST_FORWARD -> "FASTFORWARD"
        RemoteAction.REWIND -> "REWIND"
        RemoteAction.RED -> "RED"
        RemoteAction.GREEN -> "GREEN"
        RemoteAction.YELLOW -> "YELLOW"
        RemoteAction.BLUE -> "BLUE"
        RemoteAction.NUM_0 -> "0"
        RemoteAction.NUM_1 -> "1"
        RemoteAction.NUM_2 -> "2"
        RemoteAction.NUM_3 -> "3"
        RemoteAction.NUM_4 -> "4"
        RemoteAction.NUM_5 -> "5"
        RemoteAction.NUM_6 -> "6"
        RemoteAction.NUM_7 -> "7"
        RemoteAction.NUM_8 -> "8"
        RemoteAction.NUM_9 -> "9"
        else -> null
    }

    /** Fallback SSAP URIs for actions that work directly on the main socket or require RPC. */
    fun remoteActionToSsapUri(action: RemoteAction): String? = when (action) {
        RemoteAction.POWER -> "ssap://system/turnOff"
        RemoteAction.VOLUME_UP -> "ssap://audio/volumeUp"
        RemoteAction.VOLUME_DOWN -> "ssap://audio/volumeDown"
        RemoteAction.MUTE -> "ssap://audio/setMute"
        RemoteAction.PLAY_PAUSE -> "ssap://media.controls/play"
        RemoteAction.STOP -> "ssap://media.controls/stop"
        RemoteAction.FAST_FORWARD -> "ssap://media.controls/fastForward"
        RemoteAction.REWIND -> "ssap://media.controls/rewind"
        RemoteAction.CHANNEL_UP -> "ssap://tv/channelUp"
        RemoteAction.CHANNEL_DOWN -> "ssap://tv/channelDown"
        else -> null
    }

    /**
     * Validates that the TV-supplied `socketPath` uses `ws://` or `wss://`
     * and points strictly to the same host we connected to (preventing redirect to another host).
     */
    fun validatePointerSocketUrl(socketPath: String, expectedHost: String): Boolean {
        val cleanExpected = expectedHost.trim().trim('[', ']').lowercase()
        if (cleanExpected.isEmpty()) return false
        return runCatching {
            val uri = URI(socketPath.trim())
            val scheme = uri.scheme?.lowercase() ?: return@runCatching false
            if (scheme != "ws" && scheme != "wss") return@runCatching false
            val targetHost = uri.host?.trim('[', ']')?.lowercase() ?: return@runCatching false
            targetHost == cleanExpected
        }.getOrDefault(false)
    }

    /** Parses an incoming SSAP JSON frame from the TV. */
    fun parseServerMessage(rawJson: String): SsapEvent = runCatching {
        val obj = JSONObject(rawJson)
        val type = obj.optString("type")
        val id = obj.optString("id")
        val payload = obj.optJSONObject("payload")
        when (type) {
            "registered" -> {
                val key = payload?.optString("client-key")?.trim()?.takeIf { it.isNotEmpty() }
                SsapEvent.Registered(key)
            }
            "response" -> {
                when {
                    id == REQ_REGISTER && payload?.optString("pairingType") == "PROMPT" ->
                        SsapEvent.Prompt("Accept the pairing prompt on your LG TV")
                    id == REQ_POINTER_SOCKET -> {
                        val path = payload?.optString("socketPath")?.trim().orEmpty()
                        if (path.isNotEmpty()) SsapEvent.PointerSocket(path) else SsapEvent.Ignored
                    }
                    else -> SsapEvent.Ignored
                }
            }
            "error" -> {
                val msg = obj.optString("error").ifBlank { "LG webOS TV returned an error" }
                SsapEvent.Error(msg)
            }
            else -> SsapEvent.Ignored
        }
    }.getOrElse { SsapEvent.Ignored }
}
