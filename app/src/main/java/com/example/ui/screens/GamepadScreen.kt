package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.example.model.DroneState
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.defaultPlacementsForStyle
import com.example.model.elementsForStyle
import com.example.transport.MavlinkTransport
import com.example.ui.components.SpringSurfaceButton
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun GamepadScreen(
    state: GamepadState,
    layoutStyle: GamepadLayoutStyle,
    onLayoutChange: (GamepadLayoutStyle) -> Unit,
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
    onPulseButton: (Int) -> Unit,
    droneState: DroneState = DroneState(),
    mavlinkStatus: MavlinkTransport.Status = MavlinkTransport.Status.Idle,
    droneHost: String = "192.168.4.1",
    dronePort: Int = 14550,
    onConnectDrone: (String, Int) -> Unit = { _, _ -> },
    onDisconnectDrone: () -> Unit = {},
    onUpdateDrone: ((DroneState) -> DroneState) -> Unit = {},
    onSetDroneArmed: (Boolean) -> Unit = {},
    onDroneTakeoff: () -> Unit = {},
    onDroneLand: () -> Unit = {},
    onDroneRtl: () -> Unit = {},
) {
    var showDrone by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compactHeight = maxHeight < 500.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (compactHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .then(if (compactHeight) Modifier else Modifier.weight(1f)),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val totalItems = GamepadLayoutStyle.entries.size + 1
                    GamepadLayoutStyle.entries.forEachIndexed { index, style ->
                        SegmentedButton(
                            selected = !showDrone && layoutStyle == style,
                            onClick = {
                                showDrone = false
                                onLayoutChange(style)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index, totalItems),
                            modifier = Modifier.testTag("gamepad_layout_${style.name.lowercase()}"),
                        ) {
                            Text(style.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    SegmentedButton(
                        selected = showDrone,
                        onClick = { showDrone = true },
                        shape = SegmentedButtonDefaults.itemShape(totalItems - 1, totalItems),
                        modifier = Modifier.testTag("gamepad_layout_drone"),
                    ) {
                        Text("Drone", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                }

                if (showDrone) {
                    Box(modifier = Modifier.fillMaxWidth().then(if (compactHeight) Modifier.height(360.dp) else Modifier.weight(1f))) {
                        DroneControllerPanel(
                            state = droneState,
                            mavlinkStatus = mavlinkStatus,
                            defaultHost = droneHost,
                            defaultPort = dronePort,
                            onConnect = onConnectDrone,
                            onDisconnect = onDisconnectDrone,
                            onUpdateDrone = onUpdateDrone,
                            onSetArmed = onSetDroneArmed,
                            onTakeoff = onDroneTakeoff,
                            onLand = onDroneLand,
                            onRtl = onDroneRtl,
                        )
                    }
                } else {
                // Shoulders bar for Standard & Retro (Racing Arrows uses dedicated pedals)
                if (layoutStyle != GamepadLayoutStyle.RACING) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HoldGamepadButton(
                            label = "LT",
                            active = (state.buttons and GamepadState.BTN_LT) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad {
                                    it.copy(
                                        buttons = toggleBit(it.buttons, GamepadState.BTN_LT, down),
                                        leftTrigger = if (down) 1f else 0f,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).height(50.dp),
                            testTag = "gp_lt",
                        )
                        HoldGamepadButton(
                            label = "LB",
                            active = (state.buttons and GamepadState.BTN_LB) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_LB, down)) }
                            },
                            modifier = Modifier.weight(1f).height(50.dp),
                            testTag = "gp_lb",
                        )
                        HoldGamepadButton(
                            label = "RB",
                            active = (state.buttons and GamepadState.BTN_RB) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_RB, down)) }
                            },
                            modifier = Modifier.weight(1f).height(50.dp),
                            testTag = "gp_rb",
                        )
                        HoldGamepadButton(
                            label = "RT",
                            active = (state.buttons and GamepadState.BTN_RT) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad {
                                    it.copy(
                                        buttons = toggleBit(it.buttons, GamepadState.BTN_RT, down),
                                        rightTrigger = if (down) 1f else 0f,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).height(50.dp),
                            testTag = "gp_rt",
                        )
                    }
                }

                // Main Play Arena — dynamically expands to fill ALL remaining portrait space!
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (compactHeight) Modifier.height(340.dp) else Modifier.weight(1f)),
                ) {
                    val arenaW = maxWidth
                    val arenaH = maxHeight

                    when (layoutStyle) {
                        GamepadLayoutStyle.STANDARD -> {
                            val stickSize = min(arenaW * 0.43f, arenaH * 0.40f).coerceIn(118.dp, 168.dp)
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceEvenly,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                // Upper thumb row: L3 Stick + ABXY Diamond
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AnalogThumbstick(
                                        label = "L3",
                                        x = state.leftX,
                                        y = state.leftY,
                                        onMove = { lx, ly -> onUpdateGamepad { it.copy(leftX = lx, leftY = ly) } },
                                        modifier = Modifier.size(stickSize).testTag("gp_left_stick"),
                                    )
                                    FaceButtonDiamond(
                                        buttons = state.buttons,
                                        onButtonChange = { bit, down ->
                                            onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, bit, down)) }
                                        },
                                    )
                                }

                                // Centered Select / Home / Start bar between thumb rows (ergonomic, no dead bottom gap)
                                GamepadMetaBar(onPulseButton = onPulseButton)

                                // Lower thumb row: D-Pad + R3 Stick
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DpadHatCross(
                                        hat = state.hat,
                                        onHatChange = { h -> onUpdateGamepad { it.copy(hat = h) } },
                                    )
                                    AnalogThumbstick(
                                        label = "R3",
                                        x = state.rightX,
                                        y = state.rightY,
                                        onMove = { rx, ry -> onUpdateGamepad { it.copy(rightX = rx, rightY = ry) } },
                                        modifier = Modifier.size(stickSize).testTag("gp_right_stick"),
                                    )
                                }
                            }
                        }

                        GamepadLayoutStyle.RETRO_DPAD -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceEvenly,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DpadHatCross(
                                        hat = state.hat,
                                        onHatChange = { h -> onUpdateGamepad { it.copy(hat = h) } },
                                    )
                                    FaceButtonDiamond(
                                        buttons = state.buttons,
                                        onButtonChange = { bit, down ->
                                            onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, bit, down)) }
                                        },
                                    )
                                }
                                // Quick Classic Action Chords utilizing bottom space on tall portrait screens
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    HoldGamepadButton(
                                        label = "L3 CLICK",
                                        active = (state.buttons and GamepadState.BTN_L3) != 0,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_L3, d)) } },
                                        modifier = Modifier.weight(1f).height(52.dp),
                                        testTag = "gp_retro_l3",
                                    )
                                    HoldGamepadButton(
                                        label = "R3 CLICK",
                                        active = (state.buttons and GamepadState.BTN_R3) != 0,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_R3, d)) } },
                                        modifier = Modifier.weight(1f).height(52.dp),
                                        testTag = "gp_retro_r3",
                                    )
                                }
                                GamepadMetaBar(onPulseButton = onPulseButton)
                            }
                        }

                        GamepadLayoutStyle.RACING -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                // Tall ergonomic Steering Arrows
                                Row(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    HoldGamepadButton(
                                        label = "← LEFT",
                                        active = state.hat == 6,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 6 else 8, leftX = if (d) -1f else 0f) } },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        testTag = "gp_race_left",
                                    )
                                    HoldGamepadButton(
                                        label = "RIGHT →",
                                        active = state.hat == 2,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 2 else 8, leftX = if (d) 1f else 0f) } },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        testTag = "gp_race_right",
                                    )
                                }
                                // Tall Brake & Gas Pedals
                                Row(
                                    modifier = Modifier.fillMaxWidth().weight(1.1f),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    HoldGamepadButton(
                                        label = "BRAKE (LT)",
                                        active = state.leftTrigger > 0.5f,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(leftTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_B, d)) } },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        testTag = "gp_race_brake",
                                    )
                                    HoldGamepadButton(
                                        label = "GAS (RT)",
                                        active = state.rightTrigger > 0.5f,
                                        onStateChange = { d -> onUpdateGamepad { it.copy(rightTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_A, d)) } },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        testTag = "gp_race_gas",
                                    )
                                }
                                GamepadMetaBar(onPulseButton = onPulseButton)
                            }
                        }
                    }
                }

                // Bottom-anchored Live HID Report 0x04 Telemetry & Trigger Gauges
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TriggerGauge(label = "LT", value = state.leftTrigger, modifier = Modifier.weight(1f))
                            Text(
                                text = "Buttons: ${Integer.bitCount(state.buttons)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TriggerGauge(label = "RT", value = state.rightTrigger, modifier = Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "L(${"%.2f".format(state.leftX)}, ${"%.2f".format(state.leftY)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (state.hat == 8) "Center" else "Dir ${state.hat}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "R(${"%.2f".format(state.rightX)}, ${"%.2f".format(state.rightY)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun GamepadMetaBar(onPulseButton: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpringSurfaceButton(
            onClick = { onPulseButton(GamepadState.BTN_VIEW) },
            shape = CircleShape,
            modifier = Modifier.size(50.dp),
            testTag = "gp_view",
        ) {
            Icon(Icons.Rounded.MoreHoriz, "Select / View", Modifier.size(22.dp))
        }
        SpringSurfaceButton(
            onClick = { onPulseButton(GamepadState.BTN_GUIDE) },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = CircleShape,
            modifier = Modifier.size(54.dp),
            testTag = "gp_guide",
        ) {
            Icon(Icons.Rounded.Home, "Home / Guide", Modifier.size(24.dp))
        }
        SpringSurfaceButton(
            onClick = { onPulseButton(GamepadState.BTN_MENU) },
            shape = CircleShape,
            modifier = Modifier.size(50.dp),
            testTag = "gp_menu",
        ) {
            Icon(Icons.Rounded.Menu, "Start / Menu", Modifier.size(22.dp))
        }
    }
}

@Composable
private fun TriggerGauge(
    label: String,
    value: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = value.coerceIn(0f, 1f)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (clamped > 0.1f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(clamped)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

/**
 * Full-screen pure OLED black (#000000) landscape gaming overlay.
 * Renders ONLY the controls belonging to [layoutStyle]:
 * - Standard: LT/LB, RB/RT, L3, R3, D-Pad, ABXY, Select/Home/Start
 * - Retro: LT/LB, RB/RT, D-Pad, ABXY, Select/Home/Start (NO analog sticks)
 * - Arrows (Racing): Left, Right, Brake, Gas, Select/Home/Start (NO sticks, NO ABXY)
 */
@Composable
fun FullscreenGamepadOverlay(
    state: GamepadState,
    layoutStyle: GamepadLayoutStyle,
    placements: Map<GamepadElementId, GamepadElementPlacement>,
    editMode: Boolean,
    barVisible: Boolean = false,
    onBarVisibleChange: (Boolean) -> Unit = {},
    onToggleEditMode: (Boolean) -> Unit,
    onUpdatePlacement: (GamepadElementId, GamepadElementPlacement) -> Unit,
    onResetPlacements: () -> Unit,
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
    onPulseButton: (Int) -> Unit,
    onExitFullscreen: () -> Unit,
    topModeSwitcher: (@Composable () -> Unit)? = null,
    isPortrait: Boolean = false,
    selectedElementOverride: GamepadElementId? = null,
    onSelectElementOverride: ((GamepadElementId) -> Unit)? = null,
    showInternalBar: Boolean = true,
) {
    val accent = MaterialTheme.colorScheme.primary
    val activeElements = remember(layoutStyle) { elementsForStyle(layoutStyle) }
    val defaults = remember(layoutStyle, isPortrait) {
        if (isPortrait) com.example.model.defaultPortraitPlacementsForStyle(layoutStyle)
        else defaultPlacementsForStyle(layoutStyle)
    }
    var localSelected by remember(layoutStyle) { mutableStateOf(activeElements.first()) }
    val selectedElement = selectedElementOverride?.takeIf { it in activeElements } ?: localSelected

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val density = LocalDensity.current
        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        // Subtle alignment grid shown ONLY while moving controls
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

        // Draggable / Lockable Gamepad Clusters — STRICTLY filtered by layoutStyle
        val stickSize = if (isPortrait) minOf(maxWidth * 0.34f, 134.dp).coerceIn(106.dp, 136.dp)
            else minOf(maxHeight * 0.34f, 128.dp).coerceIn(102.dp, 132.dp)
        activeElements.forEach { elementId ->
            key(layoutStyle, isPortrait, elementId) {
            val p = placements[elementId] ?: defaults[elementId] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
            DraggableGamepadCluster(
                elementId = elementId,
                placement = p,
                containerW = containerW,
                containerH = containerH,
                editMode = editMode,
                selected = selectedElement == elementId,
                accent = accent,
                onSelect = {
                    localSelected = elementId
                    onSelectElementOverride?.invoke(elementId)
                },
                onMove = { newX, newY ->
                    onUpdatePlacement(elementId, p.copy(xFraction = newX, yFraction = newY))
                },
            ) {
                when (elementId) {
                    GamepadElementId.TRIGGERS_LEFT -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HoldGamepadButton(
                            label = "LT",
                            active = (state.buttons and GamepadState.BTN_LT) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad {
                                    it.copy(
                                        buttons = toggleBit(it.buttons, GamepadState.BTN_LT, down),
                                        leftTrigger = if (down) 1f else 0f,
                                    )
                                }
                            },
                            darkOled = true,
                            modifier = Modifier.width(78.dp).height(52.dp),
                        )
                        HoldGamepadButton(
                            label = "LB",
                            active = (state.buttons and GamepadState.BTN_LB) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_LB, down)) }
                            },
                            darkOled = true,
                            modifier = Modifier.width(78.dp).height(52.dp),
                        )
                    }

                    GamepadElementId.TRIGGERS_RIGHT -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HoldGamepadButton(
                            label = "RB",
                            active = (state.buttons and GamepadState.BTN_RB) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_RB, down)) }
                            },
                            darkOled = true,
                            modifier = Modifier.width(78.dp).height(52.dp),
                        )
                        HoldGamepadButton(
                            label = "RT",
                            active = (state.buttons and GamepadState.BTN_RT) != 0,
                            onStateChange = { down ->
                                onUpdateGamepad {
                                    it.copy(
                                        buttons = toggleBit(it.buttons, GamepadState.BTN_RT, down),
                                        rightTrigger = if (down) 1f else 0f,
                                    )
                                }
                            },
                            darkOled = true,
                            modifier = Modifier.width(78.dp).height(52.dp),
                        )
                    }

                    GamepadElementId.META_BAR -> Row(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpringSurfaceButton(
                            onClick = { onPulseButton(GamepadState.BTN_VIEW) },
                            containerColor = Color(0xFF161616),
                            contentColor = Color.White,
                            shape = CircleShape,
                            modifier = Modifier.size(50.dp),
                        ) {
                            Icon(Icons.Rounded.MoreHoriz, "Select", Modifier.size(20.dp))
                        }
                        SpringSurfaceButton(
                            onClick = { onPulseButton(GamepadState.BTN_GUIDE) },
                            containerColor = Color(0xFF1E1E1E),
                            contentColor = accent,
                            shape = CircleShape,
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.Home, "Home", Modifier.size(22.dp))
                        }
                        SpringSurfaceButton(
                            onClick = { onPulseButton(GamepadState.BTN_MENU) },
                            containerColor = Color(0xFF161616),
                            contentColor = Color.White,
                            shape = CircleShape,
                            modifier = Modifier.size(50.dp),
                        ) {
                            Icon(Icons.Rounded.Menu, "Start", Modifier.size(20.dp))
                        }
                    }

                    GamepadElementId.LEFT_STICK -> AnalogThumbstick(
                        label = "L3",
                        x = state.leftX,
                        y = state.leftY,
                        darkOled = true,
                        onMove = { lx, ly -> onUpdateGamepad { it.copy(leftX = lx, leftY = ly) } },
                        modifier = Modifier.size(stickSize),
                    )

                    GamepadElementId.RIGHT_STICK -> AnalogThumbstick(
                        label = "R3",
                        x = state.rightX,
                        y = state.rightY,
                        darkOled = true,
                        onMove = { rx, ry -> onUpdateGamepad { it.copy(rightX = rx, rightY = ry) } },
                        modifier = Modifier.size(stickSize),
                    )

                    GamepadElementId.DPAD -> DpadHatCross(
                        hat = state.hat,
                        darkOled = true,
                        onHatChange = { h -> onUpdateGamepad { it.copy(hat = h) } },
                    )

                    GamepadElementId.ABXY -> FaceButtonDiamond(
                        buttons = state.buttons,
                        darkOled = true,
                        onButtonChange = { bit, down ->
                            onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, bit, down)) }
                        },
                    )

                    GamepadElementId.RACE_LEFT -> HoldGamepadButton(
                        label = "← LEFT",
                        active = state.hat == 6,
                        darkOled = true,
                        onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 6 else 8, leftX = if (d) -1f else 0f) } },
                        modifier = Modifier.width(126.dp).height(112.dp),
                        testTag = "gp_fs_race_left",
                    )

                    GamepadElementId.RACE_RIGHT -> HoldGamepadButton(
                        label = "RIGHT →",
                        active = state.hat == 2,
                        darkOled = true,
                        onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 2 else 8, leftX = if (d) 1f else 0f) } },
                        modifier = Modifier.width(126.dp).height(112.dp),
                        testTag = "gp_fs_race_right",
                    )

                    GamepadElementId.RACE_BRAKE -> HoldGamepadButton(
                        label = "BRAKE",
                        active = state.leftTrigger > 0.5f,
                        darkOled = true,
                        onStateChange = { d -> onUpdateGamepad { it.copy(leftTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_B, d)) } },
                        modifier = Modifier.width(120.dp).height(118.dp),
                        testTag = "gp_fs_race_brake",
                    )

                    GamepadElementId.RACE_GAS -> HoldGamepadButton(
                        label = "GAS",
                        active = state.rightTrigger > 0.5f,
                        darkOled = true,
                        onStateChange = { d -> onUpdateGamepad { it.copy(rightTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_A, d)) } },
                        modifier = Modifier.width(120.dp).height(138.dp),
                        testTag = "gp_fs_race_gas",
                    )
                }
            }
            }
        }

        if (showInternalBar) {
            val current = placements[selectedElement] ?: defaults[selectedElement] ?: GamepadElementPlacement(0.5f, 0.5f, 1f)
            AutoHideFullscreenBar(
                visible = barVisible,
                onVisibleChange = onBarVisibleChange,
                editMode = editMode,
                accent = accent,
                editLabel = "${layoutStyle.label} • ${selectedElement.label}",
                currentScale = current.scale,
                lockButtonLabel = "Lock & Play",
                lockButtonTestTag = "gamepad_lock_button",
                editButtonTestTag = "gamepad_edit_layout_button",
                exitButtonTestTag = "gamepad_exit_fullscreen_button",
                resetDesc = "Reset ${layoutStyle.label} layout",
                onDecreaseScale = {
                    onUpdatePlacement(selectedElement, current.copy(scale = (current.scale - 0.1f).coerceAtLeast(0.7f)))
                },
                onIncreaseScale = {
                    onUpdatePlacement(selectedElement, current.copy(scale = (current.scale + 0.1f).coerceAtMost(1.45f)))
                },
                onReset = onResetPlacements,
                onToggleEditMode = onToggleEditMode,
                onExitFullscreen = onExitFullscreen,
                modeSwitcher = topModeSwitcher,
                modifier = Modifier.fillMaxSize().zIndex(100f),
            )
        }
    }
}

