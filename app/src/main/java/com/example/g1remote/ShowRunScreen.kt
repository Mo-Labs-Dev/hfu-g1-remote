package com.example.g1remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A show / tour from G1 Studio (Shows & Missions) that is running right now. */
data class ShowRunState(
    val state: String,            // idle, running, waiting, done, stopped, failed
    val title: String,
    val step: Int,
    val steps: Int,
    val label: String,
    val message: String,
    val place: String,            // destination of the current walk / explain step
    val guestContinue: Boolean,   // the visitor may press Continue (questions at a place)
    val target: String
) {
    val active: Boolean get() = state == "running" || state == "waiting"
}

object G1ShowApi {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun state(): ShowRunState? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${G1Host.url(8000)}/api/shows/state").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val o = JSONObject(resp.body?.string().orEmpty())
                ShowRunState(
                    state = o.optString("state", "idle"), title = o.optString("title"),
                    step = o.optInt("step", -1), steps = o.optInt("steps", 0),
                    label = o.optString("label"), message = o.optString("message"),
                    place = o.optString("place"), guestContinue = o.optBoolean("guest_continue", false),
                    target = o.optString("target", "robot")
                )
            }
        }.getOrNull()
    }

    /** Continue at a "questions" stop. Returns null when OK, else the reason. */
    suspend fun continueShow(): String? = post("/api/shows/continue")

    /** Stop is always allowed (no PIN). */
    suspend fun stop(): String? = post("/api/shows/stop")

    private suspend fun post(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("${G1Host.url(8000)}$path").post("{}".toRequestBody(jsonType)).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.isSuccessful) null
                else runCatching { JSONObject(text).optString("detail") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${resp.code}"
            }
        } catch (e: Exception) {
            "G1 Studio not reachable (${e.message})"
        }
    }
}

private val SGreen = Color(0xFF009B77)
private val SText = Color(0xFF292F33)
private val SMuted = Color(0xFF657078)
private val SRed = Color(0xFFC62828)

/**
 * Opens by itself while a show / tour from G1 Studio runs: where G1 is going, the place (photo + text),
 * a big Continue button at the questions stops and Stop. Guests need no menu.
 */
@Composable
fun ShowRunScreen(german: Boolean, onDone: () -> Unit) {
    fun t(en: String, de: String) = if (german) de else en
    var st by remember { mutableStateOf<ShowRunState?>(null) }
    var places by remember { mutableStateOf<List<MapDestination>>(emptyList()) }
    var walk by remember { mutableStateOf<GuideStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { places = G1GuideApi.destinations() }
    LaunchedEffect(Unit) {
        var endedAt: Long? = null
        while (isActive) {
            val s = G1ShowApi.state()
            if (s != null) st = s
            walk = runCatching { G1GuideApi.status() }.getOrNull()
            if (s != null && !s.active) {
                if (endedAt == null) endedAt = System.currentTimeMillis()
                if (System.currentTimeMillis() - endedAt!! > 6_000) {
                    onDone()
                    return@LaunchedEffect
                }
            } else endedAt = null
            delay(700)
        }
    }

    val s = st
    val place = places.find { it.name == s?.place }
    val walking = walk?.state in G1GuideApi.WALKING && walk?.state != "arrived"

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFFF5F8F6))
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s?.title ?: t("G1 tour", "G1-Führung"), color = SText, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (s != null && s.steps > 0 && s.active) {
                    Text(t("Step ${s.step + 1} of ${s.steps}", "Schritt ${s.step + 1} von ${s.steps}"), color = SMuted, fontSize = 14.sp)
                }
            }
            Button(
                onClick = { scope.launch { error = G1ShowApi.stop() } },
                enabled = s?.active == true,
                colors = ButtonDefaults.buttonColors(containerColor = SRed),
                contentPadding = PaddingValues(horizontal = 26.dp, vertical = 14.dp)
            ) { Text(t("■ Stop", "■ Stopp"), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
        if (s != null && s.steps > 0) {
            LinearProgressIndicator(
                progress = { ((s.step + if (s.active) 0 else 1).toFloat() / s.steps).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = SGreen, trackColor = Color(0xFFDCE5E1)
            )
        }

        // where G1 is / what it does
        val headline = when {
            s == null -> t("Connecting to G1 …", "Verbinde mit G1 …")
            s.state == "done" -> t("That was our tour – thank you!", "Das war unsere Führung – danke!")
            s.state == "stopped" -> t("The tour was stopped", "Die Führung wurde gestoppt")
            s.state == "failed" -> t("G1 had to stop the tour", "G1 musste die Führung beenden")
            s.state == "waiting" && s.guestContinue -> t("Any questions? Press Continue when you are ready.",
                "Noch Fragen? Drücken Sie Weiter, wenn Sie bereit sind.")
            s.state == "waiting" -> t("Waiting for the lab team …", "Wartet auf das Laborteam …")
            walking && place != null -> t("Please follow me – next: ${place.title(german)}",
                "Bitte folgen Sie mir – als Nächstes: ${place.title(german)}")
            walking -> t("Please follow me", "Bitte folgen Sie mir")
            else -> s.label
        }
        Text(headline, color = if (s?.state == "failed") SRed else SGreen, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (walking && walk?.state == "blocked") {
            Text(t("Something is in my way – one moment.", "Etwas ist im Weg – einen Moment."), color = Color(0xFF9A5B00), fontSize = 16.sp)
        }

        // the place: photo + what happens here
        if (place != null && s?.active == true) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                PlacePhoto(place, Modifier.weight(1f).height(260.dp).clip(RoundedCornerShape(16.dp)))
                Column(Modifier.weight(1f)) {
                    Text(place.title(german), color = SText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    if (place.about(german).isNotBlank()) Text(place.about(german), color = SText, fontSize = 17.sp)
                    if (place.safety(german).isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text("⚠ " + place.safety(german), color = Color(0xFF7A520E), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (place.contact.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(t("Help here: ${place.contact}", "Hilfe hier: ${place.contact}"), color = SMuted, fontSize = 15.sp)
                    }
                }
            }
        }

        if (s?.state == "waiting" && s.guestContinue) {
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        error = G1ShowApi.continueShow()
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SGreen),
                shape = RoundedCornerShape(18.dp)
            ) { Text(t("Continue ▶", "Weiter ▶"), fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        }
        if (s?.active == true && !(s.state == "waiting" && s.guestContinue)) {
            Text(t("Please stay behind G1 and keep a little distance.", "Bitte bleiben Sie hinter G1 und halten Sie etwas Abstand."),
                color = SMuted, fontSize = 15.sp, textAlign = TextAlign.Start)
        }
        error?.let { Text(it, color = SRed, fontWeight = FontWeight.SemiBold) }
        if (s != null && !s.active) {
            OutlinedButton(onClick = onDone) { Text(t("Back to start", "Zurück zum Start")) }
        }
    }
}
