package com.jarvis.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import com.jarvis.assistant.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class VoicePreset(
    val id: String,
    val label: String,
    val isFemale: Boolean,
    val geminiVoice: String,
    val previewLine: String,
    val stylePrompt: String = ""
)

class ElevenLabsTts(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var activeSocket: WebSocket? = null
    private var activeTrack: AudioTrack? = null

    companion object {
        val BUILT_IN_VOICES = listOf(
            VoicePreset("female_1", "Girl (Default)", true, "Kore", "Hello Krishna, main tumhari default girl voice hoon! Batao kya kaam hai?"),
            VoicePreset("jarvis", "Jarvis", false, "Orus", "Hello Krishna, main Jarvis hoon. Bolo aaj kya karna hai?",
                "Speak in a calm, confident, smart AI assistant male voice in Hindi. "),
            VoicePreset("kore", "Kore", true, "Kore", "Hello Krishna, main Kore hoon! Sweet aur real awaaz mein baat kar rahi hoon."),
            VoicePreset("male_2", "Puck", false, "Puck", "Oye Krishna bhai! Main Puck hoon, bol kya dhamaka karein!"),
            VoicePreset("charon", "Charon", false, "Charon", "Namaste Krishna, main Charon hoon. Bolo kya order hai."),
            VoicePreset("male_1", "Fenrir", false, "Fenrir", "Haan Krishna, main Fenrir hoon. Batao kya kaam hai."),
            VoicePreset("female_2", "Aoede", true, "Aoede", "Namaste Krishna, main Aoede hoon, bilkul pyar se baat karungi."),
            VoicePreset("female_3", "Leda", true, "Leda", "Hey Krishna! Main Leda hoon, jaldi bolo kya kaam hai!"),
            VoicePreset("orus", "Orus", false, "Orus", "Hello Krishna, main Orus hoon. Ekdum clear aur strong awaaz."),
            VoicePreset("zephyr", "Zephyr", true, "Zephyr", "Hey Krishna! Main Zephyr hoon, halka aur fresh feel aa raha hai na?"),
            VoicePreset("venom", "Venom", false, "Charon", "Hum Venom hain Krishna! Bolo, aaj kya tabahi machani hai?",
                "Speak in an extremely deep, dark, gravelly, growling, booming Venom symbiote movie monster voice in Hindi. ")
        )
    }

    private fun showToast(msg: String) = mainHandler.post {
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    private fun resolvePreset(id: String): VoicePreset =
        BUILT_IN_VOICES.firstOrNull { it.id == id } ?: if (id == "male") BUILT_IN_VOICES[3] else BUILT_IN_VOICES[0]

    private fun makeAudioTrack(): AudioTrack {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply {
                try { setVolume(1.0f) } catch (_: Exception) {}
            }
    }

    private fun stopCurrent() {
        try { activeSocket?.close(1000, "new speech") } catch (_: Exception) {}
        activeSocket = null
        try { activeTrack?.stop(); activeTrack?.release() } catch (_: Exception) {}
        activeTrack = null
    }

    suspend fun speak(text: String, elevenApiKey: String, voiceId: String, gender: String) {
        val key = Prefs.get(context, Prefs.KEY_GEMINI).trim().replace("\n", "").replace(" ", "")
        if (key.isBlank()) {
            showToast("Pehle Settings mein Gemini API Key daalein!")
            return
        }
        val preset = resolvePreset(gender)
        val savedModel = Prefs.get(context, "gemini_model", "gemini-4-live").trim().removePrefix("models/")
        val modelName = if (savedModel.lowercase().contains("live")) savedModel else "gemini-4-live"

        withContext(Dispatchers.IO) {
            stopCurrent()
            val done = CompletableDeferred<Unit>()
            var gotAudio = false
            var stage = "connecting"
            val track = makeAudioTrack()
            activeTrack = track
            try { track.play() } catch (_: Exception) {}

            val wsUrl = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$key"
            val req = Request.Builder().url(wsUrl).build()

            val ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    stage = "setup_sent"
                    val style = if (preset.stylePrompt.isNotBlank()) preset.stylePrompt else "Speak naturally and warmly in Hindi/Hinglish. "
                    val setup = JSONObject().put("setup", JSONObject().apply {
                        put("model", "models/$modelName")
                        put("generationConfig", JSONObject().apply {
                            put("responseModalities", JSONArray().put("AUDIO"))
                            put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put(
                                "prebuiltVoiceConfig", JSONObject().put("voiceName", preset.geminiVoice)
                            )))
                        })
                        put("systemInstruction", JSONObject().put("parts", JSONArray().put(
                            JSONObject().put("text", "${style}Read the user's message aloud EXACTLY as written, without adding extra words.")
                        )))
                    })
                    webSocket.send(setup.toString())
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    onMessage(webSocket, bytes.utf8())
                }

                override fun onMessage(webSocket: WebSocket, message: String) {
                    try {
                        val root = JSONObject(message)
                        if (root.has("setupComplete")) {
                            stage = "text_sent"
                            val input = JSONObject().put("realtimeInput", JSONObject().put("text", text))
                            webSocket.send(input.toString())
                            return
                        }
                        val err = root.optJSONObject("error")
                        if (err != null) {
                            stage = "api_error"
                            showToast("Gemini Live: ${err.optString("message", "error")}")
                            if (!done.isCompleted) done.complete(Unit)
                            return
                        }
                        val server = root.optJSONObject("serverContent") ?: return
                        val parts = server.optJSONObject("modelTurn")?.optJSONArray("parts")
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                                val b64 = inline.optString("data", "")
                                if (b64.isNotBlank()) {
                                    val pcm = Base64.decode(b64, Base64.DEFAULT)
                                    gotAudio = true
                                    stage = "audio_ok"
                                    try { track.write(pcm, 0, pcm.size) } catch (_: Exception) {}
                                }
                            }
                        }
                        if (server.optBoolean("turnComplete", false)) {
                            if (!done.isCompleted) done.complete(Unit)
                        }
                    } catch (e: Exception) {
                        stage = "parse_err:${e.message}"
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    stage = "fail:${response?.code ?: ""}"
                    if (!gotAudio) showToast("Voice fail (${response?.code ?: ""}): ${t.message ?: "Internet/Key check"}")
                    if (!done.isCompleted) done.complete(Unit)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    stage = "closed:$code"
                    if (!gotAudio && code != 1000) showToast("Voice band ($code): $reason")
                    if (!done.isCompleted) done.complete(Unit)
                }
            })
            activeSocket = ws
            withTimeoutOrNull(20000L) { done.await() }
            if (!gotAudio) {
                showToast("Voice nahi aayi [$stage] ($modelName)")
            }
            try { ws.close(1000, "done") } catch (_: Exception) {}
            try { Thread.sleep(250) } catch (_: Exception) {}
            try { track.stop(); track.release() } catch (_: Exception) {}
            if (activeTrack === track) activeTrack = null
            if (activeSocket === ws) activeSocket = null
        }
    }

    fun release() {
        stopCurrent()
        client.dispatcher.executorService.shutdown()
    }
}