@Composable
private fun DraggableGamepadCluster(
    elementId: GamepadElementId,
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
        // Transparent drag shield placed ON TOP during Edit Mode so buttons don't swallow drags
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

@Composable
private fun AnalogThumbstick(
    label: String,
    x: Float,
    y: Float,
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    darkOled: Boolean = false,
) {
    val primary = MaterialTheme.colorScheme.primary
    val baseColor = if (darkOled) Color(0xFF101010) else MaterialTheme.colorScheme.surfaceContainerHigh
    val outline = if (darkOled) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.outlineVariant
    var dragging by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    val radius = size.width / 2f
                    val center = Offset(radius, radius)
                    val maxTravel = radius * 0.62f

                    fun update(pos: Offset) {
                        val dx = pos.x - center.x
                        val dy = pos.y - center.y
                        val dist = hypot(dx, dy).coerceAtLeast(0.001f)
                        val clamped = dist.coerceAtMost(maxTravel)
                        onMove((dx / dist) * (clamped / maxTravel), (dy / dist) * (clamped / maxTravel))
                    }
                    update(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        update(change.position)
                    }
                    dragging = false
                    onMove(0f, 0f)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(color = baseColor, radius = r)
            drawCircle(color = if (dragging) primary else outline, radius = r - 2.dp.toPx(), style = Stroke(width = 2.dp.toPx()))
            val knobCenter = Offset(
                x = center.x + x * (r * 0.56f),
                y = center.y + y * (r * 0.56f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.85f), primary.copy(alpha = 0.30f)),
                    center = knobCenter,
                    radius = r * 0.42f,
                ),
                radius = r * 0.38f,
                center = knobCenter,
            )
            drawCircle(color = if (dragging) Color.White else primary, radius = r * 0.14f, center = knobCenter)
        }
        if (!dragging) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (darkOled) Color.White.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            )
        }
    }
}

