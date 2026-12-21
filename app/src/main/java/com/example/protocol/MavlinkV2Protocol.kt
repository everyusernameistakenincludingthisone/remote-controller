package com.example.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Open-source **MAVLink v2** wire protocol encoder (common.xml).
 * - Magic byte: `0xFD`
 * - Header: 10 bytes [magic, len, incompat_flags, compat_flags, seq, sysid, compid, msgid(24-bit LE)]
 * - Checksum: X.25 / CRC-16/MCRF4XX over header[1..9] + payload + CRC_EXTRA
 * - Trailing zero truncation on payload per MAVLink v2 spec (keeping at least 1 byte if payload non-empty).
 *
 * Official specification: https://mavlink.io/en/guide/serialization.html
 */
object MavlinkV2Protocol {
    const val MAGIC_V2: Byte = 0xFD.toByte()
    const val DEFAULT_UDP_PORT = 14550
    const val GCS_SYS_ID: Int = 255
    const val GCS_COMP_ID: Int = 190 // MAV_COMP_ID_MISSIONPLANNER

    // Message IDs & CRC_EXTRA from MAVLink common.xml
    const val MSG_HEARTBEAT: Int = 0
    const val CRC_EXTRA_HEARTBEAT: Int = 50

    const val MSG_MANUAL_CONTROL: Int = 69
    const val CRC_EXTRA_MANUAL_CONTROL: Int = 243

    const val MSG_COMMAND_LONG: Int = 76
    const val CRC_EXTRA_COMMAND_LONG: Int = 152

    // MAV_CMD values from common.xml
    const val CMD_NAV_LAND: Int = 21
    const val CMD_NAV_RETURN_TO_LAUNCH: Int = 20
    const val CMD_NAV_TAKEOFF: Int = 22
    const val CMD_COMPONENT_ARM_DISARM: Int = 400
    const val CMD_DO_SET_MODE: Int = 176

    // MAV_TYPE / MAV_AUTOPILOT / MAV_STATE constants for GCS heartbeat
    const val MAV_TYPE_GCS: Int = 6
    const val MAV_AUTOPILOT_INVALID: Int = 8
    const val MAV_STATE_ACTIVE: Int = 4
    const val MAVLINK_VERSION: Int = 3

    /**
     * Computes standard MAVLink X.25 CRC-16/MCRF4XX.
     */
    fun crcAccumulate(byte: Int, crcInit: Int): Int {
        var tmp = (byte and 0xFF) xor (crcInit and 0xFF)
        tmp = (tmp xor (tmp shl 4)) and 0xFF
        return ((crcInit ushr 8) xor (tmp shl 8) xor (tmp shl 3) xor (tmp ushr 4)) and 0xFFFF
    }

    fun computeCrc(headerWithoutMagic: ByteArray, payload: ByteArray, crcExtra: Int): Int {
        var crc = 0xFFFF
        for (b in headerWithoutMagic) crc = crcAccumulate(b.toInt(), crc)
        for (b in payload) crc = crcAccumulate(b.toInt(), crc)
        crc = crcAccumulate(crcExtra, crc)
        return crc
    }

    /**
     * Encodes a MAVLink v2 frame with trailing-zero payload trimming.
     */
    fun encodeFrame(
        seq: Int,
        msgId: Int,
        rawPayload: ByteArray,
        crcExtra: Int,
        sysId: Int = GCS_SYS_ID,
        compId: Int = GCS_COMP_ID,
    ): ByteArray {
        var trimmedLen = rawPayload.size
        while (trimmedLen > 0 && rawPayload[trimmedLen - 1] == 0.toByte()) {
            trimmedLen--
        }
        val payload = rawPayload.copyOf(trimmedLen)

        val headerNoMagic = byteArrayOf(
            trimmedLen.toByte(),
            0, // incompat_flags
            0, // compat_flags
            (seq and 0xFF).toByte(),
            (sysId and 0xFF).toByte(),
            (compId and 0xFF).toByte(),
            (msgId and 0xFF).toByte(),
            ((msgId ushr 8) and 0xFF).toByte(),
            ((msgId ushr 16) and 0xFF).toByte(),
        )
        val crc = computeCrc(headerNoMagic, payload, crcExtra)

        val frame = ByteArray(1 + headerNoMagic.size + payload.size + 2)
        frame[0] = MAGIC_V2
        System.arraycopy(headerNoMagic, 0, frame, 1, headerNoMagic.size)
        System.arraycopy(payload, 0, frame, 10, payload.size)
        frame[10 + payload.size] = (crc and 0xFF).toByte()
        frame[11 + payload.size] = ((crc ushr 8) and 0xFF).toByte()
        return frame
    }

