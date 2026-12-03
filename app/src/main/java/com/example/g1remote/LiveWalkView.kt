package com.example.g1remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// app colours (unchanged)
private val LGreen = Color(0xFF087B39)
private val LDark = Color(0xFF172820)
private val LMuted = Color(0xFF64756B)
private val LRed = Color(0xFFB3261E)

/**
 * Read-only live data for the walking screen (G1 Studio, port 8000):
 *   GET /api/greeter/live.jpg   webcam picture
 *   GET /api/map/info           map size / resolution / origin
 *   GET /api/map/image.png      the lab map
 *   GET /api/map/live           G1 position {pose: {x, y, yaw}}
 *   GET /api/map/guide          walk status incl. planned path + goal (autonomous walks)
 *   GET /api/map/routes         recorded routes / tours (their path on the map)
 */
object G1LiveApi {
    data class MapInfo(val w: Int, val h: Int, val res: Double, val ox: Double, val oy: Double)
    data class Pose(val x: Double, val y: Double, val yaw: Double)
    data class Walk(val path: List<Pair<Double, Double>>, val goal: Pair<Double, Double>?, val blocked: Boolean)

    private fun bytes(path: String, timeoutMs: Int = 3000): ByteArray? {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            if (c.responseCode in 200..299) c.inputStream.readBytes() else null
        } catch (_: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    private fun json(path: String): JSONObject? =
        bytes(path)?.let { runCatching { JSONObject(String(it)) }.getOrNull() }

    private fun pts(a: JSONArray?): List<Pair<Double, Double>> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
            a.optJSONArray(i)?.let { p -> p.optDouble(0) to p.optDouble(1) }
        }

