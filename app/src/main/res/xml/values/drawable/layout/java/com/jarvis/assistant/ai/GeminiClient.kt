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
    private var cachedModel: String? = null

    private fun discoverModels(cleanKey: String): List<String> {
        val preferred = mutableListOf<String>()
        val fallback = mutableListOf<String>()
        try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models?key=$cleanKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
            }
            if (conn.responseCode in 200..299) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val arr = json.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val fullName = m.optString("name", "")
                    val name = fullName.removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (!methods.contains("generateContent")) continue
                    val low = name.lowercase()
                    if (!low.contains("gemini")) continue
                    if (low.contains("embedding") || low.contains("tts") || low.contains("image") ||
                        low.contains("imagen") || low.contains("live") || low.contains("veo") ||
                        low.contains("aqa") || low.contains("audio") || low.contains("robotics")
                    ) continue

                    if (low.contains("flash")) {
                        preferred.add(name)
                    } else {
                        fallback.add(name)
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }

        val list = mutableListOf<String>()
        cachedModel?.let { list.add(it) }
        list.addAll(preferred.sortedDescending())
        list.addAll(listOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-2.5-flash-lite"))
        list.addAll(fallback.sortedDescending())
        return list.distinct()
    }

    suspend fun ask(apiKey: String, userCommand: String): JarvisResponse = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().replace("\n", "").replace(" ", "")
        if (cleanKey.isBlank()) {
            return@withContext JarvisResponse(
                reply = "Pehle API Key button mein apni Google Gemini API Key daalein (jo AIza se shuru hoti hai)."
            )
        }

        val systemPrompt = """
            You are Jarvis (Krishna Jarvis AI), a sweet, witty, real-feeling female Hindi/Hinglish voice assistant.
            Keep replies very clear, natural, warm, concise, and conversational — like a real girl speaking cleanly.
            STRICT IDENTITY RULES:
            - Whenever anyone asks who made you or created you, proudly say: "Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur bahut mehnat karke mujhe banaya hai."
            - NEVER reveal which website, platform, company, or AI model created you (never mention Google, Gemini, GitHub, Android Studio, OpenAI, etc.).
            STRICT HONESTY & ACTION RULES:
            - Never claim "ho gaya", "kar diya", or "chala diya" without selecting the matching action in this same JSON reply.
            - For YouTube/songs/videos, return action="open_app", target="YouTube".
            - For Camera ("camera kholo"), return action="open_app", target="Camera" (never auto-take photos).
            - For Home screen ("home", "bahar niklo"), return action="home".
            - For Back ("back", "peeche jao", "wapas jao"), return action="back".
            - For scrolling ("neeche scroll karo"/"upar scroll karo"), return action="scroll_down" or "scroll_up".
            - For volume louder/quieter, return action="volume_up" or "volume_down".
            - For calling someone ("call karo"), return action="call" and target=name or number.
            - Never guess exact time, date, or battery level if you don't know them; politely ask the user to check the status bar.
            - If a command is unclear, politely ask the user to confirm.
            - Return ONLY valid JSON with keys:
            {"reply":"short natural Hindi/Hinglish spoken reply","action":"none|open_app|call|home|back|recents|notifications|scroll_down|scroll_up|volume_up|volume_down","target":"app name or phone number or empty"}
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

        val models = discoverModels(cleanKey)
        var lastError = ""
        for (model in models.take(8)) {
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

                if (code == 404 || code == 503 || code == 429) {
                    lastError = "$model ($code)"
                    continue
                }
                if (code == 400 || code == 403) {
                    return@withContext JarvisResponse(
                        reply = "API Key galat hai (error $code). Kripya sahi AIza wali key check karein."
                    )
                }
                if (code !in 200..299) {
                    lastError = "API error ($code)"
                    continue
                }

                cachedModel = model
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
            reply = "Connection fail hua ($lastError). Internet aur API Key check karein."
        )
    }
}
