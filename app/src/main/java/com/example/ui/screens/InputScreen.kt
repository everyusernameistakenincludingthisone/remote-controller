package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useScroll = maxHeight < 430.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (useScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 880.dp)
                    .fillMaxWidth()
                    .then(if (useScroll) Modifier else Modifier.weight(1f)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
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
                placeholder = { Text("Type & send text…") },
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
                        fillHeight = !useScroll,
                        modifier = if (useScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                    )
                }

                InputSubMode.KEYBOARD -> {
                    val hasCommandMod = (stickyModifiers and (
                        HidDescriptors.MOD_LCTRL or HidDescriptors.MOD_LALT or HidDescriptors.MOD_LGUI
                    )) != 0
                    KeyboardPanel(
                        targetProfile = targetProfile,
                        stickyModifiers = stickyModifiers,
                        onToggleModifier = onToggleModifier,
                        onClearModifiers = onClearModifiers,
                        onKeyCombo = { code, key, mods ->
                            val effectiveMods = mods or (if (mods == 0) stickyModifiers else 0)
                            if (mods == 0 && !hasCommandMod && code == "Enter" && textDraft.isNotEmpty()) {
                                textDraft = ""
                            }
                            onKeyCombo(code, key, effectiveMods)
                        },
                        fillHeight = !useScroll,
                        modifier = if (useScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
            }
        }
    }
}

