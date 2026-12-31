package com.jarvis.assistant.voice

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class ElevenLabsTts(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var fallbackTts: TextToSpeech? = null

    init {
        fallbackTts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                fallbackTts?.language = Locale("hi", "IN")
            }
        }
    }

    suspend fun speak(
        text: String,
        elevenApiKey: String,
        voiceId: String,
        gender: String
    ) {
        if (elevenApiKey.isBlank() || voiceId.isBlank()) {
            speakFallback(text, gender)
            return
        }
        val audioFile = withContext(Dispatchers.IO) {
            try {
                val url = URL("https://api.elevenlabs.io/v1/text-to-speech/$voiceId")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("xi-api-key", elevenApiKey)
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
            speakFallback(text, gender)
        }
    }

    private fun speakFallback(text: String, gender: String) {
        fallbackTts?.setPitch(if (gender == "female") 1.15f else 0.85f)
        fallbackTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
    }

    fun release() {
        mediaPlayer?.release()
        fallbackTts?.shutdown()
    }
}
