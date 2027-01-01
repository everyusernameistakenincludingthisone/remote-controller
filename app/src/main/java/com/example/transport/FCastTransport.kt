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
import kotlinx.coroutines.channels.Channel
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
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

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
    private val discoveredServiceIds = ConcurrentHashMap<String, String>()

    private val _senderPlayback = MutableStateFlow(FCastProtocol.PlaybackStateUpdate())
    val senderPlayback: StateFlow<FCastProtocol.PlaybackStateUpdate> = _senderPlayback.asStateFlow()

    private val _senderVolume = MutableStateFlow(1.0)
    val senderVolume: StateFlow<Double> = _senderVolume.asStateFlow()

    private val _senderError = MutableStateFlow<String?>(null)
    val senderError: StateFlow<String?> = _senderError.asStateFlow()

    // Receiver state
    private val _receiverRunning = MutableStateFlow(false)
    val receiverRunning: StateFlow<Boolean> = _receiverRunning.asStateFlow()

    private val _receiverPort = MutableStateFlow(FCastProtocol.DEFAULT_PORT)
    val receiverPort: StateFlow<Int> = _receiverPort.asStateFlow()

    private val _receiverError = MutableStateFlow<String?>(null)
    val receiverError: StateFlow<String?> = _receiverError.asStateFlow()

    private val _receiverClientCount = MutableStateFlow(0)
    val receiverClientCount: StateFlow<Int> = _receiverClientCount.asStateFlow()

    private val _receiverFingerprint = MutableStateFlow("")
    val receiverFingerprint: StateFlow<String> = _receiverFingerprint.asStateFlow()

    private val _receiverMedia = MutableStateFlow(ReceiverMediaState())
    val receiverMedia: StateFlow<ReceiverMediaState> = _receiverMedia.asStateFlow()

    private val connectAttemptId = AtomicLong(0L)
    private val discoveryGen = AtomicLong(0L)
    @Volatile
    private var senderSocket: Socket? = null
    @Volatile
    private var senderWriteChannel: Channel<ByteArray>? = null
    private var senderWriteJob: Job? = null
    private var senderReadJob: Job? = null
    private var senderPingJob: Job? = null

    private var receiverServer: ServerSocket? = null
    private var receiverJob: Job? = null
    private var receiverBroadcastJob: Job? = null
    private var receiverBroadcastChannel: Channel<List<ByteArray>>? = null
    private val receiverStarting = AtomicBoolean(false)
    private val receiverClients = CopyOnWriteArrayList<ReceiverClientSession>()

    @Volatile
    private var lastReceiverTimeSec: Double = 0.0
    @Volatile
    private var lastReceiverDurationSec: Double = 0.0

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    // Serialized NSD resolve queue prevents FAILURE_ALREADY_ACTIVE (code 3)
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<Pair<Long, NsdServiceInfo>>()
    private val resolving = AtomicBoolean(false)

    // ==================== Sender ====================

    fun startDiscovery() {
        stopDiscovery()
        val gen = discoveryGen.incrementAndGet()
        _discoveredReceivers.value = emptyList()
        discoveredFingerprints.clear()
        discoveredServiceIds.clear()
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                if (discoveryGen.get() != gen) return
                val lostName = serviceInfo?.serviceName ?: return
                discoveredServiceIds.remove(lostName)?.let { devId ->
                    discoveredFingerprints.remove(devId)
                }
                synchronized(_discoveredReceivers) {
                    _discoveredReceivers.value = _discoveredReceivers.value.filterNot { it.name == lostName }
                }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                if (discoveryGen.get() != gen) return
                val info = serviceInfo ?: return
                enqueueResolve(mgr, gen, info)
            }
        }
        discoveryListener = listener
        runCatching {
            mgr.discoverServices(FCastProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun enqueueResolve(mgr: NsdManager, gen: Long, info: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (discoveryGen.get() != gen) return
            if (resolveQueue.any { it.second.serviceName == info.serviceName }) return
            resolveQueue.addLast(gen to info)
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
        val (gen, info) = next
        if (discoveryGen.get() != gen) {
            resolving.set(false)
            drainResolveQueue(mgr)
            return
        }
        runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {
                    resolving.set(false)
                    drainResolveQueue(mgr)
                }

                override fun onServiceResolved(resolved: NsdServiceInfo?) {
                    try {
                        if (discoveryGen.get() != gen) return
                        @Suppress("DEPRECATION")
                        val host = resolved?.host?.hostAddress
                        if (host != null) {
                            val port = if (resolved.port > 0) resolved.port else FCastProtocol.DEFAULT_PORT
                            val attrs = runCatching { resolved.attributes }.getOrNull().orEmpty()
                            val ver = attrs["v"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0
                            // FCast v4 only — ignore legacy pre-v4 receivers advertised via mDNS
                            if (ver in 1 until FCastProtocol.PROTOCOL_VERSION) return
                            val fp = attrs["fp"]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                            val devId = "fcast_${host}_$port"
                            val svcName = resolved.serviceName ?: host
                            discoveredServiceIds[svcName] = devId
                            if (fp != null) {
                                discoveredFingerprints[devId] = fp
                            } else {
                                discoveredFingerprints.remove(devId)
                            }
                            val dev = DiscoveredDevice(
                                id = devId,
                                name = svcName,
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
        discoveryGen.incrementAndGet()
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
        var activeSock: Socket = plain
        try {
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
                ?: throw IllegalStateException("Receiver closed handshake without replying.")
            val peerVer = if (peerVerPkt.opcode == FCastProtocol.OP_VERSION) {
                FCastProtocol.parseVersion(peerVerPkt.bodyJson) ?: 0
            } else {
                0
            }
            if (peerVer < FCastProtocol.PROTOCOL_VERSION) {
                throw UnsupportedOperationException(
                    "Receiver advertised FCast v$peerVer; only FCast v4 (TLS 1.3) is supported."
                )
            }
            if (connectAttemptId.get() != attemptId) {
                runCatching { plain.close() }
                return@runCatching
            }

            // 2. Mandatory in-place TLS 1.3 upgrade + real FCast.V4 SenderIntroduction (union id 6)
            val (sslSock, peerFp) = FCastV4Tls.upgradeClientSocket(plain, effectivePin)
            activeSock = sslSock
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
            // Disable read timeout only after handshake + intro succeed
            sslSock.soTimeout = 0

            if (connectAttemptId.get() != attemptId) {
                runCatching { sslSock.close() }
                return@runCatching
            }

            val writeChannel = Channel<ByteArray>(Channel.UNLIMITED)
            senderSocket = sslSock
            senderWriteChannel = writeChannel
            val connectedAtMs = System.currentTimeMillis()
            _senderStatus.value = SenderStatus.Connected(
                host = cleanHost,
                name = name,
                version = FCastProtocol.PROTOCOL_VERSION,
                encryptedTls13 = negotiatedProto == "TLSv1.3",
                fingerprint = peerFp,
            )

            senderWriteJob = scope.launch(Dispatchers.IO) {
                for (frame in writeChannel) {
                    if (sslSock.isClosed || connectAttemptId.get() != attemptId) break
                    val res = runCatching {
                        synchronized(activeOut) {
                            activeOut.write(frame)
                            activeOut.flush()
                        }
                    }
                    if (res.isFailure) {
                        if (connectAttemptId.get() == attemptId) {
                            _senderError.value = "FCast v4 send error: ${res.exceptionOrNull()?.message}"
                        }
                        break
                    }
                }
            }

            senderReadJob = scope.launch(Dispatchers.IO) {
                val readError = try {
                    readSenderLoopV4(sslSock, activeIn, writeChannel)
                    null
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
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
                val pingFrame = FCastV4FlatBuf.encodeBinaryPacket(FCastProtocol.OP_PING, ByteArray(0))
                while (isActive && !sslSock.isClosed && connectAttemptId.get() == attemptId) {
                    delay(10_000)
                    writeChannel.trySend(pingFrame)
                }
            }
        } catch (t: Throwable) {
            runCatching { activeSock.close() }
            throw t
        }
    }

    private fun readSenderLoopV4(sock: Socket, input: InputStream, writeChannel: Channel<ByteArray>) {
        val pongFrame = FCastV4FlatBuf.encodeBinaryPacket(FCastProtocol.OP_PONG, ByteArray(0))
        while (!sock.isClosed) {
            val pkt = FCastV4FlatBuf.readBinaryPacket(input) ?: break
            when (pkt.opcode) {
                FCastProtocol.OP_PING -> writeChannel.trySend(pongFrame)
                FCastProtocol.OP_PLAYBACK_ERROR -> {
                    val msg = runCatching {
                        JSONObject(String(pkt.bytes, Charsets.UTF_8)).optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Receiver reported a playback error"
                    _senderError.value = msg
                }
                FCastProtocol.OP_FLATBUF -> {
                    val msg = FCastV4FlatBuf.decodeFlatBufMessage(pkt.bytes) ?: continue
                    when (msg.type) {
                        FCastV4FlatBuf.MSG_PROGRESS_CHANGED -> {
                            runCatching { JSONObject(msg.jsonPayload) }.getOrNull()?.let { obj ->
                                val cur = _senderPlayback.value
                                val nextTime = if (obj.has("time")) {
                                    obj.optDouble("time", cur.time).takeIf { it.isFinite() && it >= 0.0 } ?: cur.time
                                } else cur.time
                                val nextDur = if (obj.has("duration")) {
                                    val d = obj.optDouble("duration", cur.duration)
                                    if (d.isFinite() && d > 0.0) d else cur.duration
                                } else {
                                    cur.duration
                                }
                                _senderPlayback.value = cur.copy(time = nextTime, duration = nextDur)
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
                                val spd = obj.optDouble("speed", _senderPlayback.value.speed)
                                if (spd.isFinite() && spd > 0.0) {
                                    _senderPlayback.value = _senderPlayback.value.copy(speed = spd.coerceIn(0.25, 4.0))
                                }
                            }
                        }
                        FCastV4FlatBuf.MSG_VOLUME_CHANGED -> {
                            FCastProtocol.parseVolumeUpdate(msg.jsonPayload)?.takeIf { it.isFinite() }?.let {
                                _senderVolume.value = it.coerceIn(0.0, 1.0)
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
        senderWriteJob?.cancel()
        senderWriteChannel?.close()
        senderPingJob = null
        senderReadJob = null
        senderWriteJob = null
        senderWriteChannel = null
        runCatching { senderSocket?.close() }
        senderSocket = null
    }

    fun disconnectSender() {
        connectAttemptId.incrementAndGet()
        closeSenderTransportOnly()
        _senderPlayback.value = FCastProtocol.PlaybackStateUpdate()
        _senderError.value = null
        _senderStatus.value = SenderStatus.Idle
    }

    fun sendPlay(req: FCastProtocol.PlayRequest) {
        if (senderWriteChannel == null) return
        _senderPlayback.value = FCastProtocol.PlaybackStateUpdate(
            state = FCastProtocol.STATE_PLAYING,
            time = req.time?.takeIf { it.isFinite() } ?: 0.0,
            duration = 0.0,
            speed = req.speed?.takeIf { it.isFinite() }?.coerceIn(0.25, 4.0) ?: _senderPlayback.value.speed,
        )
        sendFlatBufV4(FCastV4FlatBuf.encodeLoad(req))
    }

    fun sendPause() {
        if (senderWriteChannel == null) return
        _senderPlayback.value = _senderPlayback.value.copy(state = FCastProtocol.STATE_PAUSED)
        sendFlatBufV4(FCastV4FlatBuf.encodePlaybackStateChangedV4(FCastV4FlatBuf.V4_STATE_PAUSED))
    }

    fun sendResume() {
        if (senderWriteChannel == null) return
        _senderPlayback.value = _senderPlayback.value.copy(state = FCastProtocol.STATE_PLAYING)
        sendFlatBufV4(FCastV4FlatBuf.encodePlaybackStateChangedV4(FCastV4FlatBuf.V4_STATE_PLAYING))
    }

    fun sendStop() {
        if (senderWriteChannel == null) return
        _senderPlayback.value = FCastProtocol.PlaybackStateUpdate(state = FCastProtocol.STATE_IDLE)
        sendFlatBufV4(FCastV4FlatBuf.encodeStopPlayback())
    }

    fun sendSeek(seconds: Double) {
        if (senderWriteChannel == null || !seconds.isFinite()) return
        val clamped = seconds.coerceAtLeast(0.0)
        _senderPlayback.value = _senderPlayback.value.copy(time = clamped)
        sendFlatBufV4(FCastV4FlatBuf.encodeProgressChanged(clamped, durationSeconds = null))
    }

    fun sendSetVolume(volume: Double) {
        if (senderWriteChannel == null || !volume.isFinite()) return
        val v = volume.coerceIn(0.0, 1.0)
        _senderVolume.value = v
        sendFlatBufV4(FCastV4FlatBuf.encodeVolumeChanged(v))
    }

    fun sendSetSpeed(speed: Double) {
        if (senderWriteChannel == null || !speed.isFinite()) return
        val s = speed.coerceIn(0.25, 4.0)
        _senderPlayback.value = _senderPlayback.value.copy(speed = s)
        sendFlatBufV4(FCastV4FlatBuf.encodeSpeedChanged(s))
    }

    fun sendResource(requestId: Int, data: ByteArray) {
        val ch = senderWriteChannel ?: return
        runCatching {
            val frame = FCastV4FlatBuf.encodeResourcePacket(requestId, data)
            if (ch.trySend(frame).isFailure) {
                _senderError.value = "FCast v4 connection is closed."
            }
        }.onFailure { _senderError.value = "FCast v4 resource error: ${it.message}" }
    }

    private fun sendFlatBufV4(fb: ByteArray) {
        val ch = senderWriteChannel ?: return
        runCatching {
            val frame = FCastV4FlatBuf.encodeBinaryPacket(FCastProtocol.OP_FLATBUF, fb)
            if (ch.trySend(frame).isFailure) {
                _senderError.value = "FCast v4 connection is closed."
            }
        }.onFailure { _senderError.value = "FCast v4 send error: ${it.message}" }
    }

    // ==================== Receiver (FCast v4 TLS 1.3 only) ====================

    fun startReceiver(port: Int = FCastProtocol.DEFAULT_PORT) {
        if (_receiverRunning.value || !receiverStarting.compareAndSet(false, true)) return
        _receiverError.value = null
        val broadcastCh = Channel<List<ByteArray>>(Channel.UNLIMITED)
        receiverBroadcastChannel = broadcastCh
        receiverBroadcastJob?.cancel()
        receiverBroadcastJob = scope.launch(Dispatchers.IO) {
            for (batch in broadcastCh) {
                var removedAny = false
                receiverClients.forEach { session ->
                    val ok = runCatching {
                        synchronized(session.out) {
                            batch.forEach { frame ->
                                session.out.write(frame)
                            }
                            session.out.flush()
                        }
                    }.isSuccess
                    if (!ok) {
                        receiverClients.remove(session)
                        runCatching { session.socket.close() }
                        removedAny = true
                    }
                }
                if (removedAny) {
                    _receiverClientCount.value = receiverClients.size
                }
            }
        }
        receiverJob = scope.launch(Dispatchers.IO) {
            try {
                val identity = FCastV4Tls.getOrCreateReceiverIdentity(appContext)
                _receiverFingerprint.value = identity.fingerprintB64
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                receiverServer = ss
                _receiverPort.value = ss.localPort
                _receiverRunning.value = true
                registerNsdReceiver(ss.localPort, identity.fingerprintB64)
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { handleReceiverClient(client, identity) }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _receiverRunning.value = false
                _receiverError.value = "FCast receiver failed on port $port: ${err.message ?: "port unavailable"}"
                runCatching { receiverServer?.close() }
                receiverServer = null
                receiverBroadcastChannel?.close()
                receiverBroadcastChannel = null
            } finally {
                receiverStarting.set(false)
            }
        }
    }

    fun stopReceiver() {
        receiverStarting.set(false)
        _receiverRunning.value = false
        _receiverError.value = null
        unregisterNsdReceiver()
        receiverJob?.cancel()
        receiverBroadcastJob?.cancel()
        receiverBroadcastChannel?.close()
        receiverJob = null
        receiverBroadcastJob = null
        receiverBroadcastChannel = null
        receiverClients.forEach { runCatching { it.socket.close() } }
        receiverClients.clear()
        _receiverClientCount.value = 0
        runCatching { receiverServer?.close() }
        receiverServer = null
        lastReceiverTimeSec = 0.0
        lastReceiverDurationSec = 0.0
        _receiverMedia.value = ReceiverMediaState()
    }

    suspend fun buildConnectionUrlAsync(
        hostIp: String,
        port: Int = FCastProtocol.DEFAULT_PORT,
    ): String = withContext(Dispatchers.IO) {
        val cleanIp = hostIp.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val boundPort = receiverServer?.localPort ?: port
        val fp = _receiverFingerprint.value.ifBlank {
            runCatching { FCastV4Tls.getOrCreateReceiverIdentity(appContext).fingerprintB64 }.getOrDefault("")
        }
        FCastV4FlatBuf.buildConnectionUrl(
            FCastV4FlatBuf.ConnectionUrlInfo(
                name = sanitizeMdnsName("RC-${Build.MODEL}"),
                addresses = listOf(cleanIp),
                port = boundPort,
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
            // Disable read timeout only after TLS handshake + intro write complete
            activeSock.soTimeout = 0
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
        val safeUrl = req.url?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        val safeTime = req.time?.takeIf { it.isFinite() && it >= 0.0 }
        val safeVol = req.volume?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
        val safeSpeed = req.speed?.takeIf { it.isFinite() }?.coerceIn(0.25, 4.0)
        lastReceiverTimeSec = safeTime ?: 0.0
        lastReceiverDurationSec = 0.0
        _receiverMedia.value = _receiverMedia.value.copy(
            active = safeUrl != null,
            container = req.container,
            url = safeUrl,
            title = req.title,
            playbackState = FCastProtocol.STATE_PLAYING,
            seekRequestSeconds = safeTime,
            volume = safeVol ?: _receiverMedia.value.volume,
            speed = safeSpeed ?: 1.0,
        )
        broadcastPlaybackUpdate(_receiverMedia.value.playbackState, lastReceiverTimeSec, 0.0)
    }

    private fun applyPause() {
        _receiverMedia.value = _receiverMedia.value.copy(playbackState = FCastProtocol.STATE_PAUSED)
        broadcastStateOnly(FCastProtocol.STATE_PAUSED)
    }

    private fun applyResume() {
        _receiverMedia.value = _receiverMedia.value.copy(playbackState = FCastProtocol.STATE_PLAYING)
        broadcastStateOnly(FCastProtocol.STATE_PLAYING)
    }

    private fun applyStop() {
        lastReceiverTimeSec = 0.0
        lastReceiverDurationSec = 0.0
        _receiverMedia.value = ReceiverMediaState()
        broadcastPlaybackUpdate(FCastProtocol.STATE_IDLE, 0.0, 0.0)
    }

    private fun applySeek(json: String?) {
        val raw = runCatching {
            JSONObject(json ?: "{}").optDouble("time", Double.NaN)
        }.getOrDefault(Double.NaN)
        if (!raw.isFinite()) return
        val secs = raw.coerceAtLeast(0.0)
        lastReceiverTimeSec = secs
        _receiverMedia.value = _receiverMedia.value.copy(seekRequestSeconds = secs)
    }

    private fun applySetVolume(json: String?) {
        val vol = FCastProtocol.parseVolumeUpdate(json)?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: return
        _receiverMedia.value = _receiverMedia.value.copy(volume = vol)
        broadcastVolumeUpdate(vol)
    }

    private fun applySetSpeed(json: String?) {
        val raw = runCatching {
            JSONObject(json ?: "{}").optDouble("speed", Double.NaN)
        }.getOrDefault(Double.NaN)
        if (!raw.isFinite()) return
        _receiverMedia.value = _receiverMedia.value.copy(speed = raw.coerceIn(0.25, 4.0))
    }

    fun clearReceiverSeek() {
        _receiverMedia.value = _receiverMedia.value.copy(seekRequestSeconds = null)
    }

    private fun broadcastStateOnly(state: Int) {
        val stateFrame = FCastV4FlatBuf.encodeBinaryPacket(
            FCastProtocol.OP_FLATBUF,
            FCastV4FlatBuf.encodePlaybackStateChanged(state),
        )
        receiverBroadcastChannel?.trySend(listOf(stateFrame))
    }

    fun broadcastPlaybackUpdate(state: Int, timeSec: Double, durationSec: Double) {
        lastReceiverTimeSec = timeSec.coerceAtLeast(0.0)
        if (durationSec > 0.0) lastReceiverDurationSec = durationSec
        val stateFrame = FCastV4FlatBuf.encodeBinaryPacket(
            FCastProtocol.OP_FLATBUF,
            FCastV4FlatBuf.encodePlaybackStateChanged(state),
        )
        val progressFrame = FCastV4FlatBuf.encodeBinaryPacket(
            FCastProtocol.OP_FLATBUF,
            FCastV4FlatBuf.encodeProgressChanged(lastReceiverTimeSec, lastReceiverDurationSec.takeIf { it > 0.0 }),
        )
        receiverBroadcastChannel?.trySend(listOf(stateFrame, progressFrame))
    }

    private fun broadcastVolumeUpdate(volume: Double) {
        val volFrame = FCastV4FlatBuf.encodeBinaryPacket(
            FCastProtocol.OP_FLATBUF,
            FCastV4FlatBuf.encodeVolumeChanged(volume),
        )
        receiverBroadcastChannel?.trySend(listOf(volFrame))
    }

    private fun sanitizeMdnsName(raw: String): String {
        val cleaned = raw.replace(MDNS_SANITIZE_REGEX, "").trim()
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

    private companion object {
        val MDNS_SANITIZE_REGEX = Regex("[^A-Za-z0-9\\-_ ]")
    }
}
