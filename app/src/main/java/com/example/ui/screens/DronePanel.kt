package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlightLand
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.example.model.DroneState
import com.example.transport.MavlinkTransport
import com.example.ui.components.SpringSurfaceButton
import kotlin.math.hypot

/**
 * Zero-scroll MAVLink v2 Drone Controller (Mode 2: Left = Throttle/Yaw, Right = Pitch/Roll).
 */
@Composable
fun DroneControllerPanel(
    state: DroneState,
    mavlinkStatus: MavlinkTransport.Status,
    defaultHost: String,
    defaultPort: Int,
    onConnect: (String, Int) -> Unit,
    onDisconnect: () -> Unit,
    onUpdateDrone: ((DroneState) -> DroneState) -> Unit,
    onSetArmed: (Boolean) -> Unit,
    onTakeoff: () -> Unit,
    onLand: () -> Unit,
    onRtl: () -> Unit,
) {
    var hostDraft by remember(defaultHost) { mutableStateOf(defaultHost) }
    var portDraft by remember(defaultPort) { mutableStateOf(defaultPort.toString()) }
    val isActive = mavlinkStatus is MavlinkTransport.Status.Active

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp
        val needScroll = maxHeight < 340.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (needScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .widthIn(max = 880.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Compact MAVLink v2 link row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = hostDraft,
                    onValueChange = { hostDraft = it },
                    label = { Text("IP") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1.4f).testTag("drone_host_input"),
                )
                OutlinedTextField(
                    value = portDraft,
                    onValueChange = { portDraft = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(0.75f).testTag("drone_port_input"),
                )
                if (isActive) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.height(52.dp).testTag("drone_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, "Disconnect", Modifier.size(18.dp))
                    }
                } else {
                    Button(
                        onClick = { onConnect(hostDraft, portDraft.toIntOrNull() ?: 14550) },
                        modifier = Modifier.height(52.dp).testTag("drone_connect_button"),
                    ) {
                        Text("Link", maxLines = 1)
                    }
                }
            }

            // Flight command strip
            DroneActionBar(
                armed = state.armed,
                onToggleArm = { onSetArmed(!state.armed) },
                onTakeoff = onTakeoff,
                onLand = onLand,
                onRtl = onRtl,
            )

            // Main dual-stick flight arena (Mode 2)
            BoxWithConstraints(
                modifier = if (needScroll) Modifier.fillMaxWidth().height(160.dp)
                else Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val stickSize = min(
                    maxWidth * (if (compact) 0.44f else 0.36f),
                    maxHeight * 0.85f,
                ).coerceIn(88.dp, 210.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DroneStick(
                        label = "THR ${(state.throttle * 100).toInt()}%",
                        x = state.yaw,
                        y = 1f - state.throttle * 2f,
                        stickyY = true,
                        onMove = { yaw, y ->
                            val thr = ((1f - y) / 2f).coerceIn(0f, 1f)
                            onUpdateDrone { it.copy(throttle = thr, yaw = yaw) }
                        },
                        modifier = Modifier.size(stickSize).testTag("drone_left_stick"),
                    )
                    DroneStick(
                        label = "PITCH / ROLL",
                        x = state.roll,
                        y = -state.pitch,
                        stickyY = false,
                        onMove = { roll, y ->
                            onUpdateDrone { it.copy(pitch = -y, roll = roll) }
                        },
                        modifier = Modifier.size(stickSize).testTag("drone_right_stick"),
                    )
                }
            }

            // Minimal telemetry readout line
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    text = "Throttle ${(state.throttle * 100).toInt()}%  •  Yaw ${"%.2f".format(state.yaw)}  •  Pitch ${"%.2f".format(state.pitch)}  •  Roll ${"%.2f".format(state.roll)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
fun DroneActionBar(
    armed: Boolean,
    onToggleArm: () -> Unit,
    onTakeoff: () -> Unit,
    onLand: () -> Unit,
    onRtl: () -> Unit,
    darkOled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bg = if (darkOled) Color(0xFF141414) else MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onToggleArm,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (armed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                contentColor = if (armed) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            ),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.weight(1.15f).height(48.dp).testTag("drone_arm_button"),
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                if (armed) "DISARM" else "ARM",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SpringSurfaceButton(
            onClick = onTakeoff,
            containerColor = bg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(48.dp),
            testTag = "drone_takeoff_button",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(Icons.Rounded.FlightTakeoff, "Takeoff", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Takeoff", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SpringSurfaceButton(
            onClick = onLand,
            containerColor = bg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(0.9f).height(48.dp),
            testTag = "drone_land_button",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(Icons.Rounded.FlightLand, "Land", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Land", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SpringSurfaceButton(
            onClick = onRtl,
            containerColor = bg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(0.85f).height(48.dp),
            testTag = "drone_rtl_button",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(Icons.Rounded.Home, "Return Home", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Home", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun DroneStick(
    label: String,
    x: Float,
    y: Float,
    stickyY: Boolean,
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    darkOled: Boolean = false,
) {
    val primary = MaterialTheme.colorScheme.primary
    val baseColor = if (darkOled) Color(0xFF0E0E0E) else MaterialTheme.colorScheme.surfaceContainerHigh
    val outline = if (darkOled) Color.White.copy(alpha = 0.24f) else MaterialTheme.colorScheme.outlineVariant
    var dragging by remember { mutableStateOf(false) }
    val latestOnMove by rememberUpdatedState(onMove)
    val latestY by rememberUpdatedState(y)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(stickyY) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    val radius = size.width / 2f
                    val center = Offset(radius, size.height / 2f)
                    val maxTravel = radius * 0.65f
                    var lastY = latestY

                    fun update(pos: Offset) {
                        val dx = pos.x - center.x
                        val dy = pos.y - center.y
                        val dist = hypot(dx, dy).coerceAtLeast(0.001f)
                        val clamped = dist.coerceAtMost(maxTravel)
                        val nx = (dx / dist) * (clamped / maxTravel)
                        val ny = (dy / dist) * (clamped / maxTravel)
                        lastY = ny
                        latestOnMove(nx, ny)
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
                    if (stickyY) {
                        latestOnMove(0f, lastY) // Keep throttle where released, re-center yaw
                    } else {
                        latestOnMove(0f, 0f)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(color = baseColor, radius = r)
            drawCircle(color = if (dragging) primary else outline, radius = r - 2.dp.toPx(), style = Stroke(width = 2.dp.toPx()))
            // Crosshair guides
            drawLine(outline.copy(alpha = 0.4f), Offset(r, 8.dp.toPx()), Offset(r, size.height - 8.dp.toPx()), 1.dp.toPx())
            drawLine(outline.copy(alpha = 0.4f), Offset(8.dp.toPx(), r), Offset(size.width - 8.dp.toPx(), r), 1.dp.toPx())
            val knobCenter = Offset(
                x = center.x + x.coerceIn(-1f, 1f) * (r * 0.56f),
                y = center.y + y.coerceIn(-1f, 1f) * (r * 0.56f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.85f), primary.copy(alpha = 0.25f)),
                    center = knobCenter,
                    radius = r * 0.42f,
                ),
                radius = r * 0.36f,
                center = knobCenter,
            )
            drawCircle(color = if (dragging) Color.White else primary, radius = r * 0.14f, center = knobCenter)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (darkOled) Color.White.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        )
    }
}
