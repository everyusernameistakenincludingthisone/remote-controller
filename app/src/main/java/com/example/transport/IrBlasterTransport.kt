package com.example.transport

import android.content.Context
import android.hardware.ConsumerIrManager
import com.example.model.RemoteAction
import com.example.protocol.IrProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware IR Blaster transport powered by Android's [ConsumerIrManager].
 *
 * Supports NEC, NEC Extended, Samsung32, Sony SIRC, Philips RC-5, and raw Pronto Hex codes.
 * Gracefully reports unavailable when the device has no built-in infrared emitter.
 */
class IrBlasterTransport(context: Context) {

    sealed interface Status {
        data object Unavailable : Status
        data class Ready(val preset: IrProtocol.IrPreset, val rangesSummary: String) : Status
        data class Error(val message: String) : Status
    }

    private val manager: ConsumerIrManager? =
        context.applicationContext.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

    private val rc5Toggle = AtomicBoolean(false)

    val hasIrEmitter: Boolean
        get() = runCatching { manager?.hasIrEmitter() == true }.getOrDefault(false)

    private val _preset = MutableStateFlow(IrProtocol.IrPreset.LG_TV)
    val preset: StateFlow<IrProtocol.IrPreset> = _preset.asStateFlow()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _lastSentLabel = MutableStateFlow<String?>(null)
    val lastSentLabel: StateFlow<String?> = _lastSentLabel.asStateFlow()

    private val _status = MutableStateFlow(computeStatus())
    val status: StateFlow<Status> = _status.asStateFlow()

    private fun computeStatus(): Status {
        val mgr = manager ?: return Status.Unavailable
        if (!runCatching { mgr.hasIrEmitter() }.getOrDefault(false)) {
            return Status.Unavailable
        }
        val summary = runCatching {
            mgr.carrierFrequencies.joinToString(", ") {
                "${it.minFrequency / 1000}–${it.maxFrequency / 1000} kHz"
            }
        }.getOrDefault("36–40 kHz")
        return Status.Ready(_preset.value, summary)
    }

    fun setPreset(next: IrProtocol.IrPreset) {
        _preset.value = next
        _status.value = computeStatus()
    }

    fun setEnabled(enable: Boolean): Boolean {
        if (enable && !hasIrEmitter) {
            _enabled.value = false
            _status.value = Status.Unavailable
            return false
        }
        _enabled.value = enable
        _status.value = computeStatus()
        return enable
    }

    fun sendAction(action: RemoteAction): Boolean {
        if (!_enabled.value) return false
        val frame = IrProtocol.encodeAction(
            preset = _preset.value,
            action = action,
            rc5Toggle = rc5Toggle.getAndSet(!rc5Toggle.get()),
        ) ?: return false
        return transmit(frame)
    }

    fun sendProntoHex(rawHex: String): Result<String> {
        if (!hasIrEmitter) {
            return Result.failure(IllegalStateException("This phone does not have an IR blaster"))
        }
        val parsed = IrProtocol.parseProntoHex(rawHex).getOrElse { return Result.failure(it) }
        return if (transmit(parsed)) {
            Result.success("Sent ${parsed.label} (${parsed.patternUs.size / 2} bursts)")
        } else {
            Result.failure(IllegalStateException("IR transmit failed"))
        }
    }

    private fun transmit(frame: IrProtocol.IrFrame): Boolean {
        val mgr = manager ?: run {
            _status.value = Status.Unavailable
            return false
        }
        if (!hasIrEmitter) {
            _status.value = Status.Unavailable
            return false
        }
        return runCatching {
            mgr.transmit(frame.carrierHz, frame.patternUs)
            _lastSentLabel.value = "${frame.label} @ ${frame.carrierHz / 1000} kHz"
            _status.value = computeStatus()
            true
        }.getOrElse { err ->
            _status.value = Status.Error(err.message ?: "IR transmit failed")
            false
        }
    }

    fun disconnect() {
        _enabled.value = false
        _status.value = computeStatus()
    }
}
