package com.jarvis.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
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
import java.util.Locale

data class VoicePreset(
    val id: String,
    val label: String,
    val isFemale: Boolean,
    val pitch: Float,
    val rate: Float,
    val geminiVoice: String,
    val stylePrompt: String = ""
)

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedTtsModel: String? = null

    companion object {
        private val FALLBACK_MODELS = listOf("gemini-2.5-flash-preview-tts", "gemini-3.1-flash-tts-preview")
        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "👧 Ladki 1: Kore (Sweet Real)", true, 1.06f, 0.96f, "Kore"),
            VoicePreset("female_2", "👧 Ladki 2: Aoede (Soft Calm)", true, 1.00f, 0.91f, "Aoede"),
            VoicePreset("female_3", "👧 Ladki 3: Leda (Cute Fast)", true, 1.16f, 1.03f, "Leda"),
            VoicePreset("male_1", "👦 Ladka 1: Fenrir (Deep Serious)", false, 0.86f, 0.94f, "Fenrir"),
            VoicePreset("male_2", "👦 Ladka 2: Puck (Friendly Fun)", false, 0.96f, 1.02f, "Puck"),
            VoicePreset("venom", "🖤 Venom (Movie Monster Deep)", false, 0.52f, 0.80f, "Charon",
                "Speak in a terrifyingly deep, gravelly, booming Venom symbiote movie monster voice in Hindi: ")
        )
    }

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("hi", "IN"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale("en", "IN")
                }
                ready = true
            }
        }
    }

    private fun showToast(msg: String) = mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }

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
        if (key.isBlank()) { showToast("Real AI awaaz ke liye API Key daalein!"); return null }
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
        for (attempt in 1..2) {
            for (model in discoverTtsModels(key)) {
                try {
                    val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                        .openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 15000; readTimeout = 28000; doOutput = true
                    }
                    OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                    if (conn.responseCode !in 200..299) { conn.disconnect(); continue }
                    val resp = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val inline = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).optJSONObject("inlineData") ?: continue
                    val b64 = inline.optString("data", ""); if (b64.isBlank()) continue
                    val rate = Regex("rate=(\\d+)").find(inline.optString("mimeType", ""))?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000
                    val out = File(context.cacheDir, "jarvis_gemini_voice.wav")
                    out.writeBytes(wrapWav(Base64.decode(b64, Base64.DEFAULT), rate))
                    cachedTtsModel = model
                    return out
                } catch (_: Exception) {}
            }
            if (attempt == 1) try { Thread.sleep(350) } catch (_: Exception) {}
        }
        return null
    }

    private fun pickDeviceVoice(isFemale: Boolean): Voice? {
        val list = tts?.voices?.filter { it.locale.language.lowercase() == "hi" || it.locale.country.equals("IN", true) }.orEmpty()
        if (list.isEmpty()) return null
        val match = list.filter { v ->
            val n = v.name.lowercase()
            if (isFemale) n.contains("female") || n.contains("hia") || n.contains("hic") || n.contains("hie") || n.contains("f0")
            else n.contains("male") || n.contains("hid") || n.contains("hif") || n.contains("m0")
        }
        return (if (match.isNotEmpty()) match else list).first()
    }

    fun speakBuiltIn(text: String, presetId: String) {
        val preset = resolvePreset(presetId)
        if (ready) pickDeviceVoice(preset.isFemale)?.let { try { tts?.voice = it } catch (_: Exception) {} }
        tts?.setPitch(preset.pitch); tts?.setSpeechRate(preset.rate)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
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
                } catch (_: Exception) { speakBuiltIn(text, preset.id) }
            }
        } else { speakBuiltIn(text, preset.id) }
    }

    fun release() { mediaPlayer?.release(); tts?.shutdown() }
}
