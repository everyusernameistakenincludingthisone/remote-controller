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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Full FCast Protocol v4 (by FUTO) Sender & Receiver engine with graceful v3 fallback.
 * - Handshake: plaintext TCP 46899 `Version` (opcode 11).
 * - Mutual v4: upgrades socket in-place to TLS 1.3 (with SHA-256 SPKI fingerprint pinning when provided),
 *   exchanges `SenderIntroduction` / `ReceiverIntroduction`, and sends `Flatbuf` (opcode 20) + `Resource` (opcode 21).
 * - Peer v3: transparently falls back to FCast v3 JSON opcodes (1–19) per spec mismatch rule.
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
            val encryptedTls13: Boolean = false,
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
        val v4Mode: Boolean,
        val socket: Socket,
    )

    // Sender state
    private val _senderStatus = MutableStateFlow<SenderStatus>(SenderStatus.Idle)
    val senderStatus: StateFlow<SenderStatus> = _senderStatus.asStateFlow()

    private val _discoveredReceivers = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredReceivers: StateFlow<List<DiscoveredDevice>> = _discoveredReceivers.asStateFlow()

    private val discoveredFingerprints = java.util.concurrent.ConcurrentHashMap<String, String>()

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

    private var senderSocket: Socket? = null
    private var senderOut: OutputStream? = null
    @Volatile
    private var senderV4Mode: Boolean = false
    private var senderReadJob: Job? = null
    private var senderPingJob: Job? = null

    private var receiverServer: ServerSocket? = null
    private var receiverJob: Job? = null
    private val receiverClients = CopyOnWriteArrayList<ReceiverClientSession>()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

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
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                val info = serviceInfo ?: return
                runCatching {
                    mgr.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) = Unit
                        override fun onServiceResolved(resolved: NsdServiceInfo?) {
                            val host = resolved?.host?.hostAddress ?: return
                            val port = if (resolved.port > 0) resolved.port else FCastProtocol.DEFAULT_PORT
                            val attrs = runCatching { resolved.attributes }.getOrNull().orEmpty()
                            val ver = attrs["v"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 3
                            val fp = attrs["fp"]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                            val devId = "fcast_${host}_$port"
                            if (fp != null) discoveredFingerprints[devId] = fp
                            val dev = DiscoveredDevice(
                                id = devId,
                                name = resolved.serviceName ?: host,
                                address = host,
                                port = port,
                                transport = TransportType.WIFI_LAN,
                                subtitle = if (ver >= 4) "FCast v$ver • TLS 1.3 • Port $port"
                                else "FCast v$ver • Port $port",
                            )
                            synchronized(_discoveredReceivers) {
                                val list = _discoveredReceivers.value.toMutableList()
                                if (list.none { it.id == dev.id }) {
                                    list.add(dev)
                                    _discoveredReceivers.value = list
                                }
                            }
                        }
                    })
                }
            }
        }
        discoveryListener = listener
        runCatching {
            mgr.discoverServices(FCastProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopDiscovery() {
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
        disconnectSender()
        val cleanHost = host.trim()
        val safePort = port.coerceIn(1, 65535)
        val effectivePin = pinnedFingerprint?.takeIf { it.isNotBlank() }
            ?: discoveredFingerprints["fcast_${cleanHost}_$safePort"]
        _senderError.value = null
        _senderStatus.value = SenderStatus.Connecting(cleanHost)
        runCatching {
            val plain = Socket()
            plain.connect(InetSocketAddress(cleanHost, safePort), 5000)
            plain.soTimeout = 10_000

            // 1. Plaintext Version handshake (opcode 11) per FCast v4 spec
            val plainOut = plain.getOutputStream()
            val plainIn = plain.getInputStream()
            FCastProtocol.writePacket(
                plainOut,
                FCastProtocol.OP_VERSION,
                FCastProtocol.versionBody(FCastProtocol.PROTOCOL_VERSION),
            )
            val peerVerPkt = FCastProtocol.readPacket(plainIn)
            val peerVer = if (peerVerPkt?.opcode == FCastProtocol.OP_VERSION) {
                FCastProtocol.parseVersion(peerVerPkt.bodyJson) ?: FCastProtocol.LEGACY_V3_VERSION
            } else {
                FCastProtocol.LEGACY_V3_VERSION
            }
            plain.soTimeout = 0

            val activeSock: Socket
            val activeOut: OutputStream
            val activeIn: InputStream
            var isTls = false
            var peerFp = ""

            if (peerVer >= FCastProtocol.PROTOCOL_VERSION) {
                // 2. Mutual v4 → In-place TLS 1.3 upgrade + SenderIntroduction (opcode 20 Flatbuf)
                val (sslSock, fp) = FCastV4Tls.upgradeClientSocket(plain, effectivePin)
                activeSock = sslSock
                activeOut = sslSock.getOutputStream()
                activeIn = sslSock.getInputStream()
                isTls = true
                peerFp = fp
                senderV4Mode = true
                val introJson = FCastProtocol.initialSenderBody("RC")
                FCastV4FlatBuf.writeBinaryPacket(
                    activeOut,
                    FCastProtocol.OP_FLATBUF,
                    FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_SENDER_INTRO, introJson),
                )
            } else {
                // 2b. Graceful downgrade to FCast v3 JSON
                activeSock = plain
                activeOut = plainOut
                activeIn = plainIn
                senderV4Mode = false
                FCastProtocol.writePacket(
                    activeOut,
                    FCastProtocol.OP_INITIAL,
                    FCastProtocol.initialSenderBody("RC"),
                )
            }

            senderSocket = activeSock
            senderOut = activeOut
            _senderStatus.value = SenderStatus.Connected(
                host = cleanHost,
                name = name,
                version = if (isTls) FCastProtocol.PROTOCOL_VERSION else peerVer,
                encryptedTls13 = isTls,
                fingerprint = peerFp,
            )

            senderReadJob = scope.launch(Dispatchers.IO) {
                if (senderV4Mode) {
                    readSenderLoopV4(activeSock, activeIn, activeOut)
                } else {
                    readSenderLoopV3(activeSock, activeIn, activeOut, cleanHost, name)
                }
                if (_senderStatus.value is SenderStatus.Connected) {
                    _senderStatus.value = SenderStatus.Idle
                }
            }

            senderPingJob = scope.launch(Dispatchers.IO) {
                while (isActive && !activeSock.isClosed) {
                    delay(10_000)
                    runCatching {
                        if (senderV4Mode) {
                            FCastV4FlatBuf.writeBinaryPacket(
                                activeOut,
                                FCastProtocol.OP_FLATBUF,
                                FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_PING),
                            )
                        } else {
                            FCastProtocol.writePacket(activeOut, FCastProtocol.OP_PING)
                        }
                    }
                }
            }
        }.onFailure { err ->
            disconnectSender()
            _senderStatus.value = SenderStatus.Error(
                "FCast connect failed: ${err.message ?: "Check IP & port 46899"}"
            )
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
                        FCastV4FlatBuf.MSG_PING -> runCatching {
                            FCastV4FlatBuf.writeBinaryPacket(
                                out,
                                FCastProtocol.OP_FLATBUF,
                                FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_PONG),
                            )
                        }
                        FCastV4FlatBuf.MSG_PLAYBACK_UPDATE -> {
                            FCastProtocol.parsePlaybackUpdate(msg.jsonPayload)?.let {
                                _senderPlayback.value = it
                            }
                        }
                        FCastV4FlatBuf.MSG_VOLUME_UPDATE -> {
                            FCastProtocol.parseVolumeUpdate(msg.jsonPayload)?.let {
                                _senderVolume.value = it
                            }
                        }
                        FCastV4FlatBuf.MSG_PLAYBACK_ERROR -> {
                            _senderError.value = msg.jsonPayload
                        }
                    }
                }
            }
        }
    }

    private fun readSenderLoopV3(
        sock: Socket,
        input: InputStream,
        out: OutputStream,
        host: String,
        name: String,
    ) {
        while (!sock.isClosed) {
            val pkt = FCastProtocol.readPacket(input) ?: break
            when (pkt.opcode) {
                FCastProtocol.OP_PING -> runCatching {
                    FCastProtocol.writePacket(out, FCastProtocol.OP_PONG)
                }
                FCastProtocol.OP_VERSION -> {
                    val ver = FCastProtocol.parseVersion(pkt.bodyJson) ?: FCastProtocol.LEGACY_V3_VERSION
                    _senderStatus.value = SenderStatus.Connected(host, name, ver, encryptedTls13 = false)
                }
                FCastProtocol.OP_PLAYBACK_UPDATE -> {
                    FCastProtocol.parsePlaybackUpdate(pkt.bodyJson)?.let {
                        _senderPlayback.value = it
                    }
                }
                FCastProtocol.OP_VOLUME_UPDATE -> {
                    FCastProtocol.parseVolumeUpdate(pkt.bodyJson)?.let {
                        _senderVolume.value = it
                    }
                }
                FCastProtocol.OP_PLAYBACK_ERROR -> {
                    _senderError.value = pkt.bodyJson ?: "Receiver playback error"
                }
            }
        }
    }

    fun disconnectSender() {
        senderPingJob?.cancel()
        senderReadJob?.cancel()
        runCatching { senderSocket?.close() }
        senderSocket = null
        senderOut = null
        senderV4Mode = false
        _senderStatus.value = SenderStatus.Idle
    }

    fun sendPlay(req: FCastProtocol.PlayRequest) =
        sendControl(FCastProtocol.OP_PLAY, FCastV4FlatBuf.MSG_LOAD, FCastProtocol.playBody(req))

    fun sendPause() = sendControl(FCastProtocol.OP_PAUSE, FCastV4FlatBuf.MSG_PAUSE)
    fun sendResume() = sendControl(FCastProtocol.OP_RESUME, FCastV4FlatBuf.MSG_RESUME)
    fun sendStop() = sendControl(FCastProtocol.OP_STOP, FCastV4FlatBuf.MSG_STOP)
    fun sendSeek(seconds: Double) =
        sendControl(FCastProtocol.OP_SEEK, FCastV4FlatBuf.MSG_SEEK, FCastProtocol.seekBody(seconds))

    fun sendSetVolume(volume: Double) {
        val v = volume.coerceIn(0.0, 1.0)
        _senderVolume.value = v
        sendControl(FCastProtocol.OP_SET_VOLUME, FCastV4FlatBuf.MSG_SET_VOLUME, FCastProtocol.setVolumeBody(v))
    }

    fun sendSetSpeed(speed: Double) =
        sendControl(FCastProtocol.OP_SET_SPEED, FCastV4FlatBuf.MSG_SET_SPEED, FCastProtocol.setSpeedBody(speed))

    fun sendResource(requestId: Int, data: ByteArray) {
        val out = senderOut ?: return
        if (!senderV4Mode) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val frame = FCastV4FlatBuf.encodeResourcePacket(requestId, data)
                synchronized(out) {
                    out.write(frame)
                    out.flush()
                }
            }.onFailure { _senderError.value = "FCast resource error: ${it.message}" }
        }
    }

    private fun sendControl(v3Opcode: Int, v4MsgType: Int, jsonBody: String? = null) {
        val out = senderOut ?: return
        val useV4 = senderV4Mode
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (useV4) {
                    val fb = FCastV4FlatBuf.encodeFlatBufMessage(v4MsgType, jsonBody ?: "{}")
                    FCastV4FlatBuf.writeBinaryPacket(out, FCastProtocol.OP_FLATBUF, fb)
                } else {
                    FCastProtocol.writePacket(out, v3Opcode, jsonBody)
                }
            }.onFailure { _senderError.value = "FCast send error: ${it.message}" }
        }
    }

    // ==================== Receiver ====================

    fun startReceiver(port: Int = FCastProtocol.DEFAULT_PORT) {
        if (_receiverRunning.value) return
        receiverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val identity = FCastV4Tls.getOrCreateReceiverIdentity()
                _receiverFingerprint.value = identity.fingerprintB64
                val ss = ServerSocket(port)
                receiverServer = ss
                _receiverRunning.value = true
                registerNsdReceiver(port, identity.fingerprintB64)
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

    fun buildConnectionUrl(hostIp: String, port: Int = FCastProtocol.DEFAULT_PORT): String {
        val cleanIp = hostIp.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val fp = _receiverFingerprint.value.ifBlank {
            runCatching { FCastV4Tls.getOrCreateReceiverIdentity().fingerprintB64 }.getOrDefault("")
        }
        return FCastV4FlatBuf.buildConnectionUrl(
            FCastV4FlatBuf.ConnectionUrlInfo(
                name = "RC-${Build.MODEL}",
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

            // Always announce v4 in plaintext first
            FCastProtocol.writePacket(
                plainOut,
                FCastProtocol.OP_VERSION,
                FCastProtocol.versionBody(FCastProtocol.PROTOCOL_VERSION),
            )
            val clientVerPkt = FCastProtocol.readPacket(plainIn)
            val clientVer = if (clientVerPkt?.opcode == FCastProtocol.OP_VERSION) {
                FCastProtocol.parseVersion(clientVerPkt.bodyJson) ?: FCastProtocol.LEGACY_V3_VERSION
            } else {
                FCastProtocol.LEGACY_V3_VERSION
            }
            plain.soTimeout = 0

            val v4Mode = clientVer >= FCastProtocol.PROTOCOL_VERSION
            if (v4Mode) {
                activeSock = FCastV4Tls.upgradeServerSocket(plain, identity)
            }
            val out = activeSock.getOutputStream()
            val input = activeSock.getInputStream()
            session = ReceiverClientSession(out, v4Mode, activeSock)
            receiverClients.add(session)
            _receiverClientCount.value = receiverClients.size

            val cur = _receiverMedia.value
            val introJson = FCastProtocol.initialReceiverBody(
                displayName = "RC-${Build.MODEL}",
                volume = cur.volume,
                playUrl = cur.url,
                container = cur.container.takeIf { it.isNotBlank() },
            )
            if (v4Mode) {
                FCastV4FlatBuf.writeBinaryPacket(
                    out,
                    FCastProtocol.OP_FLATBUF,
                    FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_RECEIVER_INTRO, introJson),
                )
                handleReceiverV4Loop(activeSock, input, out)
            } else {
                FCastProtocol.writePacket(out, FCastProtocol.OP_INITIAL, introJson)
                handleReceiverV3Loop(activeSock, input, out)
            }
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
                        FCastV4FlatBuf.MSG_PING -> FCastV4FlatBuf.writeBinaryPacket(
                            out,
                            FCastProtocol.OP_FLATBUF,
                            FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_PONG),
                        )
                        FCastV4FlatBuf.MSG_LOAD -> applyPlayRequest(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_PAUSE -> applyPause()
                        FCastV4FlatBuf.MSG_RESUME -> applyResume()
                        FCastV4FlatBuf.MSG_STOP -> applyStop()
                        FCastV4FlatBuf.MSG_SEEK -> applySeek(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_SET_VOLUME -> applySetVolume(msg.jsonPayload)
                        FCastV4FlatBuf.MSG_SET_SPEED -> applySetSpeed(msg.jsonPayload)
                    }
                }
            }
        }
    }

    private fun handleReceiverV3Loop(sock: Socket, input: InputStream, out: OutputStream) {
        while (!sock.isClosed) {
            val pkt = FCastProtocol.readPacket(input) ?: break
            when (pkt.opcode) {
                FCastProtocol.OP_PING -> FCastProtocol.writePacket(out, FCastProtocol.OP_PONG)
                FCastProtocol.OP_PLAY -> applyPlayRequest(pkt.bodyJson)
                FCastProtocol.OP_PAUSE -> applyPause()
                FCastProtocol.OP_RESUME -> applyResume()
                FCastProtocol.OP_STOP -> applyStop()
                FCastProtocol.OP_SEEK -> applySeek(pkt.bodyJson)
                FCastProtocol.OP_SET_VOLUME -> applySetVolume(pkt.bodyJson)
                FCastProtocol.OP_SET_SPEED -> applySetSpeed(pkt.bodyJson)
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
        val body = FCastProtocol.playbackUpdateBody(
            FCastProtocol.PlaybackStateUpdate(
                state = state,
                time = timeSec,
                duration = durationSec,
                speed = _receiverMedia.value.speed,
            )
        )
        receiverClients.forEach { session ->
            val ok = runCatching {
                if (session.v4Mode) {
                    FCastV4FlatBuf.writeBinaryPacket(
                        session.out,
                        FCastProtocol.OP_FLATBUF,
                        FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_PLAYBACK_UPDATE, body),
                    )
                } else {
                    FCastProtocol.writePacket(session.out, FCastProtocol.OP_PLAYBACK_UPDATE, body)
                }
            }.isSuccess
            if (!ok) receiverClients.remove(session)
        }
    }

    private fun broadcastVolumeUpdate(volume: Double) {
        val body = FCastProtocol.volumeUpdateBody(volume)
        receiverClients.forEach { session ->
            val ok = runCatching {
                if (session.v4Mode) {
                    FCastV4FlatBuf.writeBinaryPacket(
                        session.out,
                        FCastProtocol.OP_FLATBUF,
                        FCastV4FlatBuf.encodeFlatBufMessage(FCastV4FlatBuf.MSG_VOLUME_UPDATE, body),
                    )
                } else {
                    FCastProtocol.writePacket(session.out, FCastProtocol.OP_VOLUME_UPDATE, body)
                }
            }.isSuccess
            if (!ok) receiverClients.remove(session)
        }
    }

    private fun registerNsdReceiver(port: Int, fingerprintB64: String) {
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "RC-${Build.MODEL}"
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
