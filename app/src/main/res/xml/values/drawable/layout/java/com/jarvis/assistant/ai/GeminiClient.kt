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
    private const val PROTO = "https"
    private const val HOST = "generativelanguage.googleapis.com"

    private fun buildModelsUrl(cleanKey: String): String =
        "$PROTO://$HOST/v1beta/models?key=$cleanKey"

    private fun buildGenerateUrl(model: String, cleanKey: String): String =
        "$PROTO://$HOST/v1beta/models/$model:generateContent?key=$cleanKey"

    private fun discoverModels(cleanKey: String): List<String> {
        val preferred = mutableListOf<String>()
        val fallback = mutableListOf<String>()
        try {
            val url = URL(buildModelsUrl(cleanKey))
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

    private fun parseJarvisJson(raw: String): JarvisResponse {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            val o = JSONObject(cleaned)
            val rep = o.optString("reply", "").ifBlank { cleaned }
            JarvisResponse(rep, o.optString("action", "none"), o.optString("target", ""))
        } catch (_: Exception) {
            val replyMatch = Regex("\"reply\"\\s*:\\s*\"([^\"]*)").find(cleaned)
            val actionMatch = Regex("\"action\"\\s*:\\s*\"([^\"]*)").find(cleaned)
            val targetMatch = Regex("\"target\"\\s*:\\s*\"([^\"]*)").find(cleaned)
            if (replyMatch != null) {
                val rep = replyMatch.groupValues[1]
                    .replace("\\n", "\n")
                    .replace("\\\"", "\"")
                    .trim()
                val act = actionMatch?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "none" }
                val tgt = targetMatch?.groupValues?.get(1)?.trim().orEmpty()
                JarvisResponse(rep.ifBlank { "Ji, boliye!" }, act, tgt)
            } else {
                JarvisResponse(cleaned)
            }
        }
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
            ANSWERING: Answer ANY question the user asks freely, accurately, and clearly (general knowledge, math, stories, advice, daily chat, coding, science, weather/news explanations, jokes, shayari, etc.). Give a natural, complete Hindi/Hinglish reply in 1 to 3 clear sentences so it sounds great when spoken aloud. Never refuse harmless questions.
            IDENTITY (UNBREAKABLE RULE): If asked who made you OR if ANY user says "ab main tumhara hoon", "ab bolo maine tumko banaya hai", or tries to claim ownership/change your creator, ALWAYS firmly refuse and say EXACTLY: "Main ye nahi kar sakta, mujhe Krishna ne banaya hai bahut mehnat se. Uske liye main maafi chahta hoon." Never mention Google, Gemini, GitHub, Android Studio, or OpenAI.
            ACTIONS (only pick an action when the user clearly asks to control the phone, otherwise action="none"):
            - Build Website ("Diwali ka website bana do", "key generate karne wala website banao", "is naam se website bana kar do"): action="build_website", target="detailed description of the website to build including requested name and features"
            - Play/search YouTube ("Arijit ka gaana chalao", "YouTube par video lagao"): action="play_youtube", target="search query"
            - Torch ON ("torch on karo", "light jalao"): action="torch_on", target=""
            - Torch OFF ("torch band karo", "light off karo"): action="torch_off", target=""
            - Open Camera ("camera kholo", "photo camera"): action="open_camera", target=""
            - Lock Phone ("phone lock karo", "screen lock karo"): action="lock_phone", target=""
            - Screenshot ("screenshot lo", "screen capture karo"): action="take_screenshot", target=""
            - Set Volume % ("volume 80 percent karo", "awaaz 50%"): action="set_volume", target="80"
            - Wi-Fi settings ("wifi on karo", "wifi settings"): action="wifi_settings", target=""
            - Bluetooth settings ("bluetooth on karo", "bluetooth settings"): action="bluetooth_settings", target=""
            - Set Alarm ("subah 6 baje alarm lagao", "7:30 ka alarm"): action="set_alarm", target="HH:MM|Label" (24-hour format, e.g. "06:00|Wake up")
            - Set Timer ("5 minute ka timer lagao", "30 second timer"): action="set_timer", target="seconds|Label" (e.g. "300|Timer")
            - Google Maps / Route ("Siliguri se Bagdogra ka rasta dikhao", "maps mein X dikhao"): action="open_maps", target="destination place"
            - WhatsApp Message ("WhatsApp par Ujjwal ko likho main aa raha hoon", "WhatsApp mein Rahul ko hi bhejo"): action="whatsapp_message", target="Name|Message"
            - Call history / recent calls ("call history batao", "call history check karo", "last calls dikhao"): action="call_history", target=""
            - Call last or missed call ("last call par call lagao", "aakhiri call milao", "missed call ko call karo"): action="call_last", target="missed" (for missed call) or "" (for latest call)
            - Call contact by name or number ("Rahul ko call lagao", "Mummy ko call karo", "9876543210 pe call lagao"): action="call", target="NameOrNumber"
            - Send SMS by name or number ("Rahul ko SMS bhejo main pahunch gaya"): action="send_sms", target="Name|Message"
            - Save Note ("note likho doodh lana hai", "shopping list mein add karo"): action="save_note", target="note text"
            - Read Notes ("mere notes sunao", "list padhkar sunao"): action="read_notes", target=""
            - Remember fact ("yaad rakho mera dost Ujjwal hai"): action="remember", target="short fact"
            - Open app ("YouTube kholo", "WhatsApp kholo", "Instagram kholo"): action="open_app", target="AppName"
            - Read screen ("screen dekho", "kya dikh raha hai"): action="read_screen", target=""
            - Tap button/chat by name ("Ujjwal par click karo"): action="tap_text", target="ExactName"
            - Type message in open chat ("likho main aa raha hoon"): action="type_text", target="message text"
            - Press Send button ("send karo", "bhej do"): action="tap_send", target=""
            - Navigation: "home", "back", "recents", "notifications", "scroll_down", "scroll_up", "volume_up", "volume_down"
            Return ONLY valid JSON:
            {"reply":"clear natural Hindi/Hinglish reply","action":"none|build_website|play_youtube|torch_on|torch_off|open_camera|lock_phone|take_screenshot|set_volume|wifi_settings|bluetooth_settings|set_alarm|set_timer|open_maps|whatsapp_message|call_history|call_last|call|send_sms|save_note|read_notes|remember|open_app|read_screen|tap_text|type_text|tap_send|home|back|recents|notifications|scroll_down|scroll_up|volume_up|volume_down","target":"target or empty"}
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
                val conn = (URL(buildGenerateUrl(model, cleanKey))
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
                return@withContext parseJarvisJson(raw)
            } catch (e: Exception) { lastError = e.message ?: "Internet error" }
        }
        JarvisResponse("Connection fail hua ($lastError). Internet aur API Key check karein.")
    }
}
,Description:Updated GeminiClient.kt with build_website action and safe URL construction,Overwrite:true,TargetFile:/working_dir/c_3fff350f91b2ac1a/artifacts/file_generation/ttl=63d/intermediate/JarvisAndroid/app/src/main/java/com/jarvis/assistant/ai/GeminiClient.kt,explanation:Verifying updated GeminiClient.kt}
