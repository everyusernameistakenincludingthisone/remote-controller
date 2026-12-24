package com.example.transport

import com.example.model.RemoteAction
import com.example.protocol.SamsungTizenProtocol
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
 * Samsung Tizen Smart TV WebSocket remote control client (`wss://<TV_IP>:8002`).
 *
 * Security notes:
 * - Samsung TVs present a self-signed local LAN certificate; pairing requires explicit user
 *   approval on the TV screen via the Allow/Deny dialog.
 * - Issued pairing tokens are passed via [onTokenReceived] for private local storage only
 *   and are never logged or exported in backup files.
 */
class SamsungTizenTransport(
    private val onTokenReceived: (host: String, token: String) -> Unit = { _, _ -> },
) {

    sealed interface TizenStatus {
        data object Idle : TizenStatus
        data class Connecting(val host: String) : TizenStatus
        data class AwaitingApproval(val host: String) : TizenStatus
        data class Connected(val host: String, val port: Int) : TizenStatus
        data class Error(val message: String) : TizenStatus
    }

    private val _status = MutableStateFlow<TizenStatus>(TizenStatus.Idle)
    val status: StateFlow<TizenStatus> = _status.asStateFlow()

    val isConnected: Boolean
        get() = _status.value is TizenStatus.Connected

    private val sessionGen = AtomicInteger(0)
    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var currentHost: String = ""

    private val client: OkHttpClient by lazy { createLocalLanClient() }

    fun connect(host: String, token: String? = null, port: Int = SamsungTizenProtocol.PORT_SECURE) {
        disconnect()
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            _status.value = TizenStatus.Error("Enter your Samsung TV IP address")
            return
        }
        val safePort = port.coerceIn(1, 65535)
        val gen = sessionGen.incrementAndGet()
        currentHost = cleanHost
        _status.value = TizenStatus.Connecting(cleanHost)

        val secure = safePort != SamsungTizenProtocol.PORT_LEGACY
        val url = SamsungTizenProtocol.buildSocketUrl(
            host = cleanHost,
            appName = "RC",
            token = token,
            secure = secure,
            port = safePort,
        )
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (sessionGen.get() != gen) {
                    webSocket.close(1000, null)
                    return
                }
                _status.value = TizenStatus.AwaitingApproval(cleanHost)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (sessionGen.get() != gen) return
                when (val event = SamsungTizenProtocol.parseServerEvent(text)) {
                    is SamsungTizenProtocol.ServerEvent.Connected -> {
                        event.token?.let { onTokenReceived(cleanHost, it) }
                        _status.value = TizenStatus.Connected(cleanHost, safePort)
                    }
                    SamsungTizenProtocol.ServerEvent.Unauthorized -> {
                        _status.value = TizenStatus.Error("Permission denied on Samsung TV. Tap Allow on the TV.")
                        webSocket.close(1000, null)
                    }
                    is SamsungTizenProtocol.ServerEvent.Error -> {
                        _status.value = TizenStatus.Error(event.message)
                    }
                    SamsungTizenProtocol.ServerEvent.Ignored -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (sessionGen.get() != gen) return
                _status.value = TizenStatus.Error(
                    t.message?.takeIf { it.isNotBlank() } ?: "Could not reach Samsung TV on port $safePort"
                )
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (sessionGen.get() != gen) return
                if (_status.value is TizenStatus.Connected || _status.value is TizenStatus.AwaitingApproval) {
                    _status.value = TizenStatus.Idle
                }
            }
        })
    }

    fun sendRemoteAction(action: RemoteAction): Boolean {
        if (!isConnected) return false
        val keyCode = SamsungTizenProtocol.remoteActionToKeyCode(action) ?: return false
        return webSocket?.send(SamsungTizenProtocol.encodeKeyCommand(keyCode)) == true
    }

    fun sendText(text: String): Boolean {
        if (!isConnected || text.isEmpty()) return false
        return webSocket?.send(SamsungTizenProtocol.encodeTextInput(text)) == true
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        runCatching { webSocket?.close(1000, "bye") }
        runCatching { webSocket?.cancel() }
        webSocket = null
        currentHost = ""
        _status.value = TizenStatus.Idle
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
                // Accept only the explicitly connected Samsung TV host for its self-signed LAN certificate
                val expected = currentHost.trim().trim('[', ']')
                expected.isNotEmpty() && hostname.trim().trim('[', ']').equals(expected, ignoreCase = true)
            }
            .build()
    }
}
