package com.jarvis.assistant.voice

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class VoicePreset(
    val id: String,
    val label: String,
    val isFemale: Boolean,
    val pitch: Float,
    val rate: Float
)

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ready = false

    companion object {
        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "Ladki 1 (Sweet Hindi)", true, 1.18f, 0.98f),
            VoicePreset("female_2", "Ladki 2 (Soft & Calm)", true, 1.08f, 0.92f),
            VoicePreset("female_3", "Ladki 3 (Smart & Fast)", true, 1.24f, 1.06f),
            VoicePreset("male_1", "Ladka 1 (Deep Jarvis)", false, 0.82f, 0.96f),
            VoicePreset("male_2", "Ladka 2 (Friendly Young)", false, 0.92f, 1.03f)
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

    private fun pickDeviceVoice(isFemale: Boolean, presetId: String): Voice? {
        val available = tts?.voices?.filter {
            val lang = it.locale.language.lowercase()
            (lang == "hi" || it.locale.country.equals("IN", ignoreCase = true)) && !it.isNetworkConnectionRequired
        }.orEmpty()
        if (available.isEmpty()) return null

        val genderMatches = available.filter { v ->
            val n = v.name.lowercase()
            if (isFemale) {
                n.contains("female") || n.contains("hia") || n.contains("hic") || n.contains("hie") || n.contains("woman") || n.contains("f0")
            } else {
                n.contains("male") || n.contains("hid") || n.contains("hif") || n.contains("man") || n.contains("m0")
            }
        }
        val pool = if (genderMatches.isNotEmpty()) genderMatches else available
        val idx = when (presetId) {
            "female_2", "male_2" -> if (pool.size > 1) 1 else 0
            "female_3" -> if (pool.size > 2) 2 else 0
            else -> 0
        }
        return pool[idx]
    }

    fun speakBuiltIn(text: String, presetId: String) {
        val preset = BUILT_IN_VOICES.firstOrNull { it.id == presetId }
            ?: if (presetId == "male") BUILT_IN_VOICES[3] else BUILT_IN_VOICES[0]
        if (!ready) {
            tts?.setPitch(preset.pitch)
            tts?.setSpeechRate(preset.rate)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
            return
        }
        pickDeviceVoice(preset.isFemale, preset.id)?.let {
            try { tts?.voice = it } catch (_: Exception) {}
        }
        tts?.setPitch(preset.pitch)
        tts?.setSpeechRate(preset.rate)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
    }

    suspend fun speak(
        text: String,
        elevenApiKey: String,
        voiceId: String,
        gender: String
    ) {
        if (elevenApiKey.isBlank() || voiceId.isBlank()) {
            val presetId = when {
                BUILT_IN_VOICES.any { it.id == gender } -> gender
                gender == "male" -> "male_1"
                else -> "female_1"
            }
            speakBuiltIn(text, presetId)
            return
        }

        val audioFile = withContext(Dispatchers.IO) {
            try {
                val url = URL("https://api.elevenlabs.io/v1/text-to-speech/${voiceId.trim()}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("xi-api-key", elevenApiKey.trim())
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "audio/mpeg")
                    connectTimeout = 15000
                    readTimeout = 25000
                    doOutput = true
                }
                val payload = JSONObject().apply {
                    put("text", text)
                    put("model_id", "eleven_multilingual_v2")
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                if (conn.responseCode in 200..299) {
                    val out = File(context.cacheDir, "jarvis_tts.mp3")
                    conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                    conn.disconnect()
                    out
                } else {
                    conn.disconnect()
                    null
                }
            } catch (_: Exception) {
                null
            }
        }

        if (audioFile != null && audioFile.exists()) {
            withContext(Dispatchers.Main) {
                mediaPlayer?.release()
                mediaPlayer = MediaPlayer().apply {
                    setDataSource(audioFile.absolutePath)
                    prepare()
                    start()
                }
            }
        } else {
            speakBuiltIn(text, if (gender == "male") "male_1" else "female_1")
        }
    }

    fun release() {
        mediaPlayer?.release()
        tts?.shutdown()
    }
}
