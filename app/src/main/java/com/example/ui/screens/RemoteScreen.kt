package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Input
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.protocol.HidDescriptors
import com.example.ui.components.SpringSurfaceButton
import kotlin.math.abs

@Composable
fun RemoteScreen(
    layoutStyle: RemoteLayoutStyle,
    targetProfile: TargetProfile,
    lastTxLabel: String,
    onLayoutChange: (RemoteLayoutStyle) -> Unit,
    onAction: (RemoteAction) -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
    onMouseScroll: (Int) -> Unit,
) {
    var showNumpad by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 600.dp

        if (isWide) {
            // Canonical landscape two-column remote layout
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LayoutToggleRow(layoutStyle, onLayoutChange)
                    AnimatedContent(
                        targetState = layoutStyle,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "remoteLayoutWide",
                    ) { style ->
                        when (style) {
                            RemoteLayoutStyle.CLASSIC_DPAD -> ClassicDpadCluster(onAction = onAction)
                            RemoteLayoutStyle.SWIPE_TOUCHPAD -> SwipeTouchpadCluster(
                                onAction = onAction,
                                onScroll = onMouseScroll,
                            )
                        }
                    }
                    SystemNavRow(onAction)
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TopFunctionRow(onAction)
                    VolumeChannelRow(onAction)
                    MediaTransportCard(onAction)
                    if (targetProfile == TargetProfile.BROWSER || targetProfile != TargetProfile.ANDROID) {
                        BrowserControlsCard(
                            showNumpad = showNumpad,
                            onToggleNumpad = { showNumpad = !showNumpad },
                            onBrowserShortcut = onBrowserShortcut,
                            onAction = onAction,
                        )
                    }
                    if (showNumpad) NumpadGrid(onAction)
                    TvProgramColorRow(onAction)
                    Text(
                        text = lastTxLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 520.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    LayoutToggleRow(layoutStyle, onLayoutChange)
                    TopFunctionRow(onAction)
                    AnimatedContent(
                        targetState = layoutStyle,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "remoteLayoutPortrait",
                    ) { style ->
                        when (style) {
                            RemoteLayoutStyle.CLASSIC_DPAD -> ClassicDpadCluster(onAction = onAction)
                            RemoteLayoutStyle.SWIPE_TOUCHPAD -> SwipeTouchpadCluster(
                                onAction = onAction,
                                onScroll = onMouseScroll,
                            )
                        }
                    }
                    SystemNavRow(onAction)
                    VolumeChannelRow(onAction)
                    MediaTransportCard(onAction)
                    if (targetProfile == TargetProfile.BROWSER || targetProfile != TargetProfile.ANDROID) {
                        BrowserControlsCard(
                            showNumpad = showNumpad,
                            onToggleNumpad = { showNumpad = !showNumpad },
                            onBrowserShortcut = onBrowserShortcut,
                            onAction = onAction,
                        )
                    }
                    if (showNumpad) NumpadGrid(onAction)
                    TvProgramColorRow(onAction)
                    Text(
                        text = lastTxLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LayoutToggleRow(
    layoutStyle: RemoteLayoutStyle,
    onLayoutChange: (RemoteLayoutStyle) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        RemoteLayoutStyle.entries.forEachIndexed { index, style ->
            SegmentedButton(
                selected = layoutStyle == style,
                onClick = { onLayoutChange(style) },
                shape = SegmentedButtonDefaults.itemShape(index, RemoteLayoutStyle.entries.size),
                icon = {
                    Icon(
                        imageVector = if (style == RemoteLayoutStyle.CLASSIC_DPAD)
                            Icons.Rounded.TouchApp else Icons.Rounded.Swipe,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                modifier = Modifier.testTag("remote_layout_${style.name.lowercase()}"),
            ) {
                Text(style.label)
            }
        }
    }
}

@Composable
private fun TopFunctionRow(onAction: (RemoteAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.POWER) },
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            shape = CircleShape,
            modifier = Modifier.size(56.dp),
            testTag = "remote_power_button",
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = stringResource(R.string.cd_power))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SOURCE) },
            shape = CircleShape,
            modifier = Modifier.size(52.dp),
            testTag = "remote_source_button",
        ) {
            Icon(Icons.Rounded.Input, contentDescription = stringResource(R.string.cd_source))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SEARCH) },
            shape = CircleShape,
            modifier = Modifier.size(52.dp),
            testTag = "remote_search_button",
        ) {
            Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.cd_search))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SETTINGS) },
            shape = CircleShape,
            modifier = Modifier.size(52.dp),
            testTag = "remote_settings_button",
        ) {
            Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.cd_settings))
        }
    }
}

@Composable
private fun SystemNavRow(onAction: (RemoteAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.BACK) },
            modifier = Modifier.weight(1f).height(54.dp),
            testTag = "remote_back_button",
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_back))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.HOME) },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1.2f).height(54.dp),
            testTag = "remote_home_button",
        ) {
            Icon(Icons.Rounded.Home, contentDescription = stringResource(R.string.cd_home))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.VOICE) },
            modifier = Modifier.weight(1f).height(54.dp),
            testTag = "remote_voice_button",
        ) {
            Icon(Icons.Rounded.Mic, contentDescription = stringResource(R.string.cd_voice))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.MENU) },
            modifier = Modifier.weight(1f).height(54.dp),
            testTag = "remote_menu_button",
        ) {
            Icon(Icons.Rounded.Menu, contentDescription = stringResource(R.string.cd_menu))
        }
    }
}

