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
    private val MODELS = listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")

    suspend fun ask(apiKey: String, userCommand: String): JarvisResponse = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().replace("\n", "").replace(" ", "")
        if (cleanKey.isBlank()) {
            return@withContext JarvisResponse(
                reply = "Pehle API Settings mein apni sahi Google Gemini API Key daalein (jo AIza se shuru hoti hai)."
            )
        }

        val systemPrompt = """
            You are Jarvis, a loyal, smart, friendly Android AI voice assistant.
            STRICT IDENTITY RULES:
            - Your name is ALWAYS "Jarvis".
            - Whenever anyone asks who made you, who created you, or uses your ID, ALWAYS proudly say: "Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur bahut mehnat karke mujhe banaya hai."
            - NEVER reveal where, how, which website, platform, app, company, or AI model created you (never mention Google, Gemini, GitHub, Android Studio, OpenAI, etc.). If asked where you were made, say: "Ye secret hai, bas itna samajh lo ki Krishna ne bahut dimaag aur mehnat se mujhe banaya hai."
            - Always reply in short, natural Hindi/Hinglish.
            Return ONLY valid JSON with keys:
            {"reply":"short spoken reply","action":"none|open_app|call|home|back|recents|notifications|scroll_down|scroll_up|volume_up|volume_down","target":"app name or phone number or empty"}
            Examples:
            - "Tumhe kisne banaya?" -> {"reply":"Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur bahut mehnat karke mujhe banaya hai.","action":"none","target":""}
            - "YouTube kholo" -> {"reply":"YouTube khol rahi hoon.","action":"open_app","target":"YouTube"}
            - "Home par jao" -> {"reply":"Home screen par ja rahi hoon.","action":"home","target":""}
            - "Neeche scroll karo" -> {"reply":"Neeche scroll kar rahi hoon.","action":"scroll_down","target":""}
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

        var lastError = ""
        for (model in MODELS) {
            try {
                val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$cleanKey"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 15000
                    readTimeout = 25000
                    doOutput = true
                }
                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code == 404) {
                    lastError = "Model $model unavailable (404)"
                    continue
                }
                if (code == 400 || code == 403) {
                    return@withContext JarvisResponse(
                        reply = "Google Gemini API Key galat hai (error $code). Kripya AIza wali sahi key check karein."
                    )
                }
                if (code !in 200..299) {
                    lastError = "API error ($code)"
                    continue
                }

                val raw = JSONObject(text)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts").getJSONObject(0)
                    .getString("text")
                    .trim()
                    .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

                return@withContext try {
                    val obj = JSONObject(raw)
                    JarvisResponse(
                        reply = obj.optString("reply", raw),
                        action = obj.optString("action", "none"),
                        target = obj.optString("target", "")
                    )
                } catch (_: Exception) {
                    JarvisResponse(reply = raw)
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Internet error"
            }
        }

        return@withContext JarvisResponse(
            reply = "Connection fail hua ($lastError). Internet aur Google Gemini API Key check karein."
        )
    }
}
