package com.example.g1remote

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// app colours (unchanged)
private val AGreen = Color(0xFF087B39)
private val AMint = Color(0xFFE7F5EC)
private val ADark = Color(0xFF172820)
private val AMuted = Color(0xFF64756B)
private val ARed = Color(0xFFB3261E)

private const val REPEAT_MS = 150L        // hold-to-move: one small step / keep-alive every 150 ms
private const val HAND_STEP_M = 0.01      // 1 cm per step (robot limits speed again)
private const val WRIST_STEP_DEG = 3.0

/** Robot arm control (pick_service, port 8005). Every call except stop needs the joystick token. */
object G1ArmApi {
    data class Pose(val name: String, val title: String, val builtin: Boolean)
    data class Status(
        val active: Boolean, val phase: String, val note: String, val result: String,
        val poses: List<Pose>, val handCm: Map<String, List<Double>>, val carrying: Boolean = false
    )

    private fun call(path: String, body: JSONObject? = null): Pair<Int, JSONObject> {
        val c = URL("${G1Host.url(8005)}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = if (body != null) "POST" else "GET"
            c.connectTimeout = 3000
            c.readTimeout = 5000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.readBytes()?.let { String(it) } ?: "{}"
            return code to runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        } finally {
            c.disconnect()
        }
    }

    private fun parse(js: JSONObject): Status {
        val poses = mutableListOf<Pose>()
        val arr = js.optJSONArray("poses") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.getJSONObject(i)
            poses.add(Pose(p.optString("name"), p.optString("title"), p.optBoolean("builtin")))
        }
        val hands = mutableMapOf<String, List<Double>>()
        js.optJSONObject("arms")?.let { arms ->
            for (side in listOf("left", "right")) {
                arms.optJSONObject(side)?.optJSONArray("hand_cm")?.let { a ->
                    hands[side] = (0 until a.length()).map { a.optDouble(it) }
                }
            }
        }
        return Status(js.optBoolean("active"), js.optString("phase", "idle"), js.optString("note"),
            js.optString("result"), poses, hands, js.optBoolean("carrying"))
    }

    suspend fun status(): Status? = withContext(Dispatchers.IO) {
        runCatching { call("/api/arm/status").let { (code, js) -> if (code == 200) parse(js) else null } }.getOrNull()
    }

    /** Returns null when ok, else the robot's reason. */
    suspend fun post(path: String, token: String?, extra: JSONObject = JSONObject()): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                extra.put("token", token ?: "")
                val (code, js) = call("/api/arm/$path", extra)
                if (code == 200) null else js.optString("detail", "HTTP $code")
            }.getOrElse { "Arm service not reachable (${it.message})" }
        }

    suspend fun stop() {
        withContext(Dispatchers.IO) { runCatching { call("/api/arm/stop", JSONObject()) } }
    }
}

/**
 * Hold-to-move button: [onDown] once when the finger touches, [onRepeat] every REPEAT_MS while it
 * stays, nothing after release (the robot stops by itself without keep-alives).
 */
@Composable
private fun HoldButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    color: Color = AGreen,
    onDown: suspend () -> Unit = {},
    onRepeat: suspend () -> Unit
) {
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onDown)
    val repeatNow by rememberUpdatedState(onRepeat)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    !enabled -> Color(0xFFE3E7E5)
                    pressed -> color
                    else -> AMint
                }
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    val job: Job = scope.launch(Dispatchers.IO) {
                        down()
                        while (isActive) {
                            repeatNow()
                            delay(REPEAT_MS)
                        }
                    }
                    waitForUpOrCancellation()
                    job.cancel()
                    pressed = false
                }
            }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            color = when {
                !enabled -> AMuted
                pressed -> Color.White
                else -> ADark
            }
        )
    }
}

