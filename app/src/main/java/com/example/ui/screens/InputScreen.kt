package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.TargetProfile
import com.example.protocol.HidDescriptors
import com.example.ui.components.SpringSurfaceButton

private enum class InputSubMode(val label: String) {
    TRACKPAD("Trackpad"),
    KEYBOARD("Keyboard"),
}

@Composable
fun InputScreen(
    targetProfile: TargetProfile,
    stickyModifiers: Int,
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onMouseMove: (Float, Float) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
    onSendText: (String) -> Unit,
) {
    var mode by remember { mutableStateOf(InputSubMode.TRACKPAD) }
    var textDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.widthIn(max = 880.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                InputSubMode.entries.forEachIndexed { idx, item ->
                    SegmentedButton(
                        selected = mode == item,
                        onClick = { mode = item },
                        shape = SegmentedButtonDefaults.itemShape(idx, InputSubMode.entries.size),
                        icon = {
                            Icon(
                                imageVector = if (item == InputSubMode.TRACKPAD) Icons.Rounded.Mouse else Icons.Rounded.Keyboard,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("input_mode_${item.name.lowercase()}"),
                    ) {
                        Text(item.label)
                    }
                }
            }

            // Quick Text Injector (works for TV search bars, browsers, desktops, Android)
            OutlinedTextField(
                value = textDraft,
                onValueChange = { textDraft = it },
                placeholder = { Text("Type text to send over HID / WS…") },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (textDraft.isNotEmpty()) {
                            onSendText(textDraft)
                            textDraft = ""
                        }
                    }
                ),
                trailingIcon = {
                    Row {
                        if (textDraft.isNotEmpty()) {
                            IconButton(onClick = { textDraft = "" }) {
                                Icon(Icons.Rounded.Clear, stringResource(R.string.cd_clear_text))
                            }
                        }
                        IconButton(
                            onClick = {
                                if (textDraft.isNotEmpty()) {
                                    onSendText(textDraft)
                                    textDraft = ""
                                }
                            },
                            modifier = Modifier.testTag("send_text_button"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                stringResource(R.string.cd_send_text),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("text_inject_input"),
            )

            when (mode) {
                InputSubMode.TRACKPAD -> {
                    TrackpadPanel(
                        sensitivity = sensitivity,
                        onSensitivityChange = onSensitivityChange,
                        onMouseMove = onMouseMove,
                        onMouseScroll = onMouseScroll,
                        onMouseClick = onMouseClick,
                    )
                }

                InputSubMode.KEYBOARD -> {
                    KeyboardPanel(
                        targetProfile = targetProfile,
                        stickyModifiers = stickyModifiers,
                        onToggleModifier = onToggleModifier,
                        onClearModifiers = onClearModifiers,
                        onKeyCombo = onKeyCombo,
                    )
                }
            }

            Text(
                text = "Mouse HID 0x02 (Pointer Lock 2.0) • Keyboard HID 0x01 (W3C KeyboardEvent)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun TrackpadPanel(
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    onMouseMove: (Float, Float) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val bgTop = MaterialTheme.colorScheme.surfaceContainerHigh
    val bgBottom = MaterialTheme.colorScheme.surfaceContainer
    var touchPoint by remember { mutableStateOf<Offset?>(null) }
    var scrollAccum by remember { mutableStateOf(0f) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(290.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Relative X/Y Pointer Surface
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(290.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
                    .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp))
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onMouseClick(HidDescriptors.MOUSE_LEFT, 0) },
                            onDoubleTap = {
                                onMouseClick(HidDescriptors.MOUSE_LEFT, 0)
                                onMouseClick(HidDescriptors.MOUSE_LEFT, 0)
                            },
                            onLongPress = { onMouseClick(HidDescriptors.MOUSE_RIGHT, 2) },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { touchPoint = it },
                            onDragEnd = { touchPoint = null },
                            onDragCancel = { touchPoint = null },
                            onDrag = { change, drag ->
                                change.consume()
                                touchPoint = change.position
                                onMouseMove(drag.x, drag.y)
                            },
                        )
                    }
                    .testTag("trackpad_surface"),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    touchPoint?.let { p ->
                        drawCircle(color = primary.copy(alpha = 0.2f), radius = 34.dp.toPx(), center = p)
                        drawCircle(color = primary, radius = 6.dp.toPx(), center = p)
                    }
                }
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mouse,
                        contentDescription = null,
                        tint = primary.copy(alpha = 0.45f),
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Drag to move • Tap = Left",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Long press = Right click",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
            }

            // Dedicated Scroll Wheel Bar (tap arrows or drag smoothly to scroll)
            Column(
                modifier = Modifier
                    .width(74.dp)
                    .height(290.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { scrollAccum = 0f },
                            onDrag = { change, drag ->
                                change.consume()
                                scrollAccum += drag.y
                                if (kotlin.math.abs(scrollAccum) > 22f) {
                                    onMouseScroll(if (scrollAccum > 0) -1 else 1)
                                    scrollAccum = 0f
                                }
                            },
                        )
                    }
                    .testTag("trackpad_scroll_strip"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = { onMouseScroll(2) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "Scroll up",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(2) {
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(2.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.UnfoldMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Scroll",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    repeat(2) {
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(2.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }

                IconButton(
                    onClick = { onMouseScroll(-2) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Scroll down",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Physical Mouse Button Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SpringSurfaceButton(
                onClick = { onMouseClick(HidDescriptors.MOUSE_LEFT, 0) },
                modifier = Modifier.weight(1.3f).height(60.dp),
                testTag = "mouse_left_button",
            ) {
                Text("Left Click", style = MaterialTheme.typography.titleSmall)
            }
            SpringSurfaceButton(
                onClick = { onMouseClick(HidDescriptors.MOUSE_MIDDLE, 1) },
                modifier = Modifier.weight(0.75f).height(60.dp),
                testTag = "mouse_middle_button",
            ) {
                Text("Mid", style = MaterialTheme.typography.titleSmall)
            }
            SpringSurfaceButton(
                onClick = { onMouseClick(HidDescriptors.MOUSE_RIGHT, 2) },
                modifier = Modifier.weight(1.3f).height(60.dp),
                testTag = "mouse_right_button",
            ) {
                Text("Right Click", style = MaterialTheme.typography.titleSmall)
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Pointer Sensitivity", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "${"%.1f".format(sensitivity)}x",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = sensitivity,
                    onValueChange = onSensitivityChange,
                    valueRange = 0.5f..3.5f,
                )
            }
        }
    }
}

@Composable
private fun KeyboardPanel(
    targetProfile: TargetProfile,
    stickyModifiers: Int,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // OS-aware Sticky Modifiers Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = (stickyModifiers and HidDescriptors.MOD_LCTRL) != 0,
                onClick = { onToggleModifier(HidDescriptors.MOD_LCTRL) },
                label = { Text("Ctrl") },
            )
            FilterChip(
                selected = (stickyModifiers and HidDescriptors.MOD_LSHIFT) != 0,
                onClick = { onToggleModifier(HidDescriptors.MOD_LSHIFT) },
                label = { Text("Shift") },
            )
            FilterChip(
                selected = (stickyModifiers and HidDescriptors.MOD_LALT) != 0,
                onClick = { onToggleModifier(HidDescriptors.MOD_LALT) },
                label = { Text(if (targetProfile == TargetProfile.DESKTOP_MACOS) "Option" else "Alt") },
            )
            FilterChip(
                selected = (stickyModifiers and HidDescriptors.MOD_LGUI) != 0,
                onClick = { onToggleModifier(HidDescriptors.MOD_LGUI) },
                label = { Text(targetProfile.superKeyLabel) },
            )
            if (stickyModifiers != 0) {
                AssistChip(
                    onClick = onClearModifiers,
                    label = { Text("Clear") },
                )
            }
        }

        // Function & Escape Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyCap("Esc", Modifier.width(52.dp)) { onKeyCombo("Escape", "Escape", 0) }
            (1..12).forEach { n ->
                KeyCap("F$n", Modifier.width(48.dp)) { onKeyCombo("F$n", "F$n", 0) }
            }
        }

        // Quick Cross-OS Shortcuts
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val mainMod = if (targetProfile == TargetProfile.DESKTOP_MACOS)
                HidDescriptors.MOD_LGUI else HidDescriptors.MOD_LCTRL
            AssistChip(onClick = { onKeyCombo("KeyC", "c", mainMod) }, label = { Text("Copy") })
            AssistChip(onClick = { onKeyCombo("KeyV", "v", mainMod) }, label = { Text("Paste") })
            AssistChip(onClick = { onKeyCombo("KeyZ", "z", mainMod) }, label = { Text("Undo") })
            AssistChip(onClick = { onKeyCombo("KeyA", "a", mainMod) }, label = { Text("Select All") })
            AssistChip(onClick = { onKeyCombo("KeyF", "f", mainMod) }, label = { Text("Find") })
            AssistChip(
                onClick = { onKeyCombo("Tab", "Tab", HidDescriptors.MOD_LALT) },
                label = { Text("Switch App") },
            )
        }

        // Compact ANSI QWERTY Rows
        listOf(
            "1234567890",
            "QWERTYUIOP",
            "ASDFGHJKL",
            "ZXCVBNM",
        ).forEach { rowChars ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                rowChars.forEach { ch ->
                    val code = if (ch.isDigit()) "Digit$ch" else "Key$ch"
                    KeyCap(
                        label = ch.toString(),
                        modifier = Modifier.weight(1f),
                    ) {
                        onKeyCombo(code, ch.lowercase(), 0)
                    }
                }
            }
        }

        // Bottom Space / Tab / Backspace / Enter Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyCap("Tab", Modifier.weight(1f)) { onKeyCombo("Tab", "Tab", 0) }
            SpringSurfaceButton(
                onClick = { onKeyCombo("Space", " ", 0) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(2.2f).height(48.dp),
                testTag = "kb_space",
            ) {
                Icon(Icons.Rounded.SpaceBar, "Space")
            }
            SpringSurfaceButton(
                onClick = { onKeyCombo("Backspace", "Backspace", 0) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(48.dp),
                testTag = "kb_backspace",
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, "Backspace", Modifier.size(20.dp))
            }
            SpringSurfaceButton(
                onClick = { onKeyCombo("Enter", "Enter", 0) },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1.2f).height(48.dp),
                testTag = "kb_enter",
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, "Enter", Modifier.size(20.dp))
            }
        }

        // Arrow Keys Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyCap("←", Modifier.weight(1f)) { onKeyCombo("ArrowLeft", "ArrowLeft", 0) }
            KeyCap("↑", Modifier.weight(1f)) { onKeyCombo("ArrowUp", "ArrowUp", 0) }
            KeyCap("↓", Modifier.weight(1f)) { onKeyCombo("ArrowDown", "ArrowDown", 0) }
            KeyCap("→", Modifier.weight(1f)) { onKeyCombo("ArrowRight", "ArrowRight", 0) }
        }
    }
}

@Composable
private fun KeyCap(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SpringSurfaceButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.height(48.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}
