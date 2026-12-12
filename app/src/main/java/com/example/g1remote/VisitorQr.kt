package com.example.g1remote

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Small QR button in the top bar (next to the battery / language). Tap -> a big screen with the QR code of
 * the permanent visitor page "Talk to G1" (Studio -> Interaction -> Visitor page), so visitors scan it from
 * the tablet. The "Visitors can talk" switch needs the operator PIN every time (the top bar is visitor-facing).
 */
object G1LabVisitApi {
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val json = "application/json; charset=utf-8".toMediaType()
    private fun url(p: String) = "${G1Host.url(8000)}/api/lab/visit$p"

    data class Admin(val open: Boolean, val reason: String, val url: String, val permanent: Boolean)

    suspend fun admin(): Admin? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/admin")).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val o = JSONObject(r.body?.string().orEmpty())
                Admin(o.optBoolean("open"), o.optString("reason"), o.optString("url"), o.optBoolean("permanent"))
            }
        }.getOrNull()
    }

    /** null = ok, else the error text. */
    suspend fun setOpen(pin: String, open: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("pin", pin).put("open", open).toString().toRequestBody(json)
            http.newCall(Request.Builder().url(url("/admin")).post(body).build()).execute().use { r ->
                if (r.isSuccessful) null
                else runCatching { JSONObject(r.body?.string().orEmpty()).optString("detail") }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "HTTP ${r.code}"
            }
        } catch (e: Exception) {
            "G1 Studio not reachable (${e.message})"
        }
    }

    suspend fun qr(): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url("/qr.png")).get().build()).execute().use { r ->
                val b = if (r.isSuccessful) r.body?.bytes() else null
                b?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }
        }.getOrNull()
    }
}

private val QGreen = Color(0xFF087B39)
private val QMint = Color(0xFFE7F5EC)
private val QDark = Color(0xFF172820)
private val QMuted = Color(0xFF64756B)
private val QRed = Color(0xFFB3261E)

/** The small round QR button for the top bar. */
@Composable
fun VisitorQrButton() {
    var show by remember { mutableStateOf(false) }
    IconButton(
        onClick = { show = true },
        modifier = Modifier
            .size(40.dp)
            .background(QMint, CircleShape)
            .border(1.dp, QGreen.copy(alpha = 0.35f), CircleShape)
    ) {
        Icon(Icons.Default.QrCode2, contentDescription = "Visitor QR code", tint = QGreen, modifier = Modifier.size(24.dp))
    }
    if (show) VisitorQrDialog(onClose = { show = false })
}

@Composable
internal fun VisitorQrDialog(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var admin by remember { mutableStateOf<G1LabVisitApi.Admin?>(null) }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var askPin by remember { mutableStateOf<Boolean?>(null) }     // target state waiting for the PIN
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        admin = G1LabVisitApi.admin()
        qr = G1LabVisitApi.qr()
        loading = false
    }
    LaunchedEffect(Unit) { reload() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            shape = RoundedCornerShape(28.dp),
            color = Color.White
        ) {
            Box(Modifier.fillMaxSize()) {
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = QDark, modifier = Modifier.size(30.dp))
                }
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("Sprechen Sie mit G1", color = QGreen, fontWeight = FontWeight.Bold, fontSize = 34.sp,
                        textAlign = TextAlign.Center)
                    Text("Talk to G1", color = QDark, fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Mit dem eigenen Handy scannen · Scan with your own phone", color = QMuted, fontSize = 15.sp,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .aspectRatio(1f)
                            .sizeIn(maxWidth = 460.dp, maxHeight = 460.dp)
                            .border(3.dp, QGreen, RoundedCornerShape(24.dp))
                            .padding(18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            loading -> CircularProgressIndicator(color = QGreen)
                            qr != null -> Image(qr!!, contentDescription = "QR code of the visitor page",
                                modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                            else -> Text("QR code not available – is the online link running?", color = QRed,
                                textAlign = TextAlign.Center)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("🎤 Fragen stellen  ·  📍 Labor entdecken  ·  ⭐ Feedback", color = QDark, fontSize = 15.sp,
                        textAlign = TextAlign.Center)
                    val a = admin
                    if (a != null) {
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier
                                .background(QMint, RoundedCornerShape(16.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = QMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Visitors can talk to G1", color = QDark, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    when {
                                        a.reason == "study" -> "Paused – study session running"
                                        a.open -> "Open – G1 answers visitors' phones"
                                        else -> "Closed – the page only shows lab information"
                                    }, color = QMuted, fontSize = 12.sp
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Switch(
                                checked = a.open,
                                onCheckedChange = { askPin = it; pin = ""; error = null },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = QGreen)
                            )
                        }
                        if (!a.permanent) {
                            Spacer(Modifier.height(6.dp))
                            Text("Temporary link – the QR code changes after a restart.", color = QMuted, fontSize = 11.sp)
                        }
                    }
                    error?.let { Spacer(Modifier.height(6.dp)); Text(it, color = QRed, fontSize = 13.sp) }
                }
            }
        }
    }

    val target = askPin
    if (target != null) {
        AlertDialog(
            onDismissRequest = { askPin = null },
            title = { Text(if (target) "Open for visitors" else "Close for visitors") },
            text = {
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.take(12) }, label = { Text("Operator PIN") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                )
            },
            confirmButton = {
                TextButton(enabled = pin.isNotBlank(), onClick = {
                    val p = pin
                    askPin = null
                    pin = ""
                    scope.launch {
                        error = G1LabVisitApi.setOpen(p, target)
                        reload()
                    }
                }) { Text("OK", color = QGreen) }
            },
            dismissButton = { TextButton(onClick = { askPin = null }) { Text("Cancel") } }
        )
    }
}
