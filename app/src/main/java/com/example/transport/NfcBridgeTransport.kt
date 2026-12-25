package com.example.transport

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets

/**
 * NFC Forum NDEF bridge for zero-friction tap pairing and sharing:
 * - Reads URI and Text NDEF records (`rc://connect?...`, `fcast://r/...`, `magnet:...`, `rc://backup/...`)
 * - Writes standard NDEF URI records onto writable tags while Reader Mode is active
 * - Gracefully reports unavailable when the phone lacks NFC hardware or NFC is disabled
 */
class NfcBridgeTransport(context: Context) {

    sealed interface Status {
        data object Unavailable : Status
        data object Disabled : Status
        data object Ready : Status
        data object Listening : Status
        data class WaitingToWrite(val label: String) : Status
        data class Success(val message: String) : Status
        data class Error(val message: String) : Status
    }

    private val adapter: NfcAdapter? = runCatching {
        NfcAdapter.getDefaultAdapter(context.applicationContext)
    }.getOrNull()

    val isSupported: Boolean
        get() = adapter != null

    val isEnabled: Boolean
        get() = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    private val _status = MutableStateFlow(computeBaseStatus())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _lastPayload = MutableStateFlow<String?>(null)
    val lastPayload: StateFlow<String?> = _lastPayload.asStateFlow()

    @Volatile
    private var pendingWritePayload: String? = null

    @Volatile
    private var readerActive: Boolean = false

    var onPayloadRead: ((String) -> Unit)? = null

    fun refreshStatus() {
        if (!readerActive) {
            _status.value = computeBaseStatus()
        }
    }

    private fun computeBaseStatus(): Status = when {
        adapter == null -> Status.Unavailable
        !isEnabled -> Status.Disabled
        else -> Status.Ready
    }

    fun startReader(activity: Activity, writePayload: String? = null, writeLabel: String = "RC Link"): Boolean {
        val nfc = adapter ?: run {
            _status.value = Status.Unavailable
            return false
        }
        if (!isEnabled) {
            _status.value = Status.Disabled
            return false
        }
        pendingWritePayload = writePayload?.takeIf { it.isNotBlank() }
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V
        return runCatching {
            nfc.enableReaderMode(
                activity,
                { tag -> handleTag(tag) },
                flags,
                Bundle(),
            )
            readerActive = true
            _status.value = if (pendingWritePayload != null) {
                Status.WaitingToWrite(writeLabel)
            } else {
                Status.Listening
            }
            true
        }.getOrElse { err ->
            _status.value = Status.Error(err.message ?: "NFC reader failed")
            false
        }
    }

    fun stopReader(activity: Activity?) {
        val nfc = adapter
        if (nfc != null && activity != null && readerActive) {
            runCatching { nfc.disableReaderMode(activity) }
        }
        readerActive = false
        pendingWritePayload = null
        _status.value = computeBaseStatus()
    }

    fun handleIncomingIntent(intent: Intent?): String? {
        if (intent == null) return null
        val action = intent.action ?: return null
        @Suppress("DEPRECATION")
        val isTagAction = action == NfcAdapter.ACTION_TAG_DISCOVERED
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            !isTagAction
        ) return null

        val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        }
        val firstMsg = rawMsgs?.firstOrNull() as? NdefMessage ?: return null
        val extracted = extractTextOrUri(firstMsg) ?: return null
        _lastPayload.value = extracted
        _status.value = Status.Success("Read NFC tag")
        onPayloadRead?.invoke(extracted)
        return extracted
    }

    private fun handleTag(tag: Tag) {
        val toWrite = pendingWritePayload
        if (toWrite != null) {
            val result = writeUriToTag(tag, toWrite)
            pendingWritePayload = null
            result
                .onSuccess {
                    _lastPayload.value = toWrite
                    _status.value = Status.Success("Wrote NFC tag successfully")
                }
                .onFailure {
                    _status.value = Status.Error(it.message ?: "Failed to write NFC tag")
                }
            return
        }

        val ndef = Ndef.get(tag)
        if (ndef == null) {
            _status.value = Status.Error("Tag is not NDEF formatted")
            return
        }
        runCatching {
            ndef.connect()
            val msg = ndef.ndefMessage ?: ndef.cachedNdefMessage
            val text = msg?.let(::extractTextOrUri)
            if (text != null) {
                _lastPayload.value = text
                _status.value = Status.Success("Read NFC tag")
                onPayloadRead?.invoke(text)
            } else {
                _status.value = Status.Error("No readable URI/text on NFC tag")
            }
        }.onFailure { err ->
            _status.value = Status.Error(err.message ?: "NFC read error")
        }.also {
            runCatching { ndef.close() }
        }
    }

    private fun writeUriToTag(tag: Tag, payload: String): Result<Unit> = runCatching {
        val record = if (payload.contains("://") || payload.startsWith("magnet:")) {
            NdefRecord.createUri(payload)
        } else {
            NdefRecord.createTextRecord("en", payload)
        }
        val msg = NdefMessage(arrayOf(record))
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.connect()
            try {
                check(ndef.isWritable) { "Tag is read-only" }
                val bytes = msg.toByteArray()
                check(bytes.size <= ndef.maxSize) { "Tag capacity too small (${bytes.size}/${ndef.maxSize} B)" }
                ndef.writeNdefMessage(msg)
            } finally {
                runCatching { ndef.close() }
            }
        } else {
            val formattable = NdefFormatable.get(tag) ?: error("Tag does not support NDEF")
            formattable.connect()
            try {
                formattable.format(msg)
            } finally {
                runCatching { formattable.close() }
            }
        }
    }

    companion object {
        /** Extracts the first URI or UTF-8/UTF-16 Text record from an [NdefMessage]. */
        fun extractTextOrUri(message: NdefMessage): String? {
            for (record in message.records) {
                val uri = runCatching { record.toUri()?.toString() }.getOrNull()
                if (!uri.isNullOrBlank()) return uri
                if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
                    val text = decodeTextRecordPayload(record.payload)
                    if (!text.isNullOrBlank()) return text
                }
                if (record.tnf == NdefRecord.TNF_MIME_MEDIA) {
                    val raw = String(record.payload, StandardCharsets.UTF_8).trim()
                    if (raw.isNotEmpty()) return raw
                }
            }
            return null
        }

        internal fun decodeTextRecordPayload(payload: ByteArray): String? {
            if (payload.isEmpty()) return null
            val status = payload[0].toInt() and 0xFF
            val isUtf16 = (status and 0x80) != 0
            val langLen = status and 0x3F
            val textStart = 1 + langLen
            if (textStart > payload.size) return null
            val charset = if (isUtf16) StandardCharsets.UTF_16 else StandardCharsets.UTF_8
            return String(payload, textStart, payload.size - textStart, charset).trim()
        }

        fun buildConnectUri(hostIp: String, port: Int = 8765, label: String = "RC"): String {
            val safeHost = hostIp.trim().ifBlank { "127.0.0.1" }
            val safePort = port.coerceIn(1, 65535)
            val safeLabel = label.replace(" ", "%20").take(32)
            return "rc://connect?host=$safeHost&port=$safePort&name=$safeLabel"
        }
    }
}
