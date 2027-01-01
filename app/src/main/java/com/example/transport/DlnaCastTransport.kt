package com.example.transport

import android.content.Context
import android.net.wifi.WifiManager
import com.example.protocol.DlnaProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * **DLNA / UPnP AV 1.0** casting transport (SSDP discovery + SOAP AVTransport/RenderingControl).
 *
 * Strictly confines control URLs to the exact discovered LAN host via [DlnaProtocol.resolveSafeSameHostUrl].
 */
class DlnaCastTransport(
    context: Context,
    private val scope: CoroutineScope,
) {
    sealed interface Status {
        data object Idle : Status
        data object Discovering : Status
        data class Connected(val renderer: DlnaProtocol.MediaRenderer) : Status
        data class Error(val message: String) : Status
    }

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _renderers = MutableStateFlow<List<DlnaProtocol.MediaRenderer>>(emptyList())
    val renderers: StateFlow<List<DlnaProtocol.MediaRenderer>> = _renderers.asStateFlow()

    private val _selected = MutableStateFlow<DlnaProtocol.MediaRenderer?>(null)
    val selected: StateFlow<DlnaProtocol.MediaRenderer?> = _selected.asStateFlow()

    private var scanJob: Job? = null

    fun discover() {
        scanJob?.cancel()
        _status.value = Status.Discovering
        scanJob = scope.launch(Dispatchers.IO) {
            val found = LinkedHashMap<String, DlnaProtocol.MediaRenderer>()
            val multicastLock = runCatching {
                wifiManager?.createMulticastLock("rc_dlna_ssdp")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket().apply { soTimeout = 600 }
                val group = InetAddress.getByName(DlnaProtocol.SSDP_MULTICAST_ADDR)
                val probe = DlnaProtocol.buildMSearchPacket(DlnaProtocol.ST_MEDIA_RENDERER, 2)
                sock.send(DatagramPacket(probe, probe.size, group, DlnaProtocol.SSDP_PORT))
                val probe2 = DlnaProtocol.buildMSearchPacket(DlnaProtocol.ST_AV_TRANSPORT, 2)
                sock.send(DatagramPacket(probe2, probe2.size, group, DlnaProtocol.SSDP_PORT))

                val deadline = System.currentTimeMillis() + 3500L
                val buf = ByteArray(4096)
                val seenLocations = HashSet<String>()
                while (isActive && System.currentTimeMillis() < deadline) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val raw = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                        val resp = DlnaProtocol.parseSsdpResponse(raw) ?: continue
                        if (!seenLocations.add(resp.location)) continue
                        val renderer = fetchRenderer(resp.location) ?: continue
                        found[renderer.udn] = renderer
                        _renderers.value = found.values.toList()
                    } catch (_: SocketTimeoutException) {
                        // Continue until deadline
                    }
                }
                _status.value = _selected.value?.let { Status.Connected(it) } ?: Status.Idle
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _status.value = Status.Error(err.message ?: "DLNA discovery failed")
            } finally {
                runCatching { sock?.close() }
                runCatching { multicastLock?.release() }
            }
        }
    }

    private fun fetchRenderer(locationUrl: String): DlnaProtocol.MediaRenderer? {
        if (!locationUrl.startsWith("http://", ignoreCase = true) &&
            !locationUrl.startsWith("https://", ignoreCase = true)
        ) return null
        return runCatching {
            val req = Request.Builder().url(locationUrl).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = DialCastTransport.readUtf8Bounded(resp.body, 256 * 1024)
                    .takeIf { it.isNotEmpty() } ?: return@use null
                DlnaProtocol.parseDeviceDescriptionXml(locationUrl, body)
            }
        }.getOrNull()
    }

    fun selectRenderer(renderer: DlnaProtocol.MediaRenderer) {
        _selected.value = renderer
        _status.value = Status.Connected(renderer)
    }

    suspend fun castUrl(url: String, title: String, mimeType: String = "video/mp4"): Result<Unit> =
        withContext(Dispatchers.IO) {
            val renderer = _selected.value ?: return@withContext Result.failure(
                IllegalStateException("Select a DLNA TV first"),
            )
            sendSoap(
                controlUrl = renderer.avTransportControlUrl,
                serviceType = DlnaProtocol.SERVICE_AV_TRANSPORT,
                action = "SetAVTransportURI",
                envelope = DlnaProtocol.buildSetAvTransportUriSoap(url, title, mimeType),
            ).mapCatching {
                sendSoap(
                    controlUrl = renderer.avTransportControlUrl,
                    serviceType = DlnaProtocol.SERVICE_AV_TRANSPORT,
                    action = "Play",
                    envelope = DlnaProtocol.buildPlaySoap(),
                ).getOrThrow()
                Unit
            }
        }

    suspend fun play(): Result<Unit> = withAvTransport("Play", DlnaProtocol.buildPlaySoap()).map { }
    suspend fun pause(): Result<Unit> = withAvTransport("Pause", DlnaProtocol.buildPauseSoap()).map { }
    suspend fun stop(): Result<Unit> = withAvTransport("Stop", DlnaProtocol.buildStopSoap()).map { }
    suspend fun seek(seconds: Double): Result<Unit> = withAvTransport("Seek", DlnaProtocol.buildSeekSoap(seconds)).map { }

    suspend fun setVolume(percent: Int): Result<Unit> = withContext(Dispatchers.IO) {
        val rcUrl = _selected.value?.renderingControlUrl
            ?: return@withContext Result.failure(IllegalStateException("Renderer has no volume control"))
        sendSoap(rcUrl, DlnaProtocol.SERVICE_RENDERING_CONTROL, "SetVolume", DlnaProtocol.buildSetVolumeSoap(percent)).map { }
    }

    private suspend fun withAvTransport(action: String, envelope: String): Result<String> = withContext(Dispatchers.IO) {
        val renderer = _selected.value ?: return@withContext Result.failure(
            IllegalStateException("Select a DLNA TV first"),
        )
        sendSoap(renderer.avTransportControlUrl, DlnaProtocol.SERVICE_AV_TRANSPORT, action, envelope)
    }

    private fun sendSoap(controlUrl: String, serviceType: String, action: String, envelope: String): Result<String> =
        runCatching {
            val req = Request.Builder()
                .url(controlUrl)
                .header("SOAPAction", "\"$serviceType#$action\"")
                .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = DialCastTransport.readUtf8Bounded(resp.body, 64 * 1024)
                check(resp.isSuccessful) { "DLNA $action failed (HTTP ${resp.code})" }
                text
            }
        }

    fun disconnect() {
        scanJob?.cancel()
        http.dispatcher.cancelAll()
        _selected.value = null
        _status.value = Status.Idle
    }

    fun release() {
        disconnect()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}
