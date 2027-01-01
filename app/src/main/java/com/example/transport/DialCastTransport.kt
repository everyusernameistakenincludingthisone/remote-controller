package com.example.transport

import android.content.Context
import android.net.wifi.WifiManager
import com.example.protocol.DialProtocol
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
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * **DIAL v2.2.1** (Discovery and Launch) transport for launching & stopping TV apps
 * (YouTube, Netflix, Plex, Kodi, etc.) over SSDP + REST.
 */
class DialCastTransport(
    context: Context,
    private val scope: CoroutineScope,
) {
    sealed interface Status {
        data object Idle : Status
        data object Discovering : Status
        data class Connected(val device: DialProtocol.DialDevice) : Status
        data class Error(val message: String) : Status
    }

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _devices = MutableStateFlow<List<DialProtocol.DialDevice>>(emptyList())
    val devices: StateFlow<List<DialProtocol.DialDevice>> = _devices.asStateFlow()

    private val _selected = MutableStateFlow<DialProtocol.DialDevice?>(null)
    val selected: StateFlow<DialProtocol.DialDevice?> = _selected.asStateFlow()

    private var scanJob: Job? = null

    fun discover() {
        scanJob?.cancel()
        _status.value = Status.Discovering
        scanJob = scope.launch(Dispatchers.IO) {
            val found = LinkedHashMap<String, DialProtocol.DialDevice>()
            val multicastLock = runCatching {
                wifiManager?.createMulticastLock("rc_dial_ssdp")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket().apply { soTimeout = 600 }
                val group = InetAddress.getByName(DlnaProtocol.SSDP_MULTICAST_ADDR)
                val probe = DialProtocol.buildMSearchPacket(2)
                sock.send(DatagramPacket(probe, probe.size, group, DlnaProtocol.SSDP_PORT))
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
                        val device = probeDialLocation(resp.location, resp.usn) ?: continue
                        found[device.usn] = device
                        _devices.value = found.values.toList()
                    } catch (_: SocketTimeoutException) {
                        // keep listening
                    }
                }
                _status.value = _selected.value?.let { Status.Connected(it) } ?: Status.Idle
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _status.value = Status.Error(err.message ?: "DIAL discovery failed")
            } finally {
                runCatching { sock?.close() }
                runCatching { multicastLock?.release() }
            }
        }
    }

    private fun probeDialLocation(locationUrl: String, usn: String): DialProtocol.DialDevice? = runCatching {
        val req = Request.Builder().url(locationUrl).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val rawAppUrl = resp.header("Application-URL") ?: return@use null
            val safeAppUrl = DialProtocol.validateApplicationUrl(locationUrl, rawAppUrl) ?: return@use null
            val body = readUtf8Bounded(resp.body, MAX_DEVICE_XML_BYTES)
            val friendlyName = FRIENDLY_NAME_REGEX
                .find(body)?.groupValues?.getOrNull(1)?.trim()
            val host = URI(locationUrl).host.orEmpty()
            DialProtocol.DialDevice(
                usn = usn.ifBlank { locationUrl },
                friendlyName = friendlyName?.take(80) ?: "DIAL TV ($host)",
                host = host,
                locationUrl = locationUrl,
                applicationUrl = safeAppUrl,
            )
        }
    }.getOrNull()

    fun selectDevice(device: DialProtocol.DialDevice) {
        _selected.value = device
        _status.value = Status.Connected(device)
    }

    suspend fun launchApp(appName: String, payload: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val device = _selected.value ?: return@withContext Result.failure(
            IllegalStateException("Select a DIAL TV first"),
        )
        val appUrl = DialProtocol.buildAppUrl(device.applicationUrl, appName)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid app name"))
        runCatching {
            val req = Request.Builder()
                .url(appUrl)
                .post(payload.toRequestBody("text/plain; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                check(resp.code in 200..299) { "DIAL launch $appName failed (HTTP ${resp.code})" }
                resp.header("LOCATION") ?: "Launched $appName"
            }
        }
    }

    suspend fun queryApp(appName: String): Result<DialProtocol.DialAppInfo> = withContext(Dispatchers.IO) {
        val device = _selected.value ?: return@withContext Result.failure(
            IllegalStateException("Select a DIAL TV first"),
        )
        val appUrl = DialProtocol.buildAppUrl(device.applicationUrl, appName)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid app name"))
        runCatching {
            val req = Request.Builder().url(appUrl).get().build()
            http.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "$appName unavailable (HTTP ${resp.code})" }
                val xml = readUtf8Bounded(resp.body, MAX_APP_XML_BYTES)
                DialProtocol.parseAppInfoXml(appName, device.applicationUrl, xml)
            }
        }
    }

    suspend fun stopApp(appName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val info = queryApp(appName).getOrElse { return@withContext Result.failure(it) }
        val runUrl = info.instanceUrl ?: return@withContext Result.failure(
            IllegalStateException("$appName is not stoppable right now"),
        )
        runCatching {
            val req = Request.Builder().url(runUrl).delete().build()
            http.newCall(req).execute().use { resp ->
                check(resp.code in 200..299) { "Stop $appName failed (HTTP ${resp.code})" }
            }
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

    companion object {
        private const val MAX_DEVICE_XML_BYTES = 128 * 1024
        private const val MAX_APP_XML_BYTES = 64 * 1024
        private val FRIENDLY_NAME_REGEX = Regex(
            "<(?:[\\w.-]+:)?friendlyName\\b[^>]*>([^<]+)</",
            RegexOption.IGNORE_CASE,
        )

        internal fun readUtf8Bounded(body: okhttp3.ResponseBody?, maxBytes: Int): String {
            if (body == null || maxBytes <= 0) return ""
            return readStreamUtf8Bounded(body.byteStream(), maxBytes)
        }

        internal fun readStreamUtf8Bounded(input: java.io.InputStream, maxBytes: Int): String {
            val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
            val buf = ByteArray(4096)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