@Composable
private fun DpadHatCross(
    hat: Int,
    onHatChange: (Int) -> Unit,
    darkOled: Boolean = false,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HoldGamepadIcon(Icons.Rounded.KeyboardArrowUp, "Up", hat == 0, { onHatChange(if (it) 0 else 8) }, "gp_hat_n", darkOled)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            HoldGamepadIcon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Left", hat == 6, { onHatChange(if (it) 6 else 8) }, "gp_hat_w", darkOled)
            Spacer(Modifier.size(30.dp))
            HoldGamepadIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Right", hat == 2, { onHatChange(if (it) 2 else 8) }, "gp_hat_e", darkOled)
        }
        HoldGamepadIcon(Icons.Rounded.KeyboardArrowDown, "Down", hat == 4, { onHatChange(if (it) 4 else 8) }, "gp_hat_s", darkOled)
    }
}

@Composable
private fun FaceButtonDiamond(
    buttons: Int,
    onButtonChange: (Int, Boolean) -> Unit,
    darkOled: Boolean = false,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        FacePill("Y", Color(0xFFF5C400), (buttons and GamepadState.BTN_Y) != 0, { onButtonChange(GamepadState.BTN_Y, it) }, "gp_y", darkOled)
        Row(horizontalArrangement = Arrangement.spacedBy(34.dp), verticalAlignment = Alignment.CenterVertically) {
            FacePill("X", Color(0xFF4C9BFF), (buttons and GamepadState.BTN_X) != 0, { onButtonChange(GamepadState.BTN_X, it) }, "gp_x", darkOled)
            FacePill("B", Color(0xFFFF5449), (buttons and GamepadState.BTN_B) != 0, { onButtonChange(GamepadState.BTN_B, it) }, "gp_b", darkOled)
        }
        FacePill("A", Color(0xFF2CE080), (buttons and GamepadState.BTN_A) != 0, { onButtonChange(GamepadState.BTN_A, it) }, "gp_a", darkOled)
    }
}