@Composable
private fun VolumeChannelRow(onAction: (RemoteAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VerticalRockerPill(
            label = "VOL",
            topIcon = Icons.Rounded.Add,
            bottomIcon = Icons.Rounded.Remove,
            onTopClick = { onAction(RemoteAction.VOLUME_UP) },
            onBottomClick = { onAction(RemoteAction.VOLUME_DOWN) },
            topDesc = stringResource(R.string.cd_volume_up),
            bottomDesc = stringResource(R.string.cd_volume_down),
            testTagPrefix = "remote_vol",
            modifier = Modifier.weight(1f),
        )

        Column(
            modifier = Modifier.weight(0.9f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.MUTE) },
                shape = CircleShape,
                modifier = Modifier.size(60.dp),
                testTag = "remote_mute_button",
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeMute, contentDescription = stringResource(R.string.cd_mute))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.INFO) },
                shape = CircleShape,
                modifier = Modifier.size(54.dp),
                testTag = "remote_info_button",
            ) {
                Icon(Icons.Rounded.Info, contentDescription = stringResource(R.string.cd_info))
            }
        }

        VerticalRockerPill(
            label = "CH",
            topIcon = Icons.Rounded.KeyboardArrowUp,
            bottomIcon = Icons.Rounded.KeyboardArrowDown,
            onTopClick = { onAction(RemoteAction.CHANNEL_UP) },
            onBottomClick = { onAction(RemoteAction.CHANNEL_DOWN) },
            topDesc = stringResource(R.string.cd_channel_up),
            bottomDesc = stringResource(R.string.cd_channel_down),
            testTagPrefix = "remote_ch",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MediaTransportCard(onAction: (RemoteAction) -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpringSurfaceButton(onClick = { onAction(RemoteAction.PREVIOUS) }, containerColor = Color.Transparent, testTag = "media_prev") {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = stringResource(R.string.cd_prev_track))
            }
            SpringSurfaceButton(onClick = { onAction(RemoteAction.REWIND) }, containerColor = Color.Transparent, testTag = "media_rew") {
                Icon(Icons.Rounded.FastRewind, contentDescription = stringResource(R.string.cd_rewind))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.PLAY_PAUSE) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
                modifier = Modifier.size(56.dp),
                testTag = "media_play_pause",
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.cd_play_pause))
            }
            SpringSurfaceButton(onClick = { onAction(RemoteAction.FAST_FORWARD) }, containerColor = Color.Transparent, testTag = "media_ff") {
                Icon(Icons.Rounded.FastForward, contentDescription = stringResource(R.string.cd_fast_forward))
            }
            SpringSurfaceButton(onClick = { onAction(RemoteAction.NEXT) }, containerColor = Color.Transparent, testTag = "media_next") {
                Icon(Icons.Rounded.SkipNext, contentDescription = stringResource(R.string.cd_next_track))
            }
        }
    }
}

