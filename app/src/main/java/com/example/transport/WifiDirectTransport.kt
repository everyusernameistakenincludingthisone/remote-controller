package com.example.transport

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real Wi-Fi Direct (Wi-Fi P2P) transport manager using Android WifiP2pManager.
 * Enables router-free Android-to-Android or compatible P2P desktop/TV links.
 */
class WifiDirectTransport(private val context: Context) {

    sealed interface P2pStatus {
        data object Unsupported : P2pStatus
        data object Idle : P2pStatus
        data object Discovering : P2pStatus
        data class Connecting(val peerName: String) : P2pStatus
        data class Connected(val groupOwnerIp: String, val isGroupOwner: Boolean) : P2pStatus
        data class Error(val message: String) : P2pStatus
    }

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false

    private val _status = MutableStateFlow<P2pStatus>(
        if (manager == null) P2pStatus.Unsupported else P2pStatus.Idle
    )
    val status: StateFlow<P2pStatus> = _status.asStateFlow()

    private val _peers = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val peers: StateFlow<List<DiscoveredDevice>> = _peers.asStateFlow()

    var onGroupOwnerResolved: ((String) -> Unit)? = null

    private fun ensureInitialized(): Boolean {
        val mgr = manager ?: run {
            _status.value = P2pStatus.Unsupported
            return false
        }
        if (channel == null) {
            channel = mgr.initialize(context, context.mainLooper, null)
        }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            val regOk = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    context.registerReceiver(receiver, filter)
                }
            }.isSuccess
            receiverRegistered = regOk
        }
        return channel != null
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        if (!ensureInitialized()) return
        val mgr = manager ?: return
        val ch = channel ?: return
        _status.value = P2pStatus.Discovering
        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    requestPeers()
                }

                override fun onFailure(reason: Int) {
                    _status.value = P2pStatus.Error(
                        "Wi-Fi Direct scan failed (code $reason). Enable Wi-Fi & grant Nearby Wi-Fi Devices."
                    )
                }
            })
        }.onFailure {
            _status.value = P2pStatus.Error("Grant Nearby Wi-Fi Devices permission for Wi-Fi Direct.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching {
            mgr.requestPeers(ch) { list ->
                _peers.value = list.deviceList.map { dev ->
                    DiscoveredDevice(
                        id = "p2p_${dev.deviceAddress}",
                        name = dev.deviceName.ifBlank { dev.deviceAddress },
                        address = dev.deviceAddress,
                        transport = TransportType.WIFI_DIRECT,
                        subtitle = "Wi-Fi Direct Peer • status=${dev.status}",
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectPeer(address: String, name: String) {
        if (!ensureInitialized()) return
        val mgr = manager ?: return
        val ch = channel ?: return
        val config = WifiP2pConfig().apply { deviceAddress = address }
        _status.value = P2pStatus.Connecting(name)
        runCatching {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) {
                    _status.value = P2pStatus.Error("P2P connect failed (code $reason).")
                }
            })
        }.onFailure {
            _status.value = P2pStatus.Error(it.message ?: "P2P connect permission denied.")
        }
    }

    fun disconnect() {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching { mgr.removeGroup(ch, null) }
        _status.value = P2pStatus.Idle
    }

    fun release() {
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
    }

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                        _peers.value = emptyList()
                        _status.value = P2pStatus.Error("Enable Wi-Fi to use Wi-Fi Direct.")
                    } else if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED && _status.value is P2pStatus.Error) {
                        _status.value = P2pStatus.Idle
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val mgr = manager ?: return
                    val ch = channel ?: return
                    runCatching {
                        mgr.requestConnectionInfo(ch) { info ->
                            val ip = info?.groupOwnerAddress?.hostAddress
                            if (info?.groupFormed == true && !ip.isNullOrBlank()) {
                                _status.value = P2pStatus.Connected(ip, info.isGroupOwner)
                                onGroupOwnerResolved?.invoke(ip)
                            } else if (_status.value is P2pStatus.Connected) {
                                _status.value = P2pStatus.Idle
                            }
                        }
                    }
                }
            }
        }
    }
}
