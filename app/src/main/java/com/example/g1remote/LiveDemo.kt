package com.example.g1remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// App colours (unchanged)
private val LdGreen = Color(0xFF087B39)
private val LdMint = Color(0xFFE7F5EC)
private val LdDark = Color(0xFF172820)
private val LdMuted = Color(0xFF64756B)
private val LdLine = Color(0xFFE1E8E4)
private val LdRed = Color(0xFFB42020)
private val LdAmber = Color(0xFFD79616)

/** "Point at it" live demonstration via G1 Studio (port 8000) -> robot service (port 8005). */
object LiveDemoApi {
    data class SeenTag(val name: String, val side: String, val reachable: Boolean)
    data class Status(val state: String, val target: String?, val message: String, val side: String?)

    private fun conn(path: String, method: String = "GET", timeout: Int = 4000): HttpURLConnection {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = timeout
        c.readTimeout = 8000
        return c
    }

    suspend fun scene(): List<SeenTag>? = withContext(Dispatchers.IO) {
        runCatching {
            val c = conn("/api/pick/scene")
            try {
                if (c.responseCode != 200) return@runCatching null
                val o = JSONObject(c.inputStream.bufferedReader().readText())
                if (o.optBoolean("busy")) return@runCatching null
                val arr = o.optJSONArray("tags") ?: return@runCatching emptyList()
                (0 until arr.length()).map { i ->
                    val t = arr.getJSONObject(i)
                    SeenTag(t.optString("name"), t.optString("side"), t.optBoolean("reachable"))
                }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    suspend fun view(): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val c = conn("/api/pick/view.jpg")
            try {
                if (c.responseCode != 200) null else c.inputStream.use { BitmapFactory.decodeStream(it) }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    suspend fun status(): Status? = withContext(Dispatchers.IO) {
        runCatching {
            val c = conn("/api/pick/status", timeout = 2500)
            try {
                val o = JSONObject(c.inputStream.bufferedReader().readText())
                Status(o.optString("state"), o.optString("target").ifBlank { null },
                    o.optString("message"), o.optString("side").ifBlank { null })
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    /** null = started, else the reason. */
    suspend fun point(target: String, german: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val c = conn("/api/pick/point", "POST")
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use {
                it.write(JSONObject().put("target", target).put("lang", if (german) "de" else "en")
                    .toString().toByteArray())
            }
            try {
                if (c.responseCode in 200..299) null
                else runCatching {
                    JSONObject((c.errorStream ?: c.inputStream).bufferedReader().readText()).optString("detail")
                }.getOrNull()?.ifBlank { null } ?: "HTTP ${c.responseCode}"
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            "G1 Studio not reachable (${e.message})"
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        runCatching {
            val c = conn("/api/pick/stop", "POST")
            c.doOutput = true
            c.outputStream.use { it.write("{}".toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }
}

private val TARGET_KEYS = listOf("object", "target_a", "target_b")

private fun targetTitle(key: String, german: Boolean) = when (key) {
    "object" -> if (german) "Objekt" else "Object"
    "target_a" -> if (german) "Ziel A" else "Target A"
    else -> if (german) "Ziel B" else "Target B"
}

@Composable
fun LiveDemoScreen(german: Boolean, onBack: () -> Unit) {
    fun t(en: String, de: String) = if (german) de else en
    val scope = rememberCoroutineScope()
    var tags by remember { mutableStateOf<List<LiveDemoApi.SeenTag>>(emptyList()) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf<LiveDemoApi.Status?>(null) }
    var offline by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = status?.state in setOf("looking", "moving", "holding", "returning")

    LaunchedEffect(Unit) {
        while (true) {
            val st = LiveDemoApi.status()
            offline = st == null
            status = st
            delay(500)
        }
    }
    LaunchedEffect(busy) {
        while (true) {
            if (!busy) {
                LiveDemoApi.scene()?.let { tags = it }
            }
            LiveDemoApi.view()?.let { picture = it }
            delay(if (busy) 1000 else 1500)
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = LdDark) }
            Column(Modifier.weight(1f)) {
                Text(t("Live demonstration", "Live-Vorführung"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = LdDark)
                Text(t("G1 looks with its camera and shows you the thing you choose - live, nothing is recorded.",
                    "G1 schaut mit seiner Kamera und zeigt Ihnen, was Sie auswählen - live, nichts ist aufgezeichnet."),
                    fontSize = 13.sp, color = LdMuted)
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // ---------------- what G1 sees
            Card(
                Modifier.weight(1.6f).fillMaxHeight(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Box(Modifier.fillMaxSize().background(Color(0xFFF2F5F3)), contentAlignment = Alignment.Center) {
                    val pic = picture
                    if (pic != null) {
                        Image(pic.asImageBitmap(), contentDescription = t("What G1 sees", "Was G1 sieht"),
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    } else {
                        Text(if (offline) t("Demo service not reachable", "Vorführungs-Dienst nicht erreichbar")
                        else t("Waiting for the camera...", "Warte auf die Kamera..."), color = LdMuted)
                    }
                    Text(t("What G1 sees", "Was G1 sieht"),
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                            .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        color = LdGreen, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            // ---------------- choose
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("What should G1 show you?", "Was soll G1 Ihnen zeigen?"),
                    fontWeight = FontWeight.Bold, color = LdDark, fontSize = 17.sp)
                TARGET_KEYS.forEach { key ->
                    val seen = tags.firstOrNull { it.name == key }
                    val enabled = !busy && !offline && seen != null && seen.reachable
                    val active = busy && status?.target == key
                    Row(
                        Modifier.fillMaxWidth().height(68.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (active) LdGreen else if (enabled) Color.White else Color(0xFFF2F4F3))
                            .border(1.5.dp, if (enabled || active) LdGreen else LdLine, RoundedCornerShape(14.dp))
                            .clickable(enabled = enabled) {
                                error = null
                                scope.launch { LiveDemoApi.point(key, german)?.let { error = it } }
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.PanTool, null, tint = if (active) Color.White else if (enabled) LdGreen else LdMuted)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(targetTitle(key, german), fontWeight = FontWeight.Bold, fontSize = 18.sp,
                                color = if (active) Color.White else if (enabled) LdDark else LdMuted)
                            Text(
                                when {
                                    seen == null -> t("not seen", "nicht sichtbar")
                                    !seen.reachable -> t("too far for the arm", "zu weit für den Arm")
                                    seen.side == "left" -> t("seen · left arm", "gesehen · linker Arm")
                                    else -> t("seen · right arm", "gesehen · rechter Arm")
                                },
                                fontSize = 12.sp, color = if (active) Color.White else LdMuted
                            )
                        }
                    }
                }
                // ---------------- status
                val st = status
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LdMint).padding(14.dp)
                ) {
                    val (label, col) = when (st?.state) {
                        "looking" -> t("Looking...", "Schaue...") to LdGreen
                        "moving" -> t("Moving the arm...", "Bewege den Arm...") to LdGreen
                        "holding" -> t("There it is!", "Da ist es!") to LdGreen
                        "returning" -> t("Going back...", "Zurück...") to LdGreen
                        "done" -> t("Done - choose the next one", "Fertig - wählen Sie das Nächste") to LdGreen
                        "stopped" -> t("Stopped", "Gestoppt") to LdAmber
                        "failed", "refused" -> t("Not possible right now", "Gerade nicht möglich") to LdRed
                        null -> t("Offline", "Offline") to LdRed
                        else -> t("Ready", "Bereit") to LdMuted
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(col))
                        Spacer(Modifier.width(8.dp))
                        Text(label, fontWeight = FontWeight.Bold, color = LdDark)
                    }
                    val msg = error ?: st?.message?.takeIf { st.state in setOf("failed", "refused", "stopped") }
                    if (!msg.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(msg, fontSize = 12.sp, color = LdMuted)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { scope.launch { LiveDemoApi.stop() } },
                    enabled = busy,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LdRed),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("STOP", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
            }
        }
    }
}