@Composable
private fun FacePill(
    label: String,
    accent: Color,
    active: Boolean,
    onStateChange: (Boolean) -> Unit,
    testTag: String,
    darkOled: Boolean = false,
) {
    val idleBg = if (darkOled) Color(0xFF101010) else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(if (active) accent else idleBg)
            .border(2.dp, accent.copy(alpha = if (active) 1f else 0.72f), CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onStateChange(true)
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.changes.none { it.pressed }) break
                    }
                    onStateChange(false)
                }
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = if (active) Color(0xFF0A0F12) else if (darkOled) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun HoldGamepadButton(
    label: String,
    active: Boolean,
    onStateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    darkOled: Boolean = false,
    testTag: String = "",
) {
    val idleBg = if (darkOled) Color(0xFF121212) else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) MaterialTheme.colorScheme.primary else idleBg)
            .border(
                width = 1.dp,
                color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = if (darkOled) 0.18f else 0f),
                shape = RoundedCornerShape(18.dp),
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onStateChange(true)
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.changes.none { it.pressed }) break
                    }
                    onStateChange(false)
                }
            }
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (active) MaterialTheme.colorScheme.onPrimary
            else if (darkOled) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun HoldGamepadIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onStateChange: (Boolean) -> Unit,
    testTag: String,
    darkOled: Boolean = false,
) {
    val idleBg = if (darkOled) Color(0xFF121212) else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) MaterialTheme.colorScheme.primary else idleBg)
            .border(
                width = 1.dp,
                color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = if (darkOled) 0.16f else 0f),
                shape = RoundedCornerShape(14.dp),
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onStateChange(true)
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.changes.none { it.pressed }) break
                    }
                    onStateChange(false)
                }
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) MaterialTheme.colorScheme.onPrimary
            else if (darkOled) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun toggleBit(mask: Int, bit: Int, down: Boolean): Int =
    if (down) mask or bit else mask and bit.inv()
