package com.jarvis.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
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
    val geminiVoice: String,
    val elevenVoiceId: String,
    val previewLine: String,
    val stylePrompt: String = ""
)

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var backupTts: TextToSpeech? = null
    private var backupReady = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedTtsModel: String? = null
    private var cachedModelList: List<String>? = null

    init {
        backupTts = TextToSpeech(context.applicationContext) { status ->
            backupReady = (status == TextToSpeech.SUCCESS)
            if (backupReady) backupTts?.language = Locale("hi", "IN")
        }
    }

    companion object {
        private val FALLBACK_MODELS = listOf(
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts",
            "gemini-3.1-flash-tts-preview"
        )
        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "👧 Ladki 1: Kore (Sweet Real)", true, "Kore", "EXAVITQu4vr4xnSDxMaL", "Hello Krishna, main Kore hoon! Tumhare liye kya kholoon?"),
            VoicePreset("female_2", "👧 Ladki 2: Aoede (Soft Calm)", true, "Aoede", "21m00Tcm4TlvDq8ikWAM", "Namaste Krishna, main Aoede hoon, bilkul pyar se baat karungi."),
            VoicePreset("female_3", "👧 Ladki 3: Leda (Cute Fast)", true, "Leda", "MF3mGyEYCl7XYWbV9V6O", "Hey Krishna! Main Leda hoon, jaldi bolo kya kaam hai!"),
            VoicePreset("male_1", "👦 Ladka 1: Fenrir (Deep Serious)", false, "Fenrir", "onwK4e9ZLuTAKqWW03F9", "Haan Krishna, main Fenrir hoon. Batao kya order hai."),
            VoicePreset("male_2", "👦 Ladka 2: Puck (Friendly Fun)", false, "Puck", "TxGEqnHWrfWFTfGW9XjX", "Oye Krishna bhai! Main Puck hoon, bol kya dhamaka karein!"),
            VoicePreset("venom", "🖤 Venom (Movie Monster Deep)", false, "Charon", "N2lVS1w4EtoT3dr4eOWO", "Hum Venom hain Krishna! Bolo, aaj kya tabahi machani hai?",
                "Speak in an extremely deep, dark, gravelly, growling, booming Venom symbiote movie monster voice in Hindi: ")
        )
    }

    private fun resolvePreset(id: String): VoicePreset =
        BUILT_IN_VOICES.firstOrNull { it.id == id } ?: if (id == "male") BUILT_IN_VOICES[3] else BUILT_IN_VOICES[0]

    private fun discoverTtsModels(apiKey: String): List<String> {
        cachedModelList?.let { return (listOfNotNull(cachedTtsModel) + it).distinct() }
        val found = mutableListOf<String>()
        found.addAll(FALLBACK_MODELS)
        try {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey")
                .openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 8000; readTimeout = 10000 }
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
        cachedModelList = found.distinct()
        return (listOfNotNull(cachedTtsModel) + cachedModelList!!).distinct()
    }

    private fun wrapWav(pcm: ByteArray, rate: Int): ByteArray {
        if (pcm.size >= 4 && pcm[0] == 'R'.code.toByte() && pcm[1] == 'I'.code.toByte()) return pcm
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate)
            putInt(rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(pcm.size)
        }.array() + pcm
    }

    private fun synthesizeGeminiVoice(text: String, preset: VoicePreset): File? {
        val key = Prefs.get(context, Prefs.KEY_GEMINI).trim().replace("\n", "").replace(" ", "")
        if (key.isBlank()) return null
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
        for (model in discoverTtsModels(key).take(5)) {
            try {
                val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10000; readTimeout = 20000; doOutput = true
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val code = conn.responseCode
                if (code !in 200..299) { conn.disconnect(); if (code == 429) try { Thread.sleep(200) } catch (_: Exception) {}; continue }
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val inline = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).optJSONObject("inlineData") ?: continue
                val b64 = inline.optString("data", ""); if (b64.isBlank()) continue
                val rate = Regex("rate=(\\d+)").find(inline.optString("mimeType", ""))?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000
                val out = File(context.cacheDir, "jarvis_gemini_${System.currentTimeMillis()}.wav")
                out.writeBytes(wrapWav(Base64.decode(b64, Base64.DEFAULT), rate))
                cachedTtsModel = model
                return out
            } catch (_: Exception) {}
        }
        return null
    }

    private fun synthesizeElevenLabs(text: String, preset: VoicePreset): File? {
        val key = Prefs.get(context, Prefs.KEY_ELEVEN).trim()
        if (key.isBlank()) return null
        return try {
            val conn = (URL("https://api.elevenlabs.io/v1/text-to-speech/${preset.elevenVoiceId}")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; setRequestProperty("xi-api-key", key)
                setRequestProperty("Content-Type", "application/json"); setRequestProperty("Accept", "audio/mpeg")
                connectTimeout = 10000; readTimeout = 20000; doOutput = true
            }
            val body = JSONObject().put("text", text).put("model_id", "eleven_multilingual_v2")
            OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
            if (conn.responseCode !in 200..299) { conn.disconnect(); return null }
            val out = File(context.cacheDir, "jarvis_eleven_${System.currentTimeMillis()}.mp3")
            conn.inputStream.use { inp -> out.outputStream().use { inp.copyTo(it) } }
            conn.disconnect(); out
        } catch (_: Exception) { null }
    }

    private fun speakBackup(text: String, preset: VoicePreset) {
        if (!backupReady || backupTts == null) return
        mainHandler.post {
            try {
                backupTts?.language = Locale("hi", "IN")
                val (pitch, rate) = when (preset.id) {
                    "venom" -> 0.55f to 0.78f
                    "male_1" -> 0.78f to 0.92f
                    "male_2" -> 0.92f to 1.02f
                    "female_3" -> 1.18f to 1.08f
                    "female_2" -> 1.02f to 0.94f
                    else -> 1.10f to 0.98f
                }
                backupTts?.setPitch(pitch); backupTts?.setSpeechRate(rate)
                backupTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
            } catch (_: Exception) {}
        }
    }

    suspend fun speak(text: String, elevenApiKey: String, voiceId: String, gender: String) {
        val preset = resolvePreset(gender)
        val audio = withContext(Dispatchers.IO) {
            synthesizeGeminiVoice(text, preset) ?: synthesizeElevenLabs(text, preset)
        }
        if (audio != null && audio.exists()) {
            withContext(Dispatchers.Main) {
                try {
                    mediaPlayer?.release()
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
                        setDataSource(audio.absolutePath); prepare(); start()
                    }
                } catch (_: Exception) { speakBackup(text, preset) }
            }
        } else {
            speakBackup(text, preset)
        }
    }

    fun release() {
        try { mediaPlayer?.release() } catch (_: Exception) {}
        try { backupTts?.stop(); backupTts?.shutdown() } catch (_: Exception) {}
    }
}
