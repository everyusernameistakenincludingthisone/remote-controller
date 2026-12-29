package com.example.reticulum.protocol

import com.example.reticulum.data.normalizeRoomName
import java.util.UUID

/**
 * Official Reticulum Relay Chat (RRC) CBOR envelope protocol.
 * Map keys use compact unsigned integers (0..7) per specification.
 */
object RrcWireProtocol {
    const val PROTOCOL_VERSION = 1

    // Integer map keys
    const val K_VERSION = 0
    const val K_TYPE = 1
    const val K_ID = 2
    const val K_TS = 3
    const val K_SRC = 4
    const val K_ROOM = 5
    const val K_BODY = 6
    const val K_NICK = 7
    const val K_CAPS = 8

    // Message types
    const val T_HELLO = 0
    const val T_WELCOME = 1
    const val T_ERROR = 2
    const val T_PING = 3
    const val T_PONG = 4
    const val T_JOIN = 10
    const val T_JOINED = 11
    const val T_PART = 12
    const val T_PARTED = 13
    const val T_MSG = 20
    const val T_NOTICE = 21
    const val T_ACTION = 22

    private val WHITESPACE_REGEX = Regex("\\s+")

    data class RrcEnvelope(
        val version: Int = PROTOCOL_VERSION,
        val type: Int,
        val id: ByteArray = UUID.randomUUID().toString().replace("-", "").take(16).toByteArray(Charsets.UTF_8),
        val timestampSec: Long = System.currentTimeMillis() / 1000L,
        val sourceHash: ByteArray? = null,
        val room: String? = null,
        val body: Any? = null,
        val nick: String? = null,
        val caps: List<String>? = null,
    )

    fun encode(env: RrcEnvelope): ByteArray {
        val map = linkedMapOf<Any?, Any?>(
            K_VERSION to env.version,
            K_TYPE to env.type,
            K_ID to env.id,
            K_TS to env.timestampSec,
        )
        env.sourceHash?.let { map[K_SRC] = it }
        env.room?.takeIf { it.isNotBlank() }?.let { map[K_ROOM] = normalizeRoomName(it) }
        env.body?.let { map[K_BODY] = it }
        env.nick?.takeIf { it.isNotBlank() }?.let { map[K_NICK] = it }
        env.caps?.takeIf { it.isNotEmpty() }?.let { map[K_CAPS] = it }
        return CborCodec.encode(map)
    }

    fun decode(bytes: ByteArray): RrcEnvelope? = runCatching {
        val map = CborCodec.decode(bytes) as? Map<*, *> ?: return null
        val version = (map[K_VERSION] as? Number)?.toInt() ?: return null
        val type = (map[K_TYPE] as? Number)?.toInt() ?: return null
        val id = (map[K_ID] as? ByteArray)
            ?: (map[K_ID] as? String)?.toByteArray(Charsets.UTF_8)
            ?: ByteArray(0)
        val ts = (map[K_TS] as? Number)?.toLong() ?: (System.currentTimeMillis() / 1000L)
        val src = map[K_SRC] as? ByteArray
        val room = (map[K_ROOM] as? String)?.let { normalizeRoomName(it) }
        val body = map[K_BODY]
        val nick = map[K_NICK] as? String
        val caps = (map[K_CAPS] as? List<*>)?.mapNotNull { it as? String }?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
        RrcEnvelope(version, type, id, ts, src, room, body, nick, caps)
    }.getOrNull()

    sealed class SlashCommand {
        data class Join(val room: String) : SlashCommand()
        data class Part(val room: String?) : SlashCommand()
        data class Nick(val newNick: String) : SlashCommand()
        data class Topic(val topic: String) : SlashCommand()
        data class Action(val text: String) : SlashCommand()
        data class Notice(val text: String) : SlashCommand()
        data class DirectMsg(val peer: String, val text: String) : SlashCommand()
        data object Who : SlashCommand()
        data object ListRooms : SlashCommand()
        data object Stats : SlashCommand()
        data object Ping : SlashCommand()
        data object Clear : SlashCommand()
        data object Help : SlashCommand()
        data class Unknown(val cmd: String) : SlashCommand()
    }

    fun parseSlashCommand(input: String): SlashCommand? {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/")) return null
        val parts = trimmed.split(WHITESPACE_REGEX, limit = 3)
        val cmd = parts[0].lowercase()
        val arg1 = parts.getOrNull(1).orEmpty()
        val restAfterCmd = trimmed.removePrefix(parts[0]).trim()
        return when (cmd) {
            "/join", "/j" -> if (restAfterCmd.isNotBlank()) SlashCommand.Join(normalizeRoomName(restAfterCmd)) else SlashCommand.Help
            "/part", "/leave" -> SlashCommand.Part(restAfterCmd.takeIf { it.isNotBlank() }?.let { normalizeRoomName(it) })
            "/nick" -> if (restAfterCmd.isNotBlank()) SlashCommand.Nick(restAfterCmd.take(32)) else SlashCommand.Help
            "/topic" -> SlashCommand.Topic(restAfterCmd)
            "/me" -> if (restAfterCmd.isNotBlank()) SlashCommand.Action(restAfterCmd) else SlashCommand.Help
            "/notice" -> if (restAfterCmd.isNotBlank()) SlashCommand.Notice(restAfterCmd) else SlashCommand.Help
            "/msg", "/dm" -> {
                val msgText = parts.getOrNull(2).orEmpty().trim()
                if (arg1.isNotBlank() && msgText.isNotBlank()) SlashCommand.DirectMsg(arg1, msgText) else SlashCommand.Help
            }
            "/who", "/names" -> SlashCommand.Who
            "/list", "/rooms" -> SlashCommand.ListRooms
            "/stats" -> SlashCommand.Stats
            "/ping" -> SlashCommand.Ping
            "/clear" -> SlashCommand.Clear
            "/help", "/?" -> SlashCommand.Help
            else -> SlashCommand.Unknown(cmd)
        }
    }

    const val SLASH_HELP_TEXT =
        "Commands: /join #room, /part, /nick name, /topic text, /me action, /notice text, /msg peer text, /who, /list, /stats, /ping, /clear, /help"
}
