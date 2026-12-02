package com.example.g1remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * G1 Studio -> Robots (one platform, several robots: G1, Simulated robot, Unitree A1 ...).
 *   GET  /api/robots                 list + status + capabilities
 *   POST /api/robots/{id}/activate   PIN - only the active robot can move
 *   POST /api/robots/{id}/move       PIN - vx, vy, wz (repeat ~3x per second while a button is held)
 *   POST /api/robots/{id}/posture    PIN - stand / sit / lie
 *   POST /api/robots/{id}/stop       no PIN
 *   POST /api/robots/stop-all        no PIN - stopping must always be possible
 * The server checks the PIN and the limits; the app only shows what the robot can do (capabilities).
 */
object G1RobotsApi {

    data class Robot(
        val id: String,
        val name: String,
        val type: String,
        val typeLabel: String,
        val active: Boolean,
        val online: Boolean,
        val battery: Double?,
        val mode: String?,
        val message: String,
        val caps: Set<String>
    ) {
        fun can(cap: String) = cap in caps
        val icon: String
            get() = when (type) {
                "g1" -> "🤖"
                "a1" -> "🐕"
                "sim" -> "🧪"
                else -> "⚙️"
            }
    }

    class ApiError(message: String) : Exception(message)

    private fun request(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 4000): JSONObject {
        val c = URL("${G1Host.url(8000)}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs + 2000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            if (code >= 400) {
                throw ApiError(json.optString("detail").ifBlank { "HTTP $code" })
            }
            return json
        } finally {
            c.disconnect()
        }
    }

    suspend fun list(): List<Robot> = withContext(Dispatchers.IO) {
        val arr = request("GET", "/api/robots", timeoutMs = 6000).optJSONArray("robots") ?: return@withContext emptyList()
        (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            val st = r.optJSONObject("status") ?: JSONObject()
            val capsObj = r.optJSONObject("capabilities") ?: JSONObject()
            val caps = capsObj.keys().asSequence().filter { capsObj.optBoolean(it) }.toSet()
            Robot(
                id = r.optString("id"),
                name = r.optString("name"),
                type = r.optString("type"),
                typeLabel = r.optString("type_label"),
                active = r.optBoolean("active"),
                online = st.optBoolean("online"),
                battery = if (st.isNull("battery") || !st.has("battery")) null else st.optDouble("battery"),
                mode = st.optString("mode").takeIf { it.isNotBlank() && it != "null" },
                message = st.optString("message"),
                caps = caps
            )
        }
    }

    suspend fun activate(id: String, pin: String) = withContext(Dispatchers.IO) {
        request("POST", "/api/robots/$id/activate", JSONObject().put("pin", pin))
        Unit
    }

    suspend fun move(id: String, pin: String, vx: Double, vy: Double, wz: Double) = withContext(Dispatchers.IO) {
        request("POST", "/api/robots/$id/move",
            JSONObject().put("pin", pin).put("vx", vx).put("vy", vy).put("wz", wz), timeoutMs = 2000)
        Unit
    }

    suspend fun posture(id: String, pin: String, name: String) = withContext(Dispatchers.IO) {
        request("POST", "/api/robots/$id/posture", JSONObject().put("pin", pin).put("name", name))
        Unit
    }

    suspend fun stop(id: String) = withContext(Dispatchers.IO) {
        runCatching { request("POST", "/api/robots/$id/stop", JSONObject(), timeoutMs = 2000) }
        Unit
    }

    suspend fun stopAll() = withContext(Dispatchers.IO) {
        runCatching { request("POST", "/api/robots/stop-all", JSONObject(), timeoutMs = 2000) }
        Unit
    }
}
