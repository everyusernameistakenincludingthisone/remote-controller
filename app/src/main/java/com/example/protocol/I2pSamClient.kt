package com.example.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

/**
 * External I2P Router **SAM v3.1** (Simple Anonymous Messaging) bridge client
 * (geti2p.net/spec/samv3, default `127.0.0.1:7656`).
 *
 * RC does NOT embed an I2P router; this speaks strictly to an external user-managed
 * `i2pd` or `I2P Java` SAM v3.1 listener.
 */
object I2pSamClient {

    const val DEFAULT_SAM_HOST = "127.0.0.1"
    const val DEFAULT_SAM_PORT = 7656

    data class SamReply(
        val verb: String,
        val subverb: String,
        val kv: Map<String, String>,
    ) {
        val result: String get() = kv["RESULT"].orEmpty()
        val isOk: Boolean get() = result == "OK"
    }

    data class SamProbeResult(
        val connected: Boolean,
        val endpoint: String,
        val version: String = "",
        val message: String,
    )

    fun encodeHello(minVersion: String = "3.1", maxVersion: String = "3.1"): String =
        "HELLO VERSION MIN=$minVersion MAX=$maxVersion\n"

    fun encodeNamingLookup(name: String): String {
        val clean = sanitizeToken(name)
        require(clean.isNotEmpty()) { "Invalid SAM naming lookup host" }
        return "NAMING LOOKUP NAME=$clean\n"
    }

    fun encodeSessionCreateStream(
        sessionId: String,
        destination: String = "TRANSIENT",
        signatureType: Int = 7, // EdDSA_SHA512_Ed25519
    ): String {
        val id = sanitizeToken(sessionId)
        val dest = sanitizeToken(destination)
        require(id.isNotEmpty() && dest.isNotEmpty()) { "Invalid SAM session parameters" }
        return "SESSION CREATE STYLE=STREAM ID=$id DESTINATION=$dest SIGNATURE_TYPE=$signatureType\n"
    }

    fun encodeStreamConnect(sessionId: String, destination: String, silent: Boolean = false): String {
        val id = sanitizeToken(sessionId)
        val dest = sanitizeToken(destination)
        require(id.isNotEmpty() && dest.isNotEmpty()) { "Invalid SAM connect parameters" }
        return "STREAM CONNECT ID=$id DESTINATION=$dest SILENT=$silent\n"
    }

    private fun sanitizeToken(raw: String): String =
        raw.trim().filterNot { it == '\r' || it == '\n' || it == ' ' || it == '\t' || it == '\u0000' }

    /**
     * Parses a SAM v3.1 reply line respecting quoted `KEY="VALUE"` segments with backslash escapes.
     */
    fun parseReplyLine(line: String): SamReply? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val tokens = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (ch in trimmed) {
            when {
                escaped -> {
                    cur.append(ch)
                    escaped = false
                }
                ch == '\\' && inQuotes -> escaped = true
                ch == '"' -> inQuotes = !inQuotes
                ch.isWhitespace() && !inQuotes -> {
                    if (cur.isNotEmpty()) {
                        tokens.add(cur.toString())
                        cur.setLength(0)
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) tokens.add(cur.toString())
        if (tokens.size < 2) return null
        val kv = LinkedHashMap<String, String>()
        for (i in 2 until tokens.size) {
            val eq = tokens[i].indexOf('=')
            if (eq > 0) {
                kv[tokens[i].substring(0, eq)] = tokens[i].substring(eq + 1)
            }
        }
        return SamReply(tokens[0], tokens[1], kv)
    }

    suspend fun probeSamBridge(
        host: String = DEFAULT_SAM_HOST,
        port: Int = DEFAULT_SAM_PORT,
        timeoutMs: Int = 3_000,
    ): SamProbeResult = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifBlank { DEFAULT_SAM_HOST }
        val safePort = port.coerceIn(1, 65535)
        val endpoint = "$cleanHost:$safePort"
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(cleanHost, safePort), timeoutMs)
                sock.soTimeout = timeoutMs
                sock.getOutputStream().apply {
                    write(encodeHello().toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val line = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readLine()
                    ?: return@runCatching SamProbeResult(false, endpoint, message = "SAM bridge closed connection")
                val reply = parseReplyLine(line)
                    ?: return@runCatching SamProbeResult(false, endpoint, message = "Unrecognized SAM reply")
                if (reply.verb == "HELLO" && reply.subverb == "REPLY" && reply.isOk) {
                    val ver = reply.kv["VERSION"].orEmpty()
                    SamProbeResult(true, endpoint, ver, "Connected to SAM v$ver bridge at $endpoint")
                } else {
                    SamProbeResult(false, endpoint, message = "SAM rejected handshake (${reply.result})")
                }
            }
        }.getOrElse { err ->
            SamProbeResult(false, endpoint, message = "No SAM v3.1 bridge at $endpoint (${err.message ?: "unreachable"})")
        }
    }
}
