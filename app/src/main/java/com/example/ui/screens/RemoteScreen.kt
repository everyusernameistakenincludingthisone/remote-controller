package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Dialpad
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.example.R
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.protocol.HidDescriptors
import com.example.ui.components.SpringSurfaceButton
import kotlin.math.abs

/**
 * Zero-scroll single-screen remote containing 100% of the ATV v2, BT HID Consumer,
 * and W3C KeyboardEvent controls in both portrait and landscape layouts.
 */
@Composable
fun RemoteScreen(
    layoutStyle: RemoteLayoutStyle,
    targetProfile: TargetProfile,
    lastTxLabel: String,
    onLayoutChange: (RemoteLayoutStyle) -> Unit,
    onAction: (RemoteAction) -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onEnterFullscreen: () -> Unit = {},
) {
    var showNumpad by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 600.dp
        val veryShort = maxHeight < 360.dp

        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (veryShort) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Left column: VOL | D-Pad / Touchpad / Numpad | CH
                Row(
                    modifier = Modifier.weight(1.1f).fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        modifier = Modifier.width(56.dp).fillMaxHeight(),
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        CenterRemoteZone(
                            layoutStyle = layoutStyle,
                            showNumpad = showNumpad,
                            onAction = onAction,
                            onScroll = onMouseScroll,
                        )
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
                        modifier = Modifier.width(56.dp).fillMaxHeight(),
                    )
                }

                // Right column: All function, nav, media, browser & color keys stacked tightly
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    CompactTopFunctionRow(
                        layoutStyle = layoutStyle,
                        showNumpad = showNumpad,
                        onLayoutChange = {
                            showNumpad = false
                            onLayoutChange(it)
                        },
                        onAction = onAction,
                        onEnterFullscreen = onEnterFullscreen,
                    )
                    CompactSystemNavRow(onAction)
                    CompactMediaRow(onAction)
                    CompactBrowserAndNumpadRow(
                        targetProfile = targetProfile,
                        showNumpad = showNumpad,
                        onToggleNumpad = { showNumpad = !showNumpad },
                        onBrowserShortcut = onBrowserShortcut,
                    )
                    CompactColorKeysRow(onAction)
                }
            }
        } else {
            val needFallbackScroll = maxHeight < 460.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (needFallbackScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .then(if (needFallbackScroll) Modifier else Modifier.weight(1f)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 1. Power / Source / Search / Settings + Inline D-Pad/Swipe switcher
                    CompactTopFunctionRow(
                        layoutStyle = layoutStyle,
                        showNumpad = showNumpad,
                        onLayoutChange = {
                            showNumpad = false
                            onLayoutChange(it)
                        },
                        onAction = onAction,
                        onEnterFullscreen = onEnterFullscreen,
                    )

                    // 2. Hero Zone: Slim VOL Rocker | D-Pad / Touchpad / Numpad | Slim CH Rocker
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (needFallbackScroll) Modifier.height(210.dp) else Modifier.weight(1f)),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                            modifier = Modifier.width(54.dp).fillMaxHeight(),
                        )

                        Box(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CenterRemoteZone(
                                layoutStyle = layoutStyle,
                                showNumpad = showNumpad,
                                onAction = onAction,
                                onScroll = onMouseScroll,
                            )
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
                            modifier = Modifier.width(54.dp).fillMaxHeight(),
                        )
                    }

                    // 3. System Nav + Mute + Info (all 6 buttons in one crisp row)
                    CompactSystemNavRow(onAction)

                    // 4. Media Transport Bar (all 6 playback buttons in one bar)
                    CompactMediaRow(onAction)

                    // 5. W3C Browser Shortcuts + 0-9 Numpad toggle (swaps center zone cleanly, zero scroll)
                    CompactBrowserAndNumpadRow(
                        targetProfile = targetProfile,
                        showNumpad = showNumpad,
                        onToggleNumpad = { showNumpad = !showNumpad },
                        onBrowserShortcut = onBrowserShortcut,
                    )

                    // 6. Standard ATV v2 Color Program Keys (KEYCODE_PROG_RED..BLUE 183..186)
                    CompactColorKeysRow(onAction)
                }
            }
        }
    }
}

