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
    val geminiVoice: String
)

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedTtsModel: String? = null

    companion object {
        private val FALLBACK_TTS_MODELS = listOf(
            "gemini-2.5-flash-preview-tts",
            "gemini-3.1-flash-tts-preview"
        )

        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "Kore (Sweet Real Girl)", true, 1.08f, 0.98f, "Kore"),
            VoicePreset("female_2", "Aoede (Soft Real Girl)", true, 1.04f, 0.95f, "Aoede"),
            VoicePreset("female_3", "Leda (Cute Real Girl)", true, 1.12f, 1.00f, "Leda"),
            VoicePreset("male_1", "Fenrir (Deep AI Boy)", false, 0.88f, 0.96f, "Fenrir"),
            VoicePreset("male_2", "Puck (Friendly AI Boy)", false, 0.94f, 1.00f, "Puck")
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

    private fun showToast(msg: String) {
        mainHandler.post {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolvePreset(gender: String): VoicePreset =
        BUILT_IN_VOICES.firstOrNull { it.id == gender }
            ?: if (gender == "male") BUILT_IN_VOICES[3] else BUILT_IN_VOICES[0]

    private fun discoverTtsModels(apiKey: String): List<String> {
        val found = mutableListOf<String>()
        cachedTtsModel?.let { found.add(it) }
        try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
            }
            if (conn.responseCode in 200..299) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val arr = json.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val name = m.optString("name", "").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (name.lowercase().contains("tts") && methods.contains("generateContent")) {
                        found.add(name)
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }
        found.addAll(FALLBACK_TTS_MODELS)
        return found.distinct()
    }

    private fun wrapPcmInWav(pcm: ByteArray, sampleRate: Int = 24000, channels: Int = 1): ByteArray {
        if (pcm.size >= 4 && pcm[0] == 'R'.code.toByte() && pcm[1] == 'I'.code.toByte() &&
            pcm[2] == 'F'.code.toByte() && pcm[3] == 'F'.code.toByte()
        ) {
            return pcm
        }
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(pcm.size)
        }.array()
        return header + pcm
    }

    private fun parseSampleRate(mimeType: String): Int {
        val match = Regex("rate=(\\d+)").find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000
    }

    private fun synthesizeGeminiVoice(text: String, preset: VoicePreset): File? {
        val apiKey = Prefs.get(context, Prefs.KEY_GEMINI).trim().replace("\n", "").replace(" ", "")
        if (apiKey.isBlank()) {
            showToast("Real AI awaaz ke liye API Key daalein!")
            return null
        }

        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", text))
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("temperature", 1.0)
                put("speechConfig", JSONObject().apply {
                    put("voiceConfig", JSONObject().apply {
                        put("prebuiltVoiceConfig", JSONObject().apply {
                            put("voiceName", preset.geminiVoice)
                        })
                    })
                })
            })
        }

        var lastCode = 0
        for (model in discoverTtsModels(apiKey)) {
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 12000
                    readTimeout = 25000
                    doOutput = true
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val code = conn.responseCode
                lastCode = code
                if (code !in 200..299) {
                    conn.disconnect()
                    continue
                }
                val respText = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val part = JSONObject(respText)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts").getJSONObject(0)
                val inlineData = part.optJSONObject("inlineData") ?: continue
                val b64 = inlineData.optString("data", "")
                if (b64.isBlank()) continue

                val mime = inlineData.optString("mimeType", "audio/L16;rate=24000")
                val sampleRate = parseSampleRate(mime)
                val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                val wavBytes = wrapPcmInWav(rawBytes, sampleRate, 1)
                val out = File(context.cacheDir, "jarvis_gemini_voice.wav")
                out.writeBytes(wavBytes)
                cachedTtsModel = model
                return out
            } catch (_: Exception) {
            }
        }
        if (lastCode != 0) {
            showToast("AI Voice error ($lastCode) — backup voice chal rahi hai")
        }
        return null
    }

    private fun pickDeviceVoice(isFemale: Boolean, presetId: String): Voice? {
        val available = tts?.voices?.filter {
            val lang = it.locale.language.lowercase()
            (lang == "hi" || it.locale.country.equals("IN", ignoreCase = true))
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
        val preset = resolvePreset(presetId)
        if (ready) {
            pickDeviceVoice(preset.isFemale, preset.id)?.let {
                try { tts?.voice = it } catch (_: Exception) {}
            }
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
        val preset = resolvePreset(gender)
        val wavFile = withContext(Dispatchers.IO) {
            synthesizeGeminiVoice(text, preset)
        }
        if (wavFile != null && wavFile.exists()) {
            withContext(Dispatchers.Main) {
                try {
                    mediaPlayer?.release()
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .build()
                        )
                        setDataSource(wavFile.absolutePath)
                        prepare()
                        start()
                    }
                } catch (_: Exception) {
                    speakBuiltIn(text, preset.id)
                }
            }
        } else {
            speakBuiltIn(text, preset.id)
        }
    }

    fun release() {
        mediaPlayer?.release()
        tts?.shutdown()
    }
}
