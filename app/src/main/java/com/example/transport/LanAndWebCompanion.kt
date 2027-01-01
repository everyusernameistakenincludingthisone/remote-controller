package com.example.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Base64
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import com.example.protocol.RcWireProtocol
import com.example.util.Base64Codec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles:
 * 1. Embedded HTTP + RFC 6455 WebSocket Companion Server (port 8765) for instant browser & receiver control.
 * 2. Outgoing WebSocket Client (OkHttp) + Low-latency UDP rc.v1 sender (port 8766).
 *    All broadcasts and UDP sends run through a single bounded IO channel so the UI thread never stalls.
 * 3. mDNS / NSD discovery for `_androidtvremote2._tcp.` and `_rc._tcp.` with serialized resolve queue.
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

    @Volatile
    private var outgoingWs: WebSocket? = null
    @Volatile
    private var udpTargetAddress: InetAddress? = null
    @Volatile
    private var udpTargetPort: Int = RcWireProtocol.UDP_PORT
    private val udpSenderSocket by lazy { runCatching { DatagramSocket() }.getOrNull() }

    private val outboundQueue = Channel<String>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val outboundWorkerJob: Job = scope.launch(Dispatchers.IO) {
        for (json in outboundQueue) {
            broadcastToWebClients(json)
            outgoingWs?.send(json)
            val addr = udpTargetAddress
            if (addr != null) {
                runCatching {
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    val packet = DatagramPacket(bytes, bytes.size, addr, udpTargetPort)
                    udpSenderSocket?.send(packet)
                }
            }
        }
    }

    private var atvDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var rcDiscoveryListener: NsdManager.DiscoveryListener? = null

    private data class PendingResolve(
        val info: NsdServiceInfo,
        val transport: TransportType,
        val subtitle: String,
    )

    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<PendingResolve>()
    private val resolving = AtomicBoolean(false)
    private val connectGen = java.util.concurrent.atomic.AtomicInteger(0)
    private val discoveryGen = java.util.concurrent.atomic.AtomicInteger(0)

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
        try {
            runCatching {
                socket.soTimeout = 10_000
                val rawIn = socket.getInputStream()
                val requestLine = readAsciiLine(rawIn, maxLen = 2048) ?: return
            val headers = mutableMapOf<String, String>()
            var headerCount = 0
            while (headerCount < 64) {
                val line = readAsciiLine(rawIn, maxLen = 2048) ?: break
                if (line.isEmpty()) break
                headerCount++
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    val existing = headers[key]
                    headers[key] = if (existing == null) value else "$existing, $value"
                }
            }
            socket.soTimeout = 0
            val out = socket.getOutputStream()
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val isWsUpgradeAttempt = headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
            if (isWsUpgradeAttempt) {
                when (val check = validateWsUpgrade(requestLine, headers)) {
                    is WsUpgradeResult.Accept -> {
                        if (!isAllowedWsOrigin(headers["origin"], headers["host"]) || wsClients.size >= MAX_WS_CLIENTS) {
                            val resp = "HTTP/1.1 ${if (wsClients.size >= MAX_WS_CLIENTS) "503 Service Unavailable" else "403 Forbidden"}\r\n" +
                                "Content-Length: 0\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(resp.toByteArray(Charsets.US_ASCII))
                            out.flush()
                            socket.close()
                            return
                        }
                        val accept = computeWsAcceptKey(check.wsKey)
                        val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n"
                        out.write(handshake.toByteArray(Charsets.US_ASCII))
                        out.flush()
                        wsClients.add(out)
                        _connectedWebClients.value = wsClients.size
                        readWsFramesLoop(socket, rawIn, out)
                    }
                    is WsUpgradeResult.WrongVersion -> {
                        val resp = "HTTP/1.1 426 Upgrade Required\r\n" +
                            "Sec-WebSocket-Version: 13\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(resp.toByteArray(Charsets.US_ASCII))
                        out.flush()
                        socket.close()
                    }
                    is WsUpgradeResult.BadRequest -> {
                        val resp = "HTTP/1.1 400 Bad Request\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(resp.toByteArray(Charsets.US_ASCII))
                        out.flush()
                        socket.close()
                    }
                }
            } else if (method == "GET" || method == "HEAD") {
                val body = COMPANION_HTML.toByteArray(Charsets.UTF_8)
                val resp = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "X-Content-Type-Options: nosniff\r\n" +
                    "X-Frame-Options: DENY\r\n" +
                    "Referrer-Policy: no-referrer\r\n" +
                    "Content-Security-Policy: default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self' ws: wss:\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(resp.toByteArray(Charsets.US_ASCII))
                if (method == "GET") out.write(body)
                out.flush()
                socket.close()
            } else {
                socket.close()
            }
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readAsciiLine(input: InputStream, maxLen: Int): String? {
        val buf = ByteArrayOutputStream(128)
        while (buf.size() < maxLen) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, Charsets.ISO_8859_1)
            }
            buf.write(b)
        }
        return null
    }

    private fun readWsFramesLoop(socket: Socket, input: InputStream, out: OutputStream) {
        val fragBuffer = ByteArrayOutputStream()
        var fragActive = false
        try {
            while (!socket.isClosed) {
                val b0 = input.read()
                if (b0 == -1) break
                val fin = (b0 and 0x80) != 0
                val rsv = b0 and 0x70
                val opcode = b0 and 0x0F
                if (rsv != 0) {
                    sendWsControlFrame(out, 0x8, buildClosePayload(1002))
                    break
                }
                val b1 = input.read()
                if (b1 == -1) break
                val masked = (b1 and 0x80) != 0
                // RFC 6455 §5.1: client-to-server frames MUST be masked
                if (!masked) {
                    sendWsControlFrame(out, 0x8, buildClosePayload(1002))
                    break
                }
                var len = (b1 and 0x7F).toLong()
                val isControl = (opcode and 0x08) != 0
                if (isControl && (!fin || len > 125L)) {
                    sendWsControlFrame(out, 0x8, buildClosePayload(1002))
                    break
                }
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
                if (len < 0L || len > 65536L) {
                    sendWsControlFrame(out, 0x8, buildClosePayload(1009))
                    break
                }
                val mask = ByteArray(4)
                for (i in 0 until 4) {
                    val b = input.read()
                    if (b == -1) return
                    mask[i] = b.toByte()
                }
                val payload = ByteArray(len.toInt())
                var off = 0
                while (off < payload.size) {
                    val r = input.read(payload, off, payload.size - off)
                    if (r == -1) return
                    off += r
                }
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                when (opcode) {
                    0x8 -> { // Close -> echo close status & terminate
                        val code = if (payload.size >= 2) {
                            ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                        } else {
                            1000
                        }
                        sendWsControlFrame(out, 0x8, buildClosePayload(code))
                        break
                    }
                    0x9 -> { // Ping -> reply Pong echoing payload (RFC 6455 §5.5.2)
                        sendWsControlFrame(out, 0xA, payload)
                    }
                    0xA -> Unit // Pong -> ignore
                    0x1 -> { // Text frame (single or start of fragmented message)
                        if (fin && !fragActive) {
                            val text = decodeStrictUtf8(payload)
                            if (text == null) {
                                sendWsControlFrame(out, 0x8, buildClosePayload(1007))
                                break
                            }
                            _incomingEvents.tryEmit("WS ${socket.inetAddress.hostAddress}" to text)
                        } else if (!fin && !fragActive) {
                            fragBuffer.reset()
                            fragBuffer.write(payload)
                            fragActive = true
                        } else {
                            sendWsControlFrame(out, 0x8, buildClosePayload(1002))
                            break
                        }
                    }
                    0x0 -> { // Continuation frame
                        if (!fragActive || fragBuffer.size() + payload.size > 65536) {
                            sendWsControlFrame(out, 0x8, buildClosePayload(1002))
                            break
                        }
                        fragBuffer.write(payload)
                        if (fin) {
                            val text = decodeStrictUtf8(fragBuffer.toByteArray())
                            fragBuffer.reset()
                            fragActive = false
                            if (text == null) {
                                sendWsControlFrame(out, 0x8, buildClosePayload(1007))
                                break
                            }
                            _incomingEvents.tryEmit("WS ${socket.inetAddress.hostAddress}" to text)
                        }
                    }
                    else -> {
                        // Unsupported binary/reserved opcode
                        sendWsControlFrame(out, 0x8, buildClosePayload(1003))
                        break
                    }
                }
            }
        } finally {
            wsClients.remove(out)
            _connectedWebClients.value = wsClients.size
            runCatching { socket.close() }
        }
    }

    private fun sendWsControlFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
        val frame = buildWsFrame(opcode = opcode, payload = payload, fin = true) ?: return
        runCatching {
            synchronized(out) {
                out.write(frame)
                out.flush()
            }
        }
    }

    private fun broadcastToWebClients(json: String) {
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

    private fun buildWsTextFrame(text: String): ByteArray? =
        buildWsFrame(opcode = 0x1, payload = text.toByteArray(Charsets.UTF_8), fin = true)

    fun connectWebSocketClient(host: String, port: Int = RcWireProtocol.DEFAULT_PORT) {
        disconnectClient()
        val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
        if (cleanHost.isEmpty() || cleanHost.any { it.isWhitespace() || it == '/' || it == '@' || it == '?' || it == '#' }) return
        val safePort = port.coerceIn(1, 65535)
        val gen = connectGen.incrementAndGet()
        val urlHost = if (cleanHost.contains(':')) "[$cleanHost]" else cleanHost
        val url = "ws://$urlHost:$safePort/ws"
        _activeEndpoint.value = url
        scope.launch(Dispatchers.IO) {
            val resolved = runCatching { InetAddress.getByName(cleanHost) }.getOrNull()
            if (connectGen.get() == gen) {
                udpTargetAddress = resolved
                udpTargetPort = RcWireProtocol.UDP_PORT
            }
        }
        val req = runCatching { Request.Builder().url(url).build() }.getOrNull() ?: return
        outgoingWs = okHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (connectGen.get() == gen && outgoingWs === webSocket) {
                    _clientConnected.value = true
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (connectGen.get() == gen && outgoingWs === webSocket) {
                    _incomingEvents.tryEmit("WS $cleanHost" to text)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (connectGen.get() == gen && outgoingWs === webSocket) {
                    _clientConnected.value = false
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (connectGen.get() == gen && outgoingWs === webSocket) {
                    _clientConnected.value = false
                }
            }
        })
    }

    fun setUdpTarget(host: String, port: Int = RcWireProtocol.UDP_PORT) {
        val clean = host.trim()
        if (clean.isEmpty()) return
        val gen = connectGen.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            val resolved = runCatching { InetAddress.getByName(clean) }.getOrNull()
            if (connectGen.get() == gen) {
                udpTargetAddress = resolved
                udpTargetPort = port.coerceIn(1, 65535)
                _activeEndpoint.value = "udp://$clean:$udpTargetPort"
            }
        }
    }

    fun disconnectClient() {
        connectGen.incrementAndGet()
        runCatching { outgoingWs?.close(1000, "User disconnect") }
        outgoingWs = null
        udpTargetAddress = null
        _clientConnected.value = false
        _activeEndpoint.value = ""
    }

    /** Non-blocking enqueue onto background IO channel so UI/input never stalls. */
    fun sendJson(json: String) {
        if (wsClients.isEmpty() && outgoingWs == null && udpTargetAddress == null) return
        outboundQueue.trySend(json)
    }

    fun startMdnsDiscovery() {
        stopMdnsDiscovery()
        val gen = discoveryGen.get()
        _discoveredDevices.value = emptyList()
        val mgr = nsdManager ?: return
        atvDiscoveryListener = createDiscoveryListener(
            transport = TransportType.ATV_REMOTE_V2,
            subtitle = "Android TV / Google TV • Port 6466/6467",
            gen = gen,
        )
        rcDiscoveryListener = createDiscoveryListener(
            transport = TransportType.WIFI_LAN,
            subtitle = "RC Receiver • rc.v1",
            gen = gen,
        )
        runCatching {
            mgr.discoverServices(RcWireProtocol.ATV_SERVICE_TYPE_NSD, NsdManager.PROTOCOL_DNS_SD, atvDiscoveryListener)
        }
        runCatching {
            mgr.discoverServices(RcWireProtocol.SERVICE_TYPE_NSD, NsdManager.PROTOCOL_DNS_SD, rcDiscoveryListener)
        }
    }

    fun stopMdnsDiscovery() {
        discoveryGen.incrementAndGet()
        synchronized(resolveLock) {
            resolveQueue.clear()
        }
        resolving.set(false)
        val mgr = nsdManager ?: return
        atvDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        rcDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        atvDiscoveryListener = null
        rcDiscoveryListener = null
    }

    private fun createDiscoveryListener(
        transport: TransportType,
        subtitle: String,
        gen: Int,
    ) = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onDiscoveryStarted(serviceType: String?) = Unit
        override fun onDiscoveryStopped(serviceType: String?) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
            if (discoveryGen.get() != gen) return
            val info = serviceInfo ?: return
            val mgr = nsdManager ?: return
            synchronized(resolveLock) {
                if (resolveQueue.any { it.info.serviceName == info.serviceName }) return
                resolveQueue.addLast(PendingResolve(info, transport, subtitle))
            }
            drainResolveQueue(mgr, gen)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
    }

    private fun drainResolveQueue(mgr: NsdManager, gen: Int) {
        if (discoveryGen.get() != gen) return
        if (!resolving.compareAndSet(false, true)) return
        val next = synchronized(resolveLock) { resolveQueue.pollFirst() }
        if (next == null) {
            resolving.set(false)
            return
        }
        runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(next.info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {
                    if (discoveryGen.get() == gen) {
                        resolving.set(false)
                        drainResolveQueue(mgr, gen)
                    }
                }

                override fun onServiceResolved(resolved: NsdServiceInfo?) {
                    try {
                        if (discoveryGen.get() != gen) return
                        @Suppress("DEPRECATION")
                        val host = resolved?.host?.hostAddress
                        if (host != null) {
                            val device = DiscoveredDevice(
                                id = "${next.transport.name}_${host}_${resolved.port}",
                                name = resolved.serviceName ?: host,
                                address = host,
                                port = resolved.port,
                                transport = next.transport,
                                subtitle = next.subtitle,
                            )
                            synchronized(_discoveredDevices) {
                                val current = _discoveredDevices.value.toMutableList()
                                if (current.none { it.id == device.id }) {
                                    current.add(device)
                                    _discoveredDevices.value = current
                                }
                            }
                        }
                    } finally {
                        if (discoveryGen.get() == gen) {
                            resolving.set(false)
                            drainResolveQueue(mgr, gen)
                        }
                    }
                }
            })
        }.onFailure {
            if (discoveryGen.get() == gen) {
                resolving.set(false)
                drainResolveQueue(mgr, gen)
            }
        }
    }

    fun release() {
        stopMdnsDiscovery()
        disconnectClient()
        stopCompanionServer()
        outboundQueue.close()
        outboundWorkerJob.cancel()
        runCatching { udpSenderSocket?.close() }
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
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

    sealed interface WsUpgradeResult {
        data class Accept(val wsKey: String) : WsUpgradeResult
        data object WrongVersion : WsUpgradeResult
        data object BadRequest : WsUpgradeResult
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_WS_CLIENTS = 32

        internal fun decodeStrictUtf8(bytes: ByteArray): String? = runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()

        /**
         * Rejects cross-origin browser WebSocket upgrades (CSWSH) when an `Origin` header is sent
         * whose host does not match the HTTP `Host` header. Non-browser clients omit `Origin`.
         */
        internal fun isAllowedWsOrigin(origin: String?, hostHeader: String?): Boolean {
            val rawOrigin = origin?.trim()?.takeIf { it.isNotEmpty() } ?: return true
            val uri = runCatching { java.net.URI(rawOrigin) }.getOrNull() ?: return false
            val originHost = uri.host?.lowercase()?.trimEnd('.') ?: return false
            val originAuthority = if (uri.port > 0) "$originHost:${uri.port}" else originHost
            val expectedHost = hostHeader?.trim()?.lowercase()?.trimEnd('.') ?: return false
            val expectedHostOnly = if (expectedHost.startsWith("[")) {
                expectedHost.substringBefore(']') + "]"
            } else {
                expectedHost.substringBefore(':')
            }
            return originAuthority == expectedHost || originHost == expectedHostOnly
        }

        internal fun validateWsUpgrade(requestLine: String, headers: Map<String, String>): WsUpgradeResult {
            val parts = requestLine.trim().split(" ")
            if (parts.size < 3 || parts[0] != "GET" || !parts[2].equals("HTTP/1.1", ignoreCase = true)) {
                return WsUpgradeResult.BadRequest
            }
            val upgrade = headers["upgrade"]?.trim() ?: return WsUpgradeResult.BadRequest
            if (!upgrade.equals("websocket", ignoreCase = true)) return WsUpgradeResult.BadRequest
            val connTokens = headers["connection"]?.split(',')?.map { it.trim().lowercase() }.orEmpty()
            if (!connTokens.contains("upgrade")) return WsUpgradeResult.BadRequest
            val version = headers["sec-websocket-version"]?.trim()
            if (version != "13") return WsUpgradeResult.WrongVersion
            val wsKey = headers["sec-websocket-key"]?.trim() ?: return WsUpgradeResult.BadRequest
            val keyBytes = runCatching { Base64Codec.decode(wsKey) }.getOrNull()
                ?: return WsUpgradeResult.BadRequest
            if (keyBytes.size != 16) return WsUpgradeResult.BadRequest
            return WsUpgradeResult.Accept(wsKey)
        }

        internal fun computeWsAcceptKey(wsKey: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((wsKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64Codec.encode(digest)
        }

        internal fun buildWsFrame(opcode: Int, payload: ByteArray, fin: Boolean = true): ByteArray? {
            val firstByte = ((if (fin) 0x80 else 0) or (opcode and 0x0F)).toByte()
            val header = when {
                payload.size <= 125 -> byteArrayOf(firstByte, payload.size.toByte())
                payload.size <= 65535 -> byteArrayOf(
                    firstByte,
                    126,
                    ((payload.size ushr 8) and 0xFF).toByte(),
                    (payload.size and 0xFF).toByte(),
                )
                else -> return null
            }
            return header + payload
        }

        internal fun buildClosePayload(statusCode: Int): ByteArray = byteArrayOf(
            ((statusCode ushr 8) and 0xFF).toByte(),
            (statusCode and 0xFF).toByte(),
        )

        private val COMPANION_HTML = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>RC Browser Companion (rc.v1)</title>
              <style>
                :root { color-scheme: dark; font-family: ui-sans-serif, system-ui, sans-serif; }
                body { margin: 0; padding: 24px; background: #000000; color: #e8f4f8; }
                .wrap { max-width: 920px; margin: 0 auto; display: grid; gap: 16px; }
                .card { background: #0c0c10; border: 1px solid #163b42; border-radius: 20px; padding: 18px; }
                .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; background: #002830; color: #00e5ff; border: 1px solid #00e5ff; font-size: 12px; font-weight: 700; }
                #cursor { width: 16px; height: 16px; border-radius: 50%; background: #00e5ff; position: fixed; pointer-events: none; transform: translate(-50%,-50%); box-shadow: 0 0 18px #00e5ff; }
                .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 12px; }
                pre { margin: 0; font-family: ui-monospace, SFMono-Regular, monospace; font-size: 12px; color: #7ef7ff; white-space: pre-wrap; max-height: 220px; overflow: auto; }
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
                  let d;
                  try { d = JSON.parse(e.data); } catch (_) { return; }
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