@Composable
internal fun CenterRemoteZone(
    layoutStyle: RemoteLayoutStyle,
    showNumpad: Boolean,
    onAction: (RemoteAction) -> Unit,
    onScroll: (Int) -> Unit,
) {
    val activeKey = if (showNumpad) "NUMPAD" else layoutStyle.name
    AnimatedContent(
        targetState = activeKey,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "centerRemoteZone",
        modifier = Modifier.fillMaxSize(),
    ) { mode ->
        when (mode) {
            "NUMPAD" -> NumpadGrid(onAction)
            RemoteLayoutStyle.CLASSIC_DPAD.name -> ClassicDpadCluster(onAction = onAction)
            else -> SwipeTouchpadCluster(onAction = onAction, onScroll = onScroll)
        }
    }
}

@Composable
internal fun CompactTopFunctionRow(
    layoutStyle: RemoteLayoutStyle,
    showNumpad: Boolean,
    onLayoutChange: (RemoteLayoutStyle) -> Unit,
    onAction: (RemoteAction) -> Unit,
    onEnterFullscreen: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.POWER) },
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_power_button",
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, stringResource(R.string.cd_power), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SOURCE) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_source_button",
        ) {
            Icon(Icons.Rounded.Input, stringResource(R.string.cd_source), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SEARCH) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_search_button",
        ) {
            Icon(Icons.Rounded.Search, stringResource(R.string.cd_search), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.SETTINGS) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_settings_button",
        ) {
            Icon(Icons.Rounded.Settings, stringResource(R.string.cd_settings), Modifier.size(20.dp))
        }

        // Inline D-Pad / Swipe mode pill — saves an entire vertical row!
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.height(48.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RemoteLayoutStyle.entries.forEach { style ->
                    val selected = !showNumpad && layoutStyle == style
                    Surface(
                        onClick = { onLayoutChange(style) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .testTag("remote_layout_${style.name.lowercase()}"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (style == RemoteLayoutStyle.CLASSIC_DPAD)
                                    Icons.Rounded.TouchApp else Icons.Rounded.Swipe,
                                contentDescription = style.label,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }
        }
        if (onEnterFullscreen != null) {
            Surface(
                onClick = onEnterFullscreen,
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(48.dp).testTag("remote_fullscreen_button"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen remote", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
internal fun CompactSystemNavRow(onAction: (RemoteAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.MUTE) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_mute_button",
        ) {
            Icon(Icons.AutoMirrored.Rounded.VolumeMute, stringResource(R.string.cd_mute), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.BACK) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_back_button",
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.HOME) },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1.2f).height(48.dp),
            testTag = "remote_home_button",
        ) {
            Icon(Icons.Rounded.Home, stringResource(R.string.cd_home), Modifier.size(22.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.VOICE) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_voice_button",
        ) {
            Icon(Icons.Rounded.Mic, stringResource(R.string.cd_voice), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.MENU) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_menu_button",
        ) {
            Icon(Icons.Rounded.Menu, stringResource(R.string.cd_menu), Modifier.size(20.dp))
        }
        SpringSurfaceButton(
            onClick = { onAction(RemoteAction.INFO) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "remote_info_button",
        ) {
            Icon(Icons.Rounded.Info, stringResource(R.string.cd_info), Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun CompactMediaRow(onAction: (RemoteAction) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().height(50.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.PREVIOUS) },
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "media_prev",
            ) {
                Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_prev_track), Modifier.size(21.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.REWIND) },
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "media_rew",
            ) {
                Icon(Icons.Rounded.FastRewind, stringResource(R.string.cd_rewind), Modifier.size(21.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.PLAY_PAUSE) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
                modifier = Modifier.weight(1.15f).height(44.dp),
                testTag = "media_play_pause",
            ) {
                Icon(Icons.Rounded.PlayArrow, stringResource(R.string.cd_play_pause), Modifier.size(24.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.FAST_FORWARD) },
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "media_ff",
            ) {
                Icon(Icons.Rounded.FastForward, stringResource(R.string.cd_fast_forward), Modifier.size(21.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.NEXT) },
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "media_next",
            ) {
                Icon(Icons.Rounded.SkipNext, stringResource(R.string.cd_next_track), Modifier.size(21.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.STOP) },
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "media_stop",
            ) {
                Icon(Icons.Rounded.Stop, "Stop", Modifier.size(21.dp))
            }
        }
    }
}

@Composable
internal fun CompactBrowserAndNumpadRow(
    targetProfile: TargetProfile,
    showNumpad: Boolean,
    onToggleNumpad: () -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShortcutMiniButton(
            icon = Icons.Rounded.Tab,
            label = "Tab+",
            desc = "Next browser tab",
            onClick = { onBrowserShortcut("Tab", "Tab", HidDescriptors.MOD_LCTRL) },
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniButton(
            icon = Icons.Rounded.Refresh,
            label = "Rld",
            desc = "Reload page",
            onClick = { onBrowserShortcut("KeyR", "r", HidDescriptors.MOD_LCTRL) },
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            label = "Nav",
            desc = "Browser back",
            onClick = { onBrowserShortcut("ArrowLeft", "ArrowLeft", HidDescriptors.MOD_LALT) },
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniButton(
            icon = Icons.Rounded.OpenInBrowser,
            label = "URL",
            desc = "Focus URL bar",
            onClick = { onBrowserShortcut("KeyL", "l", HidDescriptors.MOD_LCTRL) },
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniButton(
            icon = Icons.Rounded.Fullscreen,
            label = "F11",
            desc = "Fullscreen",
            onClick = { onBrowserShortcut("F11", "F11", 0) },
            modifier = Modifier.weight(1f),
        )
        SpringSurfaceButton(
            onClick = onToggleNumpad,
            containerColor = if (showNumpad) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (showNumpad) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1.05f).height(48.dp),
            testTag = "remote_numpad_toggle",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.Rounded.Dialpad, "0-9 Numpad", Modifier.size(16.dp))
                Text(
                    text = if (showNumpad) "Pad" else "0-9",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ShortcutMiniButton(
    icon: ImageVector,
    label: String,
    desc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SpringSurfaceButton(
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.height(48.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
internal fun CompactColorKeysRow(onAction: (RemoteAction) -> Unit) {
    // Standard ATV v2 KEYCODE_PROG_RED/GREEN/YELLOW/BLUE (183..186)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val colorKeys = listOf(
            Triple(RemoteAction.RED, Color(0xFFE53935), "Red"),
            Triple(RemoteAction.GREEN, Color(0xFF43A047), "Green"),
            Triple(RemoteAction.YELLOW, Color(0xFFFDD835), "Yellow"),
            Triple(RemoteAction.BLUE, Color(0xFF1E88E5), "Blue"),
        )
        colorKeys.forEach { (act, tint, desc) ->
            Surface(
                onClick = { onAction(act) },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
                modifier = Modifier.weight(1f).height(48.dp).testTag("remote_color_${act.name.lowercase()}"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .width(30.dp)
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
internal fun ClassicDpadCluster(onAction: (RemoteAction) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val innerGlow = primary.copy(alpha = 0.16f)

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val dpadSize = min(maxWidth, maxHeight).coerceIn(156.dp, 252.dp)
        val armSize = (dpadSize * 0.30f).coerceAtLeast(48.dp)
        val okSize = (dpadSize * 0.36f).coerceAtLeast(56.dp)

        Box(
            modifier = Modifier
                .size(dpadSize)
                .clip(CircleShape)
                .background(Brush.radialGradient(colors = listOf(innerGlow, container)))
                .border(1.5.dp, primary.copy(alpha = 0.40f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.UP) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp).size(armSize),
                testTag = "dpad_up",
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.cd_dpad_up), Modifier.size(30.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.DOWN) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(armSize),
                testTag = "dpad_down",
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_dpad_down), Modifier.size(30.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.LEFT) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(armSize),
                testTag = "dpad_left",
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.cd_dpad_left), Modifier.size(30.dp))
            }
            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.RIGHT) },
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).size(armSize),
                testTag = "dpad_right",
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.cd_dpad_right), Modifier.size(30.dp))
            }

            SpringSurfaceButton(
                onClick = { onAction(RemoteAction.OK) },
                containerColor = primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
                modifier = Modifier.size(okSize),
                testTag = "dpad_ok",
            ) {
                Text(
                    text = "OK",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
internal fun SwipeTouchpadCluster(
    onAction: (RemoteAction) -> Unit,
    onScroll: (Int) -> Unit,
) {
    var touchPos by remember { mutableStateOf<Offset?>(null) }
    var lastGesture by remember { mutableStateOf("Swipe • Tap = OK") }
    var accumX by remember { mutableStateOf(0f) }
    var accumY by remember { mutableStateOf(0f) }
    val primary = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(colors = listOf(surfaceColor, MaterialTheme.colorScheme.surfaceContainer)))
            .border(1.5.dp, primary.copy(alpha = 0.42f), RoundedCornerShape(28.dp))
            .pointerInput(Unit) {
                detectTapGestures {
                    onAction(RemoteAction.OK)
                    lastGesture = "Tap → OK"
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
                    onDragCancel = {
                        touchPos = null
                        accumX = 0f
                        accumY = 0f
                    },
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
            val step = 30.dp.toPx()
            var x = step
            while (x < size.width) {
                var y = step
                while (y < size.height) {
                    drawCircle(color = primary.copy(alpha = 0.09f), radius = 1.8.dp.toPx(), center = Offset(x, y))
                    y += step
                }
                x += step
            }
            touchPos?.let { p ->
                drawCircle(color = primary.copy(alpha = 0.25f), radius = 34.dp.toPx(), center = p)
                drawCircle(color = primary, radius = 8.dp.toPx(), center = p)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Rounded.Swipe, null, tint = primary.copy(alpha = 0.55f), modifier = Modifier.size(30.dp))
            Text(lastGesture, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun VerticalRockerPill(
    label: String,
    topIcon: ImageVector,
    bottomIcon: ImageVector,
    onTopClick: () -> Unit,
    onBottomClick: () -> Unit,
    topDesc: String,
    bottomDesc: String,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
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
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = "${testTagPrefix}_up",
            ) {
                Icon(topIcon, contentDescription = topDesc, modifier = Modifier.size(26.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 2.dp),
            )
            SpringSurfaceButton(
                onClick = onBottomClick,
                containerColor = Color.Transparent,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = "${testTagPrefix}_down",
            ) {
                Icon(bottomIcon, contentDescription = bottomDesc, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
internal fun NumpadGrid(onAction: (RemoteAction) -> Unit) {
    val rows = listOf(
        listOf(RemoteAction.NUM_1, RemoteAction.NUM_2, RemoteAction.NUM_3),
        listOf(RemoteAction.NUM_4, RemoteAction.NUM_5, RemoteAction.NUM_6),
        listOf(RemoteAction.NUM_7, RemoteAction.NUM_8, RemoteAction.NUM_9),
        listOf(RemoteAction.INFO, RemoteAction.NUM_0, RemoteAction.BACK),
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { act ->
                    SpringSurfaceButton(
                        onClick = { onAction(act) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        testTag = "numpad_${act.name.lowercase()}",
                    ) {
                        Text(act.label, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}
