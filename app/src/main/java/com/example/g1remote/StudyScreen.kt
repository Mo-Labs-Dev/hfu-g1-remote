package com.example.g1remote

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Study module on the Home screen: start (participant, scenario R1-R4, language), stop, jump to a station,
 * the Next button for each step, and a clean live view with the QR code for the audience page on visitors' phones.
 * Texts and settings are in Robo Studio -> Study. The operator PIN is typed once per tablet and remembered. Participant + scenario R1-R4, welcome,
 * then per station one big button per step: arrive, E1 + question window, decision, Herr Bejan's reply,
 * E2, QR, then transition / farewell. STOP always works.
 */
data class StudyPlanItem(val station: String, val level: String, val title: String)

data class StudyState(
    val active: Boolean, val busy: Boolean, val participant: String, val order: String, val stationIndex: Int,
    val station: String, val level: String, val phase: String, val message: String, val nextAction: String?,
    val plan: List<StudyPlanItem>, val title: String, val levelName: String, val decision: String,
    val intro: String, val text: String, val llLine: String, val info: String,
    val questionsLeft: Int?, val operator: String, val seq: String, val lang: String,
    val lastQ: String, val lastA: String, val suggested: List<String>,
    val screen: String, val surveyUrl: String, val surveyDone: Boolean, val session: String
)

data class StudyConfig(val orders: Map<String, List<String>>, val stationOrder: List<String>, val titles: Map<String, String>)

object G1StudyApi {
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = "application/json; charset=utf-8".toMediaType()
    private fun url(p: String) = "${G1Host.url(8000)}/api/study$p"

    suspend fun state(): StudyState? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/state")).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val o = JSONObject(r.body?.string().orEmpty())
                val sc = o.optJSONObject("script") ?: JSONObject()
                val plan = o.optJSONArray("plan")?.let { a ->
                    (0 until a.length()).map { i ->
                        val p = a.getJSONObject(i)
                        StudyPlanItem(p.optString("station"), p.optString("level"), p.optString("title"))
                    }
                } ?: emptyList()
                StudyState(
                    active = o.optBoolean("active"), busy = o.optBoolean("busy"), participant = o.optString("participant"),
                    order = o.optString("order"), stationIndex = o.optInt("station_i", -1), station = o.optString("station"),
                    level = o.optString("level"), phase = o.optString("phase", "idle"), message = o.optString("message"),
                    nextAction = if (o.isNull("next_action")) null else o.optString("next_action"), plan = plan,
                    title = sc.optString("title"), levelName = sc.optString("level_name"), decision = sc.optString("decision"),
                    intro = sc.optString("intro"), text = sc.optString("text"), llLine = sc.optString("ll_line"),
                    info = sc.optString("info"),
                    questionsLeft = if (o.isNull("questions_left")) null else o.optInt("questions_left"),
                    operator = sc.optString("operator"), seq = sc.optString("seq"), lang = o.optString("lang", "de"),
                    lastQ = o.optString("last_q"), lastA = o.optString("last_a"),
                    suggested = o.optJSONArray("suggested")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                    screen = o.optString("screen", "operator"), surveyUrl = o.optString("survey_url"),
                    surveyDone = o.optBoolean("survey_done"), session = o.optString("session")
                )
            }
        }.getOrNull()
    }

    suspend fun config(): StudyConfig? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/config")).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val c = JSONObject(r.body?.string().orEmpty()).getJSONObject("config")
                val orders = mutableMapOf<String, List<String>>()
                val oo = c.getJSONObject("orders")
                oo.keys().forEach { k -> val a = oo.getJSONArray(k); orders[k] = (0 until a.length()).map { a.getString(it) } }
                val so = c.getJSONArray("station_order").let { a -> (0 until a.length()).map { a.getString(it) } }
                val st = c.getJSONObject("stations")
                StudyConfig(orders.toSortedMap(), so, so.associateWith { st.optJSONObject(it)?.optString("title") ?: it })
            }
        }.getOrNull()
    }

    /** The whole settings object (same as Studio -> Study -> Scripts & settings). */
    suspend fun configJson(): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/config")).get().build()).execute().use { r ->
                if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()).getJSONObject("config") else null
            }
        }.getOrNull()
    }

    suspend fun saveConfig(pin: String, cfg: JSONObject): String? = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("pin", pin).put("config", cfg).toString().toRequestBody(json)
            http.newCall(Request.Builder().url(url("/config")).put(body).build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.isSuccessful) null
                else runCatching { JSONObject(text).optString("detail") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${r.code}"
            }
        } catch (e: Exception) {
            "G1 Studio not reachable (${e.message})"
        }
    }

    data class SessionRow(val session: String, val participant: String, val order: String, val start: String,
                          val finished: Boolean, val notes: Int)

    suspend fun sessions(): List<SessionRow> = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/sessions")).get().build()).execute().use { r ->
                val a = JSONObject(r.body?.string().orEmpty()).getJSONArray("sessions")
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    SessionRow(o.optString("session"), o.optString("participant"), o.optString("order"),
                        o.optString("start"), o.optBoolean("finished"), o.optInt("notes"))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun csvUrl(session: String? = null) = url("/log.csv") + (session?.let { "?session=$it" } ?: "")

    /** null = OK, else the reason. */
    private suspend fun post(path: String, body: JSONObject): String? = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url(path)).post(body.toString().toRequestBody(json)).build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.isSuccessful) null
                else runCatching { JSONObject(text).optString("detail") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${r.code}"
            }
        } catch (e: Exception) {
            "G1 Studio not reachable (${e.message})"
        }
    }

    suspend fun start(pin: String, participant: String, order: String, lang: String) =
        post("/start", JSONObject().put("pin", pin).put("participant", participant).put("order", order).put("lang", lang))
    suspend fun action(pin: String, action: String) = post("/action", JSONObject().put("pin", pin).put("action", action))
    suspend fun note(text: String) = post("/note", JSONObject().put("text", text))
    suspend fun goto(pin: String, index: Int) = post("/goto", JSONObject().put("pin", pin).put("index", index))
    /** Visitor question from the tablet (only in the question window); G1 answers aloud. */
    suspend fun ask(text: String) = post("/ask", JSONObject().put("text", text))
    suspend fun surveyDone() = post("/survey_done", JSONObject())

    /** Audience page address for visitors' phones (QR code). */
    suspend fun visitUrl(): String? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/visit/url")).get().build()).execute().use { r ->
                if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()).optString("url") else null
            }
        }.getOrNull()
    }

    suspend fun qrPng(): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/visit/qr.png")).get().build()).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes() else null
            }
        }.getOrNull()
    }
    suspend fun stop() = post("/stop", JSONObject())
}

