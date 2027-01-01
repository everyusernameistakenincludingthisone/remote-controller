package com.example.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin implementation of **RFC 6143 (The Remote Framebuffer Protocol / RFB 3.8 / VNC)**.
 * Specification: https://www.rfc-editor.org/rfc/rfc6143
 *
 * Supports:
 * - §7.1.1 ProtocolVersion handshake (`RFB 003.008\n`)
 * - §7.1.2 Security types: `1` (None) & `2` (VNC Authentication via DES with bit-reversed key bytes)
 * - §7.3.1 ClientInit (`shared-flag = 1`)
 * - §7.3.2 ServerInit parsing (framebuffer width, height, desktop name)
 * - §7.5.4 KeyEvent (type 4) with X11 keysyms
 * - §7.5.5 PointerEvent (type 5) with button mask + X/Y coordinates
 * - §7.5.6 ClientCutText (type 6) for ISO-8859-1 clipboard/text transfer
 */
object RfbProtocol {

    const val DEFAULT_PORT = 5900
    const val CLIENT_VERSION = "RFB 003.008\n"
    private val SERVER_VERSION_REGEX = Regex("""^RFB (\d{3})\.(\d{3})\n$""")

    const val SECURITY_INVALID = 0
    const val SECURITY_NONE = 1
    const val SECURITY_VNC_AUTH = 2

    const val MSG_SET_PIXEL_FORMAT: Byte = 0
    const val MSG_SET_ENCODINGS: Byte = 2
    const val MSG_FRAMEBUFFER_UPDATE_REQUEST: Byte = 3
    const val MSG_KEY_EVENT: Byte = 4
    const val MSG_POINTER_EVENT: Byte = 5
    const val MSG_CLIENT_CUT_TEXT: Byte = 6

    const val SERVER_FRAMEBUFFER_UPDATE = 0
    const val SERVER_SET_COLOUR_MAP = 1
    const val SERVER_BELL = 2
    const val SERVER_CUT_TEXT = 3

    const val ENCODING_RAW = 0
    const val MAX_FRAMEBUFFER_DIM = 4096
    const val MAX_FRAMEBUFFER_PIXELS = 3840 * 2160
    const val MAX_RECT_COUNT = 256

    const val BTN_LEFT = 1 shl 0
    const val BTN_MIDDLE = 1 shl 1
    const val BTN_RIGHT = 1 shl 2
    const val BTN_WHEEL_UP = 1 shl 3
    const val BTN_WHEEL_DOWN = 1 shl 4
    const val BTN_WHEEL_LEFT = 1 shl 5
    const val BTN_WHEEL_RIGHT = 1 shl 6

    // X11 KeySyms (RFC 6143 §7.5.4)
    const val XK_BACKSPACE = 0xFF08
    const val XK_TAB = 0xFF09
    const val XK_RETURN = 0xFF0D
    const val XK_ESCAPE = 0xFF1B
    const val XK_DELETE = 0xFFFF
    const val XK_HOME = 0xFF50
    const val XK_LEFT = 0xFF51
    const val XK_UP = 0xFF52
    const val XK_RIGHT = 0xFF53
    const val XK_DOWN = 0xFF54
    const val XK_PAGE_UP = 0xFF55
    const val XK_PAGE_DOWN = 0xFF56
    const val XK_END = 0xFF57
    const val XK_INSERT = 0xFF63
    const val XK_SHIFT_L = 0xFFE1
    const val XK_CONTROL_L = 0xFFE3
    const val XK_META_L = 0xFFE7
    const val XK_ALT_L = 0xFFE9
    const val XK_SUPER_L = 0xFFEB
    const val XK_F1 = 0xFFBE
    const val XK_AUDIO_VOL_DOWN = 0x1008FF11
    const val XK_AUDIO_MUTE = 0x1008FF12
    const val XK_AUDIO_VOL_UP = 0x1008FF13
    const val XK_AUDIO_PLAY = 0x1008FF14
    const val XK_AUDIO_STOP = 0x1008FF15
    const val XK_AUDIO_PREV = 0x1008FF16
    const val XK_AUDIO_NEXT = 0x1008FF17
    const val XK_AUDIO_REWIND = 0x1008FF3E
    const val XK_AUDIO_FWD = 0x1008FF97
    const val XK_MENU = 0xFF67
    const val XK_POWER_OFF = 0x1008FF2A

