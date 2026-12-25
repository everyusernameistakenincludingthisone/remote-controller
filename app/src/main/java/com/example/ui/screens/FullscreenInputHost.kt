package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.zIndex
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
import com.example.model.defaultPortraitPanelPlacements
import com.example.model.defaultPortraitPlacementsForStyle
import com.example.model.elementsForStyle
import com.example.transport.RfbClientTransport
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Unified pure OLED black (#000000) main controller canvas for ALL 6 input modes:
 * Remote, Gamepad, Trackpad, Keyboard, Drone, and Remote Desktop.
 *
 * - Works natively in **both Portrait and Landscape** with separate persisted layouts.
 * - No separate "fullscreen" toggle — this IS the main controller surface.
 * - Auto-hidden top-edge bar reveals mode switcher (tap or swipe), Unlock/Edit layout,
 *   Rotate screen, and app navigation without cluttering the active control area.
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
    gamepadPlacementsPortrait: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> = emptyMap(),
    panelPlacementsPortrait: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> = emptyMap(),
    droneState: DroneState,
    stickyModifiers: Int,
    editMode: Boolean,
    onSelectMode: (FullscreenInputMode) -> Unit,
    onRemoteLayoutChange: (RemoteLayoutStyle) -> Unit,
    onGamepadLayoutChange: (GamepadLayoutStyle) -> Unit = {},
    onToggleEditMode: (Boolean) -> Unit,
    onUpdateGamepadPlacement: (GamepadLayoutStyle, GamepadElementId, GamepadElementPlacement, Boolean) -> Unit,
    onResetGamepadPlacements: (GamepadLayoutStyle, Boolean) -> Unit,
    onUpdatePanelPlacement: (FullscreenInputMode, PanelElementId, GamepadElementPlacement, Boolean) -> Unit,
    onResetPanelPlacements: (FullscreenInputMode, Boolean) -> Unit,
    onRemoteAction: (RemoteAction) -> Unit,
    onBrowserShortcut: (String, String, Int) -> Unit,
    onMouseMove: (Float, Float) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
    onSendText: (String) -> Unit = {},
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
    onPulseGamepadButton: (Int) -> Unit,
    onUpdateDrone: ((DroneState) -> DroneState) -> Unit,
    onSetDroneArmed: (Boolean) -> Unit,
    onDroneTakeoff: () -> Unit,
    onDroneLand: () -> Unit,
    onDroneRtl: () -> Unit,
    rfbStatus: RfbClientTransport.RfbStatus = RfbClientTransport.RfbStatus.Idle,
    rfbFrame: RfbClientTransport.RfbFrame? = null,
    defaultRfbHost: String = "",
    onRfbViewerActiveChange: (Boolean) -> Unit = {},
    onConnectRfb: (String, Int, String) -> Unit = { _, _, _ -> },
    onDisconnectRfb: () -> Unit = {},
    onRequestRfbRefresh: () -> Unit = {},
    onRfbPointerAbsolute: (Int, Int) -> Unit = { _, _ -> },
    onRfbPointerClick: (Int) -> Unit = {},
    onOpenConnect: () -> Unit = {},
    onCycleOrientation: (() -> Unit)? = null,
    orientationLabel: String = "Auto",
    drawerHeader: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    showExitButton: Boolean = false,
    onExitFullscreen: () -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    var barVisible by remember { mutableStateOf(false) }
    var showNumpad by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }

    BackHandler(enabled = !editMode && (barVisible || showNumpad)) {
        when {
            barVisible -> barVisible = false
            showNumpad -> showNumpad = false
        }
    }

    fun stepMode(delta: Int) {
        val entries = FullscreenInputMode.entries
        val nextIdx = (entries.indexOf(mode) + delta + entries.size) % entries.size
        onSelectMode(entries[nextIdx])
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val isPortrait = maxHeight >= maxWidth
        val density = LocalDensity.current
        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        val gamepadDefaults = remember(gamepadLayoutStyle, isPortrait) {
            if (isPortrait) defaultPortraitPlacementsForStyle(gamepadLayoutStyle)
            else defaultPlacementsForStyle(gamepadLayoutStyle)
        }
        val gamepadActiveElements = remember(gamepadLayoutStyle) { elementsForStyle(gamepadLayoutStyle) }
        val gamepadPlacements = remember(gamepadLayoutStyle, isPortrait, gamepadPlacementsByStyle, gamepadPlacementsPortrait) {
            val map = if (isPortrait) gamepadPlacementsPortrait else gamepadPlacementsByStyle
            map[gamepadLayoutStyle] ?: gamepadDefaults
        }
        var selectedGamepadElement by remember(gamepadLayoutStyle) {
            mutableStateOf(gamepadActiveElements.first())
        }

        val panelDefaults = remember(mode, isPortrait) {
            if (isPortrait) defaultPortraitPanelPlacements(mode)
            else defaultPanelPlacements(mode)
        }
        val panelActiveElements = remember(mode, panelDefaults) { panelDefaults.keys.toList() }
        val panelPlacements = remember(mode, isPortrait, panelPlacementsByMode, panelPlacementsPortrait) {
            val map = if (isPortrait) panelPlacementsPortrait else panelPlacementsByMode
            map[mode] ?: panelDefaults
        }
        var selectedPanelElement by remember(mode, panelActiveElements) {
            mutableStateOf(panelActiveElements.firstOrNull())
        }

        val canEditCurrentMode = mode != FullscreenInputMode.REMOTE_DESKTOP

        when (mode) {
            FullscreenInputMode.REMOTE_DESKTOP -> {
                RemoteDesktopPanel(
                    status = rfbStatus,
                    frame = rfbFrame,
                    defaultHost = defaultRfbHost,
                    onViewerActiveChange = onRfbViewerActiveChange,
                    onConnect = onConnectRfb,
                    onDisconnect = onDisconnectRfb,
                    onRequestRefresh = onRequestRfbRefresh,
                    onPointerAbsolute = onRfbPointerAbsolute,
                    onPointerClick = onRfbPointerClick,
                    onSendText = onSendText,
                    onKeyCombo = onKeyCombo,
                    onOpenConnect = onOpenConnect,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            FullscreenInputMode.GAMEPAD -> {
                FullscreenGamepadOverlay(
                    state = gamepadState,
                    layoutStyle = gamepadLayoutStyle,
                    placements = gamepadPlacements,
                    editMode = editMode,
                    barVisible = barVisible,
                    onBarVisibleChange = { barVisible = it },
                    onToggleEditMode = onToggleEditMode,
                    onUpdatePlacement = { id, p ->
                        onUpdateGamepadPlacement(gamepadLayoutStyle, id, p, isPortrait)
                    },
                    onResetPlacements = { onResetGamepadPlacements(gamepadLayoutStyle, isPortrait) },
                    onUpdateGamepad = onUpdateGamepad,
                    onPulseButton = onPulseGamepadButton,
                    onExitFullscreen = onExitFullscreen,
                    isPortrait = isPortrait,
                    selectedElementOverride = selectedGamepadElement,
                    onSelectElementOverride = { selectedGamepadElement = it },
                    showInternalBar = false,
                )
            }

            else -> {
                if (editMode) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stepX = size.width / (if (isPortrait) 6f else 12f)
                        val stepY = size.height / (if (isPortrait) 12f else 6f)
                        val cols = if (isPortrait) 5 else 11
                        val rows = if (isPortrait) 11 else 5
                        for (i in 1..cols) {
                            drawLine(
                                color = Color.White.copy(alpha = if (i * 2 == cols + 1) 0.22f else 0.08f),
                                start = Offset(i * stepX, 0f),
                                end = Offset(i * stepX, size.height),
                                strokeWidth = if (i * 2 == cols + 1) 2f else 1f,
                            )
                        }
                        for (j in 1..rows) {
                            drawLine(
                                color = Color.White.copy(alpha = if (j * 2 == rows + 1) 0.22f else 0.08f),
                                start = Offset(0f, j * stepY),
                                end = Offset(size.width, j * stepY),
                                strokeWidth = if (j * 2 == rows + 1) 2f else 1f,
                            )
                        }
                    }
                }

                panelActiveElements.forEach { elementId ->
                    key(mode, isPortrait, elementId) {
                    val p = panelPlacements[elementId] ?: panelDefaults[elementId] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
                    DraggablePanelCluster(
                        elementId = elementId,
                        placement = p,
                        containerW = containerW,
                        containerH = containerH,
                        editMode = editMode,
                        selected = selectedPanelElement == elementId,
                        accent = accent,
                        onSelect = { selectedPanelElement = elementId },
                        onMove = { nx, ny ->
                            onUpdatePanelPlacement(mode, elementId, p.copy(xFraction = nx, yFraction = ny), isPortrait)
                        },
                    ) {
                        when (elementId) {
                            PanelElementId.REM_TOP_BAR -> Box(
                                modifier = Modifier.width(
                                    if (isPortrait) (maxWidth * 0.94f).coerceIn(270.dp, 400.dp)
                                    else (maxWidth * 0.56f).coerceIn(320.dp, 460.dp),
                                ),
                            ) {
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
                                modifier = Modifier
                                    .width(if (isPortrait) 48.dp else 50.dp)
                                    .height(if (isPortrait) (maxHeight * 0.22f).coerceIn(140.dp, 180.dp) else (maxHeight * 0.44f).coerceIn(132.dp, 176.dp)),
                            )

                            PanelElementId.REM_CENTER -> {
                                val centerSize = if (isPortrait) (maxWidth * 0.50f).coerceIn(156.dp, 212.dp)
                                    else minOf(maxWidth * 0.24f, maxHeight * 0.54f).coerceIn(140.dp, 200.dp)
                                Box(modifier = Modifier.size(centerSize)) {
                                    CenterRemoteZone(
                                        layoutStyle = remoteLayoutStyle,
                                        showNumpad = showNumpad,
                                        onAction = onRemoteAction,
                                        onScroll = onMouseScroll,
                                    )
                                }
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
                                modifier = Modifier
                                    .width(if (isPortrait) 48.dp else 50.dp)
                                    .height(if (isPortrait) (maxHeight * 0.22f).coerceIn(140.dp, 180.dp) else (maxHeight * 0.44f).coerceIn(132.dp, 176.dp)),
                            )

                            PanelElementId.REM_NAV -> Box(
                                modifier = Modifier.width(
                                    if (isPortrait) (maxWidth * 0.92f).coerceIn(260.dp, 380.dp)
                                    else (maxWidth * 0.36f).coerceIn(220.dp, 320.dp),
                                ),
                            ) {
                                CompactSystemNavRow(onRemoteAction)
                            }

                            PanelElementId.REM_MEDIA -> Box(
                                modifier = Modifier.width(
                                    if (isPortrait) (maxWidth * 0.92f).coerceIn(260.dp, 380.dp)
                                    else (maxWidth * 0.36f).coerceIn(220.dp, 320.dp),
                                ),
                            ) {
                                CompactMediaRow(onRemoteAction)
                            }

                            PanelElementId.REM_BROWSER -> Box(
                                modifier = Modifier.width(
                                    if (isPortrait) (maxWidth * 0.92f).coerceIn(260.dp, 380.dp)
                                    else (maxWidth * 0.36f).coerceIn(220.dp, 320.dp),
                                ),
                            ) {
                                CompactBrowserAndNumpadRow(
                                    targetProfile = targetProfile,
                                    showNumpad = showNumpad,
                                    onToggleNumpad = { showNumpad = !showNumpad },
                                    onBrowserShortcut = onBrowserShortcut,
                                )
                            }

                            PanelElementId.TP_SURFACE -> {
                                val tpW = (maxWidth * 0.72f).coerceIn(210.dp, 580.dp)
                                val tpH = if (isPortrait) (maxHeight * 0.60f).coerceIn(220.dp, 480.dp) else (maxHeight * 0.60f).coerceIn(150.dp, 260.dp)
                                TrackpadSurfaceBox(
                                    onMouseMove = onMouseMove,
                                    onMouseClick = onMouseClick,
                                    modifier = Modifier.width(tpW).height(tpH),
                                )
                            }

                            PanelElementId.TP_SCROLL -> {
                                val tpH = if (isPortrait) (maxHeight * 0.60f).coerceIn(220.dp, 480.dp) else (maxHeight * 0.60f).coerceIn(150.dp, 260.dp)
                                TrackpadScrollStrip(
                                    onMouseScroll = onMouseScroll,
                                    modifier = Modifier.width(if (isPortrait) 64.dp else 74.dp).height(tpH),
                                )
                            }

                            PanelElementId.TP_BUTTONS -> {
                                val tpW = if (isPortrait) (maxWidth * 0.92f).coerceIn(260.dp, 460.dp) else (maxWidth * 0.72f).coerceIn(220.dp, 580.dp)
                                TrackpadButtonsRow(
                                    onMouseClick = onMouseClick,
                                    modifier = Modifier.width(tpW),
                                )
                            }

                            PanelElementId.KB_MODS -> {
                                val kbW = (maxWidth * 0.95f).coerceIn(280.dp, 720.dp)
                                Column(
                                    modifier = Modifier.width(kbW),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // Non-overlapping text input box anchored cleanly above modifier/F-key strips
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = typedText,
                                            onValueChange = { typedText = it },
                                            placeholder = { Text("Type text to send…") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                            keyboardActions = KeyboardActions(
                                                onSend = {
                                                    if (typedText.isNotEmpty()) {
                                                        onSendText(typedText)
                                                        typedText = ""
                                                    }
                                                },
                                            ),
                                            modifier = Modifier.weight(1f).testTag("kb_canvas_text_input"),
                                        )
                                        Surface(
                                            onClick = {
                                                if (typedText.isNotEmpty()) {
                                                    onSendText(typedText)
                                                    typedText = ""
                                                }
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            color = accent,
                                            contentColor = Color.Black,
                                            modifier = Modifier.size(48.dp).testTag("kb_canvas_send_button"),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.AutoMirrored.Rounded.Send, "Send text", Modifier.size(20.dp))
                                            }
                                        }
                                    }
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
                                val kbW = (maxWidth * 0.96f).coerceIn(280.dp, 720.dp)
                                val kbH = if (isPortrait) (maxHeight * 0.44f).coerceIn(240.dp, 350.dp) else (maxHeight * 0.54f).coerceIn(168.dp, 250.dp)
                                Box(modifier = Modifier.width(kbW).height(kbH)) {
                                    KeyboardDeck(
                                        onKeyCombo = onKeyCombo,
                                        fillHeight = true,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }

                            PanelElementId.DR_ACTIONS -> Box(
                                modifier = Modifier.width(if (isPortrait) (maxWidth * 0.92f).coerceIn(260.dp, 400.dp) else 380.dp),
                            ) {
                                DroneActionBar(
                                    armed = droneState.armed,
                                    onToggleArm = { onSetDroneArmed(!droneState.armed) },
                                    onTakeoff = onDroneTakeoff,
                                    onLand = onDroneLand,
                                    onRtl = onDroneRtl,
                                    darkOled = true,
                                )
                            }

                            PanelElementId.DR_LEFT_STICK -> {
                                val stickSize = if (isPortrait) minOf(maxWidth * 0.46f, maxHeight * 0.24f).coerceIn(136.dp, 172.dp)
                                    else minOf(maxWidth * 0.28f, maxHeight * 0.50f).coerceIn(132.dp, 176.dp)
                                DroneStick(
                                    label = "THR ${(droneState.throttle * 100).toInt()}%",
                                    x = droneState.yaw,
                                    y = 1f - droneState.throttle * 2f,
                                    stickyY = true,
                                    darkOled = true,
                                    onMove = { yaw, y ->
                                        val thr = ((1f - y) / 2f).coerceIn(0f, 1f)
                                        onUpdateDrone { it.copy(throttle = thr, yaw = yaw) }
                                    },
                                    modifier = Modifier.size(stickSize).testTag("fs_drone_left_stick"),
                                )
                            }

                            PanelElementId.DR_RIGHT_STICK -> {
                                val stickSize = if (isPortrait) minOf(maxWidth * 0.46f, maxHeight * 0.24f).coerceIn(136.dp, 172.dp)
                                    else minOf(maxWidth * 0.28f, maxHeight * 0.50f).coerceIn(132.dp, 176.dp)
                                DroneStick(
                                    label = "PITCH / ROLL",
                                    x = droneState.roll,
                                    y = -droneState.pitch,
                                    stickyY = false,
                                    darkOled = true,
                                    onMove = { roll, y ->
                                        onUpdateDrone { it.copy(pitch = -y, roll = roll) }
                                    },
                                    modifier = Modifier.size(stickSize).testTag("fs_drone_right_stick"),
                                )
                            }
                        }
                    }
                    }
                }
            }
        }

        // Single unified auto-hidden top-edge bar (works for ALL 6 modes in Portrait & Landscape)
        val editLabel: String
        val currentScale: Float
        val onDecScale: () -> Unit
        val onIncScale: () -> Unit
        val onResetLayout: () -> Unit
        val oriTag = if (isPortrait) "Portrait" else "Landscape"

        if (mode == FullscreenInputMode.GAMEPAD) {
            val sel = selectedGamepadElement.takeIf { it in gamepadActiveElements } ?: gamepadActiveElements.first()
            val cur = gamepadPlacements[sel] ?: gamepadDefaults[sel] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
            editLabel = "$oriTag • ${sel.label}"
            currentScale = cur.scale
            onDecScale = {
                onUpdateGamepadPlacement(gamepadLayoutStyle, sel, cur.copy(scale = (cur.scale - 0.1f).coerceAtLeast(0.7f)), isPortrait)
            }
            onIncScale = {
                onUpdateGamepadPlacement(gamepadLayoutStyle, sel, cur.copy(scale = (cur.scale + 0.1f).coerceAtMost(1.45f)), isPortrait)
            }
            onResetLayout = { onResetGamepadPlacements(gamepadLayoutStyle, isPortrait) }
        } else {
            val sel = selectedPanelElement?.takeIf { it in panelActiveElements } ?: panelActiveElements.firstOrNull()
            val cur = sel?.let { panelPlacements[it] ?: panelDefaults[it] } ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
            editLabel = if (sel != null) "$oriTag • ${sel.label}" else "$oriTag • ${mode.label}"
            currentScale = cur.scale
            onDecScale = {
                if (sel != null) {
                    onUpdatePanelPlacement(mode, sel, cur.copy(scale = (cur.scale - 0.1f).coerceAtLeast(0.7f)), isPortrait)
                }
            }
            onIncScale = {
                if (sel != null) {
                    onUpdatePanelPlacement(mode, sel, cur.copy(scale = (cur.scale + 0.1f).coerceAtMost(1.45f)), isPortrait)
                }
            }
            onResetLayout = { onResetPanelPlacements(mode, isPortrait) }
        }

        AutoHideFullscreenBar(
            visible = barVisible,
            onVisibleChange = { barVisible = it },
            editMode = editMode && canEditCurrentMode,
            canEdit = canEditCurrentMode,
            accent = accent,
            editLabel = editLabel,
            currentScale = currentScale,
            lockButtonLabel = "Lock",
            lockButtonTestTag = if (mode == FullscreenInputMode.GAMEPAD) "gamepad_lock_button" else "panel_lock_button",
            editButtonTestTag = if (mode == FullscreenInputMode.GAMEPAD) "gamepad_edit_layout_button" else "panel_edit_layout_button",
            exitButtonTestTag = if (mode == FullscreenInputMode.GAMEPAD) "gamepad_exit_fullscreen_button" else "panel_exit_fullscreen_button",
            resetDesc = "Reset ${mode.label} $oriTag layout",
            onDecreaseScale = onDecScale,
            onIncreaseScale = onIncScale,
            onReset = onResetLayout,
            onToggleEditMode = onToggleEditMode,
            showExitButton = showExitButton,
            onExitFullscreen = onExitFullscreen,
            onCycleOrientation = onCycleOrientation,
            orientationLabel = orientationLabel,
            drawerHeader = drawerHeader,
            onSwipeStepMode = ::stepMode,
            modifier = Modifier.fillMaxSize().zIndex(100f),
            modeSwitcher = {
                FullscreenModeChips(
                    current = mode,
                    accent = accent,
                    onSelect = { next ->
                        onSelectMode(next)
                    },
                )
            },
            subStyleSwitcher = if (mode == FullscreenInputMode.GAMEPAD) {
                {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GamepadLayoutStyle.entries.forEach { st ->
                            val selected = st == gamepadLayoutStyle
                            Surface(
                                onClick = { onGamepadLayoutChange(st) },
                                shape = CircleShape,
                                color = if (selected) accent.copy(alpha = 0.25f) else Color.Transparent,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) accent else Color.White.copy(alpha = 0.18f),
                                ),
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Text(
                                    text = st.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) accent else Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            } else null,
        )
    }
}

/**
 * Unobtrusive top-edge handle that stays hidden out of the way on the AMOLED black canvas.
 * - Swipe down (or tap) to reveal mode switcher, layout Unlock/Edit, orientation toggle, and nav pills.
 * - Swipe left/right right on the slim top handle to cycle between input types cleanly without
 *   interfering with touchpads, remote swipe pads, or analog sticks.
 * - Stays pinned open while [editMode] is active; auto-hides after 4.5s or on swipe-up when locked.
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
    canEdit: Boolean = true,
    showExitButton: Boolean = false,
    onCycleOrientation: (() -> Unit)? = null,
    orientationLabel: String = "Auto",
    onSwipeStepMode: ((Int) -> Unit)? = null,
    drawerHeader: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    subStyleSwitcher: (@Composable () -> Unit)? = null,
) {
    val showBar = visible || editMode
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeStepPx = remember(density) { with(density) { 42.dp.toPx() } }
    val revealPullPx = remember(density) { with(density) { 20.dp.toPx() } }
    val currentOnSwipeStep by rememberUpdatedState(onSwipeStepMode)
    val currentOnVisibleChange by rememberUpdatedState(onVisibleChange)

    var interactionTick by remember { mutableIntStateOf(0) }
    var verticalAccum by remember { mutableFloatStateOf(0f) }
    var horizontalAccum by remember { mutableFloatStateOf(0f) }
    var swipePreviewX by remember { mutableFloatStateOf(0f) }
    var editBarOffsetX by remember { mutableFloatStateOf(0f) }
    var editBarOffsetY by remember { mutableFloatStateOf(0f) }
    var editBarSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(editMode) {
        if (!editMode) {
            editBarOffsetX = 0f
            editBarOffsetY = 0f
            editBarSize = IntSize.Zero
        }
    }

    LaunchedEffect(showBar, editMode, interactionTick) {
        if (showBar && !editMode) {
            delay(4500L)
            onVisibleChange(false)
        }
    }

    BoxWithConstraints(
        modifier = modifier.zIndex(100f),
        contentAlignment = Alignment.TopCenter,
    ) {
        val containerWPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerHPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        if (!showBar) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(38.dp)
                    .pointerInput(Unit) {
                        var triggeredInDrag = false
                        detectDragGestures(
                            onDragStart = {
                                verticalAccum = 0f
                                horizontalAccum = 0f
                                swipePreviewX = 0f
                                triggeredInDrag = false
                            },
                            onDragEnd = {
                                swipePreviewX = 0f
                                verticalAccum = 0f
                                horizontalAccum = 0f
                                triggeredInDrag = false
                            },
                            onDragCancel = {
                                swipePreviewX = 0f
                                verticalAccum = 0f
                                horizontalAccum = 0f
                                triggeredInDrag = false
                            },
                            onDrag = { change, drag ->
                                if (triggeredInDrag) return@detectDragGestures
                                verticalAccum += drag.y
                                horizontalAccum += drag.x
                                val absX = kotlin.math.abs(horizontalAccum)
                                val absY = kotlin.math.abs(verticalAccum)
                                if (absX > absY) {
                                    change.consume()
                                    swipePreviewX = (horizontalAccum * 0.45f).coerceIn(-64f, 64f)
                                    val stepper = currentOnSwipeStep
                                    if (stepper != null && absX >= swipeStepPx) {
                                        triggeredInDrag = true
                                        swipePreviewX = 0f
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        stepper(if (horizontalAccum > 0f) -1 else 1)
                                    }
                                } else if (verticalAccum > revealPullPx && absY > absX) {
                                    change.consume()
                                    triggeredInDrag = true
                                    interactionTick++
                                    currentOnVisibleChange(true)
                                    verticalAccum = 0f
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures {
                            interactionTick++
                            currentOnVisibleChange(true)
                        }
                    }
                    .testTag("fs_bar_handle"),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .offset { IntOffset(swipePreviewX.roundToInt(), 0) }
                        .width(56.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.65f)),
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
            val hasMeasuredBar = editBarSize.width > 0 && editBarSize.height > 0
            val maxAbsX = if (hasMeasuredBar) ((containerWPx - editBarSize.width) / 2f).coerceAtLeast(0f) else 0f
            val maxY = if (hasMeasuredBar) (containerHPx - editBarSize.height - 16f).coerceAtLeast(0f) else 0f
            val appliedOffsetX = if (editMode && hasMeasuredBar) editBarOffsetX.coerceIn(-maxAbsX, maxAbsX).roundToInt() else 0
            val appliedOffsetY = if (editMode && hasMeasuredBar) editBarOffsetY.coerceIn(0f, maxY).roundToInt() else 0

            val isDockedBottom = hasMeasuredBar && editBarOffsetY > (maxY * 0.5f) && maxY > 0f

            Surface(
                shape = if (drawerHeader != null && !editMode) RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp) else CircleShape,
                color = if (editMode) Color(0xFF141414) else Color(0xF2080808),
                shadowElevation = if (editMode) 14.dp else 6.dp,
                tonalElevation = 0.dp,
                border = BorderStroke(
                    width = if (editMode) 1.5.dp else 1.dp,
                    color = if (editMode) accent else accent.copy(alpha = 0.35f),
                ),
                modifier = Modifier
                    .zIndex(100f)
                    .offset { IntOffset(appliedOffsetX, appliedOffsetY) }
                    .onSizeChanged { if (editMode) editBarSize = it }
                    .then(if (drawerHeader != null && !editMode) Modifier.fillMaxWidth() else Modifier.padding(top = 6.dp))
                    .pointerInput(editMode) {
                        if (editMode) {
                            detectTapGestures { /* absorb taps so controls underneath never trigger */ }
                        }
                    }
                    .pointerInput(editMode, containerWPx, containerHPx, editBarSize) {
                        if (editMode) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val limitX = ((containerWPx - editBarSize.width) / 2f).coerceAtLeast(0f)
                                val limitY = (containerHPx - editBarSize.height - 16f).coerceAtLeast(0f)
                                editBarOffsetX = (editBarOffsetX + dragAmount.x).coerceIn(-limitX, limitX)
                                editBarOffsetY = (editBarOffsetY + dragAmount.y).coerceIn(0f, limitY)
                            }
                        } else {
                            var triggeredInDrag = false
                            detectDragGestures(
                                onDragStart = {
                                    verticalAccum = 0f
                                    horizontalAccum = 0f
                                    triggeredInDrag = false
                                },
                                onDragEnd = {
                                    verticalAccum = 0f
                                    horizontalAccum = 0f
                                    triggeredInDrag = false
                                },
                                onDragCancel = {
                                    verticalAccum = 0f
                                    horizontalAccum = 0f
                                    triggeredInDrag = false
                                },
                                onDrag = { _, dragAmount ->
                                    if (triggeredInDrag) return@detectDragGestures
                                    verticalAccum += dragAmount.y
                                    horizontalAccum += dragAmount.x
                                    val absX = kotlin.math.abs(horizontalAccum)
                                    val absY = kotlin.math.abs(verticalAccum)
                                    if (verticalAccum < -revealPullPx && absY > absX) {
                                        triggeredInDrag = true
                                        currentOnVisibleChange(false)
                                    } else if (absX >= swipeStepPx && absX > absY) {
                                        val stepper = currentOnSwipeStep
                                        if (stepper != null) {
                                            triggeredInDrag = true
                                            interactionTick++
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            stepper(if (horizontalAccum > 0f) -1 else 1)
                                        }
                                    }
                                },
                            )
                        }
                    }
                    .testTag(if (editMode) "movable_edit_bar" else "hidden_top_bar"),
            ) {
                if (editMode) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = "Drag edit bar",
                            tint = accent.copy(alpha = 0.85f),
                            modifier = Modifier
                                .padding(start = 4.dp, end = 2.dp)
                                .size(20.dp),
                        )
                        Text(
                            text = editLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            modifier = Modifier.padding(start = 2.dp, end = 4.dp),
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
                        IconButton(
                            onClick = {
                                editBarOffsetX = 0f
                                editBarOffsetY = if (isDockedBottom) 0f else maxY
                            },
                            modifier = Modifier.testTag("edit_bar_dock_toggle"),
                        ) {
                            Icon(
                                imageVector = if (isDockedBottom) Icons.Rounded.VerticalAlignTop else Icons.Rounded.VerticalAlignBottom,
                                contentDescription = if (isDockedBottom) "Move edit bar to top" else "Move edit bar to bottom",
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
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
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(bottom = if (drawerHeader != null) 8.dp else 2.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        drawerHeader?.invoke { onVisibleChange(false) }

                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (modeSwitcher != null) {
                                modeSwitcher()
                            }
                            if (canEdit) {
                                Surface(
                                    onClick = {
                                        interactionTick++
                                        onToggleEditMode(true)
                                    },
                                    shape = CircleShape,
                                    color = accent.copy(alpha = 0.16f),
                                    contentColor = accent,
                                    modifier = Modifier.minimumInteractiveComponentSize().testTag(editButtonTestTag),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Rounded.LockOpen, "Unlock layout", Modifier.size(16.dp))
                                        Text("Edit", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            if (onCycleOrientation != null) {
                                Surface(
                                    onClick = {
                                        interactionTick++
                                        onCycleOrientation()
                                    },
                                    shape = CircleShape,
                                    color = Color(0xFF1A1A1A),
                                    contentColor = Color.White,
                                    modifier = Modifier.minimumInteractiveComponentSize().testTag("drawer_rotate_button"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Rounded.ScreenRotation, "Rotate screen", Modifier.size(16.dp))
                                        Text(orientationLabel, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            if (showExitButton) {
                                IconButton(
                                    onClick = onExitFullscreen,
                                    modifier = Modifier.testTag(exitButtonTestTag),
                                ) {
                                    Icon(Icons.Rounded.FullscreenExit, "Exit fullscreen", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(
                                onClick = { onVisibleChange(false) },
                                modifier = Modifier.testTag("fs_bar_hide_button"),
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "Hide bar", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
                            }
                        }

                        if (subStyleSwitcher != null) {
                            Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                                subStyleSwitcher()
                            }
                        }

                        if (drawerHeader != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .width(44.dp)
                                    .height(3.5.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.25f)),
                            )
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
) {
    Row(
        modifier = Modifier.padding(horizontal = 2.dp),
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
    var boxSize by remember(elementId) { mutableStateOf(IntSize.Zero) }
    var dragX by remember(elementId, placement.xFraction, editMode) { mutableFloatStateOf(placement.xFraction) }
    var dragY by remember(elementId, placement.yFraction, editMode) { mutableFloatStateOf(placement.yFraction) }
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val halfW = boxSize.width / 2f
    val halfH = boxSize.height / 2f
    val scaledHalfW = halfW * placement.scale
    val scaledHalfH = halfH * placement.scale
    val minCenterX = scaledHalfW.coerceAtMost(containerW / 2f)
    val maxCenterX = (containerW - scaledHalfW).coerceAtLeast(containerW / 2f)
    val minCenterY = scaledHalfH.coerceAtMost(containerH / 2f)
    val maxCenterY = (containerH - scaledHalfH).coerceAtLeast(containerH / 2f)
    val centerX = (dragX * containerW).coerceIn(minCenterX, maxCenterX)
    val centerY = (dragY * containerH).coerceIn(minCenterY, maxCenterY)
    val offsetX = (centerX - halfW).roundToInt()
    val offsetY = (centerY - halfH).roundToInt()

    Box(
        modifier = Modifier
            .zIndex(if (selected) 2f else 1f)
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
