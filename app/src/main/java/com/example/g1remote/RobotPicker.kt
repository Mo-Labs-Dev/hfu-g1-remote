package com.example.g1remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// same palette as the operator screen (app colours unchanged)
private val PickGreen = Color(0xFF087B39)
private val PickMint = Color(0xFFE7F5EC)
private val PickDark = Color(0xFF172820)
private val PickMuted = Color(0xFF64756B)
private val PickBorder = Color(0xFFDCE7DF)
private val PickRed = Color(0xFFB3261E)

private const val HOLD_PERIOD_MS = 300L

/**
 * Robot picker (operator screen): all robots from G1 Studio -> Robots, choose the active one (PIN),
 * and drive robots other than G1 (Unitree A1, Simulated robot) with hold-to-move buttons and postures.
 * Buttons appear only for what the active robot can do (capabilities from Studio).
 * G1 itself keeps its own joystick below (teleop server, one operator at a time).
 */
@Composable
fun RobotPickerCard() {
    val scope = rememberCoroutineScope()
    var robots by remember { mutableStateOf<List<G1RobotsApi.Robot>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }               // kept only while this screen is open
    var askActivate by remember { mutableStateOf<G1RobotsApi.Robot?>(null) }
    var dialogPin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    suspend fun refresh() {
        try {
            robots = G1RobotsApi.list()
            loadError = null
        } catch (e: Exception) {
            loadError = "G1 Studio not reachable (${e.message ?: "offline"})"
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            refresh()
            delay(3000L)
        }
    }

    val active = robots.firstOrNull { it.active }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Robots", fontWeight = FontWeight.Bold, color = PickDark, fontSize = 16.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Only the active robot can move",
                    color = PickMuted, fontSize = 11.sp, modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { scope.launch { G1RobotsApi.stopAll(); info = "STOP ALL sent" } },
                    colors = ButtonDefaults.buttonColors(containerColor = PickRed),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("STOP ALL", fontWeight = FontWeight.Bold)
                }
            }

            loadError?.let { Text(it, color = PickRed, fontSize = 12.sp) }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                robots.forEach { r ->
                    RobotChip(r) {
                        if (!r.active) {
                            dialogPin = pin
                            askActivate = r
                        }
                    }
                }
            }

            if (active != null && active.type != "g1") {
                ActiveRobotControls(
                    robot = active,
                    pin = pin,
                    onPin = { pin = it },
                    onInfo = { info = it }
                )
            } else if (active != null) {
                Text(
                    "G1 is active - use the G1 joystick below.",
                    color = PickMuted, fontSize = 12.sp
                )
            }

            info?.let { Text(it, color = PickMuted, fontSize = 12.sp) }
        }
    }

    askActivate?.let { r ->
        AlertDialog(
            onDismissRequest = { askActivate = null },
            title = { Text("Make ${r.name} the active robot?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "The robot that is active now is stopped first. Only the active robot can be moved " +
                            "from Studio and this app.",
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = dialogPin,
                        onValueChange = { v -> dialogPin = v.filter { it.isDigit() }.take(8) },
                        singleLine = true,
                        label = { Text("PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = dialogPin.length >= 4 && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = PickGreen),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                G1RobotsApi.activate(r.id, dialogPin)
                                pin = dialogPin
                                info = "${r.name} is now the active robot"
                                askActivate = null
                                refresh()
                            } catch (e: Exception) {
                                info = e.message ?: "could not activate"
                                if ((e.message ?: "").contains("PIN", true)) dialogPin = ""
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text(if (busy) "..." else "Activate") }
            },
            dismissButton = { OutlinedButton(onClick = { askActivate = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun RobotChip(r: G1RobotsApi.Robot, onClick: () -> Unit) {
    Surface(
        color = if (r.active) PickMint else Color.White,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (r.active) 2.dp else 1.dp, if (r.active) PickGreen else PickBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(r.icon, fontSize = 22.sp)
            Spacer(Modifier.width(8.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, fontWeight = FontWeight.Bold, color = PickDark, fontSize = 13.sp)
                    if (r.active) {
                        Spacer(Modifier.width(6.dp))
                        Surface(color = PickGreen, shape = RoundedCornerShape(4.dp)) {
                            Text("ACTIVE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).background(if (r.online) PickGreen else Color(0xFFB0B8BE), CircleShape)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        buildString {
                            append(if (r.online) "online" else "offline")
                            r.battery?.let { append(" · ${it.toInt()} %") }
                            r.mode?.let { append(" · $it") }
                        },
                        color = PickMuted, fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveRobotControls(
    robot: G1RobotsApi.Robot,
    pin: String,
    onPin: (String) -> Unit,
    onInfo: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    Surface(color = Color(0xFFF7F9F8), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Control: ${robot.icon} ${robot.name}", fontWeight = FontWeight.Bold, color = PickDark,
                    modifier = Modifier.weight(1f))
                if (pin.length < 4) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { v -> onPin(v.filter { it.isDigit() }.take(8)) },
                        singleLine = true,
                        label = { Text("PIN") },
                        modifier = Modifier.width(120.dp),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { scope.launch { G1RobotsApi.stop(robot.id) } },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PickRed)
                ) { Text("Stop") }
            }
            if (!robot.online) {
                Text("${robot.name} is offline: ${robot.message}", color = PickRed, fontSize = 12.sp)
            }

            if (robot.can("move")) {
                Text("Walk – hold a button (stops by itself when you let go)", color = PickMuted, fontSize = 11.sp)
                val ok = pin.length >= 4 && robot.online
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HoldPad("↺", 0.0, 0.0, 0.6, robot, pin, ok, onInfo, Modifier.weight(1f))
                    HoldPad("↑", 0.3, 0.0, 0.0, robot, pin, ok, onInfo, Modifier.weight(1f))
                    HoldPad("↻", 0.0, 0.0, -0.6, robot, pin, ok, onInfo, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (robot.can("strafe")) HoldPad("←", 0.0, 0.2, 0.0, robot, pin, ok, onInfo, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                    HoldPad("↓", -0.2, 0.0, 0.0, robot, pin, ok, onInfo, Modifier.weight(1f))
                    if (robot.can("strafe")) HoldPad("→", 0.0, -0.2, 0.0, robot, pin, ok, onInfo, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
            }

            if (robot.can("posture")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("stand" to "Stand", "sit" to "Sit", "lie" to "Lie").forEach { (key, label) ->
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    try {
                                        G1RobotsApi.posture(robot.id, pin, key)
                                        onInfo("${robot.name}: $label")
                                    } catch (e: Exception) {
                                        onInfo(e.message ?: "refused")
                                    }
                                }
                            },
                            enabled = pin.length >= 4 && robot.online,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    }
                }
            }
        }
    }
}

/** Sends the move every 300 ms while pressed, zero on release (the robot also stops by itself). */
@Composable
private fun HoldPad(
    label: String, vx: Double, vy: Double, wz: Double,
    robot: G1RobotsApi.Robot, pin: String, enabled: Boolean,
    onInfo: (String) -> Unit, modifier: Modifier
) {
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    Surface(
        color = when {
            !enabled -> Color(0xFFE6E9E7)
            pressed -> PickGreen
            else -> Color.White
        },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, PickBorder),
        modifier = modifier
            .height(56.dp)
            .pointerInput(enabled, robot.id, pin) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    pressed = true
                    val job: Job = scope.launch {
                        while (isActive) {
                            try {
                                G1RobotsApi.move(robot.id, pin, vx, vy, wz)
                            } catch (e: Exception) {
                                onInfo(e.message ?: "move refused")
                                break
                            }
                            delay(HOLD_PERIOD_MS)
                        }
                    }
                    tryAwaitRelease()
                    pressed = false
                    job.cancel()
                    scope.launch { runCatching { G1RobotsApi.move(robot.id, pin, 0.0, 0.0, 0.0) } }
                })
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                color = if (pressed) Color.White else PickDark)
        }
    }
}
