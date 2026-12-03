package com.example.g1remote

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

// app colours (unchanged)
private val DGreen = Color(0xFF087B39)
private val DMint = Color(0xFFE7F5EC)
private val DDark = Color(0xFF172820)
private val DMuted = Color(0xFF64756B)
private val DRed = Color(0xFFB3261E)

/** G1 Studio dance (port 8000): GET /api/dance, POST /api/dance/start {name}, POST /api/dance/stop. */
object G1DanceApi {
    data class Dance(val name: String, val emoji: String, val titleEn: String, val titleDe: String)
    data class State(
        val state: String, val titleEn: String, val titleDe: String, val move: String,
        val doneMoves: Int, val seconds: Double, val elapsed: Double
    ) {
        val dancing: Boolean get() = state == "dancing" || state == "starting"
    }
    data class Info(val dances: List<Dance>, val state: State, val ready: Boolean, val whyNot: String)

    private fun call(path: String, method: String = "GET", body: JSONObject? = null): Pair<Int, JSONObject> {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 4000
            c.readTimeout = 10000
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

    suspend fun info(): Info? = withContext(Dispatchers.IO) {
        runCatching {
            val (code, j) = call("/api/dance")
            if (code >= 400) return@runCatching null
            val arr = j.optJSONArray("dances")
            val dances = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                arr!!.optJSONObject(i)?.let {
                    Dance(it.optString("name"), it.optString("emoji", "💃"), it.optString("title_en"), it.optString("title_de"))
                }
            }
            val s = j.optJSONObject("state") ?: JSONObject()
            Info(
                dances,
                State(s.optString("state", "idle"), s.optString("title_en"), s.optString("title_de"),
                    s.optString("move"), s.optInt("done_moves"), s.optDouble("seconds", 0.0), s.optDouble("elapsed", 0.0)),
                j.optBoolean("ready"), j.optString("why_not")
            )
        }.getOrNull()
    }

    /** null = started, else the reason. */
    suspend fun start(name: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val (code, j) = call("/api/dance/start", "POST", JSONObject().put("name", name))
            if (code < 400) null else j.optString("detail").ifBlank { "HTTP $code" }
        }.getOrElse { it.message ?: "not reachable" }
    }

    suspend fun stop() = withContext(Dispatchers.IO) { runCatching { call("/api/dance/stop", "POST", JSONObject()) } }
}

private fun moveText(key: String, german: Boolean): String = when (key) {
    "high_wave" -> if (german) "👋 Winken" else "👋 Wave"
    "face_wave" -> if (german) "🙋 Winken" else "🙋 Wave"
    "clap" -> if (german) "👏 Klatschen" else "👏 Clap"
    "heart" -> if (german) "❤️ Herz" else "❤️ Heart"
    "two_hand_kiss" -> if (german) "😘 Küsschen" else "😘 Kiss"
    "side_steps" -> if (german) "↔️ Seitschritte" else "↔️ Side steps"
    "wiggle" -> if (german) "〰️ Wackeln" else "〰️ Wiggle"
    "march" -> if (german) "🦶 Auf der Stelle treten" else "🦶 Stepping"
    "step_fwd_back" -> if (german) "↕️ Vor und zurück" else "↕️ Forward & back"
    "turn_left" -> if (german) "↪️ Links drehen" else "↪️ Turn left"
    "turn_right" -> if (german) "↩️ Rechts drehen" else "↩️ Turn right"
    "spin" -> if (german) "🔄 Drehung" else "🔄 Spin"
    else -> ""
}

/** "Dance with G1" on the Robot Show screen: dance cards, or - while dancing - the dance + STOP. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DanceSection(german: Boolean) {
    fun t(en: String, de: String) = if (german) de else en
    var info by remember { mutableStateOf<G1DanceApi.Info?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (isActive) {
            G1DanceApi.info()?.let { info = it }
            delay(1200L)
        }
    }
    val i = info ?: return
    if (i.dances.isEmpty()) return
    val st = i.state

    Text(t("💃 Dance with G1", "💃 Tanzen mit G1"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DDark)

    if (st.dancing) {
        val anim = rememberInfiniteTransition(label = "dance")
        val wiggle by anim.animateFloat(-12f, 12f,
            infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "wiggle")
        Surface(color = DMint, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("💃", fontSize = 64.sp, modifier = Modifier.rotate(wiggle))
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("G1 is dancing: ", "G1 tanzt: ") + (if (german) st.titleDe else st.titleEn),
                        fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DGreen)
                    val now = moveText(st.move, german)
                    Text(if (now.isNotBlank()) t("Now: ", "Jetzt: ") + now else t("Music is starting…", "Musik startet…"),
                        fontSize = 16.sp, color = DMuted)
                    if (st.seconds > 0) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { (st.elapsed / st.seconds).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)),
                            color = DGreen, trackColor = Color.White
                        )
                    }
                }
                Spacer(Modifier.width(18.dp))
                Button(
                    onClick = { scope.launch { G1DanceApi.stop(); G1DanceApi.info()?.let { info = it } } },
                    colors = ButtonDefaults.buttonColors(containerColor = DRed),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.height(64.dp)
                ) { Text("■ STOP", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
            i.dances.take(3).forEach { d ->
                Card(
                    onClick = {
                        scope.launch {
                            message = G1DanceApi.start(d.name)
                            G1DanceApi.info()?.let { info = it }
                        }
                    },
                    enabled = i.ready,
                    modifier = Modifier.weight(1f).height(140.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White,
                        disabledContainerColor = Color(0xFFF0F2F1)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                ) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(d.emoji, fontSize = 44.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(if (german) d.titleDe else d.titleEn, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            color = if (i.ready) DDark else DMuted, textAlign = TextAlign.Center)
                    }
                }
            }
            repeat(3 - i.dances.take(3).size) { Spacer(Modifier.weight(1f)) }
        }
        if (!i.ready && i.whyNot.isNotBlank()) {
            Text(t("G1 can't dance right now: ", "G1 kann gerade nicht tanzen: ") + i.whyNot,
                color = DMuted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
    message?.let {
        Text(it, color = DMuted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
