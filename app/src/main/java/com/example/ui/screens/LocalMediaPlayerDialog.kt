package com.example.ui.screens

import androidx.compose.runtime.Composable
import com.example.model.MediaItemEntry

/**
 * Delegates directly to the full-featured AMOLED black [MpvPlayerDialog]
 * so every local/stream playback path shares mpv controls, subtitles, EQ, and FCast handoff.
 */
@Composable
fun LocalMediaPlayerDialog(
    item: MediaItemEntry,
    canCast: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    i2pOnlyMode: Boolean = false,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCastItem: (MediaItemEntry, startSec: Double) -> Unit,
    onSaveProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    MpvPlayerDialog(
        item = item,
        canCast = canCast,
        hasPrev = hasPrev,
        hasNext = hasNext,
        i2pOnlyMode = i2pOnlyMode,
        onPrev = onPrev,
        onNext = onNext,
        onCastItem = onCastItem,
        onSaveProgress = onSaveProgress,
        onDismiss = onDismiss,
    )
}
