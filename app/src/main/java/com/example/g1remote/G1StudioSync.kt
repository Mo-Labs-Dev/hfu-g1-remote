package com.example.g1remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Live link to G1 Studio (backend :8000).
 *  - GET /api/app/config  -> announcement banner + which home tiles are shown
 *  - WebSocket /ws        -> "app_config_changed" / "routes_changed" pushed by Studio
 * Reconnects by itself and follows a changed robot address (G1Host).
 */
object G1StudioSync {

    data class Announcement(
        val active: Boolean = false,
        val level: String = "info",
        val textEn: String = "",
        val textDe: String = ""
    )

    data class AppConfig(
        val version: Int = 0,
        val announcement: Announcement = Announcement(),
        val tiles: Map<String, Boolean> = emptyMap()
    ) {
        fun tileVisible(key: String): Boolean = tiles[key] ?: true
    }

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config

    /** Increases whenever Studio changed a route / tour -> reload routes. */
    private val _routesVersion = MutableStateFlow(0)
    val routesVersion: StateFlow<Int> = _routesVersion

    /** Robot battery as reported by G1 Studio (level: unknown / ok / low / critical). */
    data class Battery(val soc: Double? = null, val level: String = "unknown", val charging: Boolean = false)

    private val _battery = MutableStateFlow(Battery())
    val battery: StateFlow<Battery> = _battery

    /** "Try asking" buttons on the Talk screen, chosen in G1 Studio -> Interaction -> Speaking cards. */
    data class TalkCard(val id: String, val category: String, val en: String, val de: String) {
        fun text(german: Boolean) = if (german && de.isNotBlank()) de else en
    }

    private val _talkCards = MutableStateFlow<List<TalkCard>>(emptyList())
    val talkCards: StateFlow<List<TalkCard>> = _talkCards

    /** Something a visitor said DIRECTLY to G1 ("Hey G1 ...") and G1's answer. */
    data class VoiceEvent(val heard: String, val reply: String?, val lang: String, val seq: Long)

    private val _voice = MutableStateFlow<VoiceEvent?>(null)
    val voice: StateFlow<VoiceEvent?> = _voice
    private var voiceSeq = 0L

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(4, TimeUnit.SECONDS)
        .build()

    @Volatile private var started = false
    @Volatile private var socket: WebSocket? = null
    @Volatile private var socketHost: String = ""

    fun start() {
        if (started) return
        started = true
        scope.launch {
            var n = 0
            while (true) {
                val host = G1Host.ip
                if (socket == null || host != socketHost) {
                    socket?.cancel()
                    socket = null
                    connect(host)
                    refreshConfig()
                }
                if (n % 10 == 0) refreshBattery()          // every 30 s (pushes come instantly)
                n++
                delay(3000L)
            }
        }
    }

    private fun connect(host: String) {
        socketHost = host
        val request = Request.Builder().url("ws://$host:8000/ws").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
                scope.launch { refreshConfig(); refreshTalkCards() }
                _routesVersion.value = _routesVersion.value + 1     // catch up after a reconnect
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val type = runCatching { JSONObject(text).optString("type") }.getOrDefault("")
                when (type) {
                    "app_config_changed" -> scope.launch { refreshConfig() }
                    "talk_cards_changed" -> scope.launch { refreshTalkCards() }
                    "routes_changed" -> _routesVersion.value = _routesVersion.value + 1
                    "battery" -> runCatching {
                        _battery.value = parseBattery(JSONObject(text).getJSONObject("data"))
                    }
                    "voice" -> runCatching {
                        val d = JSONObject(text).getJSONObject("data")
                        voiceSeq += 1
                        _voice.value = VoiceEvent(
                            d.optString("heard"),
                            if (d.isNull("reply")) null else d.optString("reply"),
                            d.optString("lang", "en"), voiceSeq
                        )
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        })
    }

    private fun dropped(webSocket: WebSocket) {
        if (socket === webSocket) {
            socket = null
            _connected.value = false
        }
    }

    private fun parseBattery(j: JSONObject) = Battery(
        soc = if (j.isNull("soc")) null else j.optDouble("soc"),
        level = j.optString("level", "unknown"),
        charging = j.optBoolean("charging", false)
    )

    fun refreshBattery() {
        runCatching {
            val conn = URL("${G1Host.url(8000)}/api/app/battery").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            try {
                _battery.value = parseBattery(JSONObject(conn.inputStream.bufferedReader().readText()))
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun refreshConfig() {
        runCatching {
            val conn = URL("${G1Host.url(8000)}/api/app/config").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 4000
            try {
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val a = json.optJSONObject("announcement") ?: JSONObject()
                val t = json.optJSONObject("tiles") ?: JSONObject()
                val tiles = mutableMapOf<String, Boolean>()
                t.keys().forEach { k -> tiles[k] = t.optBoolean(k, true) }
                _config.value = AppConfig(
                    version = json.optInt("version", 0),
                    announcement = Announcement(
                        active = a.optBoolean("active", false),
                        level = a.optString("level", "info"),
                        textEn = a.optString("text_en", ""),
                        textDe = a.optString("text_de", "")
                    ),
                    tiles = tiles
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    fun refreshTalkCards() {
        runCatching {
            val conn = URL("${G1Host.url(8000)}/api/interaction/cards/app").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 4000
            try {
                if (conn.responseCode != 200) return@runCatching      // older Studio without cards
                val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("cards")
                    ?: return@runCatching
                _talkCards.value = (0 until arr.length()).mapNotNull { i ->
                    val c = arr.optJSONObject(i) ?: return@mapNotNull null
                    val en = c.optString("en").trim()
                    if (en.isEmpty()) null
                    else TalkCard(c.optString("id"), c.optString("category"), en, c.optString("de").trim())
                }
            } finally {
                conn.disconnect()
            }
        }
    }
}
