package com.example.g1remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Spoken tasks -> G1 does them autonomously (G1 Studio /api/task):
 * "Show me target A", "Pick up the box", "Zeig mir Ziel B", "Nimm das Objekt".
 * G1 looks with its camera, walks to the work table if needed, and shows the thing with its arm.
 */
object G1TaskApi {
    private val targets = listOf(
        Regex("\\b(target|ziel|box|kiste|place|platz|spot)\\s*-?\\s*a\\b"),
        Regex("\\b(target|ziel|box|kiste|place|platz|spot)\\s*-?\\s*b\\b"),
        Regex("\\b(object|objekt|gegenstand|box|kiste|cup|tasse|basket|korb|thing|ding)\\b")
    )
    private val verbs = Regex(
        "\\b(pick|grab|take|get|bring|lift|nimm|nehmen|hol|holen|greif|greifen|heb|heben|" +
            "show|point|where|look|find|zeig|zeige|zeigen|wo|such|finde|schau)\\w*"
    )

    /** Same rule as the server (task_service.parse), so the app knows before asking. */
    fun isTask(text: String): Boolean {
        val t = " " + text.lowercase().replace(Regex("[^a-zäöüß0-9 ]+"), " ") + " "
        return targets.any { it.containsMatchIn(t) } && verbs.containsMatchIn(t)
    }

    /** Returns G1's reply, or null when the server did not treat it as a task. */
    suspend fun handle(text: String, german: Boolean): String? = withContext(Dispatchers.IO) {
        val c = URL("${G1Host.url(8000)}/api/task").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 4000
            c.readTimeout = 8000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use {
                it.write(JSONObject().put("text", text).put("lang", if (german) "de" else "en").toString().toByteArray())
            }
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            if (o.optBoolean("handled")) o.optString("reply") else null
        } finally {
            c.disconnect()
        }
    }
}
