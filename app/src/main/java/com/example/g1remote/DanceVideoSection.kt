package com.example.g1remote

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// app colours (unchanged)
private val VGreen = Color(0xFF087B39)
private val VDark = Color(0xFF172820)
private val VMuted = Color(0xFF64756B)

/** Dance videos made in G1 Studio (Interaction -> Dance -> "Dance from video", simulation). */
object G1DanceVideoApi {
    data class Video(val id: String, val title: String, val seconds: Double)

    suspend fun list(): List<Video> = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("${G1Host.url(8000)}/api/dance/videos/app").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 4000
                c.readTimeout = 6000
                if (c.responseCode != 200) return@runCatching emptyList()
                val arr = JSONObject(c.inputStream.readBytes().decodeToString()).optJSONArray("videos")
                (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    arr!!.optJSONObject(i)?.let { Video(it.optString("id"), it.optString("title"), it.optDouble("seconds")) }
                }
            } finally {
                c.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    fun url(id: String) = "${G1Host.url(8000)}/api/dance/videos/$id/video.mp4"
}

@Composable
fun DanceVideoSection(german: Boolean) {
    fun t(en: String, de: String) = if (german) de else en
    var videos by remember { mutableStateOf<List<G1DanceVideoApi.Video>>(emptyList()) }
    var playing by remember { mutableStateOf<G1DanceVideoApi.Video?>(null) }

    LaunchedEffect(Unit) {
        while (isActive) {
            videos = G1DanceVideoApi.list()
            delay(30_000L)
        }
    }
    if (videos.isEmpty()) return

    Text(t("🎬 Watch G1 dance", "🎬 G1 tanzt – Videos"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = VDark)
    Text(
        t("Dances G1 learned from videos – shown in simulation.", "Tänze, die G1 aus Videos gelernt hat – in der Simulation."),
        fontSize = 14.sp, color = VMuted
    )
    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(videos, key = { it.id }) { v ->
            Surface(
                color = Color.White, shape = RoundedCornerShape(18.dp), shadowElevation = 3.dp,
                modifier = Modifier.width(240.dp).height(130.dp).clickable { playing = v }
            ) {
                Column(
                    Modifier.fillMaxSize().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("▶", fontSize = 34.sp, color = VGreen)
                    Spacer(Modifier.height(6.dp))
                    Text(v.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = VDark,
                        textAlign = TextAlign.Center, maxLines = 2)
                }
            }
        }
    }

    playing?.let { v ->
        Dialog(onDismissRequest = { playing = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoURI(Uri.parse(G1DanceVideoApi.url(v.id)))
                            setOnPreparedListener { mp -> mp.isLooping = true; start() }
                        }
                    },
                    onRelease = { it.stopPlayback() },
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth()
                )
                Text(
                    v.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(24.dp)
                )
                Button(
                    onClick = { playing = null },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.9f)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(20.dp)
                ) { Text(t("✕ Close", "✕ Schließen"), color = VDark, fontWeight = FontWeight.Bold) }
                Text(
                    t("Simulation – the real G1 does not move", "Simulation – der echte G1 bewegt sich nicht"),
                    color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(20.dp)
                )
            }
        }
    }
}
