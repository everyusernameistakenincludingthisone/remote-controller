package com.example.transport

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import com.example.protocol.RcWireProtocol
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real Wi-Fi Aware (Neighbor Awareness Networking / NAN 4.0) transport via WifiAwareManager (API 26+).
 * Supports infrastructure-free discovery (Publish/Subscribe) and low-power L2 RC message exchange.
 */
class WifiAwareTransport(private val context: Context) {

    sealed interface AwareStatus {
        data object Unsupported : AwareStatus
        data object Unavailable : AwareStatus
        data object Idle : AwareStatus
        data object Attaching : AwareStatus
        data class Publishing(val serviceName: String) : AwareStatus
        data class Subscribing(val serviceName: String) : AwareStatus
        data class PeerReady(val peerCount: Int) : AwareStatus
        data class Error(val message: String) : AwareStatus
    }

    val isSupported: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)

    private val _status = MutableStateFlow<AwareStatus>(
        if (isSupported) AwareStatus.Idle else AwareStatus.Unsupported
    )
    val status: StateFlow<AwareStatus> = _status.asStateFlow()

    private val _peers = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val peers: StateFlow<List<DiscoveredDevice>> = _peers.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val incomingMessages: SharedFlow<Pair<String, String>> = _incomingMessages.asSharedFlow()

    private val peerHandles = java.util.concurrent.ConcurrentHashMap<String, PeerHandle>()
    @Volatile
    private var activePeerId: String? = null
    @Volatile
    private var awareSession: WifiAwareSession? = null
    @Volatile
    private var publishSession: PublishDiscoverySession? = null
    @Volatile
    private var subscribeSession: SubscribeDiscoverySession? = null
    private val msgIdCounter = java.util.concurrent.atomic.AtomicInteger(1)
    private val sessionGen = java.util.concurrent.atomic.AtomicInteger(0)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    fun startPublish() {
        if (!isSupported) {
            _status.value = AwareStatus.Unsupported
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            attachAndRun(isPublisher = true)
        }
    }

    fun startSubscribe() {
        if (!isSupported) {
            _status.value = AwareStatus.Unsupported
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            attachAndRun(isPublisher = false)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @SuppressLint("MissingPermission")
    private fun attachAndRun(isPublisher: Boolean) {
        val mgr = context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager ?: run {
            _status.value = AwareStatus.Unsupported
            return
        }
        if (!mgr.isAvailable) {
            _status.value = AwareStatus.Unavailable
            return
        }
        stopSessions()
        val gen = sessionGen.incrementAndGet()
        _status.value = AwareStatus.Attaching
        runCatching {
            mgr.attach(
                object : AttachCallback() {
                    override fun onAttached(session: WifiAwareSession) {
                        if (sessionGen.get() != gen) {
                            runCatching { session.close() }
                            return
                        }
                        awareSession = session
                        if (isPublisher) {
                            val cfg = PublishConfig.Builder()
                                .setServiceName(RcWireProtocol.WIFI_AWARE_SERVICE_NAME)
                                .build()
                            session.publish(cfg, discoveryCallback(true, gen), mainHandler)
                        } else {
                            val cfg = SubscribeConfig.Builder()
                                .setServiceName(RcWireProtocol.WIFI_AWARE_SERVICE_NAME)
                                .build()
                            session.subscribe(cfg, discoveryCallback(false, gen), mainHandler)
                        }
                    }

                    override fun onAttachFailed() {
                        if (sessionGen.get() == gen) {
                            _status.value = AwareStatus.Error("Wi-Fi Aware attach failed. Ensure Wi-Fi is ON.")
                        }
                    }
                },
                mainHandler,
            )
        }.onFailure {
            if (sessionGen.get() == gen) {
                _status.value = AwareStatus.Error("Grant Nearby Wi-Fi Devices permission for Wi-Fi Aware.")
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun discoveryCallback(isPublisher: Boolean, gen: Int) = object : DiscoverySessionCallback() {
        override fun onPublishStarted(session: PublishDiscoverySession) {
            if (sessionGen.get() != gen) {
                runCatching { session.close() }
                return
            }
            publishSession = session
            _status.value = AwareStatus.Publishing(RcWireProtocol.WIFI_AWARE_SERVICE_NAME)
        }

        override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
            if (sessionGen.get() != gen) {
                runCatching { session.close() }
                return
            }
            subscribeSession = session
            _status.value = AwareStatus.Subscribing(RcWireProtocol.WIFI_AWARE_SERVICE_NAME)
        }

        override fun onSessionConfigFailed() {
            if (sessionGen.get() != gen) return
            _status.value = AwareStatus.Error("Wi-Fi Aware ${if (isPublisher) "publish" else "subscribe"} failed. Check Nearby Wi-Fi permission.")
        }

        override fun onSessionTerminated() {
            if (sessionGen.get() != gen) return
            publishSession = null
            subscribeSession = null
            peerHandles.clear()
            activePeerId = null
            _peers.value = emptyList()
            _status.value = AwareStatus.Idle
        }

        override fun onServiceDiscovered(
            peerHandle: PeerHandle,
            serviceSpecificInfo: ByteArray?,
            matchFilter: MutableList<ByteArray>?,
        ) {
            if (sessionGen.get() != gen) return
            val id = "nan_${peerHandle.hashCode()}"
            peerHandles[id] = peerHandle
            activePeerId = id
            val current = _peers.value.toMutableList()
            if (current.none { it.id == id }) {
                current.add(
                    DiscoveredDevice(
                        id = id,
                        name = "RC Aware Peer #${current.size + 1}",
                        address = "NAN L2",
                        transport = TransportType.WIFI_AWARE,
                        subtitle = "Service: ${RcWireProtocol.WIFI_AWARE_SERVICE_NAME}",
                    )
                )
                _peers.value = current
            }
            _status.value = AwareStatus.PeerReady(peerHandles.size)
        }

        override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
            if (sessionGen.get() != gen) return
            val id = "nan_${peerHandle.hashCode()}"
            peerHandles[id] = peerHandle
            activePeerId = id
            _incomingMessages.tryEmit("Wi-Fi Aware" to String(message, Charsets.UTF_8))
        }
    }

    fun selectPeer(id: String) {
        if (peerHandles.containsKey(id)) {
            activePeerId = id
        }
    }

    fun sendMessage(json: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val peer = activePeerId?.let { peerHandles[it] } ?: peerHandles.values.firstOrNull() ?: return false
        val bytes = json.toByteArray(Charsets.UTF_8)
        val msgId = msgIdCounter.getAndIncrement()
        return runCatching {
            val pub = publishSession
            val sub = subscribeSession
            when {
                sub != null -> {
                    sub.sendMessage(peer, msgId, bytes)
                    true
                }
                pub != null -> {
                    pub.sendMessage(peer, msgId, bytes)
                    true
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    fun stopSessions() {
        sessionGen.incrementAndGet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { publishSession?.close() }
            runCatching { subscribeSession?.close() }
            runCatching { awareSession?.close() }
        }
        publishSession = null
        subscribeSession = null
        awareSession = null
        peerHandles.clear()
        activePeerId = null
        _peers.value = emptyList()
        if (isSupported) _status.value = AwareStatus.Idle
    }

    fun release() = stopSessions()
}