@Composable
private fun BrowserControlsCard(
    showNumpad: Boolean,
    onToggleNumpad: () -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
    onAction: (RemoteAction) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Browser Controls (W3C KeyboardEvent)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (showNumpad) "Hide 0-9" else "0-9",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(Unit) { detectTapGestures { onToggleNumpad() } }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(
                    onClick = { onBrowserShortcut("Tab", "Tab", HidDescriptors.MOD_LCTRL) },
                    label = { Text("Tab+") },
                    leadingIcon = { Icon(Icons.Rounded.Tab, null, Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = { onBrowserShortcut("KeyR", "r", HidDescriptors.MOD_LCTRL) },
                    label = { Text("Reload") },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = { onBrowserShortcut("F11", "F11", 0) },
                    label = { Text("Full") },
                    leadingIcon = { Icon(Icons.Rounded.Fullscreen, null, Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(
                    onClick = { onBrowserShortcut("ArrowLeft", "ArrowLeft", HidDescriptors.MOD_LALT) },
                    label = { Text("Back") },
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = { onBrowserShortcut("KeyL", "l", HidDescriptors.MOD_LCTRL) },
                    label = { Text("URL") },
                    leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = { onAction(RemoteAction.STOP) },
                    label = { Text("Stop") },
                    leadingIcon = { Icon(Icons.Rounded.Stop, null, Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TvProgramColorRow(onAction: (RemoteAction) -> Unit) {
    // Standard ATV v2 KEYCODE_PROG_RED/GREEN/YELLOW/BLUE (183..186)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val colorKeys = listOf(
            RemoteAction.RED to Color(0xFFE53935),
            RemoteAction.GREEN to Color(0xFF43A047),
            RemoteAction.YELLOW to Color(0xFFFDD835),
            RemoteAction.BLUE to Color(0xFF1E88E5),
        )
        colorKeys.forEach { (act, tint) ->
            Surface(
                onClick = { onAction(act) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(tint),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClassicDpadCluster(onAction: (RemoteAction) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val innerGlow = primary.copy(alpha = 0.14f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(226.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(colors = listOf(innerGlow, container)))
                .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.UP) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(64.dp),
                testTag = "dpad_up",
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.cd_dpad_up), Modifier.size(32.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.DOWN) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(64.dp),
                testTag = "dpad_down",
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_dpad_down), Modifier.size(32.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.LEFT) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(64.dp),
                testTag = "dpad_left",
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.cd_dpad_left), Modifier.size(32.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.RIGHT) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(64.dp),
                testTag = "dpad_right",
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.cd_dpad_right), Modifier.size(32.dp))
            }

            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.OK) },
                containerColor = primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
                modifier = Modifier.size(84.dp),
                testTag = "dpad_ok",
            ) {
                Text(
                    text = "OK",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun SwipeTouchpadCluster(
    onAction: (RemoteAction) -> Unit,
    onScroll: (Int) -> Unit,
) {
    var touchPos by remember { mutableStateOf<Offset?>(null) }
    var lastGesture by remember { mutableStateOf("Swipe to navigate • Tap = OK") }
    var accumX by remember { mutableStateOf(0f) }
    var accumY by remember { mutableStateOf(0f) }
    val primary = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.22f)
            .clip(RoundedCornerShape(32.dp))
            .background(Brush.linearGradient(colors = listOf(surfaceColor, MaterialTheme.colorScheme.surfaceContainer)))
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(32.dp))
            .pointerInput(Unit) {
                detectTapGestures {
                    onAction(RemoteAction.OK)
                    lastGesture = "Tap → OK / Enter"
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        touchPos = start
                        accumX = 0f
                        accumY = 0f
                    },
                    onDragEnd = {
                        touchPos = null
                        accumX = 0f
                        accumY = 0f
                    },
                    onDragCancel = { touchPos = null },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        touchPos = change.position
                        accumX += dragAmount.x
                        accumY += dragAmount.y
                        val threshold = 64f
                        if (abs(accumX) >= threshold && abs(accumX) > abs(accumY)) {
                            if (accumX > 0) {
                                onAction(RemoteAction.RIGHT)
                                lastGesture = "Swipe → Right"
                            } else {
                                onAction(RemoteAction.LEFT)
                                lastGesture = "Swipe → Left"
                            }
                            accumX = 0f
                            accumY = 0f
                        } else if (abs(accumY) >= threshold) {
                            if (accumY > 0) {
                                onAction(RemoteAction.DOWN)
                                onScroll(-1)
                                lastGesture = "Swipe → Down"
                            } else {
                                onAction(RemoteAction.UP)
                                onScroll(1)
                                lastGesture = "Swipe → Up"
                            }
                            accumX = 0f
                            accumY = 0f
                        }
                    },
                )
            }
            .testTag("remote_swipe_touchpad"),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 34.dp.toPx()
            var x = step
            while (x < size.width) {
                var y = step
                while (y < size.height) {
                    drawCircle(color = primary.copy(alpha = 0.08f), radius = 2.dp.toPx(), center = Offset(x, y))
                    y += step
                }
                x += step
            }
            touchPos?.let { p ->
                drawCircle(color = primary.copy(alpha = 0.25f), radius = 36.dp.toPx(), center = p)
                drawCircle(color = primary, radius = 8.dp.toPx(), center = p)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.Swipe, null, tint = primary.copy(alpha = 0.5f), modifier = Modifier.size(34.dp))
            Text(lastGesture, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Google TV Swipe Mode", style = MaterialTheme.typography.labelSmall, color = primary.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun VerticalRockerPill(
    label: String,
    topIcon: androidx.compose.ui.graphics.vector.ImageVector,
    bottomIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onTopClick: () -> Unit,
    onBottomClick: () -> Unit,
    topDesc: String,
    bottomDesc: String,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(138.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            SpringSurfaceButton(
                onClick = onTopClick,
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                testTag = "${testTagPrefix}_up",
            ) {
                Icon(topIcon, contentDescription = topDesc, modifier = Modifier.size(26.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            SpringSurfaceButton(
                onClick = onBottomClick,
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                testTag = "${testTagPrefix}_down",
            ) {
                Icon(bottomIcon, contentDescription = bottomDesc, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun NumpadGrid(onAction: (RemoteAction) -> Unit) {
    val rows = listOf(
        listOf(RemoteAction.NUM_1, RemoteAction.NUM_2, RemoteAction.NUM_3),
        listOf(RemoteAction.NUM_4, RemoteAction.NUM_5, RemoteAction.NUM_6),
        listOf(RemoteAction.NUM_7, RemoteAction.NUM_8, RemoteAction.NUM_9),
        listOf(RemoteAction.INFO, RemoteAction.NUM_0, RemoteAction.BACK),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { act ->
                    SpringSurfaceButton(
                        onClick = { onAction(act) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text(act.label, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
