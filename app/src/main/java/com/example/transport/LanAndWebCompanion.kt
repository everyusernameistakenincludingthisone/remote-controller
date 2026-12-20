package com.example.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Base64
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import com.example.protocol.RcWireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Handles:
 * 1. Embedded HTTP + RFC 6455 WebSocket Companion Server (port 8765) for instant browser & receiver control.
 * 2. Outgoing WebSocket Client (OkHttp) + Low-latency UDP rc.v1 sender (port 8766).
 * 3. mDNS / NSD discovery for `_androidtvremote2._tcp.` and `_rc._tcp.`.
 * 4. Built-in Android-to-Android Receiver Mode (UDP 8766 + WebSocket 8765).
 */
class LanAndWebCompanion(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val okHttp = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()

    private val _localIp = MutableStateFlow(detectLocalIpv4())
    val localIp: StateFlow<String> = _localIp.asStateFlow()

    private val _serverRunning = MutableStateFlow(false)
    val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

    private val _connectedWebClients = MutableStateFlow(0)
    val connectedWebClients: StateFlow<Int> = _connectedWebClients.asStateFlow()

    private val _clientConnected = MutableStateFlow(false)
    val clientConnected: StateFlow<Boolean> = _clientConnected.asStateFlow()

    private val _activeEndpoint = MutableStateFlow("")
    val activeEndpoint: StateFlow<String> = _activeEndpoint.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private val _incomingEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    val incomingEvents: SharedFlow<Pair<String, String>> = _incomingEvents.asSharedFlow()

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var udpReceiverSocket: DatagramSocket? = null
    private var udpReceiverJob: Job? = null
    private val wsClients = CopyOnWriteArrayList<OutputStream>()

    private var outgoingWs: WebSocket? = null
    private var udpTargetAddress: InetAddress? = null
    private var udpTargetPort: Int = RcWireProtocol.UDP_PORT
    private val udpSenderSocket by lazy { runCatching { DatagramSocket() }.getOrNull() }

    private var atvDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var rcDiscoveryListener: NsdManager.DiscoveryListener? = null

    fun refreshLocalIp(): String {
        val ip = detectLocalIpv4()
        _localIp.value = ip
        return ip
    }

    fun startCompanionServer(port: Int = RcWireProtocol.DEFAULT_PORT) {
        if (_serverRunning.value) return
        refreshLocalIp()
        serverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val ss = ServerSocket(port)
                serverSocket = ss
                _serverRunning.value = true
                startUdpReceiver(RcWireProtocol.UDP_PORT)
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { handleHttpOrWsClient(client) }
                }
            }.onFailure {
                _serverRunning.value = false
            }
        }
    }

    fun stopCompanionServer() {
        _serverRunning.value = false
        serverJob?.cancel()
        serverJob = null
        wsClients.forEach { runCatching { it.close() } }
        wsClients.clear()
        _connectedWebClients.value = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        udpReceiverJob?.cancel()
        runCatching { udpReceiverSocket?.close() }
        udpReceiverSocket = null
    }

    private fun startUdpReceiver(port: Int) {
        udpReceiverJob?.cancel()
        udpReceiverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val sock = DatagramSocket(port)
                udpReceiverSocket = sock
                val buf = ByteArray(4096)
                while (isActive && !sock.isClosed) {
                    val packet = DatagramPacket(buf, buf.size)
                    sock.receive(packet)
                    val msg = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val src = "UDP ${packet.address.hostAddress}"
                    _incomingEvents.tryEmit(src to msg)
                }
            }
        }
    }

    private fun handleHttpOrWsClient(socket: Socket) {
        runCatching {
            socket.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine()?.take(2048) ?: return
            val headers = mutableMapOf<String, String>()
            var headerCount = 0
            while (headerCount < 64) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.length > 2048) return
                headerCount++
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
            socket.soTimeout = 0
            val out = socket.getOutputStream()
            val wsKey = headers["sec-websocket-key"]
            if (wsKey != null &&
                wsKey.length in 16..64 &&
                headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
            ) {
                val accept = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    Base64.NO_WRAP,
                )
                val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n"
                out.write(handshake.toByteArray())
                out.flush()
                wsClients.add(out)
                _connectedWebClients.value = wsClients.size
                readWsFramesLoop(socket, out)
            } else if (requestLine.startsWith("GET ")) {
                val body = COMPANION_HTML.toByteArray(Charsets.UTF_8)
                val resp = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "X-Content-Type-Options: nosniff\r\n" +
                    "X-Frame-Options: DENY\r\n" +
                    "Referrer-Policy: no-referrer\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.write(body)
                out.flush()
                socket.close()
            } else {
                socket.close()
            }
        }.onFailure {
            runCatching { socket.close() }
        }
    }

    private fun readWsFramesLoop(socket: Socket, out: OutputStream) {
        val input = socket.getInputStream()
        try {
            while (!socket.isClosed) {
                val b0 = input.read()
                if (b0 == -1) break
                val opcode = b0 and 0x0F
                if (opcode == 0x8) break // Close frame
                val b1 = input.read()
                if (b1 == -1) break
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    val hi = input.read()
                    val lo = input.read()
                    if (hi == -1 || lo == -1) break
                    len = ((hi shl 8) or lo).toLong()
                } else if (len == 127L) {
                    var l = 0L
                    for (i in 0 until 8) {
                        val b = input.read()
                        if (b == -1) return
                        l = (l shl 8) or (b.toLong() and 0xFF)
                    }
                    len = l
                }
                if (len < 0L || len > 65536L) break
                val mask = if (masked) {
                    val m = ByteArray(4)
                    for (i in 0 until 4) {
                        val b = input.read()
                        if (b == -1) return
                        m[i] = b.toByte()
                    }
                    m
                } else null
                val payload = ByteArray(len.toInt())
                var off = 0
                while (off < payload.size) {
                    val r = input.read(payload, off, payload.size - off)
                    if (r == -1) return
                    off += r
                }
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    }
                }
                if (opcode == 0x1) {
                    val text = String(payload, Charsets.UTF_8)
                    _incomingEvents.tryEmit("WS ${socket.inetAddress.hostAddress}" to text)
                }
            }
        } finally {
            wsClients.remove(out)
            _connectedWebClients.value = wsClients.size
            runCatching { socket.close() }
        }
    }

    fun broadcastToWebClients(json: String) {
        if (wsClients.isEmpty()) return
        val frame = buildWsTextFrame(json) ?: return
        wsClients.forEach { stream ->
            val ok = runCatching {
                synchronized(stream) {
                    stream.write(frame)
                    stream.flush()
                }
            }.isSuccess
            if (!ok) wsClients.remove(stream)
        }
        _connectedWebClients.value = wsClients.size
    }

    private fun buildWsTextFrame(text: String): ByteArray? {
        val data = text.toByteArray(Charsets.UTF_8)
        val header = when {
            data.size <= 125 -> byteArrayOf(0x81.toByte(), data.size.toByte())
            data.size <= 65535 -> byteArrayOf(
                0x81.toByte(),
                126,
                ((data.size ushr 8) and 0xFF).toByte(),
                (data.size and 0xFF).toByte(),
            )
            else -> return null
        }
        return header + data
    }

    fun connectWebSocketClient(host: String, port: Int = RcWireProtocol.DEFAULT_PORT) {
        disconnectClient()
        val cleanHost = host.trim()
        val url = "ws://$cleanHost:$port/ws"
        _activeEndpoint.value = url
        scope.launch(Dispatchers.IO) {
            udpTargetAddress = runCatching { InetAddress.getByName(cleanHost) }.getOrNull()
            udpTargetPort = RcWireProtocol.UDP_PORT
        }
        val req = Request.Builder().url(url).build()
        outgoingWs = okHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _clientConnected.value = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                _incomingEvents.tryEmit("WS $cleanHost" to text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _clientConnected.value = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _clientConnected.value = false
            }
        })
    }

    fun setUdpTarget(host: String, port: Int = RcWireProtocol.UDP_PORT) {
        scope.launch(Dispatchers.IO) {
            udpTargetAddress = runCatching { InetAddress.getByName(host.trim()) }.getOrNull()
            udpTargetPort = port
            _activeEndpoint.value = "udp://${host.trim()}:$port"
        }
    }

    fun disconnectClient() {
        runCatching { outgoingWs?.close(1000, "User disconnect") }
        outgoingWs = null
        udpTargetAddress = null
        _clientConnected.value = false
        _activeEndpoint.value = ""
    }

    fun sendJson(json: String) {
        broadcastToWebClients(json)
        outgoingWs?.send(json)
        val addr = udpTargetAddress
        if (addr != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    val packet = DatagramPacket(bytes, bytes.size, addr, udpTargetPort)
                    udpSenderSocket?.send(packet)
                }
            }
        }
    }

    fun startMdnsDiscovery() {
        stopMdnsDiscovery()
        _discoveredDevices.value = emptyList()
        val mgr = nsdManager ?: return
        atvDiscoveryListener = createDiscoveryListener(
            serviceType = RcWireProtocol.ATV_SERVICE_TYPE_NSD,
            transport = TransportType.ATV_REMOTE_V2,
            subtitle = "Android TV / Google TV • Port 6466/6467",
        )
        rcDiscoveryListener = createDiscoveryListener(
            serviceType = RcWireProtocol.SERVICE_TYPE_NSD,
            transport = TransportType.WIFI_LAN,
            subtitle = "RC Receiver • rc.v1",
        )
        runCatching {
            mgr.discoverServices(RcWireProtocol.ATV_SERVICE_TYPE_NSD, NsdManager.PROTOCOL_DNS_SD, atvDiscoveryListener)
        }
        runCatching {
            mgr.discoverServices(RcWireProtocol.SERVICE_TYPE_NSD, NsdManager.PROTOCOL_DNS_SD, rcDiscoveryListener)
        }
    }

    fun stopMdnsDiscovery() {
        val mgr = nsdManager ?: return
        atvDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        rcDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        atvDiscoveryListener = null
        rcDiscoveryListener = null
    }

    private fun createDiscoveryListener(
        serviceType: String,
        transport: TransportType,
        subtitle: String,
    ) = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onDiscoveryStarted(serviceType: String?) = Unit
        override fun onDiscoveryStopped(serviceType: String?) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
            val info = serviceInfo ?: return
            runCatching {
                nsdManager?.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo?) {
                        val host = resolved?.host?.hostAddress ?: return
                        val device = DiscoveredDevice(
                            id = "${transport.name}_${host}_${resolved.port}",
                            name = resolved.serviceName ?: host,
                            address = host,
                            port = resolved.port,
                            transport = transport,
                            subtitle = subtitle,
                        )
                        val current = _discoveredDevices.value.toMutableList()
                        if (current.none { it.id == device.id }) {
                            current.add(device)
                            _discoveredDevices.value = current
                        }
                    }
                })
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
    }

    fun release() {
        stopMdnsDiscovery()
        disconnectClient()
        stopCompanionServer()
        runCatching { udpSenderSocket?.close() }
    }

    private fun detectLocalIpv4(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress ?: "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    companion object {
        private val COMPANION_HTML = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>RC Browser Companion (rc.v1)</title>
              <style>
                :root { color-scheme: dark; font-family: ui-sans-serif, system-ui, sans-serif; }
                body { margin: 0; padding: 24px; background: #090e11; color: #e0e6e9; }
                .wrap { max-width: 920px; margin: 0 auto; display: grid; gap: 16px; }
                .card { background: #141e24; border: 1px solid #26343c; border-radius: 20px; padding: 18px; }
                .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; background: #004f5b; color: #97f0ff; font-size: 12px; font-weight: 700; }
                #cursor { width: 16px; height: 16px; border-radius: 50%; background: #00dcf8; position: fixed; pointer-events: none; transform: translate(-50%,-50%); box-shadow: 0 0 18px #00dcf8; }
                .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 12px; }
                pre { margin: 0; font-family: ui-monospace, SFMono-Regular, monospace; font-size: 12px; color: #97f0ff; white-space: pre-wrap; max-height: 220px; overflow: auto; }
              </style>
            </head>
            <body>
              <div id="cursor" style="left:50vw;top:50vh"></div>
              <div class="wrap">
                <div class="card">
                  <span class="badge" id="status">CONNECTING…</span>
                  <h1 style="margin:10px 0 4px">RC Browser Companion</h1>
                  <p style="margin:0;opacity:.75">W3C Gamepad API • Pointer Lock 2.0 • UI Events KeyboardEvent • RFC 6455 WebSocket (rc.v1)</p>
                </div>
                <div class="grid">
                  <div class="card"><strong>Last Remote / Key</strong><pre id="lastKey">Waiting…</pre></div>
                  <div class="card"><strong>Pointer Delta</strong><pre id="lastMouse">dx=0 dy=0 wheel=0</pre></div>
                  <div class="card"><strong>Standard Gamepad</strong><pre id="lastPad">L(0.00, 0.00) R(0.00, 0.00)</pre></div>
                </div>
                <div class="card"><strong>Live Packet Stream</strong><pre id="log"></pre></div>
              </div>
              <script>
                let cx = innerWidth / 2, cy = innerHeight / 2;
                const cursor = document.getElementById('cursor');
                const status = document.getElementById('status');
                const log = document.getElementById('log');
                const ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
                ws.onopen = () => status.textContent = 'LIVE • CONNECTED TO RC';
                ws.onclose = () => status.textContent = 'DISCONNECTED';
                ws.onmessage = (e) => {
                  const d = JSON.parse(e.data);
                  if (d.t === 'mouse_move') {
                    cx = Math.max(8, Math.min(innerWidth - 8, cx + d.movementX));
                    cy = Math.max(8, Math.min(innerHeight - 8, cy + d.movementY));
                    cursor.style.left = cx + 'px'; cursor.style.top = cy + 'px';
                    if (d.wheelY) window.scrollBy(0, d.wheelY * 24);
                    document.getElementById('lastMouse').textContent = 'dx=' + d.movementX + ' dy=' + d.movementY + ' wheel=' + d.wheelY;
                  } else if (d.t === 'remote' || d.t === 'key' || d.t === 'text') {
                    document.getElementById('lastKey').textContent = JSON.stringify(d, null, 2);
                  } else if (d.t === 'gamepad') {
                    const a = d.axes || [0,0,0,0];
                    document.getElementById('lastPad').textContent = 'L(' + a[0].toFixed(2) + ', ' + a[1].toFixed(2) + ') R(' + a[2].toFixed(2) + ', ' + a[3].toFixed(2) + ') hat=' + d.hat;
                  }
                  log.textContent = e.data + '\n' + log.textContent.slice(0, 2400);
                };
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
