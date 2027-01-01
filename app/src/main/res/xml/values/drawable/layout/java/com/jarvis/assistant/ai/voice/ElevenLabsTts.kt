package com.jarvis.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import com.jarvis.assistant.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class VoicePreset(
    val id: String,
    val label: String,
    val isFemale: Boolean,
    val geminiVoice: String,
    val previewLine: String,
    val stylePrompt: String = ""
)

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedTtsModel: String? = null

    companion object {
        private val FALLBACK_MODELS = listOf(
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts",
            "gemini-3.1-flash-tts-preview"
        )
        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "👧 Ladki 1: Kore (Sweet Real)", true, "Kore", "Hello Krishna, main Kore hoon! Tumhare liye kya kholoon?"),
            VoicePreset("female_2", "👧 Ladki 2: Aoede (Soft Calm)", true, "Aoede", "Namaste Krishna, main Aoede hoon, bilkul pyar se baat karungi."),
            VoicePreset("female_3", "👧 Ladki 3: Leda (Cute Fast)", true, "Leda", "Hey Krishna! Main Leda hoon, jaldi bolo kya kaam hai!"),
            VoicePreset("male_1", "👦 Ladka 1: Fenrir (Deep Serious)", false, "Fenrir", "Haan Krishna, main Fenrir hoon. Batao kya order hai."),
            VoicePreset("male_2", "👦 Ladka 2: Puck (Friendly Fun)", false, "Puck", "Oye Krishna bhai! Main Puck hoon, bol kya dhamaka karein!"),
            VoicePreset("venom", "🖤 Venom (Movie Monster Deep)", false, "Charon", "Hum Venom hain Krishna! Bolo, aaj kya tabahi machani hai?",
                "Speak in an extremely deep, dark, gravelly, growling, booming Venom symbiote movie monster voice in Hindi: ")
        )
    }

    private fun showToast(msg: String) = mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }

    private fun resolvePreset(id: String): VoicePreset =
        BUILT_IN_VOICES.firstOrNull { it.id == id } ?: if (id == "male") BUILT_IN_VOICES[3] else BUILT_IN_VOICES[0]

    private fun discoverTtsModels(apiKey: String): List<String> {
        val found = mutableListOf<String>()
        cachedTtsModel?.let { found.add(it) }
        try {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey")
                .openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 10000; readTimeout = 12000 }
            if (conn.responseCode in 200..299) {
                val arr = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val name = m.optString("name", "").removePrefix("models/")
                    if (name.lowercase().contains("tts") && m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty().contains("generateContent")) {
                        found.add(name)
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {}
        found.addAll(FALLBACK_MODELS)
        return found.distinct()
    }

    private fun wrapWav(pcm: ByteArray, rate: Int): ByteArray {
        if (pcm.size >= 4 && pcm[0] == 'R'.code.toByte() && pcm[1] == 'I'.code.toByte()) return pcm
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate)
            putInt(rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(pcm.size)
        }.array()
        return h + pcm
    }

    private fun synthesizeGeminiVoice(text: String, preset: VoicePreset): File? {
        val key = Prefs.get(context, Prefs.KEY_GEMINI).trim().replace("\n", "").replace(" ", "")
        if (key.isBlank()) {
            showToast("Gemini API Key khali hai! Settings me jakar AIza wali key daalo.")
            return null
        }
        val finalText = if (preset.stylePrompt.isNotBlank()) preset.stylePrompt + text else text
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", finalText)))))
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("temperature", 1.0)
                put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put(
                    "prebuiltVoiceConfig", JSONObject().put("voiceName", preset.geminiVoice)
                )))
            })
        }
        var lastErr = "Internet check karo"
        for (attempt in 1..2) {
            for (model in discoverTtsModels(key)) {
                try {
                    val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                        .openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 15000; readTimeout = 30000; doOutput = true
                    }
                    OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                    val code = conn.responseCode
                    if (code !in 200..299) { lastErr = "HTTP $code ($model)"; conn.disconnect(); continue }
                    val resp = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val inline = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).optJSONObject("inlineData") ?: continue
                    val b64 = inline.optString("data", ""); if (b64.isBlank()) continue
                    val rate = Regex("rate=(\\d+)").find(inline.optString("mimeType", ""))?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000
                    val out = File(context.cacheDir, "jarvis_gemini_voice_${System.currentTimeMillis()}.wav")
                    out.writeBytes(wrapWav(Base64.decode(b64, Base64.DEFAULT), rate))
                    cachedTtsModel = model
                    return out
                } catch (e: Exception) { lastErr = e.message ?: "Network error" }
            }
            if (attempt == 1) try { Thread.sleep(400) } catch (_: Exception) {}
        }
        showToast("Real Gemini Voice fail: $lastErr")
        return null
    }

    suspend fun speak(text: String, elevenApiKey: String, voiceId: String, gender: String) {
        val preset = resolvePreset(gender)
        val wav = withContext(Dispatchers.IO) { synthesizeGeminiVoice(text, preset) }
        if (wav != null && wav.exists()) {
            withContext(Dispatchers.Main) {
                try {
                    mediaPlayer?.release()
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
                        setDataSource(wav.absolutePath); prepare(); start()
                    }
                } catch (e: Exception) { showToast("Audio play error: ${e.message}") }
            }
        }
    }

    fun release() { mediaPlayer?.release() }
}
