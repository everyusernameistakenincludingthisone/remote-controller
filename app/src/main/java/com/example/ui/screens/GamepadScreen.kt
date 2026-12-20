package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.defaultPlacementsForStyle
import com.example.model.elementsForStyle
import com.example.ui.components.SpringSurfaceButton
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun GamepadScreen(
    state: GamepadState,
    layoutStyle: GamepadLayoutStyle,
    onLayoutChange: (GamepadLayoutStyle) -> Unit,
    onEnterFullscreen: () -> Unit,
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                GamepadLayoutStyle.entries.forEachIndexed { index, style ->
                    SegmentedButton(
                        selected = layoutStyle == style,
                        onClick = { onLayoutChange(style) },
                        shape = SegmentedButtonDefaults.itemShape(index, GamepadLayoutStyle.entries.size),
                        modifier = Modifier.testTag("gamepad_layout_${style.name.lowercase()}"),
                    ) {
                        Text(style.label, maxLines = 1)
                    }
                }
            }

            Button(
                onClick = onEnterFullscreen,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("gamepad_fullscreen_button"),
            ) {
                Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Play Fullscreen (${layoutStyle.label})")
            }

            // Show shoulders only for Standard & Retro (Racing Arrows gets its own dedicated pedals)
            if (layoutStyle != GamepadLayoutStyle.RACING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                        modifier = Modifier.weight(1f).height(52.dp),
                        testTag = "gp_lt",
                    )
                    HoldGamepadButton(
                        label = "LB",
                        active = (state.buttons and GamepadState.BTN_LB) != 0,
                        onStateChange = { down ->
                            onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_LB, down)) }
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                        testTag = "gp_lb",
                    )
                    HoldGamepadButton(
                        label = "RB",
                        active = (state.buttons and GamepadState.BTN_RB) != 0,
                        onStateChange = { down ->
                            onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, GamepadState.BTN_RB, down)) }
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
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
                        modifier = Modifier.weight(1f).height(52.dp),
                        testTag = "gp_rt",
                    )
                }
            }

            when (layoutStyle) {
                GamepadLayoutStyle.STANDARD -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            AnalogThumbstick(
                                label = "L3",
                                x = state.leftX,
                                y = state.leftY,
                                onMove = { lx, ly -> onUpdateGamepad { it.copy(leftX = lx, leftY = ly) } },
                                modifier = Modifier.size(144.dp).testTag("gp_left_stick"),
                            )
                            DpadHatCross(
                                hat = state.hat,
                                onHatChange = { h -> onUpdateGamepad { it.copy(hat = h) } },
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            FaceButtonDiamond(
                                buttons = state.buttons,
                                onButtonChange = { bit, down ->
                                    onUpdateGamepad { it.copy(buttons = toggleBit(it.buttons, bit, down)) }
                                },
                            )
                            AnalogThumbstick(
                                label = "R3",
                                x = state.rightX,
                                y = state.rightY,
                                onMove = { rx, ry -> onUpdateGamepad { it.copy(rightX = rx, rightY = ry) } },
                                modifier = Modifier.size(144.dp).testTag("gp_right_stick"),
                            )
                        }
                    }
                }

                GamepadLayoutStyle.RETRO_DPAD -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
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
                }

                GamepadLayoutStyle.RACING -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            HoldGamepadButton(
                                label = "← LEFT",
                                active = state.hat == 6,
                                onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 6 else 8, leftX = if (d) -1f else 0f) } },
                                modifier = Modifier.weight(1f).height(112.dp),
                                testTag = "gp_race_left",
                            )
                            HoldGamepadButton(
                                label = "RIGHT →",
                                active = state.hat == 2,
                                onStateChange = { d -> onUpdateGamepad { it.copy(hat = if (d) 2 else 8, leftX = if (d) 1f else 0f) } },
                                modifier = Modifier.weight(1f).height(112.dp),
                                testTag = "gp_race_right",
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            HoldGamepadButton(
                                label = "BRAKE (LT)",
                                active = state.leftTrigger > 0.5f,
                                onStateChange = { d -> onUpdateGamepad { it.copy(leftTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_B, d)) } },
                                modifier = Modifier.weight(1f).height(98.dp),
                                testTag = "gp_race_brake",
                            )
                            HoldGamepadButton(
                                label = "GAS (RT)",
                                active = state.rightTrigger > 0.5f,
                                onStateChange = { d -> onUpdateGamepad { it.copy(rightTrigger = if (d) 1f else 0f, buttons = toggleBit(it.buttons, GamepadState.BTN_A, d)) } },
                                modifier = Modifier.weight(1f).height(98.dp),
                                testTag = "gp_race_gas",
                            )
                        }
                    }
                }
            }

            // Roomy Select / Home / Start bar at the bottom away from thumb play zones
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpringSurfaceButton(
                    onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_VIEW) },
                    shape = CircleShape,
                    modifier = Modifier.size(52.dp),
                    testTag = "gp_view",
                ) {
                    Icon(Icons.Rounded.MoreHoriz, "Select / View", Modifier.size(22.dp))
                }
                SpringSurfaceButton(
                    onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_GUIDE) },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = CircleShape,
                    modifier = Modifier.size(58.dp),
                    testTag = "gp_guide",
                ) {
                    Icon(Icons.Rounded.Home, "Home / Guide", Modifier.size(24.dp))
                }
                SpringSurfaceButton(
                    onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_MENU) },
                    shape = CircleShape,
                    modifier = Modifier.size(52.dp),
                    testTag = "gp_menu",
                ) {
                    Icon(Icons.Rounded.Menu, "Start / Menu", Modifier.size(22.dp))
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "L(${"%.2f".format(state.leftX)}, ${"%.2f".format(state.leftY)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "HAT:${state.hat}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "R(${"%.2f".format(state.rightX)}, ${"%.2f".format(state.rightY)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Text(
                text = "HID Report ID 0x04 • W3C Standard Gamepad Mapping",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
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
    onToggleEditMode: (Boolean) -> Unit,
    onUpdatePlacement: (GamepadElementId, GamepadElementPlacement) -> Unit,
    onResetPlacements: () -> Unit,
    onUpdateGamepad: ((GamepadState) -> GamepadState) -> Unit,
    onExitFullscreen: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val activeElements = remember(layoutStyle) { elementsForStyle(layoutStyle) }
    val defaults = remember(layoutStyle) { defaultPlacementsForStyle(layoutStyle) }
    var selectedElement by remember(layoutStyle) { mutableStateOf(activeElements.first()) }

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
        activeElements.forEach { elementId ->
            val p = placements[elementId] ?: defaults[elementId]!!
            DraggableGamepadCluster(
                elementId = elementId,
                placement = p,
                containerW = containerW,
                containerH = containerH,
                editMode = editMode,
                selected = selectedElement == elementId,
                accent = accent,
                onSelect = { selectedElement = elementId },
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
                            onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_VIEW) },
                            containerColor = Color(0xFF161616),
                            contentColor = Color.White,
                            shape = CircleShape,
                            modifier = Modifier.size(50.dp),
                        ) {
                            Icon(Icons.Rounded.MoreHoriz, "Select", Modifier.size(20.dp))
                        }
                        SpringSurfaceButton(
                            onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_GUIDE) },
                            containerColor = Color(0xFF1E1E1E),
                            contentColor = accent,
                            shape = CircleShape,
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.Home, "Home", Modifier.size(22.dp))
                        }
                        SpringSurfaceButton(
                            onClick = { pulseButton(onUpdateGamepad, GamepadState.BTN_MENU) },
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
                        modifier = Modifier.size(138.dp),
                    )

                    GamepadElementId.RIGHT_STICK -> AnalogThumbstick(
                        label = "R3",
                        x = state.rightX,
                        y = state.rightY,
                        darkOled = true,
                        onMove = { rx, ry -> onUpdateGamepad { it.copy(rightX = rx, rightY = ry) } },
                        modifier = Modifier.size(138.dp),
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

        // Ultra-compact stealth pill tucked at the very top-center edge (away from Select/Home/Start at y = 0.86f)
        Surface(
            shape = CircleShape,
            color = if (editMode) Color(0xF0181818) else Color(0x66121212),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .alpha(if (editMode) 1f else 0.58f)
                .border(
                    width = 1.dp,
                    color = if (editMode) accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.14f),
                    shape = CircleShape,
                ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (editMode) {
                    val current = placements[selectedElement] ?: defaults[selectedElement]!!
                    Text(
                        text = "${layoutStyle.label} • ${selectedElement.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                    IconButton(
                        onClick = {
                            onUpdatePlacement(selectedElement, current.copy(scale = (current.scale - 0.1f).coerceAtLeast(0.7f)))
                        },
                    ) {
                        Icon(Icons.Rounded.Remove, "Smaller", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = "${(current.scale * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                    IconButton(
                        onClick = {
                            onUpdatePlacement(selectedElement, current.copy(scale = (current.scale + 0.1f).coerceAtMost(1.45f)))
                        },
                    ) {
                        Icon(Icons.Rounded.Add, "Larger", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onResetPlacements) {
                        Icon(Icons.Rounded.RestartAlt, "Reset ${layoutStyle.label} layout", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Surface(
                        onClick = { onToggleEditMode(false) },
                        shape = CircleShape,
                        color = accent,
                        contentColor = Color.Black,
                        modifier = Modifier.padding(horizontal = 4.dp).testTag("gamepad_lock_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.Lock, null, Modifier.size(15.dp))
                            Text("Lock & Play", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    IconButton(
                        onClick = { onToggleEditMode(true) },
                        modifier = Modifier.testTag("gamepad_edit_layout_button"),
                    ) {
                        Icon(Icons.Rounded.LockOpen, "Edit layout", tint = accent, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onExitFullscreen,
                        modifier = Modifier.testTag("gamepad_exit_fullscreen_button"),
                    ) {
                        Icon(Icons.Rounded.FullscreenExit, "Exit fullscreen", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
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
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var dragX by remember(placement.xFraction) { mutableFloatStateOf(placement.xFraction) }
    var dragY by remember(placement.yFraction) { mutableFloatStateOf(placement.yFraction) }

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
        // Transparent drag shield placed ON TOP during Edit Mode so buttons don't swallow drags
        if (editMode) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { onSelect() }
                    .pointerInput(elementId, containerW, containerH) {
                        detectDragGestures(
                            onDragStart = { onSelect() },
                            onDragEnd = { onMove(dragX, dragY) },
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

private fun pulseButton(onUpdate: ((GamepadState) -> GamepadState) -> Unit, bit: Int) {
    onUpdate { it.copy(buttons = it.buttons or bit) }
    onUpdate { it.copy(buttons = it.buttons and bit.inv()) }
}
