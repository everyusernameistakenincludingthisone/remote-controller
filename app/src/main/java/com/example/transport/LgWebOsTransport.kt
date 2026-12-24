package com.example.transport

import com.example.model.RemoteAction
import com.example.protocol.LgWebOsProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * LG webOS Smart TV SSAP client (`wss://<tv-ip>:3001` with automatic `ws://<tv-ip>:3000` fallback)
 * plus validated plain-text pointer input socket.
 *
 * Security notes:
 * - LG webOS TVs present a self-signed local LAN certificate; pairing requires explicit user
 *   approval on the TV screen.
 * - The TV-returned `socketPath` is strictly validated to match the connected TV host and
 *   `ws`/`wss` scheme before opening the secondary pointer socket.
 * - Issued `client-key` values are passed to [onClientKeyReceived] for private local storage only
 *   and are never logged or exported in backup files.
 */
class LgWebOsTransport(
    private val onClientKeyReceived: (host: String, clientKey: String) -> Unit = { _, _ -> },
) {

    sealed interface WebOsStatus {
        data object Idle : WebOsStatus
        data class Connecting(val host: String) : WebOsStatus
        data class AwaitingApproval(val host: String) : WebOsStatus
        data class Connected(val host: String, val port: Int, val pointerReady: Boolean) : WebOsStatus
        data class Error(val message: String) : WebOsStatus
    }

    private val _status = MutableStateFlow<WebOsStatus>(WebOsStatus.Idle)
    val status: StateFlow<WebOsStatus> = _status.asStateFlow()

    val isConnected: Boolean
        get() = _status.value is WebOsStatus.Connected

    private val sessionGen = AtomicInteger(0)
    private val reqSeq = AtomicInteger(1)
    @Volatile
    private var mainSocket: WebSocket? = null
    @Volatile
    private var pointerSocket: WebSocket? = null
    @Volatile
    private var currentHost: String = ""
    @Volatile
    private var currentPort: Int = LgWebOsProtocol.PORT_SECURE
    @Volatile
    private var muteState: Boolean = false

    private val client: OkHttpClient by lazy { createLocalLanClient() }

    fun connect(host: String, clientKey: String? = null) {
        disconnect()
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            _status.value = WebOsStatus.Error("Enter your LG TV IP address")
            return
        }
        val gen = sessionGen.incrementAndGet()
        currentHost = cleanHost
        _status.value = WebOsStatus.Connecting(cleanHost)
        openMainSocket(cleanHost, clientKey, secure = true, port = LgWebOsProtocol.PORT_SECURE, allowFallback = true, gen = gen)
    }

    private fun openMainSocket(
        host: String,
        clientKey: String?,
        secure: Boolean,
        port: Int,
        allowFallback: Boolean,
        gen: Int,
    ) {
        currentPort = port
        val url = LgWebOsProtocol.buildMainSocketUrl(host, secure = secure, port = port)
        val request = Request.Builder().url(url).build()

        mainSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (sessionGen.get() != gen) {
                    webSocket.close(1000, null)
                    return
                }
                _status.value = WebOsStatus.AwaitingApproval(host)
                webSocket.send(LgWebOsProtocol.encodeRegister(clientKey))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (sessionGen.get() != gen) return
                when (val event = LgWebOsProtocol.parseServerMessage(text)) {
                    is LgWebOsProtocol.SsapEvent.Prompt -> {
                        _status.value = WebOsStatus.AwaitingApproval(host)
                    }
                    is LgWebOsProtocol.SsapEvent.Registered -> {
                        event.clientKey?.let { onClientKeyReceived(host, it) }
                        _status.value = WebOsStatus.Connected(host, port, pointerReady = false)
                        webSocket.send(LgWebOsProtocol.encodeGetPointerSocketRequest())
                    }
                    is LgWebOsProtocol.SsapEvent.PointerSocket -> {
                        openPointerSocket(host, event.socketPath, gen)
                    }
                    is LgWebOsProtocol.SsapEvent.Error -> {
                        _status.value = WebOsStatus.Error(event.message)
                    }
                    LgWebOsProtocol.SsapEvent.Ignored -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (sessionGen.get() != gen) return
                if (allowFallback && secure) {
                    openMainSocket(host, clientKey, secure = false, port = LgWebOsProtocol.PORT_LEGACY, allowFallback = false, gen = gen)
                    return
                }
                _status.value = WebOsStatus.Error(
                    t.message?.takeIf { it.isNotBlank() } ?: "Could not reach LG webOS TV"
                )
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (sessionGen.get() != gen) return
                if (_status.value is WebOsStatus.Connected || _status.value is WebOsStatus.AwaitingApproval) {
                    _status.value = WebOsStatus.Idle
                }
            }
        })
    }

    private fun openPointerSocket(expectedHost: String, socketPath: String, gen: Int) {
        if (!LgWebOsProtocol.validatePointerSocketUrl(socketPath, expectedHost)) {
            return
        }
        runCatching { pointerSocket?.close(1000, null) }
        val request = Request.Builder().url(socketPath).build()
        pointerSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (sessionGen.get() != gen) {
                    webSocket.close(1000, null)
                    return
                }
                _status.value = WebOsStatus.Connected(expectedHost, currentPort, pointerReady = true)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (sessionGen.get() != gen) return
                val cur = _status.value
                if (cur is WebOsStatus.Connected) {
                    _status.value = cur.copy(pointerReady = false)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (sessionGen.get() != gen) return
                val cur = _status.value
                if (cur is WebOsStatus.Connected) {
                    _status.value = cur.copy(pointerReady = false)
                }
            }
        })
    }

    fun sendRemoteAction(action: RemoteAction): Boolean {
        if (!isConnected) return false
        val pSock = pointerSocket
        val btn = LgWebOsProtocol.remoteActionToButtonName(action)
        if (btn != null && pSock != null) {
            if (pSock.send(LgWebOsProtocol.encodePointerButton(btn))) return true
        }
        val uri = LgWebOsProtocol.remoteActionToSsapUri(action) ?: return false
        val payload = if (action == RemoteAction.MUTE) {
            muteState = !muteState
            org.json.JSONObject().put("mute", muteState)
        } else null
        return mainSocket?.send(LgWebOsProtocol.encodeSsapRequest("cmd_${reqSeq.incrementAndGet()}", uri, payload)) == true
    }

    fun sendPointerMove(dx: Int, dy: Int): Boolean {
        if (!isConnected) return false
        return pointerSocket?.send(LgWebOsProtocol.encodePointerMove(dx, dy)) == true
    }

    fun sendPointerClick(): Boolean {
        if (!isConnected) return false
        return pointerSocket?.send(LgWebOsProtocol.encodePointerClick()) == true
    }

    fun sendPointerScroll(dx: Int, dy: Int): Boolean {
        if (!isConnected) return false
        return pointerSocket?.send(LgWebOsProtocol.encodePointerScroll(dx, dy)) == true
    }

    fun sendText(text: String): Boolean {
        if (!isConnected || text.isEmpty()) return false
        return mainSocket?.send(LgWebOsProtocol.encodeInsertText("ime_${reqSeq.incrementAndGet()}", text)) == true
    }

    fun sendBackspace(): Boolean {
        if (!isConnected) return false
        return mainSocket?.send(LgWebOsProtocol.encodeDeleteCharacters("del_${reqSeq.incrementAndGet()}", 1)) == true
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        runCatching { pointerSocket?.close(1000, "bye") }
        runCatching { pointerSocket?.cancel() }
        runCatching { mainSocket?.close(1000, "bye") }
        runCatching { mainSocket?.cancel() }
        pointerSocket = null
        mainSocket = null
        currentHost = ""
        _status.value = WebOsStatus.Idle
    }

    fun release() {
        disconnect()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun createLocalLanClient(): OkHttpClient {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
        return OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { hostname, _ ->
                val expected = currentHost.trim().trim('[', ']')
                expected.isNotEmpty() && hostname.trim().trim('[', ']').equals(expected, ignoreCase = true)
            }
            .build()
    }
}