    data class ServerVersion(val major: Int, val minor: Int) {
        fun supports38(): Boolean = major > 3 || (major == 3 && minor >= 8)
        fun negotiatedHandshake(): ByteArray {
            val chosen = if (major == 3 && minor in 3..7) {
                String.format(java.util.Locale.US, "RFB 003.00%d\n", minor)
            } else {
                CLIENT_VERSION
            }
            return chosen.toByteArray(Charsets.US_ASCII)
        }
    }

    data class ServerInfo(val width: Int, val height: Int, val desktopName: String)

    /** Parses the 12-byte server ProtocolVersion string (`RFB xxx.yyy\n`). */
    fun parseServerVersion(raw12: ByteArray): ServerVersion? {
        if (raw12.size < 12) return null
        val text = String(raw12, 0, 12, Charsets.US_ASCII)
        val match = SERVER_VERSION_REGEX.find(text) ?: return null
        return ServerVersion(match.groupValues[1].toInt(), match.groupValues[2].toInt())
    }

    /**
     * Reverses the bit order inside every byte (RFC 6143 §7.2.2 VNC DES quirk).
     */
    fun reverseBits(b: Byte): Byte {
        var x = b.toInt() and 0xFF
        var r = 0
        repeat(8) {
            r = (r shl 1) or (x and 1)
            x = x ushr 1
        }
        return r.toByte()
    }

    /**
     * Encrypts the 16-byte server challenge using the first 8 bytes of [password]
     * (null-padded if shorter) with bit-reversed DES-ECB (no padding).
     */
    fun encryptVncChallenge(password: String, challenge16: ByteArray): ByteArray {
        require(challenge16.size == 16) { "VNC challenge must be 16 bytes" }
        val keyBytes = ByteArray(8)
        val rawPwd = password.toByteArray(Charsets.ISO_8859_1)
        for (i in 0 until 8) {
            keyBytes[i] = if (i < rawPwd.size) reverseBits(rawPwd[i]) else 0
        }
        val cipher = Cipher.getInstance("DES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "DES"))
        return cipher.doFinal(challenge16)
    }

    /** Encodes a 1-byte ClientInit message (`shared-flag = 1`). */
    fun encodeClientInit(shared: Boolean = true): ByteArray = byteArrayOf(if (shared) 1 else 0)

    /** Encodes RFB KeyEvent (message-type = 4, 8 bytes total). */
    fun encodeKeyEvent(keysym: Int, down: Boolean): ByteArray {
        return ByteBuffer.allocate(8)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MSG_KEY_EVENT)
            .put(if (down) 1 else 0)
            .putShort(0) // padding
            .putInt(keysym)
            .array()
    }