private val StGreen = Color(0xFF087B39)
private val StMint = Color(0xFFE7F5EC)
private val StDark = Color(0xFF172820)
private val StMuted = Color(0xFF64756B)
private val StRed = Color(0xFFB3261E)
private val StAmber = Color(0xFF8A5A00)
private val LEVEL_NAMES = mapOf("A" to "Assistive", "B" to "Collaborative", "C" to "Delegated", "D" to "Autonomous")
private val NEXT_LABEL = mapOf(
    "welcome" to "Welcome", "arrive" to "Walk to the station", "explain" to "Explain the station",
    "decision" to "Decision", "reaction" to "Reply & start done", "followup" to "Follow-up",
    "qr" to "Questionnaire", "next" to "Next station"
)
private const val PREFS = "g1_study"

/** What G1 is doing right now, in plain words (operator / audience view). */
private fun activity(phase: String, left: Int?): Pair<String, String> = when (phase) {
    "start" -> "👋" to "Ready – welcome comes next"
    "welcoming" -> "👋" to "G1 welcomes the visitors"
    "ready" -> "📍" to "Ready to walk to the station"
    "arriving" -> "🚶" to "Walking to the station"
    "arrived" -> "📍" to "At the station"
    "explaining" -> "🗣" to "G1 explains the station"
    "questions" -> "❓" to if ((left ?: 0) > 0) "Question time · ${left} s left" else "Question time is over"
    "deciding" -> "🤝" to "Decision"
    "await_reaction" -> "⏳" to "Waiting for Herr Bejan's reply and the start"
    "informing" -> "🗣" to "G1 informs Herr Bejan"
    "reacted" -> "▶" to "Demo started"
    "following_up" -> "🗣" to "G1 explains the result"
    "followed" -> "✓" to "Explanation finished"
    "qr_prompt", "at_qr" -> "📝" to "Questionnaire"
    "leaving" -> "🚶" to "On the way to the next station"
    "done" -> "🎉" to "Session finished"
    else -> "•" to phase
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE) }
    var st by remember { mutableStateOf<StudyState?>(null) }
    var cfg by remember { mutableStateOf<StudyConfig?>(null) }
    // operator PIN: typed once on this tablet, then remembered (asked again only if Studio rejects it)
    var pin by remember { mutableStateOf(prefs.getString("pin", "").orEmpty()) }
    var pid by remember { mutableStateOf("") }
    var order by remember { mutableStateOf("R1") }
    var lang by remember { mutableStateOf("de") }
    var jump by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var visitUrl by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { cfg = G1StudyApi.config() }
    LaunchedEffect(Unit) {
        while (isActive) {
            G1StudyApi.state()?.let { st = it }
            delay(700)
        }
    }
    // new session -> new audience QR code
    val session = st?.takeIf { it.active }?.session.orEmpty()
    LaunchedEffect(session) {
        qr = null
        visitUrl = ""
        if (session.isNotBlank()) {
            visitUrl = G1StudyApi.visitUrl().orEmpty()
            G1StudyApi.qrPng()?.let { b ->
                qr = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
            }
        }
    }

    fun run(block: suspend () -> String?) {
        sending = true
        error = null
        scope.launch {
            val err = block()
            if (err != null && (err.contains("403") || err.contains("PIN", ignoreCase = true))) {
                prefs.edit().remove("pin").apply()               // wrong / changed PIN -> ask once more
                pin = ""
            }
            error = err
            G1StudyApi.state()?.let { st = it }
            sending = false
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFFF3F6F4)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text("Home")
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Study", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = StDark)
                Text("AI decision authority at four lab stations", fontSize = 13.sp, color = StMuted)
            }
            if (st?.active == true) {
                Button(
                    onClick = { scope.launch { error = G1StudyApi.stop() } },
                    colors = ButtonDefaults.buttonColors(containerColor = StRed),
                    contentPadding = PaddingValues(horizontal = 30.dp, vertical = 16.dp)
                ) { Text("■ STOP", fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            }
        }

        if (pin.length < 4) {
            Surface(color = Color.White, shape = RoundedCornerShape(14.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Operator PIN (only once on this tablet)", fontWeight = FontWeight.Bold, color = StDark,
                        modifier = Modifier.width(190.dp))
                    var p by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = p, onValueChange = { v -> p = v.filter { it.isDigit() }.take(8) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = { pin = p; prefs.edit().putString("pin", p).apply() }, enabled = p.length >= 4,
                        colors = ButtonDefaults.buttonColors(containerColor = StGreen)) { Text("OK") }
                }
            }
        }

        error?.let { Text(it, color = StRed, fontWeight = FontWeight.SemiBold) }

        val s = st
        if (s == null) {
            Text("Connecting to G1 Studio …", color = StMuted)
        } else if (!s.active) {
            // ---------------- start a session ----------------
            Surface(color = Color.White, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("New session", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = StDark)
                    if (s.phase == "done") Text("Last session finished (${s.participant}, ${s.order}).", color = StGreen)
                    OutlinedTextField(value = pid, onValueChange = { pid = it.take(30) }, singleLine = true,
                        label = { Text("Participant ID (e.g. P01)") }, modifier = Modifier.fillMaxWidth())
                    Text("Scenario", color = StMuted, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        (cfg?.orders?.keys ?: listOf("R1", "R2", "R3", "R4")).forEach { r ->
                            FilterChip(selected = order == r, onClick = { order = r },
                                label = { Text(r, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) })
                        }
                    }
                    cfg?.let { c ->
                        Surface(color = StMint, shape = RoundedCornerShape(12.dp)) {
                            Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                c.stationOrder.forEachIndexed { i, sid ->
                                    val lv = c.orders[order]?.getOrNull(i) ?: "?"
                                    Row {
                                        Text("$sid · ${c.titles[sid]}", color = StDark, modifier = Modifier.weight(1f))
                                        Text("$lv · ${LEVEL_NAMES[lv] ?: ""}", color = StGreen, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                    Text("Language", color = StMuted, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("de" to "Deutsch", "en" to "English").forEach { (k, l) ->
                            FilterChip(selected = lang == k, onClick = { lang = k },
                                label = { Text(l, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) })
                        }
                    }
                    Button(
                        onClick = { run { G1StudyApi.start(pin, pid.trim(), order, lang) } },
                        enabled = !sending && pin.length >= 4 && pid.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = StGreen),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(68.dp)
                    ) { Text("▶ Start session", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    Text("Remote in your hand · Herr Bejan at the first station · G1 at S1 in walking mode.\n" +
                        "Texts and settings: Robo Studio → Study.", color = StMuted, fontSize = 12.sp)
                }
            }
        } else {
            // ---------------- live session ----------------
            val many = s.plan.size > 5                          // more stations: cards scroll sideways
            val stationScroll = rememberScrollState()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (many) Modifier.horizontalScroll(stationScroll) else Modifier) {
                s.plan.forEachIndexed { i, p ->
                    val now = i == s.stationIndex
                    val done = i < s.stationIndex
                    Surface(
                        color = if (now) StGreen else if (done) StMint else Color.White,
                        shape = RoundedCornerShape(12.dp),
                        modifier = if (many) Modifier.width(150.dp) else Modifier.weight(1f)
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(if (done) "✓ ${p.station}" else p.station, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = if (now) Color.White else StMuted)
                            Text(p.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                color = if (now) Color.White else StDark)
                        }
                    }
                }
            }

            val (icon, doing) = activity(s.phase, s.questionsLeft)
            Surface(color = Color.White, shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(24.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.title.ifBlank { s.station }, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = StDark,
                            modifier = Modifier.weight(1f))
                        Surface(color = StMint, shape = RoundedCornerShape(10.dp)) {
                            Text("Level ${s.level} · ${s.levelName}", color = StGreen, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                    Text("${s.participant} · ${s.order} · ${s.lang.uppercase()} · station ${s.stationIndex + 1} of ${s.plan.size}",
                        color = StMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(icon, fontSize = 34.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(doing, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                            color = if (s.phase == "questions" && (s.questionsLeft ?: 0) in 1..10) StRed else StDark)
                    }
                    if (s.busy) LinearProgressIndicator(color = StGreen, modifier = Modifier.fillMaxWidth())
                    if (s.message.isNotBlank()) Text(s.message, color = StAmber, fontSize = 13.sp)
                    if (s.surveyDone) Text("✓ Questionnaire finished", color = StGreen, fontWeight = FontWeight.SemiBold)
                }
            }

            val next = s.nextAction
            Button(
                onClick = { if (next != null) run { G1StudyApi.action(pin, next) } },
                enabled = next != null && !sending && pin.length >= 4,
                colors = ButtonDefaults.buttonColors(containerColor = StGreen),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().height(92.dp)
            ) {
                Text(if (next != null) "▶ Next: ${NEXT_LABEL[next] ?: next}" else "G1 is busy …",
                    fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(color = Color.White, shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ask G1 on your phone", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = StDark)
                        val img = qr
                        if (img != null) {
                            androidx.compose.foundation.Image(bitmap = img, contentDescription = "QR code for the audience page",
                                modifier = Modifier.size(220.dp))
                        } else {
                            Text("QR code loading …", color = StMuted, fontSize = 13.sp)
                        }
                        Text(if (visitUrl.startsWith("https://")) "Scan with the camera · works on mobile data"
                             else "Online link is off – phones must be on the lab Wi-Fi", color = StMuted, fontSize = 12.sp)
                        if (visitUrl.isNotBlank()) Text(visitUrl, color = StMuted, fontSize = 11.sp)
                    }
                }
                Surface(color = if (s.lastQ.isNotBlank()) StMint else Color.White, shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Latest visitor question", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = StDark)
                        if (s.lastQ.isBlank()) Text("No question yet.", color = StMuted)
                        else {
                            Text(s.lastQ, color = StDark, fontSize = 17.sp)
                            Text("G1", color = StGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(s.lastA.ifBlank { "…" }, color = StDark, fontSize = 16.sp)
                        }
                    }
                }
            }

            Surface(color = Color.White, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Jump to", color = StMuted, fontSize = 14.sp)
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                            s.plan.forEachIndexed { i, p ->
                                FilterChip(selected = jump == i, onClick = { jump = i }, label = { Text(p.station) })
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { run { G1StudyApi.goto(pin, jump) } },
                            enabled = !s.busy && !sending && pin.length >= 4) { Text("Jump") }
                    }
                    Text("Only after a problem – it is logged as a deviation.",
                        color = StMuted, fontSize = 12.sp)
                }
            }
        }
    }
}
