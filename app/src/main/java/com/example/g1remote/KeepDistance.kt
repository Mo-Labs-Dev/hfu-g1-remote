package com.example.g1remote

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// app colours (unchanged)
private val KGreen = Color(0xFF087B39)
private val KMint = Color(0xFFE7F5EC)
private val KDark = Color(0xFF172820)
private val KMuted = Color(0xFF64756B)

/** G1 Studio personal space (GET /api/settings/space). */
object G1SpaceApi {
    data class Space(val active: Boolean, val keepM: Double, val moving: Boolean, val textEn: String, val textDe: String)

    suspend fun status(): Space? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("${G1Host.url(8000)}/api/settings/space").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 2000
                c.readTimeout = 3000
                if (c.responseCode != 200) return@runCatching null
                val js = JSONObject(c.inputStream.readBytes().let { String(it) })
                Space(js.optBoolean("active"), js.optDouble("keep_m", 1.0), js.optBoolean("moving"),
                    js.optString("text_en"), js.optString("text_de"))
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }
}

private fun metresText(m: Double, german: Boolean): String {
    val n = if (m % 1.0 == 0.0) m.toInt().toString() else m.toString().let { if (german) it.replace('.', ',') else it }
    return if (german) "$n Meter" else if (m == 1.0) "1 metre" else "$n metres"
}

/**
 * Full page "Please keep your distance" while G1 Studio reports that someone is too close.
 * Gentle colours, big hand, disappears by itself when the person steps back.
 */
@Composable
fun KeepDistancePage(german: Boolean) {
    var space by remember { mutableStateOf<G1SpaceApi.Space?>(null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            space = G1SpaceApi.status()
            delay(1000L)
        }
    }
    val sp = space
    AnimatedVisibility(visible = sp?.active == true, enter = fadeIn(), exit = fadeOut()) {
        val keep = sp?.keepM ?: 1.0
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.padding(40.dp)
            ) {
                Box(
                    Modifier
                        .size(170.dp)
                        .clip(RoundedCornerShape(85.dp))
                        .background(KMint),
                    contentAlignment = Alignment.Center
                ) { Text("✋", fontSize = 90.sp) }
                Text(
                    if (german) "Bitte halten Sie etwas Abstand" else "Please keep a little distance",
                    fontSize = 40.sp, fontWeight = FontWeight.Bold, color = KDark, textAlign = TextAlign.Center
                )
                Text(
                    if (german) "Bitte bleiben Sie etwa ${metresText(keep, true)} von mir entfernt" +
                        (if (sp?.moving == true) ", während ich mich bewege." else ".")
                    else "Please stay about ${metresText(keep, false)} away from me" +
                        (if (sp?.moving == true) " while I am moving." else "."),
                    fontSize = 26.sp, color = KGreen, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                )
                Text(
                    if (german) "Das ist zu Ihrer Sicherheit. Vielen Dank! 😊" else "This is for your safety. Thank you! 😊",
                    fontSize = 20.sp, color = KMuted, textAlign = TextAlign.Center
                )
            }
        }
    }
}
