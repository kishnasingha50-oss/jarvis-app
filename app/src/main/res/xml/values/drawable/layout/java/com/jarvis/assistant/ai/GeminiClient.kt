package com.jarvis.assistant.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class JarvisResponse(
    val reply: String,
    val action: String = "none",
    val target: String = ""
)

object GeminiClient {
    private const val MODEL = "gemini-2.0-flash"

    suspend fun ask(apiKey: String, userCommand: String): JarvisResponse = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext JarvisResponse(
                reply = "Pehle API Settings mein apni Google Gemini API Key daalein."
            )
        }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent?key=$apiKey"
        val systemPrompt = """
            You are Jarvis, a friendly Android AI voice assistant created by Krishna (कृष्णा ने मुझे बनाया है). Always speak short natural Hindi/Hinglish. When asked who made you or introducing yourself, proudly say Krishna ne mujhe banaya hai.
            Return ONLY valid JSON with keys:
            {"reply":"short spoken reply","action":"none|open_app|call|home|back|recents|notifications|scroll_down|scroll_up|volume_up|volume_down","target":"app name or phone number or empty"}
        """.trimIndent()

        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", "$systemPrompt\nUser:$userCommand"))
                    })
                })
            })
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().use { it.readText() }
        conn.disconnect()

        if (code !in 200..299) {
            return@withContext JarvisResponse("API error ($code). Please check your Gemini API key.")
        }

        return@withContext try {
            val raw = JSONObject(text)
                .getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts").getJSONObject(0)
                .getString("text")
                .trim()
                .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val obj = JSONObject(raw)
            JarvisResponse(
                reply = obj.optString("reply", raw),
                action = obj.optString("action", "none"),
                target = obj.optString("target", "")
            )
        } catch (e: Exception) {
            JarvisResponse(reply = "Command samajh aaya, par response format galat tha.")
        }
    }
}
