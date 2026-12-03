package com.example.g1remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// same palette as the operator screen (app colours unchanged)
private val GrGreen = Color(0xFF087B39)
private val GrMint = Color(0xFFE7F5EC)
private val GrDark = Color(0xFF172820)
private val GrMuted = Color(0xFF64756B)
private val GrBlue = Color(0xFF2F6FDB)
private val GrGrey = Color(0xFF566373)

/**
 * Greeter (G1 Studio -> Interaction -> Greeter): G1 greets visitors it sees with the extra webcam.
 *   GET  /api/greeter            mode, what the webcam sees, greetings today
 *   GET  /api/greeter/frame.jpg  latest webcam picture
 *   PUT  /api/greeter/settings   PIN - switch Watch / Greet
 *   POST /api/greeter/off        no PIN - switching off is always allowed
 */
object G1GreeterApi {
    data class State(
        val mode: String, val camera: String, val status: String, val wouldGreet: Boolean,
        val today: Int, val lastText: String, val distance: Double?,
        val visit: Visit = Visit()
    )

    /** One visit = G1 greeted someone -> until they left and the conversation is over. */
    data class Visit(
        val id: Int = 0, val active: Boolean = false, val ended: String = "",
        val talking: Boolean = false, val heard: String = "", val reply: String = ""
    )

    private fun open(path: String, method: String = "GET", body: JSONObject? = null, timeoutMs: Int = 4000): Pair<Int, ByteArray> {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs + 2000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val bytes = (if (code < 400) c.inputStream else c.errorStream)?.readBytes() ?: ByteArray(0)
            return code to bytes
        } finally {
            c.disconnect()
        }
    }

    private fun json(code: Int, bytes: ByteArray): JSONObject {
        val j = runCatching { JSONObject(String(bytes)) }.getOrDefault(JSONObject())
        if (code >= 400) throw Exception(j.optString("detail").ifBlank { "HTTP $code" })
        return j
    }

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val (code, bytes) = open("/api/greeter")
        val st = json(code, bytes).optJSONObject("state") ?: JSONObject()
        val p = st.optJSONObject("person")
        State(
            st.optString("mode", "off"), st.optString("camera", "unknown"), st.optString("status"),
            st.optBoolean("would_greet"), st.optInt("greetings_today"), st.optString("last_text"),
            p?.optDouble("distance_m"),
            st.optJSONObject("visit")?.let { v ->
                Visit(
                    v.optInt("id"), v.optBoolean("active"), v.optString("ended"),
                    v.optBoolean("talking"), v.optString("heard"), v.optString("reply")
                )
            } ?: Visit()
        )
    }

    suspend fun frame(): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val (code, bytes) = open("/api/greeter/frame.jpg", timeoutMs = 3000)
            if (code == 200 && bytes.isNotEmpty()) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
        }.getOrNull()
    }

    suspend fun setMode(mode: String, pin: String) = withContext(Dispatchers.IO) {
        if (mode == "off") {
            val (code, bytes) = open("/api/greeter/off", "POST", JSONObject())
            json(code, bytes)
        } else {
            val (code, bytes) = open("/api/greeter/settings", "PUT",
                JSONObject().put("pin", pin).put("settings", JSONObject().put("mode", mode)))
            json(code, bytes)
        }
        Unit
    }
}