@Composable
internal fun TrackpadPanel(
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    onMouseMove: (Float, Float) -> Unit,
    onMouseScroll: (Int) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
    fillHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val bgTop = MaterialTheme.colorScheme.surfaceContainerHigh
    val bgBottom = MaterialTheme.colorScheme.surfaceContainer
    var touchPoint by remember { mutableStateOf<Offset?>(null) }
    var scrollAccum by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.weight(1f) else Modifier.height(260.dp)),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Relative X/Y Pointer Surface
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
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
                    .fillMaxHeight()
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
internal fun TrackpadSurfaceBox(
    onMouseMove: (Float, Float) -> Unit,
    onMouseClick: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val bgTop = MaterialTheme.colorScheme.surfaceContainerHigh
    val bgBottom = MaterialTheme.colorScheme.surfaceContainer
    var touchPoint by remember { mutableStateOf<Offset?>(null) }

    Box(
        modifier = modifier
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
            },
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
            Icon(Icons.Rounded.Mouse, null, tint = primary.copy(alpha = 0.45f), modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(4.dp))
            Text("Drag • Tap = L • Hold = R", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun TrackpadScrollStrip(
    onMouseScroll: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var scrollAccum by remember { mutableFloatStateOf(0f) }
    Column(
        modifier = modifier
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
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = { onMouseScroll(2) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.KeyboardArrowUp, "Scroll up", tint = MaterialTheme.colorScheme.primary)
        }
        Icon(Icons.Rounded.UnfoldMore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        IconButton(onClick = { onMouseScroll(-2) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.KeyboardArrowDown, "Scroll down", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun TrackpadButtonsRow(
    onMouseClick: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SpringSurfaceButton(
            onClick = { onMouseClick(HidDescriptors.MOUSE_LEFT, 0) },
            modifier = Modifier.weight(1.3f).height(52.dp),
        ) { Text("Left", style = MaterialTheme.typography.titleSmall) }
        SpringSurfaceButton(
            onClick = { onMouseClick(HidDescriptors.MOUSE_MIDDLE, 1) },
            modifier = Modifier.weight(0.75f).height(52.dp),
        ) { Text("Mid", style = MaterialTheme.typography.titleSmall) }
        SpringSurfaceButton(
            onClick = { onMouseClick(HidDescriptors.MOUSE_RIGHT, 2) },
            modifier = Modifier.weight(1.3f).height(52.dp),
        ) { Text("Right", style = MaterialTheme.typography.titleSmall) }
    }
}

@Composable
internal fun KeyboardPanel(
    targetProfile: TargetProfile,
    stickyModifiers: Int,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
    fillHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val compactLandscape = fillHeight && maxHeight < 340.dp
        Column(
            modifier = Modifier.fillMaxWidth().then(if (fillHeight) Modifier.fillMaxHeight() else Modifier),
            verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 3.dp else 5.dp),
        ) {
            KeyboardModifiersStrip(
                targetProfile = targetProfile,
                stickyModifiers = stickyModifiers,
                onToggleModifier = onToggleModifier,
                onClearModifiers = onClearModifiers,
                onKeyCombo = onKeyCombo,
                singleRow = compactLandscape,
            )
            KeyboardDeck(
                onKeyCombo = onKeyCombo,
                fillHeight = fillHeight,
                modifier = if (fillHeight) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun KeyboardModifiersStrip(
    targetProfile: TargetProfile,
    stickyModifiers: Int,
    onToggleModifier: (Int) -> Unit,
    onClearModifiers: () -> Unit,
    onKeyCombo: (String, String, Int) -> Unit,
    singleRow: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val mainMod = if (targetProfile == TargetProfile.DESKTOP_MACOS)
        HidDescriptors.MOD_LGUI else HidDescriptors.MOD_LCTRL

    if (singleRow) {
        Row(
            modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyCap("Esc", Modifier.width(46.dp).height(34.dp), fontSize = 11.sp, compact = true) { onKeyCombo("Escape", "Escape", 0) }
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
                label = { Text(if (targetProfile == TargetProfile.DESKTOP_MACOS) "Opt" else "Alt") },
            )
            FilterChip(
                selected = (stickyModifiers and HidDescriptors.MOD_LGUI) != 0,
                onClick = { onToggleModifier(HidDescriptors.MOD_LGUI) },
                label = { Text(targetProfile.superKeyLabel) },
            )
            if (stickyModifiers != 0) {
                AssistChip(onClick = onClearModifiers, label = { Text("Clear") })
            }
            AssistChip(onClick = { onKeyCombo("KeyC", "c", mainMod) }, label = { Text("Copy") })
            AssistChip(onClick = { onKeyCombo("KeyV", "v", mainMod) }, label = { Text("Paste") })
            AssistChip(onClick = { onKeyCombo("KeyZ", "z", mainMod) }, label = { Text("Undo") })
            AssistChip(onClick = { onKeyCombo("KeyA", "a", mainMod) }, label = { Text("All") })
            AssistChip(onClick = { onKeyCombo("KeyF", "f", mainMod) }, label = { Text("Find") })
            AssistChip(onClick = { onKeyCombo("Tab", "Tab", HidDescriptors.MOD_LALT) }, label = { Text("Alt+Tab") })
            (1..12).forEach { n ->
                KeyCap("F$n", Modifier.width(42.dp).height(34.dp), fontSize = 11.sp, compact = true) { onKeyCombo("F$n", "F$n", 0) }
            }
        }
        return
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // OS-aware Sticky Modifiers + Quick Shortcuts combined tightly on 2 slim horizontal strips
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
            AssistChip(onClick = { onKeyCombo("KeyC", "c", mainMod) }, label = { Text("Copy") })
            AssistChip(onClick = { onKeyCombo("KeyV", "v", mainMod) }, label = { Text("Paste") })
            AssistChip(onClick = { onKeyCombo("KeyZ", "z", mainMod) }, label = { Text("Undo") })
            AssistChip(onClick = { onKeyCombo("KeyA", "a", mainMod) }, label = { Text("All") })
            AssistChip(onClick = { onKeyCombo("KeyF", "f", mainMod) }, label = { Text("Find") })
            AssistChip(
                onClick = { onKeyCombo("Tab", "Tab", HidDescriptors.MOD_LALT) },
                label = { Text("Alt+Tab") },
            )
        }

        // Function & Escape Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KeyCap("Esc", Modifier.width(52.dp)) { onKeyCombo("Escape", "Escape", 0) }
            (1..12).forEach { n ->
                KeyCap("F$n", Modifier.width(48.dp)) { onKeyCombo("F$n", "F$n", 0) }
            }
        }
    }
}

@Composable
internal fun KeyboardDeck(
    onKeyCombo: (String, String, Int) -> Unit,
    fillHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val rows = remember {
        listOf(
            "1234567890",
            "QWERTYUIOP",
            "ASDFGHJKL",
            "ZXCVBNM",
        )
    }

    BoxWithConstraints(modifier = modifier) {
        val tightWidth = maxWidth < 430.dp
        val tightHeight = fillHeight && maxHeight < 280.dp
        val rowSpacing = when {
            tightHeight -> 2.dp
            tightWidth -> 3.dp
            else -> 4.dp
        }
        val keySpacing = if (tightWidth) 2.dp else 4.dp
        val perRowHeight = if (fillHeight && maxHeight > 0.dp) {
            ((maxHeight - rowSpacing * 5) / 6f).coerceIn(28.dp, 60.dp)
        } else {
            48.dp
        }
        val compactKeys = tightWidth || tightHeight || perRowHeight < 46.dp
        val keyFontSize = when {
            perRowHeight < 34.dp -> 11.sp
            tightWidth || perRowHeight < 44.dp -> 12.sp
            else -> 14.sp
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            rows.forEachIndexed { rowIndex, rowChars ->
                val flankWeight = when (rowIndex) {
                    2 -> 0.5f // Center 9-key ASDFGHJKL cleanly with 10-key rows
                    3 -> 1.5f // Center 7-key ZXCVBNM cleanly with 10-key rows
                    else -> 0f
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(perRowHeight),
                    horizontalArrangement = Arrangement.spacedBy(keySpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (flankWeight > 0f) {
                        Spacer(modifier = Modifier.weight(flankWeight))
                    }
                    rowChars.forEach { ch ->
                        val code = if (ch.isDigit()) "Digit$ch" else "Key$ch"
                        KeyCap(
                            label = ch.toString(),
                            fontSize = keyFontSize,
                            compact = compactKeys,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("kb_key_${ch.lowercase()}"),
                        ) {
                            onKeyCombo(code, ch.lowercase(), 0)
                        }
                    }
                    if (flankWeight > 0f) {
                        Spacer(modifier = Modifier.weight(flankWeight))
                    }
                }
            }

            // Bottom Tab / Space / Backspace / Enter row
            Row(
                modifier = Modifier.fillMaxWidth().height(perRowHeight),
                horizontalArrangement = Arrangement.spacedBy(keySpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyCap(
                    label = "Tab",
                    fontSize = keyFontSize,
                    compact = compactKeys,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { onKeyCombo("Tab", "Tab", 0) }
                SpringSurfaceButton(
                    onClick = { onKeyCombo("Space", " ", 0) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.weight(2.2f).fillMaxHeight(),
                    testTag = "kb_space",
                ) {
                    Icon(Icons.Rounded.SpaceBar, "Space", modifier = Modifier.size(20.dp))
                }
                SpringSurfaceButton(
                    onClick = { onKeyCombo("Backspace", "Backspace", 0) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.weight(1.1f).fillMaxHeight(),
                    testTag = "kb_backspace",
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Backspace, "Backspace", Modifier.size(18.dp))
                }
                SpringSurfaceButton(
                    onClick = { onKeyCombo("Enter", "Enter", 0) },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.weight(1.2f).fillMaxHeight(),
                    testTag = "kb_enter",
                ) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, "Enter", Modifier.size(18.dp))
                }
            }

            // Arrow row
            Row(
                modifier = Modifier.fillMaxWidth().height(perRowHeight),
                horizontalArrangement = Arrangement.spacedBy(keySpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyCap("←", fontSize = keyFontSize, compact = compactKeys, modifier = Modifier.weight(1f).fillMaxHeight()) { onKeyCombo("ArrowLeft", "ArrowLeft", 0) }
                KeyCap("↑", fontSize = keyFontSize, compact = compactKeys, modifier = Modifier.weight(1f).fillMaxHeight()) { onKeyCombo("ArrowUp", "ArrowUp", 0) }
                KeyCap("↓", fontSize = keyFontSize, compact = compactKeys, modifier = Modifier.weight(1f).fillMaxHeight()) { onKeyCombo("ArrowDown", "ArrowDown", 0) }
                KeyCap("→", fontSize = keyFontSize, compact = compactKeys, modifier = Modifier.weight(1f).fillMaxHeight()) { onKeyCombo("ArrowRight", "ArrowRight", 0) }
            }
        }
    }
}

@Composable
private fun KeyCap(
    label: String,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    SpringSurfaceButton(
        onClick = onClick,
        shape = RoundedCornerShape(if (compact) 8.dp else 11.dp),
        contentPadding = PaddingValues(horizontal = 1.dp, vertical = 0.dp),
        enforceMinTouchTarget = false,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = fontSize,
                fontWeight = FontWeight.SemiBold,
                lineHeight = fontSize,
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}
