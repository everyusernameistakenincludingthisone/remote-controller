package com.example.ui.screens

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.security.AppSecurityManager
import kotlinx.coroutines.delay

/**
 * Pure AMOLED black lock screen overlay supporting salted PBKDF2 PIN + native BiometricPrompt
 * with progressive failed-attempt lockout. Reused for both App Lock and Per-Identity Lock.
 */
@Composable
fun AppLockOverlay(
    biometricEnabled: Boolean,
    hasPinConfigured: Boolean,
    onVerifyPin: (String) -> Boolean,
    onUnlocked: () -> Unit,
    title: String = "RC Locked",
    subtitle: String? = null,
    onCancel: (() -> Unit)? = null,
    cancelLabel: String = "Cancel",
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var entered by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var failedAttempts by remember { mutableIntStateOf(0) }
    var lockoutUntilMs by remember { mutableLongStateOf(0L) }
    var lockoutRemainingSec by remember { mutableIntStateOf(0) }

    val canBio = remember(context, biometricEnabled) {
        biometricEnabled && AppSecurityManager.canUseBiometrics(context)
    }

    LaunchedEffect(lockoutUntilMs) {
        while (lockoutUntilMs > System.currentTimeMillis()) {
            lockoutRemainingSec = ((lockoutUntilMs - System.currentTimeMillis() + 999L) / 1000L).toInt().coerceAtLeast(1)
            delay(250L)
        }
        lockoutRemainingSec = 0
    }

    fun tryBiometric() {
        val act = activity ?: return
        AppSecurityManager.showBiometricPrompt(
            activity = act,
            title = title,
            subtitle = subtitle ?: "Authenticate to continue",
            onSuccess = {
                failedAttempts = 0
                lockoutUntilMs = 0L
                onUnlocked()
            },
            onError = { msg -> errorMsg = msg },
        )
    }

    LaunchedEffect(canBio) {
        if (canBio) {
            tryBiometric()
        }
    }

    fun submitPin() {
        if (lockoutRemainingSec > 0 || entered.length < 4) return
        if (onVerifyPin(entered)) {
            entered = ""
            errorMsg = null
            failedAttempts = 0
            lockoutUntilMs = 0L
            onUnlocked()
        } else {
            failedAttempts += 1
            val penaltyMs = AppSecurityManager.computeLockoutDurationMs(failedAttempts)
            entered = ""
            if (penaltyMs > 0L) {
                lockoutUntilMs = System.currentTimeMillis() + penaltyMs
                errorMsg = "Too many attempts. Try again in ${penaltyMs / 1000L}s."
            } else {
                errorMsg = "Incorrect PIN ($failedAttempts failed)"
            }
        }
    }

    fun submitDigit(d: String) {
        if (lockoutRemainingSec > 0 || entered.length >= 8) return
        entered += d
        errorMsg = null
        if (entered.length >= 4 && onVerifyPin(entered)) {
            entered = ""
            failedAttempts = 0
            lockoutUntilMs = 0L
            onUnlocked()
        } else if (entered.length == 8) {
            submitPin()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("app_lock_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxHeight < 520.dp
        val keySize = if (compact) 52.dp else 68.dp
        val vGap = if (compact) 10.dp else 16.dp
        val keyGap = if (compact) 8.dp else 12.dp
        val hGap = if (compact) 12.dp else 16.dp

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(vGap),
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 24.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                modifier = Modifier.size(if (compact) 48.dp else 64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(if (compact) 24.dp else 32.dp),
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            // PIN dots
            if (hasPinConfigured) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(maxOf(4, entered.length)) { idx ->
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(
                                    if (idx < entered.length) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.25f),
                                ),
                        )
                    }
                }
            }

            val statusText = when {
                lockoutRemainingSec > 0 -> "Locked for ${lockoutRemainingSec}s after failed attempts"
                else -> errorMsg
            }
            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("lock_error_text"),
                )
            }

            if (hasPinConfigured) {
                val keysEnabled = lockoutRemainingSec == 0
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(keyGap)) {
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(hGap)) {
                            row.forEach { digit ->
                                FilledTonalIconButton(
                                    onClick = { submitDigit(digit) },
                                    enabled = keysEnabled,
                                    modifier = Modifier.size(keySize).testTag("pin_key_$digit"),
                                ) {
                                    Text(
                                        text = digit,
                                        style = if (compact) MaterialTheme.typography.titleLarge
                                        else MaterialTheme.typography.headlineSmall,
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(hGap)) {
                        if (canBio) {
                            FilledTonalIconButton(
                                onClick = { tryBiometric() },
                                modifier = Modifier.size(keySize).testTag("pin_biometric_button"),
                            ) {
                                Icon(
                                    Icons.Rounded.Fingerprint,
                                    contentDescription = "Unlock with biometrics",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(if (compact) 24.dp else 30.dp),
                                )
                            }
                        } else {
                            Spacer(Modifier.width(keySize).height(keySize))
                        }
                        FilledTonalIconButton(
                            onClick = { submitDigit("0") },
                            enabled = keysEnabled,
                            modifier = Modifier.size(keySize).testTag("pin_key_0"),
                        ) {
                            Text(
                                "0",
                                style = if (compact) MaterialTheme.typography.titleLarge
                                else MaterialTheme.typography.headlineSmall,
                            )
                        }
                        FilledTonalIconButton(
                            onClick = {
                                if (entered.isNotEmpty()) {
                                    entered = entered.dropLast(1)
                                    errorMsg = null
                                }
                            },
                            enabled = keysEnabled,
                            modifier = Modifier.size(keySize).testTag("pin_backspace_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "Backspace")
                        }
                    }
                }
                if (entered.length >= 4 && keysEnabled) {
                    TextButton(
                        onClick = { submitPin() },
                        modifier = Modifier.testTag("pin_submit_button"),
                    ) {
                        Text("Check PIN")
                    }
                }
            } else if (canBio) {
                FilledTonalIconButton(
                    onClick = { tryBiometric() },
                    modifier = Modifier.size(76.dp).testTag("pin_biometric_button"),
                ) {
                    Icon(
                        Icons.Rounded.Fingerprint,
                        contentDescription = "Unlock with biometrics",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }

            onCancel?.let { cancel ->
                TextButton(
                    onClick = cancel,
                    modifier = Modifier.testTag("lock_cancel_button"),
                ) {
                    Text(cancelLabel)
                }
            }
        }
    }
}
