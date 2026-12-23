package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.model.DroneState
import com.example.model.FullscreenInputMode
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.PanelElementId
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.defaultPanelPlacements
import com.example.model.defaultPlacementsForStyle
import kotlin.math.roundToInt

/**
 * Unified pure OLED black (#000000) landscape fullscreen host for ALL 5 input modes:
 * Remote, Gamepad, Trackpad, Keyboard, and Drone.
 * Users can unlock to drag & resize any control cluster, lock to persist across restarts,
 * and tap or swipe along the top pill to switch input types without leaving fullscreen.
 */
@Composable
fun FullscreenInputHost(
    mode: FullscreenInputMode,
    targetProfile: TargetProfile,
    remoteLayoutStyle: RemoteLayoutStyle,
    gamepadLayoutStyle: GamepadLayoutStyle,
    gamepadState: GamepadState,
    gamepadPlacementsByStyle: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>>,
    panelPlacementsByMode: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>>,
    droneState: DroneState,
    stickyModifiers: Int,
    editMode: Boolean,
    onSelectMode: (FullscreenInputMode) -> Unit,
    onRemoteLayoutChange: (RemoteLayoutStyle) -> Unit,
    onToggleEditMode: (Boolean) -> Unit,
    onUpdateGamepadPlacement: (GamepadLayoutStyle, GamepadElementId, GamepadElementPlacement) -> Unit,
    onResetGamepadPlacements: (GamepadLayoutStyle) -> Unit,
    onUpdatePanelPlacement: (FullscreenInputMode, PanelElementId, GamepadElementPlacement) -> Unit,
    onResetPanelPlacements: (FullscreenInputMode) -> Unit,
    onRemoteAction: (RemoteAction) -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
    onMouseMove: (Float, Float) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
    onPulseGamepadButton: (Int) -> Unit,
    onUpdateDrone: ((DroneState) -> DroneState) -> Unit,
    onSetDroneArmed: (Boolean) -> Unit,
    onDroneTakeoff: () -> Unit,
    onDroneLand: () -> Unit,
    onDroneRtl: () -> Unit,
    onExitFullscreen: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var barVisible by remember { mutableStateOf(false) }

    fun stepMode(delta: Int) {
        val entries = FullscreenInputMode.entries
        val nextIdx = (entries.indexOf(mode) + delta + entries.size) % entries.size
        onSelectMode(entries[nextIdx])
    }

    if (mode == FullscreenInputMode.GAMEPAD) {
        val activePlacements = gamepadPlacementsByStyle[gamepadLayoutStyle]
            ?: defaultPlacementsForStyle(gamepadLayoutStyle)
        FullscreenGamepadOverlay(
            state = gamepadState,
            layoutStyle = gamepadLayoutStyle,
            placements = activePlacements,
            editMode = editMode,
            barVisible = barVisible,
            onBarVisibleChange = { barVisible = it },
            onToggleEditMode = onToggleEditMode,
            onUpdatePlacement = { id, p -> onUpdateGamepadPlacement(gamepadLayoutStyle, id, p) },
            onResetPlacements = { onResetGamepadPlacements(gamepadLayoutStyle) },
            onUpdateGamepad = onUpdateGamepad,
            onPulseButton = onPulseGamepadButton,
            onExitFullscreen = onExitFullscreen,
            topModeSwitcher = {
                FullscreenModeChips(
                    current = mode,
                    accent = accent,
                    onSelect = onSelectMode,
                    onSwipeStep = ::stepMode,
                )
            },
        )
        return
    }

    val defaults = remember(mode) { defaultPanelPlacements(mode) }
    val placements = panelPlacementsByMode[mode] ?: defaults
    val activeElements = remember(mode) { defaults.keys.toList() }
    var selectedElement by remember(mode) { mutableStateOf(activeElements.first()) }
    var showNumpad by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val density = LocalDensity.current
        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        if (editMode) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stepX = size.width / 12f
                val stepY = size.height / 6f
                for (i in 1..11) {
                    drawLine(
                        color = Color.White.copy(alpha = if (i == 6) 0.22f else 0.08f),
                        start = Offset(i * stepX, 0f),
                        end = Offset(i * stepX, size.height),
                        strokeWidth = if (i == 6) 2f else 1f,
                    )
                }
                for (j in 1..5) {
                    drawLine(
                        color = Color.White.copy(alpha = if (j == 3) 0.22f else 0.08f),
                        start = Offset(0f, j * stepY),
                        end = Offset(size.width, j * stepY),
                        strokeWidth = if (j == 3) 2f else 1f,
                    )
                }
            }
        }

        activeElements.forEach { elementId ->
            val p = placements[elementId] ?: defaults[elementId] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
            DraggablePanelCluster(
                elementId = elementId,
                placement = p,
                containerW = containerW,
                containerH = containerH,
                editMode = editMode,
                selected = selectedElement == elementId,
                accent = accent,
                onSelect = { selectedElement = elementId },
                onMove = { nx, ny ->
                    onUpdatePanelPlacement(mode, elementId, p.copy(xFraction = nx, yFraction = ny))
                },
            ) {
                when (elementId) {
                    PanelElementId.REM_TOP_BAR -> Box(modifier = Modifier.width(420.dp)) {
                        CompactTopFunctionRow(
                            layoutStyle = remoteLayoutStyle,
                            showNumpad = showNumpad,
                            onLayoutChange = {
                                showNumpad = false
                                onRemoteLayoutChange(it)
                            },
                            onAction = onRemoteAction,
                        )
                    }

                    PanelElementId.REM_VOL -> VerticalRockerPill(
                        label = "VOL",
                        topIcon = Icons.Rounded.Add,
                        bottomIcon = Icons.Rounded.Remove,
                        onTopClick = { onRemoteAction(RemoteAction.VOLUME_UP) },
                        onBottomClick = { onRemoteAction(RemoteAction.VOLUME_DOWN) },
                        topDesc = "Volume up",
                        bottomDesc = "Volume down",
                        testTagPrefix = "fs_remote_vol",
                        modifier = Modifier.width(58.dp).height(190.dp),
                    )

                    PanelElementId.REM_CENTER -> Box(modifier = Modifier.size(210.dp)) {
                        CenterRemoteZone(
                            layoutStyle = remoteLayoutStyle,
                            showNumpad = showNumpad,
                            onAction = onRemoteAction,
                            onScroll = onMouseScroll,
                        )
                    }

                    PanelElementId.REM_CH -> VerticalRockerPill(
                        label = "CH",
                        topIcon = Icons.Rounded.KeyboardArrowUp,
                        bottomIcon = Icons.Rounded.KeyboardArrowDown,
                        onTopClick = { onRemoteAction(RemoteAction.CHANNEL_UP) },
                        onBottomClick = { onRemoteAction(RemoteAction.CHANNEL_DOWN) },
                        topDesc = "Channel up",
                        bottomDesc = "Channel down",
                        testTagPrefix = "fs_remote_ch",
                        modifier = Modifier.width(58.dp).height(190.dp),
                    )

                    PanelElementId.REM_NAV -> Box(modifier = Modifier.width(340.dp)) {
                        CompactSystemNavRow(onRemoteAction)
                    }

                    PanelElementId.REM_MEDIA -> Box(modifier = Modifier.width(340.dp)) {
                        CompactMediaRow(onRemoteAction)
                    }

                    PanelElementId.REM_BROWSER -> Box(modifier = Modifier.width(340.dp)) {
                        CompactBrowserAndNumpadRow(
                            targetProfile = targetProfile,
                            showNumpad = showNumpad,
                            onToggleNumpad = { showNumpad = !showNumpad },
                            onBrowserShortcut = onBrowserShortcut,
                        )
                    }

                    PanelElementId.TP_SURFACE -> {
                        val tpW = (maxWidth * 0.72f).coerceIn(220.dp, 580.dp)
                        val tpH = (maxHeight * 0.60f).coerceIn(150.dp, 260.dp)
                        TrackpadSurfaceBox(
                            onMouseMove = onMouseMove,
                            onMouseClick = onMouseClick,
                            modifier = Modifier.width(tpW).height(tpH),
                        )
                    }

                    PanelElementId.TP_SCROLL -> {
                        val tpH = (maxHeight * 0.60f).coerceIn(150.dp, 260.dp)
                        TrackpadScrollStrip(
                            onMouseScroll = onMouseScroll,
                            modifier = Modifier.width(74.dp).height(tpH),
                        )
                    }

                    PanelElementId.TP_BUTTONS -> {
                        val tpW = (maxWidth * 0.72f).coerceIn(220.dp, 580.dp)
                        TrackpadButtonsRow(
                            onMouseClick = onMouseClick,
                            modifier = Modifier.width(tpW),
                        )
                    }

                    PanelElementId.KB_MODS -> {
                        val kbW = (maxWidth * 0.94f).coerceIn(280.dp, 720.dp)
                        Box(modifier = Modifier.width(kbW)) {
                            KeyboardModifiersStrip(
                                targetProfile = targetProfile,
                                stickyModifiers = stickyModifiers,
                                onToggleModifier = onToggleModifier,
                                onClearModifiers = onClearModifiers,
                                onKeyCombo = onKeyCombo,
                            )
                        }
                    }

                    PanelElementId.KB_DECK -> {
                        val kbW = (maxWidth * 0.94f).coerceIn(280.dp, 720.dp)
                        val kbH = (maxHeight * 0.56f).coerceIn(200.dp, 290.dp)
                        Box(modifier = Modifier.width(kbW).height(kbH)) {
                            KeyboardDeck(
                                onKeyCombo = onKeyCombo,
                                fillHeight = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    PanelElementId.DR_ACTIONS -> Box(modifier = Modifier.width(420.dp)) {
                        DroneActionBar(
                            armed = droneState.armed,
                            onToggleArm = { onSetDroneArmed(!droneState.armed) },
                            onTakeoff = onDroneTakeoff,
                            onLand = onDroneLand,
                            onRtl = onDroneRtl,
                            darkOled = true,
                        )
                    }

                    PanelElementId.DR_LEFT_STICK -> DroneStick(
                        label = "THR ${(droneState.throttle * 100).toInt()}%",
                        x = droneState.yaw,
                        y = 1f - droneState.throttle * 2f,
                        stickyY = true,
                        darkOled = true,
                        onMove = { yaw, y ->
                            val thr = ((1f - y) / 2f).coerceIn(0f, 1f)
                            onUpdateDrone { it.copy(throttle = thr, yaw = yaw) }
                        },
                        modifier = Modifier.size(182.dp).testTag("fs_drone_left_stick"),
                    )

                    PanelElementId.DR_RIGHT_STICK -> DroneStick(
                        label = "PITCH / ROLL",
                        x = droneState.roll,
                        y = -droneState.pitch,
                        stickyY = false,
                        darkOled = true,
                        onMove = { roll, y ->
                            onUpdateDrone { it.copy(pitch = -y, roll = roll) }
                        },
                        modifier = Modifier.size(182.dp).testTag("fs_drone_right_stick"),
                    )
                }
            }
        }

        val current = placements[selectedElement] ?: defaults[selectedElement] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
        AutoHideFullscreenBar(
            visible = barVisible,
            onVisibleChange = { barVisible = it },
            editMode = editMode,
            accent = accent,
            editLabel = "${mode.label} • ${selectedElement.label}",
            currentScale = current.scale,
            lockButtonLabel = "Lock",
            lockButtonTestTag = "panel_lock_button",
            editButtonTestTag = "panel_edit_layout_button",
            exitButtonTestTag = "panel_exit_fullscreen_button",
            resetDesc = "Reset ${mode.label} layout",
            onDecreaseScale = {
                onUpdatePanelPlacement(mode, selectedElement, current.copy(scale = (current.scale - 0.1f).coerceAtLeast(0.7f)))
            },
            onIncreaseScale = {
                onUpdatePanelPlacement(mode, selectedElement, current.copy(scale = (current.scale + 0.1f).coerceAtMost(1.45f)))
            },
            onReset = { onResetPanelPlacements(mode) },
            onToggleEditMode = onToggleEditMode,
            onExitFullscreen = onExitFullscreen,
            modeSwitcher = {
                FullscreenModeChips(
                    current = mode,
                    accent = accent,
                    onSelect = onSelectMode,
                    onSwipeStep = ::stepMode,
                )
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/**
 * Unobtrusive top-edge handle that stays hidden out of the way in fullscreen mode.
 * Swipe down (or tap the thin pill handle) to reveal mode chips, layout edit, and exit controls.
 * Stays pinned open while [editMode] is active; auto-hides after 4s or on swipe-up when locked.
 */
@Composable
internal fun AutoHideFullscreenBar(
    visible: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    editMode: Boolean,
    accent: Color,
    editLabel: String,
    currentScale: Float,
    lockButtonLabel: String,
    lockButtonTestTag: String,
    editButtonTestTag: String,
    exitButtonTestTag: String,
    resetDesc: String,
    onDecreaseScale: () -> Unit,
    onIncreaseScale: () -> Unit,
    onReset: () -> Unit,
    onToggleEditMode: (Boolean) -> Unit,
    onExitFullscreen: () -> Unit,
    modeSwitcher: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val showBar = visible || editMode
    var interactionTick by remember { mutableIntStateOf(0) }
    var verticalAccum by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(showBar, editMode, interactionTick) {
        if (showBar && !editMode) {
            delay(4000)
            onVisibleChange(false)
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        // Slim edge grabber visible ONLY when bar is tucked away (never obstructs controls below)
        if (!showBar) {
            Box(
                modifier = Modifier
                    .width(148.dp)
                    .height(22.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { verticalAccum = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                verticalAccum += dragAmount
                                if (verticalAccum > 18f) {
                                    interactionTick++
                                    onVisibleChange(true)
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures {
                            interactionTick++
                            onVisibleChange(true)
                        }
                    }
                    .testTag("fs_bar_handle"),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .width(44.dp)
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
            }
        }

        AnimatedVisibility(
            visible = showBar,
            enter = slideInVertically(
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { -it },
            ) + fadeIn(),
            exit = slideOutVertically(
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                targetOffsetY = { -it },
            ) + fadeOut(),
        ) {
            Surface(
                shape = CircleShape,
                color = if (editMode) Color(0xF0181818) else Color(0xE6121212),
                modifier = Modifier
                    .padding(top = 6.dp)
                    .border(
                        width = 1.dp,
                        color = if (editMode) accent.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.18f),
                        shape = CircleShape,
                    )
                    .pointerInput(editMode) {
                        if (!editMode) {
                            detectVerticalDragGestures(
                                onDragStart = { verticalAccum = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    verticalAccum += dragAmount
                                    if (verticalAccum < -18f) {
                                        onVisibleChange(false)
                                    }
                                },
                            )
                        }
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (editMode) {
                        Text(
                            text = editLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                        )
                        IconButton(onClick = onDecreaseScale) {
                            Icon(Icons.Rounded.Remove, "Smaller", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = "${(currentScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                        IconButton(onClick = onIncreaseScale) {
                            Icon(Icons.Rounded.Add, "Larger", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onReset) {
                            Icon(Icons.Rounded.RestartAlt, resetDesc, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Surface(
                            onClick = {
                                onToggleEditMode(false)
                                onVisibleChange(false)
                            },
                            shape = CircleShape,
                            color = accent,
                            contentColor = Color.Black,
                            modifier = Modifier.padding(horizontal = 4.dp).testTag(lockButtonTestTag),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.Lock, null, Modifier.size(15.dp))
                                Text(lockButtonLabel, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    } else {
                        if (modeSwitcher != null) {
                            modeSwitcher()
                        }
                        IconButton(
                            onClick = {
                                interactionTick++
                                onToggleEditMode(true)
                            },
                            modifier = Modifier.testTag(editButtonTestTag),
                        ) {
                            Icon(Icons.Rounded.LockOpen, "Edit layout", tint = accent, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onExitFullscreen,
                            modifier = Modifier.testTag(exitButtonTestTag),
                        ) {
                            Icon(Icons.Rounded.FullscreenExit, "Exit fullscreen", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { onVisibleChange(false) },
                            modifier = Modifier.testTag("fs_bar_hide_button"),
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "Hide bar", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FullscreenModeChips(
    current: FullscreenInputMode,
    accent: Color,
    onSelect: (FullscreenInputMode) -> Unit,
    onSwipeStep: (Int) -> Unit,
) {
    var accum by remember { mutableFloatStateOf(0f) }
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .pointerInput(current) {
                detectHorizontalDragGestures(
                    onDragStart = { accum = 0f },
                    onDragEnd = {
                        if (accum > 60f) onSwipeStep(-1)
                        else if (accum < -60f) onSwipeStep(1)
                        accum = 0f
                    },
                    onHorizontalDrag = { _, dragAmount -> accum += dragAmount },
                )
            }
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FullscreenInputMode.entries.forEach { item ->
            val selected = item == current
            Surface(
                onClick = { onSelect(item) },
                shape = CircleShape,
                color = if (selected) accent else Color.Transparent,
                contentColor = if (selected) Color.Black else Color.White.copy(alpha = 0.78f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("fs_mode_${item.name.lowercase()}"),
            ) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun DraggablePanelCluster(
    elementId: PanelElementId,
    placement: GamepadElementPlacement,
    containerW: Float,
    containerH: Float,
    editMode: Boolean,
    selected: Boolean,
    accent: Color,
    onSelect: () -> Unit,
    onMove: (Float, Float) -> Unit,
    content: @Composable () -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var dragX by remember(placement.xFraction, editMode) { mutableFloatStateOf(placement.xFraction) }
    var dragY by remember(placement.yFraction, editMode) { mutableFloatStateOf(placement.yFraction) }
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val centerX = dragX * containerW
    val centerY = dragY * containerH
    val offsetX = (centerX - boxSize.width / 2f).roundToInt()
    val offsetY = (centerY - boxSize.height / 2f).roundToInt()

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetX, offsetY) }
            .onSizeChanged { boxSize = it }
            .scale(placement.scale)
            .then(
                if (editMode) {
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) accent else Color.White.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(20.dp),
                        )
                        .background(if (selected) accent.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.04f))
                        .padding(6.dp)
                } else {
                    Modifier
                }
            ),
    ) {
        content()
        if (editMode) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { currentOnSelect() }
                    .pointerInput(elementId, containerW, containerH, placement.scale) {
                        detectDragGestures(
                            onDragStart = { currentOnSelect() },
                            onDragEnd = { currentOnMove(dragX, dragY) },
                            onDragCancel = { currentOnMove(dragX, dragY) },
                            onDrag = { change, drag ->
                                change.consume()
                                dragX = (dragX + (drag.x * placement.scale) / containerW).coerceIn(0.06f, 0.94f)
                                dragY = (dragY + (drag.y * placement.scale) / containerH).coerceIn(0.08f, 0.92f)
                            },
                        )
                    },
            )
        }
    }
}