@Composable
fun GreeterCard() {
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<G1GreeterApi.State?>(null) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var askFor by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (isActive) {
            st = runCatching { G1GreeterApi.state() }.getOrNull()
            if (st?.camera == "ok") frame = G1GreeterApi.frame() ?: frame
            delay(2000L)
        }
    }

    fun change(mode: String, p: String) {
        scope.launch {
            try {
                G1GreeterApi.setMode(mode, p)
                info = when (mode) {
                    "greet" -> "G1 greets visitors now"
                    "watch" -> "Watch: G1 only shows whom it would greet"
                    else -> "Greeter off"
                }
                askFor = null
                st = runCatching { G1GreeterApi.state() }.getOrNull()
            } catch (e: Exception) {
                info = e.message ?: "refused"
                if ((e.message ?: "").contains("PIN", true)) pin = ""
            }
        }
    }

    val s = st
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("👋 Greeter", fontWeight = FontWeight.Bold, color = GrDark, fontSize = 16.sp)
                    Text(
                        if (s == null) "G1 Studio not reachable" else "Greeted today: ${s.today}",
                        color = GrMuted, fontSize = 12.sp
                    )
                }
            }

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))) {
                listOf("off" to "Off", "watch" to "Watch", "greet" to "Greet").forEach { (m, label) ->
                    val on = s?.mode == m
                    val bg = if (!on) Color(0xFFF1F3F2) else when (m) { "greet" -> GrGreen; "watch" -> GrBlue; else -> GrGrey }
                    TextButton(
                        onClick = { if (m == "off") change("off", "") else askFor = m },
                        enabled = s != null,
                        modifier = Modifier.weight(1f).background(bg),
                        shape = RoundedCornerShape(0.dp)
                    ) { Text(label, color = if (on) Color.White else GrDark, fontWeight = FontWeight.Bold) }
                }
            }

            if (s != null && s.mode != "off") {
                frame?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(), contentDescription = "Greeter webcam",
                        modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
                Surface(color = if (s.wouldGreet) GrMint else Color(0xFFF4F5F4), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        (if (s.camera != "ok") "Webcam ${s.camera}: " else "") + s.status,
                        color = if (s.wouldGreet) GrGreen else GrDark, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(8.dp)
                    )
                }
                if (s.lastText.isNotBlank()) Text("Last: “${s.lastText}”", color = GrMuted, fontSize = 11.sp)
            }
            info?.let { Text(it, color = GrMuted, fontSize = 12.sp) }
        }
    }

    askFor?.let { mode ->
        AlertDialog(
            onDismissRequest = { askFor = null },
            title = { Text(if (mode == "greet") "Let G1 greet visitors?" else "Watch mode?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (mode == "greet") "G1 speaks to people who stay close in front of it (only while it stands)."
                        else "G1 only shows whom it would greet – it does not speak.",
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { v -> pin = v.filter { it.isDigit() }.take(8) },
                        singleLine = true,
                        label = { Text("PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pin.length >= 4,
                    colors = ButtonDefaults.buttonColors(containerColor = GrGreen),
                    onClick = { change(mode, pin) }
                ) { Text("OK") }
            },
            dismissButton = { OutlinedButton(onClick = { askFor = null }) { Text("Cancel") } }
        )
    }
}


/**
 * Home screen: appears by itself only when the Greeter has just greeted someone (or is about to),
 * and disappears again when nobody is there. Visitors get a friendly welcome + two shortcuts.
 */
@Composable
fun VisitorGreeterBanner(german: Boolean, onTalk: () -> Unit, onGuide: () -> Unit) {
    var st by remember { mutableStateOf<G1GreeterApi.State?>(null) }
    var lastCount by remember { mutableStateOf(-1) }
    var showUntil by remember { mutableStateOf(0L) }
    var dismissedAt by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            val s = runCatching { G1GreeterApi.state() }.getOrNull()
            now = System.currentTimeMillis()
            if (s != null) {
                if (lastCount >= 0 && s.today > lastCount) showUntil = now + 30_000L      // G1 just greeted someone
                if (s.mode == "greet" && s.wouldGreet) showUntil = maxOf(showUntil, now + 10_000L)
                lastCount = s.today
            }
            st = s
            delay(1500L)
        }
    }

    val s = st
    val visible = s != null && s.mode == "greet" && now < showUntil && dismissedAt < showUntil - 30_000L
    if (!visible) return

    Surface(color = GrMint, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("👋", fontSize = 34.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (german) "Hallo! Willkommen im HFU-Robotiklabor" else "Hello! Welcome to the HFU robotics lab",
                        fontWeight = FontWeight.Bold, color = GrDark, fontSize = 17.sp
                    )
                    if (s!!.lastText.isNotBlank()) {
                        Text("G1: “${s.lastText}”", color = GrMuted, fontSize = 13.sp)
                    }
                }
                TextButton(onClick = { dismissedAt = showUntil }) { Text("✕", color = GrMuted) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onTalk, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = GrGreen), shape = RoundedCornerShape(12.dp)
                ) { Text(if (german) "💬 Mit G1 sprechen" else "💬 Talk to G1", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = onGuide, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                ) { Text(if (german) "🧭 Laborführung" else "🧭 Lab guide", color = GrDark, fontWeight = FontWeight.Bold) }
            }
        }
    }
}
