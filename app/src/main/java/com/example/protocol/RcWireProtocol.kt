package com.example.protocol

import com.example.model.GamepadState
import com.example.model.RemoteAction
import org.json.JSONArray
import org.json.JSONObject

/**
 * Open, human-readable `rc.v1` JSON wire protocol aligned with W3C Gamepad, Pointer Lock 2.0,
 * and UI Events KeyboardEvent specifications.
 * Used over Wi-Fi/Hotspot (WebSocket/UDP), Wi-Fi Direct, Wi-Fi Aware, and Android-to-Android Receiver Mode.
 */
object RcWireProtocol {
    const val VERSION = 1
    const val DEFAULT_PORT = 8765
    const val UDP_PORT = 8766
    const val SERVICE_TYPE_NSD = "_rc._tcp."
    const val ATV_SERVICE_TYPE_NSD = "_androidtvremote2._tcp."
    const val WIFI_AWARE_SERVICE_NAME = "rc_input_v1"

    fun encodeRemoteAction(action: RemoteAction, state: String = "tap", modifiers: Int = 0): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "remote")
            .put("name", action.name)
            .put("label", action.label)
            .put("state", state)
            .put("atv", action.atvKeyCode)
            .put("consumer", action.consumerBit)
            .put("hid", action.keyboardHidUsage.toInt() and 0xFF)
            .put("code", action.w3cCode)
            .put("key", action.w3cKey)
            .put("mod", modifiers)
            .put("ctrlKey", (modifiers and (HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_RCTRL)) != 0)
            .put("shiftKey", (modifiers and (HidDescriptors.MOD_LSHIFT or HidDescriptors.MOD_RSHIFT)) != 0)
            .put("altKey", (modifiers and (HidDescriptors.MOD_LALT or HidDescriptors.MOD_RALT)) != 0)
            .put("metaKey", (modifiers and (HidDescriptors.MOD_LGUI or HidDescriptors.MOD_RGUI)) != 0)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeKeyEvent(code: String, key: String, down: Boolean, modifiers: Int): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "key")
            .put("state", if (down) "down" else "up")
            .put("code", code)
            .put("key", key)
            .put("hid", HidDescriptors.w3cCodeToHidUsage(code).toInt() and 0xFF)
            .put("mod", modifiers)
            .put("ctrlKey", (modifiers and (HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_RCTRL)) != 0)
            .put("shiftKey", (modifiers and (HidDescriptors.MOD_LSHIFT or HidDescriptors.MOD_RSHIFT)) != 0)
            .put("altKey", (modifiers and (HidDescriptors.MOD_LALT or HidDescriptors.MOD_RALT)) != 0)
            .put("metaKey", (modifiers and (HidDescriptors.MOD_LGUI or HidDescriptors.MOD_RGUI)) != 0)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeText(text: String): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "text")
            .put("text", text)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeMouseMove(dx: Int, dy: Int, wheelX: Int = 0, wheelY: Int = 0): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "mouse_move")
            .put("movementX", dx)
            .put("movementY", dy)
            .put("wheelX", wheelX)
            .put("wheelY", wheelY)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeMouseButton(button: Int, down: Boolean): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "mouse_btn")
            .put("button", button.coerceIn(0, 4)) // 0=left, 1=middle, 2=right (W3C MouseEvent.button)
            .put("state", if (down) "down" else "up")
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeGamepad(state: GamepadState): String {
        val lt = state.leftTrigger.coerceIn(0f, 1f)
        val rt = state.rightTrigger.coerceIn(0f, 1f)
        val buttons = JSONArray()
        for (i in 0..16) {
            val pressed = when (i) {
                0 -> (state.buttons and GamepadState.BTN_A) != 0
                1 -> (state.buttons and GamepadState.BTN_B) != 0
                2 -> (state.buttons and GamepadState.BTN_X) != 0
                3 -> (state.buttons and GamepadState.BTN_Y) != 0
                4 -> (state.buttons and GamepadState.BTN_LB) != 0
                5 -> (state.buttons and GamepadState.BTN_RB) != 0
                6 -> lt > 0.1f || (state.buttons and GamepadState.BTN_LT) != 0
                7 -> rt > 0.1f || (state.buttons and GamepadState.BTN_RT) != 0
                8 -> (state.buttons and GamepadState.BTN_VIEW) != 0
                9 -> (state.buttons and GamepadState.BTN_MENU) != 0
                10 -> (state.buttons and GamepadState.BTN_L3) != 0
                11 -> (state.buttons and GamepadState.BTN_R3) != 0
                12 -> state.hat in listOf(0, 1, 7)
                13 -> state.hat in listOf(3, 4, 5)
                14 -> state.hat in listOf(5, 6, 7)
                15 -> state.hat in listOf(1, 2, 3)
                16 -> (state.buttons and GamepadState.BTN_GUIDE) != 0
                else -> false
            }
            val value = when (i) {
                6 -> lt.toDouble()
                7 -> rt.toDouble()
                else -> if (pressed) 1.0 else 0.0
            }
            buttons.put(JSONObject().put("pressed", pressed).put("value", value))
        }
        val axes = JSONArray()
            .put(state.leftX.coerceIn(-1f, 1f).toDouble())
            .put(state.leftY.coerceIn(-1f, 1f).toDouble())
            .put(state.rightX.coerceIn(-1f, 1f).toDouble())
            .put(state.rightY.coerceIn(-1f, 1f).toDouble())
        return JSONObject()
            .put("v", VERSION)
            .put("t", "gamepad")
            .put("mapping", "standard")
            .put("hat", state.hat.coerceIn(0, 8))
            .put("buttons", buttons)
            .put("axes", axes)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun encodeAppLink(uri: String): String {
        return JSONObject()
            .put("v", VERSION)
            .put("t", "app_link")
            .put("uri", uri)
            .put("ts", System.currentTimeMillis())
            .toString()
    }

    fun summarize(raw: String): String {
        return runCatching {
            val obj = JSONObject(raw)
            when (obj.optString("t")) {
                "remote" -> "Remote ${obj.optString("label")} (${obj.optString("code")})"
                "key" -> "Key ${obj.optString("state").uppercase()} ${obj.optString("code")}"
                "text" -> "Text \"${obj.optString("text").take(28)}\""
                "mouse_move" -> "Mouse dX=${obj.optInt("movementX")} dY=${obj.optInt("movementY")} W=${obj.optInt("wheelY")}"
                "mouse_btn" -> "Mouse Btn${obj.optInt("button")} ${obj.optString("state")}"
                "gamepad" -> {
                    val axes = obj.optJSONArray("axes")
                    val lx = axes?.optDouble(0, 0.0) ?: 0.0
                    val ly = axes?.optDouble(1, 0.0) ?: 0.0
                    "Gamepad L(${"%.2f".format(lx)}, ${"%.2f".format(ly)}) hat=${obj.optInt("hat")}"
                }
                "app_link" -> "Launch ${obj.optString("uri")}"
                else -> raw.take(48)
            }
        }.getOrElse { raw.take(48) }
    }
}
