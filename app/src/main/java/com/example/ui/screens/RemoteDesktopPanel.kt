package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.protocol.RfbProtocol
import com.example.transport.RfbClientTransport
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure AMOLED black live Remote Desktop viewer & touch/pointer/keyboard surface
 * backed by RFC 6143 (RFB 3.8 / VNC).
 */
@Composable
fun RemoteDesktopPanel(
    status: RfbClientTransport.RfbStatus,
    frame: RfbClientTransport.RfbFrame?,
    defaultHost: String,
    onViewerActiveChange: (Boolean) -> Unit,
    onConnect: (host: String, port: Int, password: String) -> Unit,
    onDisconnect: () -> Unit,
    onRequestRefresh: () -> Unit,
    onPointerAbsolute: (x: Int, y: Int) -> Unit,
    onPointerClick: (w3cButton: Int) -> Unit,
    onSendText: (String) -> Unit,
    onKeyCombo: (code: String, key: String, mods: Int) -> Unit,
    onOpenConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(Unit) {
        onViewerActiveChange(true)
        onDispose { onViewerActiveChange(false) }
    }

    val accent = MaterialTheme.colorScheme.primary
    var showTextBar by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    var hostInput by remember(defaultHost) { mutableStateOf(defaultHost) }
    var portInput by remember { mutableStateOf(RfbProtocol.DEFAULT_PORT.toString()) }
    var passInput by remember { mutableStateOf("") }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when (status) {
            is RfbClientTransport.RfbStatus.Connected -> {
                val fbW = frame?.width ?: status.width.coerceAtLeast(1)
                val fbH = frame?.height ?: status.height.coerceAtLeast(1)

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                ) {
                    val density = LocalDensity.current
                    val viewW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                    val viewH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                    val baseScale = min(viewW / fbW.toFloat(), viewH / fbH.toFloat())
                    val drawScale = baseScale * zoom
                    val drawnW = fbW * drawScale
                    val drawnH = fbH * drawScale
                    val originX = (viewW - drawnW) / 2f + panX
                    val originY = (viewH - drawnH) / 2f + panY

                    fun mapToRemote(offset: Offset): Pair<Int, Int> {
                        val rx = ((offset.x - originX) / drawScale).roundToInt().coerceIn(0, fbW - 1)
                        val ry = ((offset.y - originY) / drawScale).roundToInt().coerceIn(0, fbH - 1)
                        return rx to ry
                    }

                    val imageBitmap = remember(frame?.version) { frame?.bitmap?.asImageBitmap() }

                    val latestBaseScale by rememberUpdatedState(baseScale)
                    val latestViewW by rememberUpdatedState(viewW)
                    val latestViewH by rememberUpdatedState(viewH)
                    val latestMapToRemote by rememberUpdatedState(::mapToRemote)
                    val latestOnPointerAbsolute by rememberUpdatedState(onPointerAbsolute)
                    val latestOnPointerClick by rememberUpdatedState(onPointerClick)

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(fbW, fbH) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    val nextZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                                    zoom = nextZoom
                                    if (nextZoom <= 1.02f) {
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        val maxPanX = (fbW * latestBaseScale * nextZoom - latestViewW).coerceAtLeast(0f) / 2f + 120f
                                        val maxPanY = (fbH * latestBaseScale * nextZoom - latestViewH).coerceAtLeast(0f) / 2f + 120f
                                        panX = (panX + pan.x).coerceIn(-maxPanX, maxPanX)
                                        panY = (panY + pan.y).coerceIn(-maxPanY, maxPanY)
                                    }
                                }
                            }
                            .pointerInput(fbW, fbH) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        val (rx, ry) = latestMapToRemote(pos)
                                        latestOnPointerAbsolute(rx, ry)
                                        latestOnPointerClick(0)
                                    },
                                    onDoubleTap = { pos ->
                                        val (rx, ry) = latestMapToRemote(pos)
                                        latestOnPointerAbsolute(rx, ry)
                                        latestOnPointerClick(0)
                                        latestOnPointerClick(0)
                                    },
                                    onLongPress = { pos ->
                                        val (rx, ry) = latestMapToRemote(pos)
                                        latestOnPointerAbsolute(rx, ry)
                                        latestOnPointerClick(2)
                                    },
                                )
                            }
                            .testTag("remote_desktop_canvas"),
                    ) {
                        if (imageBitmap != null) {
                            drawImage(
                                image = imageBitmap,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(imageBitmap.width, imageBitmap.height),
                                dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt()),
                                dstSize = IntSize(drawnW.roundToInt().coerceAtLeast(1), drawnH.roundToInt().coerceAtLeast(1)),
                            )
                        }
                    }

                    if (imageBitmap == null) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(color = accent, modifier = Modifier.size(30.dp))
                            Text(
                                text = "Waiting for screen frame…",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                            OutlinedButton(onClick = onRequestRefresh) {
                                Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Refresh")
                            }
                        }
                    }

                    // Minimal floating bottom control pill (stays out of the way)
                    Surface(
                        shape = CircleShape,
                        color = Color(0xCC0A0A0A),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 4.dp),
                        ) {
                            IconButton(
                                onClick = { showTextBar = !showTextBar },
                                modifier = Modifier.testTag("rd_toggle_keyboard"),
                            ) {
                                Icon(
                                    Icons.Rounded.Keyboard,
                                    contentDescription = "Type text",
                                    tint = if (showTextBar) accent else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (zoom > 1.05f) {
                                IconButton(
                                    onClick = {
                                        zoom = 1f
                                        panX = 0f
                                        panY = 0f
                                    },
                                ) {
                                    Icon(Icons.Rounded.ZoomOutMap, "Reset zoom", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                            }
                            IconButton(onClick = onRequestRefresh) {
                                Icon(Icons.Rounded.Refresh, "Refresh screen", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = onDisconnect) {
                                Icon(Icons.Rounded.LinkOff, "Disconnect desktop", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showTextBar,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .imePadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = 68.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xF00E0E0E),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    value = typedText,
                                    onValueChange = { typedText = it },
                                    placeholder = { Text("Type to desktop…") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            if (typedText.isNotEmpty()) {
                                                onSendText(typedText)
                                                typedText = ""
                                            }
                                            onKeyCombo("Enter", "Enter", 0)
                                        },
                                    ),
                                    modifier = Modifier.weight(1f).testTag("rd_text_input"),
                                )
                                IconButton(
                                    onClick = {
                                        if (typedText.isNotEmpty()) {
                                            onSendText(typedText)
                                            typedText = ""
                                        }
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, "Send text", tint = accent)
                                }
                                IconButton(onClick = { showTextBar = false }) {
                                    Icon(Icons.Rounded.Close, "Hide text bar", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            is RfbClientTransport.RfbStatus.Connecting -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = accent)
                    Text(
                        text = "Connecting to ${status.host}:${status.port}…",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                    )
                    OutlinedButton(onClick = onDisconnect) {
                        Text("Cancel")
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.DesktopWindows,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = "Remote Desktop",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                    )
                    if (status is RfbClientTransport.RfbStatus.Error) {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = { Text("Address") },
                            placeholder = { Text("192.168.1.42") },
                            singleLine = true,
                            modifier = Modifier.weight(1.7f).testTag("rd_host_input"),
                        )
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f).testTag("rd_port_input"),
                        )
                    }
                    OutlinedTextField(
                        value = passInput,
                        onValueChange = { passInput = it },
                        label = { Text("Password (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("rd_password_input"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                val pwd = passInput
                                onConnect(hostInput, portInput.toIntOrNull() ?: RfbProtocol.DEFAULT_PORT, pwd)
                            },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("rd_connect_button"),
                        ) {
                            Text("Connect")
                        }
                        OutlinedButton(
                            onClick = onOpenConnect,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("All Links")
                        }
                    }
                }
            }
        }
    }
}
