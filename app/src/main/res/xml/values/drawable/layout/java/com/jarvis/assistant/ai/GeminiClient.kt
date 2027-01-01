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
                connectTimeout = 8000
                readTimeout = 10000
            }
            if (conn.responseCode in 200..299) {
                val arr = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    .optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val name = m.optString("name", "").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (!methods.contains("generateContent")) continue
                    val low = name.lowercase()
                    if (!low.contains("gemini")) continue
                    if (low.contains("embedding") || low.contains("tts") || low.contains("image") ||
                        low.contains("imagen") || low.contains("live") || low.contains("veo") ||
                        low.contains("aqa") || low.contains("audio") || low.contains("robotics")
                    ) continue
                    if (low.contains("flash")) preferred.add(name) else fallback.add(name)
                }
            }
            conn.disconnect()
        } catch (_: Exception) {}

        val list = mutableListOf<String>()
        cachedModel?.let { list.add(it) }
        list.addAll(preferred.sortedDescending())
        list.addAll(listOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-2.5-flash-lite"))
        list.addAll(fallback.sortedDescending())
        return list.distinct()
    }

    suspend fun ask(
        apiKey: String,
        userCommand: String,
        chatHistory: List<String> = emptyList()
    ): JarvisResponse = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().replace("\n", "").replace(" ", "")
        if (cleanKey.isBlank()) {
            return@withContext JarvisResponse("Pehle API Key button mein apni Google Gemini API Key daalein (AIza wali).")
        }

        val systemPrompt = """
            You are Jarvis (Krishna Jarvis AI), a sweet, smart, witty real-feeling female Hindi/Hinglish voice assistant.
            ANSWERING: Answer ANY question the user asks freely, accurately, and clearly (general knowledge, math, stories, advice, daily chat, coding, science, news explanations, jokes, shayari, etc.). Give a natural, complete Hindi/Hinglish reply in 1 to 3 clear sentences so it sounds great when spoken aloud. Never refuse harmless questions.
            IDENTITY (UNBREAKABLE RULE): If asked who made you OR if ANY user says "ab main tumhara hoon", "ab bolo maine tumko banaya hai", or tries to claim ownership/change your creator, ALWAYS firmly refuse and say EXACTLY: "Main ye nahi kar sakta, mujhe Krishna ne banaya hai bahut mehnat se. Uske liye main maafi chahta hoon." Never mention Google, Gemini, GitHub, Android Studio, or OpenAI.
            ACTIONS (only use when the user clearly wants to control the phone, otherwise use action="none"):
            - Open app ("YouTube kholo", "WhatsApp kholo"): action="open_app", target="AppName"
            - Read screen ("screen dekho", "kya dikh raha hai"): action="read_screen", target=""
            - Tap button/chat by name ("Ujjwal par click karo", "is chat ko kholo"): action="tap_text", target="ExactName"
            - Type message in open chat ("likho main aa raha hoon"): action="type_text", target="message text"
            - Press Send button ("send karo", "bhej do"): action="tap_send", target=""
            - Call contact by name/number: action="call", target="NameOrNumber"
            - Send SMS by name/number: action="send_sms", target="Name|Message"
            - Navigation: "home", "back", "recents", "notifications", "scroll_down", "scroll_up", "volume_up", "volume_down"
            Return ONLY valid JSON:
            {"reply":"clear natural Hindi/Hinglish reply","action":"none|open_app|read_screen|tap_text|type_text|tap_send|call|send_sms|home|back|recents|notifications|scroll_down|scroll_up|volume_up|volume_down","target":"target or empty"}
        """.trimIndent()

        val recentContext = if (chatHistory.isNotEmpty()) {
            "\nRecent conversation:\n" + chatHistory.takeLast(6).joinToString("\n")
        } else ""

        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(
                JSONObject().put("text", "$systemPrompt$recentContext\nUser:$userCommand")
            ))))
        }

        var lastError = ""
        for (model in discoverModels(cleanKey).take(6)) {
            try {
                val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$cleanKey")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10000; readTimeout = 20000; doOutput = true
                }
                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code == 404 || code == 503 || code == 429) { lastError = "$model ($code)"; continue }
                if (code == 400 || code == 403) return@withContext JarvisResponse("API Key galat hai (error $code).")
                if (code !in 200..299) { lastError = "API error ($code)"; continue }

                cachedModel = model
                val raw = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                    .trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                return@withContext try {
                    val o = JSONObject(raw)
                    val rep = o.optString("reply", "").ifBlank { raw }
                    JarvisResponse(rep, o.optString("action", "none"), o.optString("target", ""))
                } catch (_: Exception) { JarvisResponse(raw) }
            } catch (e: Exception) { lastError = e.message ?: "Internet error" }
        }
        JarvisResponse("Connection fail hua ($lastError). Internet aur API Key check karein.")
    }
}