    /** Verifies MAVLink v2 magic byte, payload length, and X.25 CRC-16/MCRF4XX with [crcExtra]. */
    fun validateFrame(frame: ByteArray, crcExtra: Int): Boolean {
        if (frame.size < 12 || frame[0] != MAGIC_V2) return false
        val payloadLen = frame[1].toInt() and 0xFF
        if (frame.size != 10 + payloadLen + 2) return false
        val expected = computeCrc(frame.copyOfRange(1, 10), frame.copyOfRange(10, 10 + payloadLen), crcExtra)
        val actual = (frame[10 + payloadLen].toInt() and 0xFF) or ((frame[11 + payloadLen].toInt() and 0xFF) shl 8)
        return expected == actual
    }

    /**
     * `HEARTBEAT` (msgId 0, 9 bytes payload in wire order):
     * custom_mode (u32), type (u8), autopilot (u8), base_mode (u8), system_status (u8), mavlink_version (u8)
     */
    fun encodeHeartbeat(seq: Int): ByteArray {
        val buf = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0) // custom_mode
        buf.put(MAV_TYPE_GCS.toByte())
        buf.put(MAV_AUTOPILOT_INVALID.toByte())
        buf.put(0) // base_mode
        buf.put(MAV_STATE_ACTIVE.toByte())
        buf.put(MAVLINK_VERSION.toByte())
        return encodeFrame(seq, MSG_HEARTBEAT, buf.array(), CRC_EXTRA_HEARTBEAT)
    }

    /**
     * `MANUAL_CONTROL` (msgId 69, base 11 bytes payload in wire order):
     * x (i16, pitch -1000..1000), y (i16, roll -1000..1000), z (i16, throttle -1000..1000 or 0..1000),
     * r (i16, yaw -1000..1000), buttons (u16), target (u8)
     */
    fun encodeManualControl(
        seq: Int,
        pitch: Float,
        roll: Float,
        throttle: Float,
        yaw: Float,
        buttons: Int = 0,
        targetSysId: Int = 1,
    ): ByteArray {
        val x = (pitch.coerceIn(-1f, 1f) * 1000f).toInt().toShort()
        val y = (roll.coerceIn(-1f, 1f) * 1000f).toInt().toShort()
        val z = (throttle.coerceIn(0f, 1f) * 1000f).toInt().toShort()
        val r = (yaw.coerceIn(-1f, 1f) * 1000f).toInt().toShort()

        val buf = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(x)
        buf.putShort(y)
        buf.putShort(z)
        buf.putShort(r)
        buf.putShort((buttons and 0xFFFF).toShort())
        buf.put((targetSysId and 0xFF).toByte())
        return encodeFrame(seq, MSG_MANUAL_CONTROL, buf.array(), CRC_EXTRA_MANUAL_CONTROL)
    }

    /**
     * `COMMAND_LONG` (msgId 76, 33 bytes payload in wire order):
     * param1..param7 (f32 LE), command (u16 LE), target_system (u8), target_component (u8), confirmation (u8)
     */
    fun encodeCommandLong(
        seq: Int,
        command: Int,
        param1: Float = 0f,
        param2: Float = 0f,
        param3: Float = 0f,
        param4: Float = 0f,
        param5: Float = 0f,
        param6: Float = 0f,
        param7: Float = 0f,
        targetSysId: Int = 1,
        targetCompId: Int = 1,
        confirmation: Int = 0,
    ): ByteArray {
        val buf = ByteBuffer.allocate(33).order(ByteOrder.LITTLE_ENDIAN)
        buf.putFloat(param1)
        buf.putFloat(param2)
        buf.putFloat(param3)
        buf.putFloat(param4)
        buf.putFloat(param5)
        buf.putFloat(param6)
        buf.putFloat(param7)
        buf.putShort((command and 0xFFFF).toShort())
        buf.put((targetSysId and 0xFF).toByte())
        buf.put((targetCompId and 0xFF).toByte())
        buf.put((confirmation and 0xFF).toByte())
        return encodeFrame(seq, MSG_COMMAND_LONG, buf.array(), CRC_EXTRA_COMMAND_LONG)
    }
}