    /** Encodes RFB PointerEvent (message-type = 5, 6 bytes total). */
    fun encodePointerEvent(buttonMask: Int, x: Int, y: Int): ByteArray {
        return ByteBuffer.allocate(6)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MSG_POINTER_EVENT)
            .put((buttonMask and 0xFF).toByte())
            .putShort(x.coerceIn(0, 65535).toShort())
            .putShort(y.coerceIn(0, 65535).toShort())
            .array()
    }

    /** Encodes RFB ClientCutText (message-type = 6, ISO-8859-1 clipboard text). */
    fun encodeClientCutText(text: String): ByteArray {
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        val bytes = normalized.toByteArray(Charsets.ISO_8859_1)
        return ByteBuffer.allocate(8 + bytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MSG_CLIENT_CUT_TEXT)
            .put(0).put(0).put(0) // 3 bytes padding
            .putInt(bytes.size)
            .put(bytes)
            .array()
    }

    /**
     * Encodes RFB SetPixelFormat (message-type = 0, 20 bytes total, RFC 6143 §7.5.1)
     * requesting 32-bpp true-color little-endian BGRA (matches Android ARGB_8888 int layout).
     */
    fun encodeSetPixelFormat32Bit(): ByteArray = ByteBuffer.allocate(20)
        .order(ByteOrder.BIG_ENDIAN)
        .put(MSG_SET_PIXEL_FORMAT)
        .put(0).put(0).put(0) // 3 bytes padding
        .put(32.toByte())      // bits-per-pixel
        .put(24.toByte())      // depth
        .put(0.toByte())       // big-endian-flag = false (little-endian BGRX)
        .put(1.toByte())       // true-colour-flag = true
        .putShort(255)         // red-max
        .putShort(255)         // green-max
        .putShort(255)         // blue-max
        .put(16.toByte())      // red-shift
        .put(8.toByte())       // green-shift
        .put(0.toByte())       // blue-shift
        .put(0).put(0).put(0)  // 3 bytes padding
        .array()

    /** Encodes RFB SetEncodings (message-type = 2, RFC 6143 §7.5.2). */
    fun encodeSetEncodings(encodings: IntArray = intArrayOf(ENCODING_RAW)): ByteArray {
        val buf = ByteBuffer.allocate(4 + encodings.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.put(MSG_SET_ENCODINGS)
        buf.put(0) // padding
        buf.putShort(encodings.size.toShort())
        encodings.forEach { buf.putInt(it) }
        return buf.array()
    }

    /** Encodes RFB FramebufferUpdateRequest (message-type = 3, 10 bytes, RFC 6143 §7.5.3). */
    fun encodeFramebufferUpdateRequest(
        incremental: Boolean,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): ByteArray = ByteBuffer.allocate(10)
        .order(ByteOrder.BIG_ENDIAN)
        .put(MSG_FRAMEBUFFER_UPDATE_REQUEST)
        .put(if (incremental) 1 else 0)
        .putShort(x.coerceIn(0, 65535).toShort())
        .putShort(y.coerceIn(0, 65535).toShort())
        .putShort(width.coerceIn(0, 65535).toShort())
        .putShort(height.coerceIn(0, 65535).toShort())
        .array()

    /**
     * Decodes a little-endian 32-bpp BGRX Raw rectangle into opaque `0xFFRRGGBB` ARGB ints.
     * Strictly validates bounds so malformed packets cannot cause OOM or buffer overruns.
     */
    fun decodeRawBgrxToArgb(rawBytes: ByteArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "Invalid rect dimensions" }
        val pixelCountLong = width.toLong() * height.toLong()
        require(pixelCountLong in 1..MAX_FRAMEBUFFER_PIXELS.toLong()) { "Rect exceeds pixel safety limit" }
        val pixelCount = pixelCountLong.toInt()
        require(rawBytes.size >= pixelCount * 4) { "Truncated raw pixel buffer" }
        val out = IntArray(pixelCount)
        var off = 0
        for (i in 0 until pixelCount) {
            val b = rawBytes[off].toInt() and 0xFF
            val g = rawBytes[off + 1].toInt() and 0xFF
            val r = rawBytes[off + 2].toInt() and 0xFF
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            off += 4
        }
        return out
    }

    /** Validates a server-supplied framebuffer rectangle against safe bounds. */
    fun isRectInBounds(x: Int, y: Int, w: Int, h: Int, fbW: Int, fbH: Int): Boolean {
        if (x < 0 || y < 0 || w <= 0 || h <= 0) return false
        if (fbW <= 0 || fbH <= 0 || fbW > MAX_FRAMEBUFFER_DIM || fbH > MAX_FRAMEBUFFER_DIM) return false
        if (x.toLong() + w.toLong() > fbW.toLong()) return false
        if (y.toLong() + h.toLong() > fbH.toLong()) return false
        return w.toLong() * h.toLong() <= MAX_FRAMEBUFFER_PIXELS.toLong()
    }

    /** Maps a Unicode character to its X11 keysym (`<= 0xFF` directly, else `0x01000000 + cp`). */
    fun charToKeysym(ch: Char): Int = when (ch) {
        '\n', '\r' -> XK_RETURN
        '\t' -> XK_TAB
        '\b' -> XK_BACKSPACE
        else -> {
            val code = ch.code
            when {
                code in 0x20..0x7E -> code
                code in 0xA0..0xFF -> code
                else -> 0x01000000 + code
            }
        }
    }

    /** Maps W3C KeyboardEvent `code` / `key` strings to X11 keysyms. */
    fun w3cToKeysym(code: String, key: String): Int = when (code) {
        "Enter", "NumpadEnter" -> XK_RETURN
        "Escape" -> XK_ESCAPE
        "Backspace" -> XK_BACKSPACE
        "Tab" -> XK_TAB
        "Space" -> 0x20
        "Delete" -> XK_DELETE
        "Insert" -> XK_INSERT
        "Home" -> XK_HOME
        "End" -> XK_END
        "PageUp" -> XK_PAGE_UP
        "PageDown" -> XK_PAGE_DOWN
        "ArrowLeft" -> XK_LEFT
        "ArrowUp" -> XK_UP
        "ArrowRight" -> XK_RIGHT
        "ArrowDown" -> XK_DOWN
        "ContextMenu" -> XK_MENU
        "AudioVolumeUp" -> XK_AUDIO_VOL_UP
        "AudioVolumeDown" -> XK_AUDIO_VOL_DOWN
        "AudioVolumeMute" -> XK_AUDIO_MUTE
        "MediaPlayPause" -> XK_AUDIO_PLAY
        "MediaStop" -> XK_AUDIO_STOP
        "MediaTrackNext" -> XK_AUDIO_NEXT
        "MediaTrackPrevious" -> XK_AUDIO_PREV
        "Power" -> XK_POWER_OFF
        "ControlLeft", "ControlRight" -> XK_CONTROL_L
        "ShiftLeft", "ShiftRight" -> XK_SHIFT_L
        "AltLeft", "AltRight" -> XK_ALT_L
        "MetaLeft", "MetaRight", "OSLeft", "OSRight" -> XK_SUPER_L
        else -> when {
            code.startsWith("F") && code.drop(1).toIntOrNull() in 1..12 -> {
                XK_F1 + (code.drop(1).toInt() - 1)
            }
            key.length == 1 -> charToKeysym(key[0])
            code.startsWith("Key") && code.length == 4 -> code[3].lowercaseChar().code
            code.startsWith("Digit") && code.length == 6 -> code[5].code
            else -> 0
        }
    }

    /** Returns modifier X11 keysyms for RcWireProtocol modifier bitmask (1=Ctrl, 2=Shift, 4=Alt, 8=Meta). */
    fun modifierKeysyms(mask: Int): List<Int> = buildList {
        if ((mask and 1) != 0) add(XK_CONTROL_L)
        if ((mask and 2) != 0) add(XK_SHIFT_L)
        if ((mask and 4) != 0) add(XK_ALT_L)
        if ((mask and 8) != 0) add(XK_SUPER_L)
    }

    /** Maps W3C mouse button index (0=left, 1=middle, 2=right) to RFB pointer button bit. */
    fun w3cButtonToRfbMask(w3cButton: Int): Int = when (w3cButton) {
        0 -> BTN_LEFT
        1 -> BTN_MIDDLE
        2 -> BTN_RIGHT
        else -> BTN_LEFT
    }
}