    /** Webcam picture; if the webcam does not answer, G1's head camera. Second value: "webcam" / "head". */
    suspend fun camera(): Pair<Bitmap, String>? = withContext(Dispatchers.IO) {
        bytes("/api/greeter/live.jpg", 2500)?.let { b ->
            BitmapFactory.decodeByteArray(b, 0, b.size)?.let { return@withContext it to "webcam" }
        }
        val c = URL(G1Host.url(8770) + "/snapshot").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 2500
            c.readTimeout = 2500
            if (c.responseCode in 200..299) {
                val b = c.inputStream.readBytes()
                BitmapFactory.decodeByteArray(b, 0, b.size)?.let { it to "head" }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    suspend fun mapInfo(): MapInfo? = withContext(Dispatchers.IO) {
        json("/api/map/info")?.let { j ->
            val o = j.optJSONArray("origin")
            MapInfo(j.optInt("width_px"), j.optInt("height_px"), j.optDouble("resolution", 0.05),
                o?.optDouble(0) ?: 0.0, o?.optDouble(1) ?: 0.0).takeIf { it.w > 0 && it.h > 0 }
        }
    }

    suspend fun mapImage(): Bitmap? = withContext(Dispatchers.IO) {
        bytes("/api/map/image.png", 6000)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    suspend fun pose(): Pose? = withContext(Dispatchers.IO) {
        json("/api/map/live")?.optJSONObject("pose")?.let { p ->
            if (p.has("x") && p.has("y")) Pose(p.optDouble("x"), p.optDouble("y"), p.optDouble("yaw", 0.0)) else null
        }
    }

    /** Planned path of an autonomous walk, or the recorded path of the route / tour being walked. */
    suspend fun walk(): Walk? = withContext(Dispatchers.IO) {
        val g = json("/api/map/guide") ?: return@withContext null
        val blocked = g.optString("state") == "blocked"
        val goal = g.optJSONArray("goal")?.let { it.optDouble(0) to it.optDouble(1) }
        var path = pts(g.optJSONArray("path"))
        if (path.size < 2) {
            val route = g.optString("route")
            val arr = bytes("/api/map/routes")?.let { runCatching { JSONArray(String(it)) }.getOrNull() }
            if (arr != null) for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optString("name") == route) path = pts(r.optJSONArray("path"))
            }
        }
        Walk(path, goal ?: path.lastOrNull(), blocked)
    }
}

/** Live camera + map with route while G1 walks (right side of the guide screen). */
@Composable
fun LiveWalkPanel(german: Boolean, modifier: Modifier = Modifier) {
    fun t(en: String, de: String) = if (german) de else en

    var cam by remember { mutableStateOf<Bitmap?>(null) }
    var camOk by remember { mutableStateOf(true) }
    var camSource by remember { mutableStateOf("webcam") }
    var info by remember { mutableStateOf<G1LiveApi.MapInfo?>(null) }
    var map by remember { mutableStateOf<Bitmap?>(null) }
    var pose by remember { mutableStateOf<G1LiveApi.Pose?>(null) }
    var walk by remember { mutableStateOf<G1LiveApi.Walk?>(null) }

    // camera ~3 pictures per second
    LaunchedEffect(Unit) {
        while (isActive) {
            val r = G1LiveApi.camera()
            val b = r?.first
            if (r != null) { cam = r.first; camSource = r.second }
            camOk = r != null
            delay(if (b != null) 300L else 2000L)
        }
    }
    // map once, position every second, path every 2 s
    LaunchedEffect(Unit) {
        while (isActive && (info == null || map == null)) {
            if (info == null) info = G1LiveApi.mapInfo()
            if (map == null) map = G1LiveApi.mapImage()
            if (info == null || map == null) delay(3000L)
        }
    }
    LaunchedEffect(Unit) {
        var n = 0
        while (isActive) {
            G1LiveApi.pose()?.let { pose = it }
            if (n++ % 2 == 0) G1LiveApi.walk()?.let { walk = it }
            delay(1000L)
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ---------------- camera
        Surface(
            color = Color(0xFF111614), shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val c = cam
                if (c != null) {
                    Image(c.asImageBitmap(), contentDescription = t("G1 camera", "G1-Kamera"),
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(t("Camera starting…", "Kamera startet…"), color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
                }
                Row(
                    Modifier.align(Alignment.TopStart).padding(12.dp)
                        .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (camOk) Color(0xFFE53935) else Color.Gray))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (!camOk) t("camera offline", "Kamera offline")
                        else if (camSource == "head") t("LIVE · G1 head camera", "LIVE · G1-Kopfkamera")
                        else t("LIVE · webcam", "LIVE · Webcam"),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // ---------------- map with route
        Surface(
            color = Color.White, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            Box(Modifier.fillMaxSize()) {
                val inf = info
                val bmp = map
                if (inf == null || bmp == null) {
                    Text(t("Loading map…", "Karte wird geladen…"), color = LMuted, fontSize = 14.sp,
                        modifier = Modifier.align(Alignment.Center))
                } else {
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                        fun col(x: Double) = (x - inf.ox) / inf.res
                        fun row(y: Double) = inf.h - 1 - (y - inf.oy) / inf.res
                        val path = walk?.path.orEmpty()
                        val p = pose
                        // area to show: path + G1, 1.5 m around, at least 6 m
                        val xs = path.map { it.first } + listOfNotNull(p?.x, walk?.goal?.first)
                        val ys = path.map { it.second } + listOfNotNull(p?.y, walk?.goal?.second)
                        var c0: Double; var c1: Double; var r0: Double; var r1: Double
                        if (xs.isEmpty()) {
                            c0 = 0.0; c1 = inf.w.toDouble(); r0 = 0.0; r1 = inf.h.toDouble()
                        } else {
                            val pad = 1.5 / inf.res
                            c0 = col(xs.minOrNull()!!) - pad; c1 = col(xs.maxOrNull()!!) + pad
                            r0 = row(ys.maxOrNull()!!) - pad; r1 = row(ys.minOrNull()!!) + pad
                            val minPx = 6.0 / inf.res
                            if (c1 - c0 < minPx) { val m = (c0 + c1) / 2; c0 = m - minPx / 2; c1 = m + minPx / 2 }
                            if (r1 - r0 < minPx) { val m = (r0 + r1) / 2; r0 = m - minPx / 2; r1 = m + minPx / 2 }
                        }
                        // keep the canvas aspect ratio
                        val aspect = size.width / size.height
                        val bw = c1 - c0; val bh = r1 - r0
                        if (bw / bh < aspect) { val nw = bh * aspect; val m = (c0 + c1) / 2; c0 = m - nw / 2; c1 = m + nw / 2 }
                        else { val nh = bw / aspect; val m = (r0 + r1) / 2; r0 = m - nh / 2; r1 = m + nh / 2 }
                        val s = (size.width / (c1 - c0)).toFloat()
                        fun sx(x: Double) = ((col(x) - c0) * s).toFloat()
                        fun sy(y: Double) = ((row(y) - r0) * s).toFloat()

                        // map picture (only the part inside the image)
                        val ic0 = max(0.0, c0).toInt(); val ir0 = max(0.0, r0).toInt()
                        val ic1 = min(inf.w.toDouble(), c1).toInt(); val ir1 = min(inf.h.toDouble(), r1).toInt()
                        if (ic1 > ic0 && ir1 > ir0) {
                            drawImage(
                                img,
                                srcOffset = IntOffset(ic0, ir0), srcSize = IntSize(ic1 - ic0, ir1 - ir0),
                                dstOffset = IntOffset(((ic0 - c0) * s).toInt(), ((ir0 - r0) * s).toInt()),
                                dstSize = IntSize(((ic1 - ic0) * s).toInt(), ((ir1 - ir0) * s).toInt())
                            )
                        }
                        // route
                        if (path.size >= 2) {
                            val line = Path().apply {
                                moveTo(sx(path[0].first), sy(path[0].second))
                                path.drop(1).forEach { lineTo(sx(it.first), sy(it.second)) }
                            }
                            drawPath(line, LGreen.copy(alpha = 0.85f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        // goal
                        walk?.goal?.let { (gx, gy) ->
                            drawCircle(Color.White, 11.dp.toPx(), Offset(sx(gx), sy(gy)))
                            drawCircle(LDark, 8.dp.toPx(), Offset(sx(gx), sy(gy)))
                            drawCircle(Color.White, 3.dp.toPx(), Offset(sx(gx), sy(gy)))
                        }
                        // G1 with heading
                        p?.let {
                            val c = Offset(sx(it.x), sy(it.y))
                            val dir = Offset(cos(it.yaw).toFloat(), -sin(it.yaw).toFloat())
                            val tip = c + dir * 26.dp.toPx()
                            drawLine(if (walk?.blocked == true) LRed else LGreen, c, tip, 5.dp.toPx(), StrokeCap.Round)
                            drawCircle(Color.White, 13.dp.toPx(), c)
                            drawCircle(if (walk?.blocked == true) LRed else LGreen, 10.dp.toPx(), c)
                        }
                    }
                }
                Text(
                    t("● G1   — route   ◉ goal", "● G1   — Weg   ◉ Ziel"),
                    color = LMuted, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(14.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.85f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}
