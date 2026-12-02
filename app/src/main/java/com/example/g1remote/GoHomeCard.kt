package com.example.g1remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
private val HomeGreen = Color(0xFF087B39)
private val HomeMint = Color(0xFFE7F5EC)
private val HomeDark = Color(0xFF172820)
private val HomeMuted = Color(0xFF64756B)
private val HomeRed = Color(0xFFB3261E)

/**
 * "Come home": G1 walks back to its HOME spot by itself (Studio -> Autonomy -> Go home).
 *   GET  /api/autonomy         brain state + walking mode (shown on the card)
 *   POST /api/autonomy/home    PIN - Studio checks everything first (walking mode ready, position good,
 *                              nothing else moving) and answers with the reason if G1 can't go
 *   POST /api/autonomy/stop    no PIN - stops walking, arm and show at once
 */
object G1HomeApi {
    data class State(val brain: String, val detail: String, val walkmode: String, val walkmodeText: String)

    private fun call(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 5000): JSONObject {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs + 3000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            if (code >= 400) throw Exception(json.optString("detail").ifBlank { "HTTP $code" })
            return json
        } finally {
            c.disconnect()
        }
    }

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val d = call("GET", "/api/autonomy")
        val b = d.optJSONObject("brain") ?: JSONObject()
        val w = d.optJSONObject("walkmode") ?: JSONObject()
        State(b.optString("state", "unknown"), b.optString("detail"), w.optString("state", ""), w.optString("message"))
    }

    suspend fun goHome(pin: String, lang: String) = withContext(Dispatchers.IO) {
        call("POST", "/api/autonomy/home", JSONObject().put("pin", pin).put("lang", lang), timeoutMs = 8000)
        Unit
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        runCatching { call("POST", "/api/autonomy/stop", JSONObject(), timeoutMs = 3000) }
        Unit
    }
}

private fun brainText(state: String, de: Boolean): String = when (state) {
    "idle_home" -> if (de) "🤖 Zu Hause" else "🤖 At HOME"
    "idle_away" -> if (de) "📍 Nicht zu Hause" else "📍 Away from HOME"
    "going_home" -> if (de) "🏠 Geht nach Hause …" else "🏠 Walking home …"
    "walking" -> if (de) "🚶 Läuft" else "🚶 Walking"
    "manual" -> if (de) "🎮 Manuelle Steuerung" else "🎮 Manual control"
    "talking" -> if (de) "💬 Spricht" else "💬 Talking"
    "show" -> if (de) "🎬 Show läuft" else "🎬 Show running"
    "pointing" -> if (de) "👉 Zeigt" else "👉 Pointing"
    "lost" -> if (de) "❓ Position verloren" else "❓ Position lost"
    "safety_stop" -> if (de) "🛑 Not-Aus aktiv" else "🛑 E-stop active"
    "offline" -> if (de) "⚠️ Laufsteuerung offline" else "⚠️ Walking control offline"
    else -> "⏳ $state"
}

@Composable
fun GoHomeCard(lang: String = "en") {
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<G1HomeApi.State?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var askPin by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (isActive) {
            st = runCatching { G1HomeApi.state() }.getOrNull()
            delay(3000L)
        }
    }

    val de = lang == "de"
    val s = st
    val atHome = s?.brain == "idle_home"
    val goingHome = s?.brain == "going_home"

    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (de) "Nach Hause" else "Come home", fontWeight = FontWeight.Bold, color = HomeDark, fontSize = 16.sp)
                    Text(
                        if (s == null) (if (de) "G1 Studio nicht erreichbar" else "G1 Studio not reachable") else brainText(s.brain, de) +
                            (if (s.walkmode.isNotBlank() && s.walkmode != "ready") (if (de) " · Laufmodus: " else " · walking mode: ") + s.walkmode else ""),
                        color = HomeMuted, fontSize = 12.sp
                    )
                }
                if (goingHome) {
                    Button(
                        onClick = { scope.launch { G1HomeApi.stop(); info = "Stopped" } },
                        colors = ButtonDefaults.buttonColors(containerColor = HomeRed),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("STOP", fontWeight = FontWeight.Bold) }
                } else {
                    Button(
                        onClick = { askPin = true },
                        enabled = s != null && !atHome && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = HomeGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)
                    ) { Text(if (de) "🏠  Nach Hause" else "🏠  Come home", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                }
            }
            if (s != null && s.walkmode.isNotBlank() && s.walkmode != "ready" && s.walkmodeText.isNotBlank()) {
                Surface(color = HomeMint, shape = RoundedCornerShape(8.dp)) {
                    Text(s.walkmodeText, color = HomeDark, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                }
            }
            info?.let { Text(it, color = HomeMuted, fontSize = 12.sp) }
        }
    }

    if (askPin) {
        AlertDialog(
            onDismissRequest = { askPin = false },
            title = { Text(if (de) "G1 nach Hause schicken?" else "Send G1 home?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (de) "G1 läuft selbst zurück zu seinem HOME-Platz. Fernbedienung bereithalten."
                         else "G1 walks back to its HOME tape by itself. Keep the remote nearby.", fontSize = 13.sp)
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
                    enabled = pin.length >= 4 && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = HomeGreen),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                G1HomeApi.goHome(pin, lang)
                                info = if (de) "G1 geht nach Hause" else "G1 is walking home"
                                askPin = false
                            } catch (e: Exception) {
                                info = e.message ?: "G1 can't walk home right now"
                                if ((e.message ?: "").contains("PIN", true)) pin = "" else askPin = false
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text(if (busy) "…" else if (de) "Los" else "Go") }
            },
            dismissButton = { OutlinedButton(onClick = { askPin = false }) { Text(if (de) "Abbrechen" else "Cancel") } }
        )
    }
}