/**
 * "Arms" card in the operator screen. Only usable after the joystick is unlocked with the PIN.
 * While the arms are taken, [onActiveChange] tells the screen to switch the walking sticks off
 * (one motion owner).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArmControlCard(
    token: String?, unlocked: Boolean, onActiveChange: (Boolean) -> Unit,
    onCarryChange: (Boolean) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<G1ArmApi.Status?>(null) }
    var side by remember { mutableStateOf("right") }
    var error by remember { mutableStateOf<String?>(null) }
    var saveName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val active = st?.active == true
    val ready = active && st?.phase == "active"
    val carrying = active && st?.carrying == true
    val onActive by rememberUpdatedState(onActiveChange)
    val onCarry by rememberUpdatedState(onCarryChange)
    val carryingNow by rememberUpdatedState(carrying)

    LaunchedEffect(Unit) {
        while (isActive) {
            st = G1ArmApi.status()
            val c = st?.active == true && st?.carrying == true
            onActive(st?.active == true && !c)        // carrying: walking sticks stay on (slow)
            onCarry(c)
            delay(if (st?.active == true) 400L else 1500L)
        }
    }
    // leaving the screen: arms home - but never drop a box that G1 is carrying
    DisposableEffect(Unit) {
        onDispose { if (!carryingNow) CoroutineScope(Dispatchers.IO).launch { G1ArmApi.stop() } }
    }

    fun report(r: String?) {
        if (r != null) error = r
    }

    Surface(color = Color.White, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🦾", fontSize = 28.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Arms", fontWeight = FontWeight.Bold, color = ADark, fontSize = 16.sp)
                    Text(
                        when {
                            st == null -> "Arm service not reachable (pick service, port 8005)"
                            !unlocked -> "Unlock with the PIN to move the arms."
                            !active -> "Arms free. G1 must stand still in walking mode."
                            st?.phase == "ramp_in" -> "Taking the arms..."
                            carrying -> "Carrying – G1 holds the box. Walk slowly with the sticks. Stop, then 'Put down'."
                            st?.phase == "active" -> "Hold a button to move – let go and the arms stop."
                            else -> "Arms going home..."
                        } + (st?.note?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        color = AMuted, fontSize = 13.sp
                    )
                }
                if (!active) {
                    Button(
                        onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                report(G1ArmApi.post("start", token))
                                st = G1ArmApi.status()
                                busy = false
                            }
                        },
                        enabled = unlocked && st != null && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = AGreen)
                    ) { Text("Take arms") }
                } else {
                    Button(
                        onClick = { scope.launch { report(G1ArmApi.post("home", token)) } },
                        enabled = !carrying,                 // put the box down first
                        colors = ButtonDefaults.buttonColors(containerColor = ARed)
                    ) { Text("Arms home") }
                }
            }

            error?.let {
                Text(it, color = ARed, fontSize = 12.sp)
            }

            if (active) {
                // ---------------- carry: hold a box and walk ----------------
                Surface(color = AMint, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (carrying) "📦 Carrying" else "📦 Carry a box", fontWeight = FontWeight.Bold,
                                color = ADark, fontSize = 14.sp)
                            Text(
                                if (carrying) "Arms hold the box while G1 walks (slow). Stop walking before 'Put down'."
                                else "1. 'Hold a box' pose  2. move both hands until they touch the box  3. Carry",
                                color = AMuted, fontSize = 12.sp
                            )
                        }
                        if (!carrying) {
                            Button(
                                onClick = {
                                    error = null
                                    scope.launch {
                                        report(G1ArmApi.post("carry", token, JSONObject().put("squeeze_cm", 1.5)))
                                        st = G1ArmApi.status()
                                    }
                                },
                                enabled = ready,
                                colors = ButtonDefaults.buttonColors(containerColor = AGreen)
                            ) { Text("Carry") }
                        } else {
                            Button(
                                onClick = {
                                    error = null
                                    scope.launch {
                                        report(G1ArmApi.post("putdown", token))
                                        st = G1ArmApi.status()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AGreen)
                            ) { Text("Put down") }
                        }
                    }
                }

                // ---------------- poses ----------------
                Text("Poses (hold until G1 is there)", fontWeight = FontWeight.SemiBold, color = ADark, fontSize = 13.sp)
                val poses = st?.poses.orEmpty()
                poses.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { p ->
                            HoldButton(
                                label = p.title,
                                enabled = ready && !carrying,
                                modifier = Modifier.weight(1f),
                                onDown = {
                                    val r = G1ArmApi.post("pose", token, JSONObject().put("name", p.name))
                                    if (r != null) error = r
                                },
                                onRepeat = { G1ArmApi.post("keepalive", token) }
                            )
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // ---------------- fine control ----------------
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Move hand:", fontWeight = FontWeight.SemiBold, color = ADark, fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    listOf("left" to "Left", "right" to "Right").forEach { (key, title) ->
                        FilterChip(
                            selected = side == key, onClick = { side = key },
                            label = { Text(title) }, modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    st?.handCm?.get(side)?.let { h ->
                        if (h.size == 3) Text(
                            "hand: %.0f cm front · %.0f cm side · %.0f cm high".format(h[0], h[1], h[2]),
                            color = AMuted, fontSize = 11.sp
                        )
                    }
                }

                fun handStep(dx: Double, dy: Double, dz: Double): suspend () -> Unit = {
                    val r = G1ArmApi.post(
                        "hand", token,
                        JSONObject().put("side", side).put("dx", dx).put("dy", dy).put("dz", dz)
                    )
                    if (r != null) error = r
                }

                fun wristStep(joint: String, deg: Double): suspend () -> Unit = {
                    val r = G1ArmApi.post(
                        "joint", token,
                        JSONObject().put("side", side).put("joint", joint).put("delta_deg", deg)
                    )
                    if (r != null) error = r
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    // forward / back / left / right pad
                    Column(Modifier.weight(1.4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Spacer(Modifier.weight(1f))
                            HoldButton("▲ forward", ready && !carrying, Modifier.weight(1f), onRepeat = handStep(HAND_STEP_M, 0.0, 0.0))
                            Spacer(Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HoldButton("◀ left", ready && !carrying, Modifier.weight(1f), onRepeat = handStep(0.0, HAND_STEP_M, 0.0))
                            HoldButton("▼ back", ready && !carrying, Modifier.weight(1f), onRepeat = handStep(-HAND_STEP_M, 0.0, 0.0))
                            HoldButton("right ▶", ready && !carrying, Modifier.weight(1f), onRepeat = handStep(0.0, -HAND_STEP_M, 0.0))
                        }
                    }
                    // up / down
                    Column(Modifier.weight(0.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HoldButton("up", ready && !carrying, Modifier.fillMaxWidth(), onRepeat = handStep(0.0, 0.0, HAND_STEP_M))
                        HoldButton("down", ready && !carrying, Modifier.fillMaxWidth(), onRepeat = handStep(0.0, 0.0, -HAND_STEP_M))
                    }
                    // wrist
                    Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HoldButton("⟲ turn", ready && !carrying, Modifier.weight(1f), onRepeat = wristStep("wrist_roll", WRIST_STEP_DEG))
                            HoldButton("turn ⟳", ready && !carrying, Modifier.weight(1f), onRepeat = wristStep("wrist_roll", -WRIST_STEP_DEG))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HoldButton("tilt up", ready && !carrying, Modifier.weight(1f), onRepeat = wristStep("wrist_pitch", -WRIST_STEP_DEG))
                            HoldButton("tilt down", ready && !carrying, Modifier.weight(1f), onRepeat = wristStep("wrist_pitch", WRIST_STEP_DEG))
                        }
                    }
                }

                // ---------------- save ----------------
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = saveName, onValueChange = { saveName = it.take(30) },
                        singleLine = true, label = { Text("Save this pose as…") },
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                val r = G1ArmApi.post("save", token, JSONObject().put("name", saveName).put("title", saveName))
                                if (r == null) saveName = "" else error = r
                            }
                        },
                        enabled = ready && saveName.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AGreen)
                    ) { Text("Save") }
                }
                val saved = st?.poses.orEmpty().filter { !it.builtin }
                if (saved.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Delete:", color = AMuted, fontSize = 12.sp)
                        saved.forEach { p ->
                            AssistChip(
                                onClick = { scope.launch { report(G1ArmApi.post("delete", token, JSONObject().put("name", p.name))) } },
                                label = { Text("✕ ${p.title}", fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }

            Text(
                "Arms move slowly and never into G1's body. Let go = stop. STOP / E-STOP above always work. " +
                    "First tests with G1 on the gantry.",
                color = AMuted, fontSize = 11.sp
            )
        }
    }
}
