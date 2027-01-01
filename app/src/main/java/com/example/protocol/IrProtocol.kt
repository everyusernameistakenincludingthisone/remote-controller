package com.example.protocol

import com.example.model.RemoteAction

/**
 * Standard Consumer Infrared (IR) pulse-width protocol encoders.
 *
 * All outputs are `(carrierFrequencyHz, patternMicros)` arrays ready for Android
 * `ConsumerIrManager.transmit(carrierFrequency, pattern)`.
 *
 * Implemented open/industry specifications:
 * - NEC (38 kHz, 9000/4500 leader, 562.5µs mark, LSB-first 32-bit frame)
 * - NEC Extended (38 kHz, 16-bit address + command + inverted command)
 * - Samsung32 (38 kHz, 4500/4500 leader, 560µs mark, LSB-first 32-bit frame)
 * - Sony SIRC (40 kHz, 12-bit / 15-bit / 20-bit, 2400/600 leader)
 * - Philips RC-5 (36 kHz, Manchester bi-phase 14-bit frame)
 * - Pronto Hex (`0000 FREQ SEQ1 SEQ2 ...` raw carrier & burst-pair decoder)
 */
object IrProtocol {

    private val WHITESPACE_REGEX = Regex("\\s+")

    data class IrFrame(
        val carrierHz: Int,
        val patternUs: IntArray,
        val label: String = "",
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is IrFrame) return false
            return carrierHz == other.carrierHz &&
                label == other.label &&
                patternUs.contentEquals(other.patternUs)
        }

        override fun hashCode(): Int {
            var result = carrierHz
            result = 31 * result + patternUs.contentHashCode()
            result = 31 * result + label.hashCode()
            return result
        }
    }

    enum class IrPreset(val label: String, val protocolSummary: String) {
        NEC_GENERIC("Universal / NEC", "NEC 38 kHz (addr 0x00)"),
        LG_TV("LG TV", "NEC 38 kHz (addr 0x04)"),
        SAMSUNG_TV("Samsung TV", "Samsung32 38 kHz (addr 0x0707)"),
        SONY_TV("Sony TV", "Sony SIRC 12-bit 40 kHz (addr 0x01)"),
        RC5_TV("Philips / RC-5", "Philips RC-5 36 kHz (addr 0x00)"),
    }

    /** Encodes a standard NEC 32-bit frame (8-bit addr + ~addr + 8-bit cmd + ~cmd). */
    fun encodeNec(address: Int, command: Int, label: String = "NEC"): IrFrame {
        val addr = address and 0xFF
        val invAddr = addr.inv() and 0xFF
        val cmd = command and 0xFF
        val invCmd = cmd.inv() and 0xFF
        val frame32 = addr or (invAddr shl 8) or (cmd shl 16) or (invCmd shl 24)
        return encodeNecRaw32(frame32, label)
    }

    /** Encodes NEC Extended (16-bit address + 8-bit cmd + ~cmd). */
    fun encodeNecExtended(address16: Int, command: Int, label: String = "NEC-Ext"): IrFrame {
        val addr = address16 and 0xFFFF
        val cmd = command and 0xFF
        val invCmd = cmd.inv() and 0xFF
        val frame32 = addr or (cmd shl 16) or (invCmd shl 24)
        return encodeNecRaw32(frame32, label)
    }

    private fun encodeNecRaw32(frame32: Int, label: String): IrFrame {
        val out = IntArray(2 + 32 * 2 + 2)
        var i = 0
        out[i++] = 9000
        out[i++] = 4500
        for (bit in 0 until 32) {
            out[i++] = 562
            out[i++] = if (((frame32 ushr bit) and 1) == 1) 1687 else 562
        }
        out[i++] = 562
        out[i] = 40000 // trailing guard space
        return IrFrame(carrierHz = 38_000, patternUs = out, label = label)
    }

    /** Encodes a Samsung32 IR frame (16-bit addr repeated + cmd + ~cmd). */
    fun encodeSamsung32(address: Int, command: Int, label: String = "Samsung32"): IrFrame {
        val addr = address and 0xFF
        val cmd = command and 0xFF
        val invCmd = cmd.inv() and 0xFF
        val frame32 = addr or (addr shl 8) or (cmd shl 16) or (invCmd shl 24)
        val out = IntArray(2 + 32 * 2 + 2)
        var i = 0
        out[i++] = 4500
        out[i++] = 4500
        for (bit in 0 until 32) {
            out[i++] = 560
            out[i++] = if (((frame32 ushr bit) and 1) == 1) 1690 else 560
        }
        out[i++] = 560
        out[i] = 40000
        return IrFrame(carrierHz = 38_000, patternUs = out, label = label)
    }

    /** Encodes a Sony SIRC 12-bit (7-bit command + 5-bit address) frame at 40 kHz. */
    fun encodeSonySirc(command: Int, address: Int, bits: Int = 12, label: String = "Sony SIRC"): IrFrame {
        val safeBits = when (bits) {
            15 -> 15
            20 -> 20
            else -> 12
        }
        val cmd = command and 0x7F
        val addrMask = (1 shl (safeBits - 7)) - 1
        val addr = address and addrMask
        val value = cmd or (addr shl 7)
        val out = ArrayList<Int>(2 + safeBits * 2 + 2)
        out.add(2400)
        out.add(600)
        for (bit in 0 until safeBits) {
            val isOne = ((value ushr bit) and 1) == 1
            out.add(if (isOne) 1200 else 600)
            out.add(600)
        }
        // Pad trailing gap so frame repeats cleanly near 45 ms
        val sumUs = out.sum()
        val gap = (45_000 - sumUs).coerceAtLeast(10_000)
        out[out.lastIndex] = gap
        return IrFrame(carrierHz = 40_000, patternUs = out.toIntArray(), label = label)
    }

    /** Encodes a Philips RC-5 14-bit Manchester frame at 36 kHz. */
    fun encodeRc5(address: Int, command: Int, toggle: Boolean = false, label: String = "RC-5"): IrFrame {
        val addr = address and 0x1F
        val cmd = command and 0x3F
        val fieldBit = if ((command and 0x40) == 0) 1 else 0
        val tBit = if (toggle) 1 else 0
        val word = (1 shl 13) or (fieldBit shl 12) or (tBit shl 11) or (addr shl 6) or cmd

        // Build half-bit sequence (true = mark, false = space)
        val halfBits = ArrayList<Boolean>(28)
        for (bit in 13 downTo 0) {
            val isOne = ((word ushr bit) and 1) == 1
            if (isOne) {
                halfBits.add(false)
                halfBits.add(true)
            } else {
                halfBits.add(true)
                halfBits.add(false)
            }
        }

        // Convert to alternating mark/space durations starting with a mark
        val unitUs = 889
        val startIdx = halfBits.indexOfFirst { it }.coerceAtLeast(0)
        val durations = ArrayList<Int>()
        var currentState = true
        var run = 0
        for (idx in startIdx until halfBits.size) {
            val state = halfBits[idx]
            if (state == currentState) {
                run += unitUs
            } else {
                durations.add(run)
                currentState = state
                run = unitUs
            }
        }
        if (run > 0) durations.add(run)
        // Ensure trailing space for clean ConsumerIrManager framing
        if (durations.size % 2 == 1) durations.add(80_000) else durations[durations.lastIndex] += 80_000
        return IrFrame(carrierHz = 36_000, patternUs = durations.toIntArray(), label = label)
    }

    /**
     * Parses a raw Pronto Hex string (`0000 FREQ SEQ1 SEQ2 ...`) into `(carrierHz, patternUs)`.
     * Returns null if malformed or outside safe duration/size bounds.
     */
    fun parseProntoHex(rawHex: String): Result<IrFrame> = runCatching {
        val tokens = rawHex.trim().split(WHITESPACE_REGEX).filter { it.isNotBlank() }
        require(tokens.size >= 6) { "Pronto hex requires at least 6 words" }
        require(tokens.size <= 516) { "Pronto hex frame too large" }
        val words = tokens.map {
            it.toIntOrNull(16) ?: error("Invalid hex token: $it")
        }
        require(words[0] == 0x0000) { "Only raw learned Pronto hex (0000) is supported" }
        val freqDivisor = words[1]
        require(freqDivisor in 10..2000) { "Invalid Pronto frequency divisor" }
        val carrierHz = (1_000_000.0 / (freqDivisor * 0.241246)).toInt().coerceIn(20_000, 60_000)
        val seq1Pairs = words[2]
        val seq2Pairs = words[3]
        val expected = 4 + (seq1Pairs + seq2Pairs) * 2
        require(words.size >= expected) { "Pronto hex truncated (expected $expected words, got ${words.size})" }
        val burstCount = (seq1Pairs + seq2Pairs) * 2
        require(burstCount in 2..512) { "Pronto burst count out of range" }
        val periodUs = 1_000_000.0 / carrierHz
        val pattern = IntArray(burstCount) { idx ->
            val cycles = words[4 + idx]
            require(cycles >= 0) { "Negative Pronto cycle count" }
            (cycles * periodUs).toInt().coerceIn(10, 250_000)
        }
        IrFrame(carrierHz = carrierHz, patternUs = pattern, label = "Pronto ${carrierHz / 1000} kHz")
    }

    /** Maps common [RemoteAction] buttons to well-known public IR command codes for each preset. */
    fun encodeAction(
        preset: IrPreset,
        action: RemoteAction,
        rc5Toggle: Boolean = false,
    ): IrFrame? = when (preset) {
        IrPreset.LG_TV -> {
            val cmd = when (action) {
                RemoteAction.POWER -> 0x08
                RemoteAction.UP -> 0x40
                RemoteAction.DOWN -> 0x41
                RemoteAction.LEFT -> 0x07
                RemoteAction.RIGHT -> 0x06
                RemoteAction.OK -> 0x44
                RemoteAction.BACK -> 0x28
                RemoteAction.HOME -> 0x7C
                RemoteAction.MENU -> 0x43
                RemoteAction.SETTINGS -> 0x43
                RemoteAction.INFO -> 0xAA
                RemoteAction.SOURCE -> 0x0B
                RemoteAction.VOLUME_UP -> 0x02
                RemoteAction.VOLUME_DOWN -> 0x03
                RemoteAction.MUTE -> 0x09
                RemoteAction.CHANNEL_UP -> 0x00
                RemoteAction.CHANNEL_DOWN -> 0x01
                RemoteAction.PLAY_PAUSE -> 0xB0
                RemoteAction.STOP -> 0xB1
                RemoteAction.FAST_FORWARD -> 0x8E
                RemoteAction.REWIND -> 0x8F
                RemoteAction.NUM_0 -> 0x10
                RemoteAction.NUM_1 -> 0x11
                RemoteAction.NUM_2 -> 0x12
                RemoteAction.NUM_3 -> 0x13
                RemoteAction.NUM_4 -> 0x14
                RemoteAction.NUM_5 -> 0x15
                RemoteAction.NUM_6 -> 0x16
                RemoteAction.NUM_7 -> 0x17
                RemoteAction.NUM_8 -> 0x18
                RemoteAction.NUM_9 -> 0x19
                RemoteAction.RED -> 0x72
                RemoteAction.GREEN -> 0x71
                RemoteAction.YELLOW -> 0x63
                RemoteAction.BLUE -> 0x61
                else -> return null
            }
            encodeNec(0x04, cmd, "LG ${action.label}")
        }

        IrPreset.SAMSUNG_TV -> {
            val cmd = when (action) {
                RemoteAction.POWER -> 0x02
                RemoteAction.UP -> 0x60
                RemoteAction.DOWN -> 0x61
                RemoteAction.LEFT -> 0x65
                RemoteAction.RIGHT -> 0x62
                RemoteAction.OK -> 0x68
                RemoteAction.BACK -> 0x58
                RemoteAction.HOME -> 0x79
                RemoteAction.MENU -> 0x1A
                RemoteAction.SETTINGS -> 0x1A
                RemoteAction.INFO -> 0x1F
                RemoteAction.SOURCE -> 0x01
                RemoteAction.VOLUME_UP -> 0x07
                RemoteAction.VOLUME_DOWN -> 0x0B
                RemoteAction.MUTE -> 0x0F
                RemoteAction.CHANNEL_UP -> 0x12
                RemoteAction.CHANNEL_DOWN -> 0x10
                RemoteAction.PLAY_PAUSE -> 0x47
                RemoteAction.STOP -> 0x46
                RemoteAction.FAST_FORWARD -> 0x48
                RemoteAction.REWIND -> 0x45
                RemoteAction.NUM_0 -> 0x11
                RemoteAction.NUM_1 -> 0x04
                RemoteAction.NUM_2 -> 0x05
                RemoteAction.NUM_3 -> 0x06
                RemoteAction.NUM_4 -> 0x08
                RemoteAction.NUM_5 -> 0x09
                RemoteAction.NUM_6 -> 0x0A
                RemoteAction.NUM_7 -> 0x0C
                RemoteAction.NUM_8 -> 0x0D
                RemoteAction.NUM_9 -> 0x0E
                RemoteAction.RED -> 0x6C
                RemoteAction.GREEN -> 0x14
                RemoteAction.YELLOW -> 0x15
                RemoteAction.BLUE -> 0x16
                else -> return null
            }
            encodeSamsung32(0x07, cmd, "Samsung ${action.label}")
        }

        IrPreset.SONY_TV -> {
            val cmd = when (action) {
                RemoteAction.POWER -> 0x15
                RemoteAction.UP -> 0x74
                RemoteAction.DOWN -> 0x75
                RemoteAction.LEFT -> 0x34
                RemoteAction.RIGHT -> 0x33
                RemoteAction.OK -> 0x65
                RemoteAction.BACK -> 0x62
                RemoteAction.HOME -> 0x60
                RemoteAction.MENU -> 0x60
                RemoteAction.INFO -> 0x3A
                RemoteAction.SOURCE -> 0x25
                RemoteAction.VOLUME_UP -> 0x12
                RemoteAction.VOLUME_DOWN -> 0x13
                RemoteAction.MUTE -> 0x14
                RemoteAction.CHANNEL_UP -> 0x10
                RemoteAction.CHANNEL_DOWN -> 0x11
                RemoteAction.NUM_0 -> 0x09
                RemoteAction.NUM_1 -> 0x00
                RemoteAction.NUM_2 -> 0x01
                RemoteAction.NUM_3 -> 0x02
                RemoteAction.NUM_4 -> 0x03
                RemoteAction.NUM_5 -> 0x04
                RemoteAction.NUM_6 -> 0x05
                RemoteAction.NUM_7 -> 0x06
                RemoteAction.NUM_8 -> 0x07
                RemoteAction.NUM_9 -> 0x08
                else -> return null
            }
            encodeSonySirc(cmd, address = 0x01, bits = 12, label = "Sony ${action.label}")
        }

        IrPreset.RC5_TV -> {
            val cmd = when (action) {
                RemoteAction.POWER -> 0x0C
                RemoteAction.MUTE -> 0x0D
                RemoteAction.VOLUME_UP -> 0x10
                RemoteAction.VOLUME_DOWN -> 0x11
                RemoteAction.CHANNEL_UP -> 0x20
                RemoteAction.CHANNEL_DOWN -> 0x21
                RemoteAction.MENU -> 0x30
                RemoteAction.SOURCE -> 0x38
                RemoteAction.UP -> 0x10
                RemoteAction.DOWN -> 0x11
                RemoteAction.LEFT -> 0x11
                RemoteAction.RIGHT -> 0x10
                RemoteAction.OK -> 0x35
                RemoteAction.NUM_0 -> 0x00
                RemoteAction.NUM_1 -> 0x01
                RemoteAction.NUM_2 -> 0x02
                RemoteAction.NUM_3 -> 0x03
                RemoteAction.NUM_4 -> 0x04
                RemoteAction.NUM_5 -> 0x05
                RemoteAction.NUM_6 -> 0x06
                RemoteAction.NUM_7 -> 0x07
                RemoteAction.NUM_8 -> 0x08
                RemoteAction.NUM_9 -> 0x09
                else -> return null
            }
            encodeRc5(address = 0x00, command = cmd, toggle = rc5Toggle, label = "RC-5 ${action.label}")
        }

        IrPreset.NEC_GENERIC -> {
            val cmd = when (action) {
                RemoteAction.POWER -> 0x45
                RemoteAction.VOLUME_UP -> 0x46
                RemoteAction.VOLUME_DOWN -> 0x15
                RemoteAction.MUTE -> 0x47
                RemoteAction.CHANNEL_UP -> 0x43
                RemoteAction.CHANNEL_DOWN -> 0x44
                RemoteAction.PLAY_PAUSE -> 0x40
                RemoteAction.UP -> 0x18
                RemoteAction.DOWN -> 0x52
                RemoteAction.LEFT -> 0x08
                RemoteAction.RIGHT -> 0x5A
                RemoteAction.OK -> 0x1C
                RemoteAction.BACK -> 0x0D
                RemoteAction.HOME -> 0x19
                RemoteAction.MENU -> 0x16
                RemoteAction.NUM_0 -> 0x16
                RemoteAction.NUM_1 -> 0x0C
                RemoteAction.NUM_2 -> 0x18
                RemoteAction.NUM_3 -> 0x5E
                RemoteAction.NUM_4 -> 0x08
                RemoteAction.NUM_5 -> 0x1C
                RemoteAction.NUM_6 -> 0x5A
                RemoteAction.NUM_7 -> 0x42
                RemoteAction.NUM_8 -> 0x52
                RemoteAction.NUM_9 -> 0x4A
                else -> return null
            }
            encodeNec(0x00, cmd, "NEC ${action.label}")
        }
    }
}
