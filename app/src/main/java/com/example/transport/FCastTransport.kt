package com.example.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import com.example.protocol.FCastProtocol
import com.example.protocol.FCastV4FlatBuf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Strict FCast Protocol v4 (by FUTO) Sender & Receiver engine.
 * - Handshake: plaintext TCP 46899 `Version` (opcode 11). Peers reporting `< 4` are rejected cleanly.
 * - Transport: in-place TLS 1.3 (or TLS 1.2 on older stacks) with SHA-256 SPKI fingerprint pinning
 *   when provided via mDNS TXT (`fp`) or `fcast://r/` QR URL.
 * - Wire format: `Flatbuf` (opcode 20) + `Resource` (opcode 21), max 512 KiB per frame.
 * - Serialized NSD resolution queue avoids Android's `FAILURE_ALREADY_ACTIVE` (code 3) drop.
 */
class FCastTransport(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    sealed interface SenderStatus {
        data object Idle : SenderStatus
        data class Connecting(val host: String) : SenderStatus
        data class Connected(
            val host: String,
            val name: String,
            val version: Int,
            val encryptedTls13: Boolean = true,
            val fingerprint: String = "",
        ) : SenderStatus
        data class Error(val message: String) : SenderStatus
    }

    data class ReceiverMediaState(
        val active: Boolean = false,
        val container: String = "",
        val url: String? = null,
        val title: String? = null,
        val playbackState: Int = FCastProtocol.STATE_IDLE,
        val seekRequestSeconds: Double? = null,
        val volume: Double = 1.0,
        val speed: Double = 1.0,
    )

    private data class ReceiverClientSession(
        val out: OutputStream,
        val socket: Socket,
    )

    // Sender state
    private val _senderStatus = MutableStateFlow<SenderStatus>(SenderStatus.Idle)
    val senderStatus: StateFlow<SenderStatus> = _senderStatus.asStateFlow()

    private val _discoveredReceivers = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredReceivers: StateFlow<List<DiscoveredDevice>> = _discoveredReceivers.asStateFlow()

    private val discoveredFingerprints = ConcurrentHashMap<String, String>()

    private val _senderPlayback = MutableStateFlow(FCastProtocol.PlaybackStateUpdate())
    val senderPlayback: StateFlow<FCastProtocol.PlaybackStateUpdate> = _senderPlayback.asStateFlow()

    private val _senderVolume = MutableStateFlow(1.0)
    val senderVolume: StateFlow<Double> = _senderVolume.asStateFlow()

    private val _senderError = MutableStateFlow<String?>(null)
    val senderError: StateFlow<String?> = _senderError.asStateFlow()

    // Receiver state
    private val _receiverRunning = MutableStateFlow(false)
    val receiverRunning: StateFlow<Boolean> = _receiverRunning.asStateFlow()

    private val _receiverClientCount = MutableStateFlow(0)
    val receiverClientCount: StateFlow<Int> = _receiverClientCount.asStateFlow()

    private val _receiverFingerprint = MutableStateFlow("")
    val receiverFingerprint: StateFlow<String> = _receiverFingerprint.asStateFlow()

    private val _receiverMedia = MutableStateFlow(ReceiverMediaState())
    val receiverMedia: StateFlow<ReceiverMediaState> = _receiverMedia.asStateFlow()

    private val connectAttemptId = AtomicLong(0L)
    @Volatile
    private var senderSocket: Socket? = null
    @Volatile
    private var senderOut: OutputStream? = null
    private var senderReadJob: Job? = null
    private var senderPingJob: Job? = null

    private var receiverServer: ServerSocket? = null
    private var receiverJob: Job? = null
    private val receiverClients = CopyOnWriteArrayList<ReceiverClientSession>()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    // Serialized NSD resolve queue prevents FAILURE_ALREADY_ACTIVE (code 3)
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)

    // ==================== Sender ====================

    fun startDiscovery() {
        stopDiscovery()
        _discoveredReceivers.value = emptyList()
        discoveredFingerprints.clear()
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                val lostName = serviceInfo?.serviceName ?: return
                synchronized(_discoveredReceivers) {
                    _discoveredReceivers.value = _discoveredReceivers.value.filterNot { it.name == lostName }
                }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                val info = serviceInfo ?: return
                enqueueResolve(mgr, info)
            }
        }
        discoveryListener = listener
        runCatching {
            mgr.discoverServices(FCastProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun enqueueResolve(mgr: NsdManager, info: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (resolveQueue.any { it.serviceName == info.serviceName }) return
            resolveQueue.addLast(info)
        }
        drainResolveQueue(mgr)
    }

    private fun drainResolveQueue(mgr: NsdManager) {
        if (!resolving.compareAndSet(false, true)) return
        val next = synchronized(resolveLock) { resolveQueue.pollFirst() }
        if (next == null) {
            resolving.set(false)
            return
        }
        runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {
                    resolving.set(false)
                    drainResolveQueue(mgr)
                }

                override fun onServiceResolved(resolved: NsdServiceInfo?) {
                    try {
                        @Suppress("DEPRECATION")
                        val host = resolved?.host?.hostAddress
                        if (host != null && resolved != null) {
                            val port = if (resolved.port > 0) resolved.port else FCastProtocol.DEFAULT_PORT
                            val attrs = runCatching { resolved.attributes }.getOrNull().orEmpty()
                            val ver = attrs["v"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0
                            // FCast v4 only — ignore legacy pre-v4 receivers advertised via mDNS
                            if (ver in 1 until FCastProtocol.PROTOCOL_VERSION) return
                            val fp = attrs["fp"]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                            val devId = "fcast_${host}_$port"
                            if (fp != null) discoveredFingerprints[devId] = fp
                            val dev = DiscoveredDevice(
                                id = devId,
                                name = resolved.serviceName ?: host,
                                address = host,
                                port = port,
                                transport = TransportType.WIFI_LAN,
                                subtitle = "FCast v4 • TLS 1.3 • Port $port",
                            )
                            synchronized(_discoveredReceivers) {
                                val list = _discoveredReceivers.value.toMutableList()
                                list.removeAll { it.id == dev.id }
                                list.add(dev)
                                _discoveredReceivers.value = list
                            }
                        }
                    } finally {
                        resolving.set(false)
                        drainResolveQueue(mgr)
                    }
                }
            })
        }.onFailure {
            resolving.set(false)
            drainResolveQueue(mgr)
        }
    }

    fun stopDiscovery() {
        synchronized(resolveLock) {
            resolveQueue.clear()
        }
        resolving.set(false)
        discoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }

    suspend fun connectSender(
        host: String,
        port: Int = FCastProtocol.DEFAULT_PORT,
        name: String = host,
        pinnedFingerprint: String? = null,
    ) = withContext(Dispatchers.IO) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            val msg = "Enter an FCast v4 receiver IP address."
            _senderError.value = msg
            _senderStatus.value = SenderStatus.Error(msg)
            return@withContext
        }
        val safePort = port.coerceIn(1, 65535)
        val effectivePin = pinnedFingerprint?.takeIf { it.isNotBlank() }
            ?: discoveredFingerprints["fcast_${cleanHost}_$safePort"]

        val attemptId = connectAttemptId.incrementAndGet()
        closeSenderTransportOnly()
        _senderError.value = null
        _senderStatus.value = SenderStatus.Connecting(cleanHost)

        val result = attemptConnectV4(
            attemptId = attemptId,
            cleanHost = cleanHost,
            safePort = safePort,
            name = name.ifBlank { cleanHost },
            effectivePin = effectivePin,
        )

        result.onFailure { err ->
            if (connectAttemptId.get() == attemptId) {
                closeSenderTransportOnly()
                val msg = "FCast v4 connect failed ($cleanHost:$safePort): ${err.message ?: "Check receiver & same Wi-Fi"}"
                _senderError.value = msg
                _senderStatus.value = SenderStatus.Error(msg)
            }
        }
    }

    private fun attemptConnectV4(
        attemptId: Long,
        cleanHost: String,
        safePort: Int,
        name: String,
        effectivePin: String?,
    ): Result<Unit> = runCatching {
        val plain = Socket()
        plain.tcpNoDelay = true
        plain.connect(InetSocketAddress(cleanHost, safePort), 5000)
        plain.soTimeout = 6_000

        val plainOut = plain.getOutputStream()
        val plainIn = plain.getInputStream()

        // 1. Plaintext Version handshake (opcode 11) — strictly requires v4+
        FCastProtocol.writePacket(
            plainOut,
            FCastProtocol.OP_VERSION,
            FCastProtocol.versionBody(FCastProtocol.PROTOCOL_VERSION),
        )
        val peerVerPkt = FCastProtocol.readPacket(plainIn)
            ?: run {
                runCatching { plain.close() }
                throw IllegalStateException("Receiver closed handshake without replying.")
            }
        val peerVer = if (peerVerPkt.opcode == FCastProtocol.OP_VERSION) {
            FCastProtocol.parseVersion(peerVerPkt.bodyJson) ?: 0
        } else {
            0
        }
        if (peerVer < FCastProtocol.PROTOCOL_VERSION) {
            runCatching { plain.close() }
            throw UnsupportedOperationException(
                "Receiver advertised FCast v$peerVer; only FCast v4 (TLS 1.3) is supported."
            )
        }
        plain.soTimeout = 0

        if (connectAttemptId.get() != attemptId) {
            runCatching { plain.close() }
            return@runCatching
        }

        // 2. Mandatory in-place TLS 1.3 upgrade + real FCast.V4 SenderIntroduction (union id 6)
        val (sslSock, peerFp) = FCastV4Tls.upgradeClientSocket(plain, effectivePin)
        val negotiatedProto = runCatching { sslSock.session?.protocol }.getOrNull().orEmpty()
        val activeOut = sslSock.getOutputStream()
        val activeIn = sslSock.getInputStream()

        FCastV4FlatBuf.writeBinaryPacket(
            activeOut,
            FCastProtocol.OP_FLATBUF,
            FCastV4FlatBuf.encodeSenderIntroduction(
                displayName = sanitizeMdnsName("RC-${Build.MODEL}"),
                appName = "RC",
                appVersion = "1.0",
            ),
        )

        if (connectAttemptId.get() != attemptId) {
            runCatching { sslSock.close() }
            return@runCatching
        }

        senderSocket = sslSock
        senderOut = activeOut
        val connectedAtMs = System.currentTimeMillis()
        _senderStatus.value = SenderStatus.Connected(
            host = cleanHost,
            name = name,
            version = FCastProtocol.PROTOCOL_VERSION,
            encryptedTls13 = negotiatedProto == "TLSv1.3",
            fingerprint = peerFp,
        )

        senderReadJob = scope.launch(Dispatchers.IO) {
            val readError = try {
                readSenderLoopV4(sslSock, activeIn, activeOut)
                null
            } catch (t: Throwable) {
                t
            }
            if (connectAttemptId.get() == attemptId && _senderStatus.value is SenderStatus.Connected) {
                closeSenderTransportOnly()
                val elapsed = System.currentTimeMillis() - connectedAtMs
                val reason = when {
                    readError?.message?.isNotBlank() == true -> "Connection lost: ${readError.message}"
                    elapsed < 2000L ->
                        "Receiver closed ${negotiatedProto.ifBlank { "TLS v4" }} session right after handshake on port $safePort. " +
                            "Update Windows FCast Receiver to the latest v4 build and verify port 46899 (or scan its QR)."
                    else -> "Disconnected by receiver ($cleanHost:$safePort)."
                }
                _senderError.value = reason
                _senderStatus.value = SenderStatus.Error(reason)
            }
        }

        // Official FCast v4 heartbeat uses raw OP_PING (12), replied with OP_PONG (13)
        senderPingJob = scope.launch(Dispatchers.IO) {
            while (isActive && !sslSock.isClosed && connectAttemptId.get() == attemptId) {
                delay(10_000)
                runCatching {
                    FCastV4FlatBuf.writeBinaryPacket(activeOut, FCastProtocol.OP_PING, ByteArray(0))
                }
            }
        }
    }

    private fun readSenderLoopV4(sock: Socket, input: InputStream, out: OutputStream) {
        while (!sock.isClosed) {
            val pkt = FCastV4FlatBuf.readBinaryPacket(input) ?: break
            when (pkt.opcode) {
                FCastProtocol.OP_PING -> runCatching {
                    FCastV4FlatBuf.writeBinaryPacket(out, FCastProtocol.OP_PONG, ByteArray(0))
                }
                FCastProtocol.OP_FLATBUF -> {
                    val msg = FCastV4FlatBuf.decodeFlatBufMessage(pkt.bytes) ?: continue
                    when (msg.type) {
                        FCastV4FlatBuf.MSG_PROGRESS_CHANGED -> {
                            runCatching { JSONObject(msg.jsonPayload) }.getOrNull()?.let { obj ->
                                _senderPlayback.value = _senderPlayback.value.copy(
                                    time = obj.optDouble("time", _senderPlayback.value.time),
                                    duration = obj.optDouble("duration", _senderPlayback.value.duration),
                                )
                            }
                        }
                        FCastV4FlatBuf.MSG_PLAYBACK_STATE_CHANGED -> {
                            runCatching { JSONObject(msg.jsonPayload) }.getOrNull()?.let { obj ->
                                _senderPlayback.value = _senderPlayback.value.copy(
                                    state = obj.optInt("state", _senderPlayback.value.state),
                                )
                            }
                        }
                        FCastV4FlatBuf.MSG_SPEED_CHANGED -> {
                            runCatching { JSONObject(msg.jsonPayload) }.getOrNull()?.let { obj ->
                                _senderPlayback.value = _senderPlayback.value.copy(
                                    speed = obj.optDouble("speed", _senderPlayback.value.speed),
                                )
                            }
                        }
                        FCastV4FlatBuf.MSG_VOLUME_CHANGED -> {
                            FCastProtocol.parseVolumeUpdate(msg.jsonPayload)?.let {
                                _senderVolume.value = it
                            }
                        }
                        FCastV4FlatBuf.MSG_STOP_PLAYBACK -> {
                            _senderPlayback.value = FCastProtocol.PlaybackStateUpdate(state = FCastProtocol.STATE_IDLE)
                        }
                    }
                }
            }
        }
    }

    private fun closeSenderTransportOnly() {
        senderPingJob?.cancel()
        senderReadJob?.cancel()
        senderPingJob = null
        senderReadJob = null
        runCatching { senderSocket?.close() }
        senderSocket = null
        senderOut = null
    }

    fun disconnectSender() {
        connectAttemptId.incrementAndGet()
        closeSenderTransportOnly()
        _senderError.value = null
        _senderStatus.value = SenderStatus.Idle
    }

    fun sendPlay(req: FCastProtocol.PlayRequest) =
        sendFlatBufV4(FCastV4FlatBuf.encodeLoad(req))

    fun sendPause() = sendFlatBufV4(FCastV4FlatBuf.encodePlaybackStateChanged(FCastProtocol.STATE_PAUSED))
    fun sendResume() = sendFlatBufV4(FCastV4FlatBuf.encodePlaybackStateChanged(FCastProtocol.STATE_PLAYING))
    fun sendStop() = sendFlatBufV4(FCastV4FlatBuf.encodeStopPlayback())
    fun sendSeek(seconds: Double) = sendFlatBufV4(FCastV4FlatBuf.encodeProgressChanged(seconds))

    fun sendSetVolume(volume: Double) {
        val v = volume.coerceIn(0.0, 1.0)
        _senderVolume.value = v
        sendFlatBufV4(FCastV4FlatBuf.encodeVolumeChanged(v))
    }

    fun sendSetSpeed(speed: Double) = sendFlatBufV4(FCastV4FlatBuf.encodeSpeedChanged(speed))

    fun sendResource(requestId: Int, data: ByteArray) {
        val out = senderOut ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val frame = FCastV4FlatBuf.encodeResourcePacket(requestId, data)
                synchronized(out) {
                    out.write(frame)
                    out.flush()
                }
            }.onFailure { _senderError.value = "FCast v4 resource error: ${it.message}" }
        }
    }

    private fun sendFlatBufV4(fb: ByteArray) {
        val out = senderOut ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                FCastV4FlatBuf.writeBinaryPacket(out, FCastProtocol.OP_FLATBUF, fb)
            }.onFailure { _senderError.value = "FCast v4 send error: ${it.message}" }
        }
    }

    // ==================== Receiver (FCast v4 TLS 1.3 only) ====================

    fun startReceiver(port: Int = FCastProtocol.DEFAULT_PORT) {
        if (_receiverRunning.value) return
        receiverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val identity = FCastV4Tls.getOrCreateReceiverIdentity()
                _receiverFingerprint.value = identity.fingerprintB64
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                receiverServer = ss
                _receiverRunning.value = true
                registerNsdReceiver(ss.localPort, identity.fingerprintB64)
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { handleReceiverClient(client, identity) }
                }
            }.onFailure {
                _receiverRunning.value = false
            }
        }
    }

    fun stopReceiver() {
        _receiverRunning.value = false
        unregisterNsdReceiver()
        receiverJob?.cancel()
        receiverClients.forEach { runCatching { it.socket.close() } }
        receiverClients.clear()
        _receiverClientCount.value = 0
        runCatching { receiverServer?.close() }
        receiverServer = null
        _receiverMedia.value = ReceiverMediaState()
    }

    suspend fun buildConnectionUrlAsync(
        hostIp: String,
        port: Int = FCastProtocol.DEFAULT_PORT,
    ): String = withContext(Dispatchers.IO) {
        val cleanIp = hostIp.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val fp = _receiverFingerprint.value.ifBlank {
            runCatching { FCastV4Tls.getOrCreateReceiverIdentity().fingerprintB64 }.getOrDefault("")
        }
        FCastV4FlatBuf.buildConnectionUrl(
            FCastV4FlatBuf.ConnectionUrlInfo(
                name = sanitizeMdnsName("RC-${Build.MODEL}"),
                addresses = listOf(cleanIp),
                port = port,
                version = FCastProtocol.PROTOCOL_VERSION,
                fingerprint = fp.takeIf { it.isNotBlank() },
            )
        )
    }

    private fun handleReceiverClient(plain: Socket, identity: FCastV4Tls.ReceiverIdentity) {
        var activeSock: Socket = plain
        var session: ReceiverClientSession? = null
        try {
            plain.soTimeout = 10_000
            val plainOut = plain.getOutputStream()
            val plainIn = plain.getInputStream()

            // Announce FCast v4 in plaintext and reject pre-v4 clients strictly
            FCastProtocol.writePacket(
                plainOut,
                FCastProtocol.OP_VERSION,
                FCastProtocol.versionBody(FCastProtocol.PROTOCOL_VERSION),
            )
            val clientVerPkt = FCastProtocol.readPacket(plainIn) ?: return
            val clientVer = if (clientVerPkt.opcode == FCastProtocol.OP_VERSION) {
                FCastProtocol.parseVersion(clientVerPkt.bodyJson) ?: 0
            } else {
                0
            }
            if (clientVer < FCastProtocol.PROTOCOL_VERSION) {
                runCatching {
                    FCastProtocol.writePacket(
                        plainOut,
                        FCastProtocol.OP_PLAYBACK_ERROR,
                        FCastProtocol.playbackErrorBody("FCast v4 required"),
                    )
                }
                return
            }
            plain.soTimeout = 0

            activeSock = FCastV4Tls.upgradeServerSocket(plain, identity)
            val out = activeSock.getOutputStream()
            val input = activeSock.getInputStream()
            session = ReceiverClientSession(out, activeSock)
            receiverClients.add(session)
            _receiverClientCount.value = receiverClients.size

            FCastV4FlatBuf.writeBinaryPacket(
                out,
                FCastProtocol.OP_FLATBUF,
                FCastV4FlatBuf.encodeReceiverIntroduction(
                    displayName = sanitizeMdnsName("RC-${Build.MODEL}"),
                    appName = "RC",
                    appVersion = "1.0",
                ),
            )
            handleReceiverV4Loop(activeSock, input, out)
        } catch (_: Throwable) {
            // Client disconnected or TLS rejected
        } finally {
            session?.let { receiverClients.remove(it) }
            _receiverClientCount.value = receiverClients.size
            runCatching { activeSock.close() }
        }
    }

    private fun handleReceiverV4Loop(sock: Socket, input: InputStream, out: OutputStream) {
        while (!sock.isClosed) {
            val pkt = FCastV4FlatBuf.readBinaryPacket(input) ?: break
            when (pkt.opcode) {
                FCastProtocol.OP_PING -> FCastV4FlatBuf.writeBinaryPacket(out, FCastProtocol.OP_PONG, ByteArray(0))
                FCastProtocol.OP_FLATBUF -> {
                    val msg = FCastV4FlatBuf.decodeFlatBufMessage(pkt.bytes) ?: continue
                    when (msg.type) {
                        FCastV4FlatBuf.MSG_LOAD -> applyPlayRequest(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_STOP_PLAYBACK -> applyStop()
                        FCastV4FlatBuf.MSG_PLAYBACK_STATE_CHANGED -> {
                            val st = runCatching { JSONObject(msg.jsonPayload).optInt("state", -1) }.getOrDefault(-1)
                            when (st) {
                                FCastProtocol.STATE_PAUSED -> applyPause()
                                FCastProtocol.STATE_PLAYING -> applyResume()
                                FCastProtocol.STATE_IDLE -> applyStop()
                            }
                        }
                        FCastV4FlatBuf.MSG_PROGRESS_CHANGED -> applySeek(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_VOLUME_CHANGED -> applySetVolume(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_SPEED_CHANGED -> applySetSpeed(msg.jsonPayload)
                    }
                }
            }
        }
    }

    private fun applyPlayRequest(json: String?) {
        val req = FCastProtocol.parsePlayRequest(json) ?: return
        val safeUrl = req.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        _receiverMedia.value = _receiverMedia.value.copy(
            active = safeUrl != null,
            container = req.container,
            url = safeUrl,
            title = req.title,
            playbackState = FCastProtocol.STATE_PLAYING,
            seekRequestSeconds = req.time,
            volume = req.volume?.coerceIn(0.0, 1.0) ?: _receiverMedia.value.volume,
            speed = req.speed?.coerceIn(0.25, 4.0) ?: 1.0,
        )
        broadcastPlaybackUpdate(_receiverMedia.value.playbackState, req.time ?: 0.0, 0.0)
    }

    private fun applyPause() {
        _receiverMedia.value = _receiverMedia.value.copy(playbackState = FCastProtocol.STATE_PAUSED)
        broadcastPlaybackUpdate(FCastProtocol.STATE_PAUSED, 0.0, 0.0)
    }

    private fun applyResume() {
        _receiverMedia.value = _receiverMedia.value.copy(playbackState = FCastProtocol.STATE_PLAYING)
        broadcastPlaybackUpdate(FCastProtocol.STATE_PLAYING, 0.0, 0.0)
    }

    private fun applyStop() {
        _receiverMedia.value = ReceiverMediaState()
        broadcastPlaybackUpdate(FCastProtocol.STATE_IDLE, 0.0, 0.0)
    }

    private fun applySeek(json: String?) {
        val secs = runCatching {
            JSONObject(json ?: "{}").optDouble("time", 0.0).coerceAtLeast(0.0)
        }.getOrDefault(0.0)
        _receiverMedia.value = _receiverMedia.value.copy(seekRequestSeconds = secs)
    }

    private fun applySetVolume(json: String?) {
        val vol = FCastProtocol.parseVolumeUpdate(json)?.coerceIn(0.0, 1.0) ?: return
        _receiverMedia.value = _receiverMedia.value.copy(volume = vol)
        broadcastVolumeUpdate(vol)
    }

    private fun applySetSpeed(json: String?) {
        val spd = runCatching {
            JSONObject(json ?: "{}").optDouble("speed", 1.0).coerceIn(0.25, 4.0)
        }.getOrDefault(1.0)
        _receiverMedia.value = _receiverMedia.value.copy(speed = spd)
    }

    fun clearReceiverSeek() {
        _receiverMedia.value = _receiverMedia.value.copy(seekRequestSeconds = null)
    }

    fun broadcastPlaybackUpdate(state: Int, timeSec: Double, durationSec: Double) {
        val stateFrame = FCastV4FlatBuf.encodePlaybackStateChanged(state)
        val progressFrame = FCastV4FlatBuf.encodeProgressChanged(timeSec, durationSec)
        scope.launch(Dispatchers.IO) {
            receiverClients.forEach { session ->
                val ok = runCatching {
                    FCastV4FlatBuf.writeBinaryPacket(session.out, FCastProtocol.OP_FLATBUF, stateFrame)
                    FCastV4FlatBuf.writeBinaryPacket(session.out, FCastProtocol.OP_FLATBUF, progressFrame)
                }.isSuccess
                if (!ok) receiverClients.remove(session)
            }
        }
    }

    private fun broadcastVolumeUpdate(volume: Double) {
        val volFrame = FCastV4FlatBuf.encodeVolumeChanged(volume)
        scope.launch(Dispatchers.IO) {
            receiverClients.forEach { session ->
                val ok = runCatching {
                    FCastV4FlatBuf.writeBinaryPacket(session.out, FCastProtocol.OP_FLATBUF, volFrame)
                }.isSuccess
                if (!ok) receiverClients.remove(session)
            }
        }
    }

    private fun sanitizeMdnsName(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9\\-_ ]"), "").trim()
        return cleaned.ifBlank { "RC-Device" }.take(32)
    }

    private fun registerNsdReceiver(port: Int, fingerprintB64: String) {
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = sanitizeMdnsName("RC-${Build.MODEL}")
            serviceType = FCastProtocol.SERVICE_TYPE
            this.port = port
            runCatching {
                setAttribute("v", FCastProtocol.PROTOCOL_VERSION.toString())
                setAttribute("fp", fingerprintB64)
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unregisterNsdReceiver() {
        registrationListener?.let { runCatching { nsdManager?.unregisterService(it) } }
        registrationListener = null
    }

    fun release() {
        stopDiscovery()
        disconnectSender()
        stopReceiver()
    }
}
