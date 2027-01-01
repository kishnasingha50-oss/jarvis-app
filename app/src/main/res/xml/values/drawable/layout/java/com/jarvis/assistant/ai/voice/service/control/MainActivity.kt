package com.jarvis.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ai.GeminiClient
import com.jarvis.assistant.control.DeviceController
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var tts: ElevenLabsTts
    private var speechRecognizer: SpeechRecognizer? = null
    private var continuousListening = false
    private var announcedAllPermissions = false

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionsUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)

        val savedVoice = Prefs.get(this, Prefs.KEY_GENDER, "female_1")
        if (savedVoice.startsWith("male")) {
            binding.rbMale.isChecked = true
        } else {
            binding.rbFemale.isChecked = true
        }

        binding.rbFemale.setOnClickListener { showVoicePicker(isFemale = true) }
        binding.rbMale.setOnClickListener { showVoicePicker(isFemale = false) }

        binding.tvTranscript.text =
            "Jarvis: Haan, main abhi dekh pa rahi hoon aapko! Mujhe Krishna ne bahut dimaag se aur bahut mehnat karke banaya hai."

        lifecycleScope.launch {
            delay(800)
            speakNow("Haan, main abhi dekh pa rahi hoon aapko. Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur bahut mehnat karke mujhe banaya hai.")
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnGrantPermissions.setOnClickListener { requestAllPermissions() }

        binding.btnMic.setOnClickListener {
            if (!continuousListening) {
                startHandsFree()
            } else {
                stopHandsFree()
            }
        }

        binding.btnSend.setOnClickListener {
            val text = binding.etCommand.text.toString().trim()
            if (text.isNotBlank()) {
                binding.etCommand.text?.clear()
                handleCommand(text)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsUi()
    }

    private fun showVoicePicker(isFemale: Boolean) {
        val presets = ElevenLabsTts.BUILT_IN_VOICES.filter { it.isFemale == isFemale }
        val labels = presets.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (isFemale) "Ladki ki Awaaz Chunein (3)" else "Ladke ki Awaaz Chunein (2)")
            .setItems(labels) { _, idx ->
                val chosen = presets[idx]
                Prefs.put(this, Prefs.KEY_GENDER, chosen.id)
                Toast.makeText(this, "Active: ${chosen.label}", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    speakNow("Namaste! Ab aap meri ye nayi awaaz sun rahe hain. Mujhe Krishna ne banaya hai.")
                }
            }
            .show()
    }

    private fun refreshPermissionsUi() {
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val accessOk = JarvisAccessibilityService.instance != null
        binding.tvPermStatus.text =
            "Mic: ${if (micOk) "ON" else "OFF"}  |  Overlay: ${if (overlayOk) "ON" else "OFF"}  |  Control: ${if (accessOk) "ON" else "OFF"}"

        if (micOk && overlayOk && accessOk && !announcedAllPermissions) {
            announcedAllPermissions = true
            lifecycleScope.launch {
                speakNow("Bahut accha, aapne poora permission de diya hai. Ab main sab kuch kar sakti hoon.")
            }
        }
    }

    private fun requestAllPermissions() {
        permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE))
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Please allow Display Over Other Apps", Toast.LENGTH_SHORT).show()
        } else if (JarvisAccessibilityService.instance == null) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Turn ON 'Jarvis Phone Control' in Accessibility", Toast.LENGTH_LONG).show()
        }
    }

    private fun startHandsFree() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        continuousListening = true
        binding.tvStatus.text = "ON • Jarvis sun raha hai... (Band karne ko dubara dabaein)"
        lifecycleScope.launch {
            speakNow("Start ho gaya. Ab boliye, main sun rahi hoon.")
            delay(1800)
            listenOnce()
        }
    }

    private fun stopHandsFree() {
        continuousListening = false
        speechRecognizer?.destroy()
        speechRecognizer = null
        binding.tvStatus.text = "Band hai • Start karne ke liye dabaein"
    }

    private fun listenOnce() {
        if (!continuousListening) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            binding.tvStatus.text = "Is phone mein voice recognition available nahi hai."
            return
        }
        runOnUiThread {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        binding.tvStatus.text = "Sun rahi hoon..."
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        binding.tvStatus.text = "Soch rahi hoon..."
                    }
                    override fun onError(error: Int) {
                        if (continuousListening) {
                            lifecycleScope.launch {
                                delay(700)
                                listenOnce()
                            }
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            handleCommand(spoken)
                        } else if (continuousListening) {
                            lifecycleScope.launch {
                                delay(600)
                                listenOnce()
                            }
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            }
            speechRecognizer?.startListening(intent)
        }
    }

    private fun handleCommand(command: String) {
        binding.tvStatus.text = "Soch rahi hoon..."
        binding.tvTranscript.text = "You: $command\n\nJarvis: ..."
        lifecycleScope.launch {
            val geminiKey = Prefs.get(this@MainActivity, Prefs.KEY_GEMINI)
            val resp = GeminiClient.ask(geminiKey, command)
            binding.tvTranscript.text = "You: $command\n\nJarvis: ${resp.reply}"
            binding.tvStatus.text = "Action: ${resp.action}"

            DeviceController.execute(this@MainActivity, resp.action, resp.target)
            speakNow(resp.reply)

            if (continuousListening) {
                delay(2200)
                listenOnce()
            } else {
                binding.tvStatus.text = "Ready • Start karne ke liye dabaein"
            }
        }
    }

    private suspend fun speakNow(text: String) {
        val voicePreset = Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female_1")
        val elevenKey = Prefs.get(this@MainActivity, Prefs.KEY_ELEVEN)
        val voiceId = if (voicePreset.startsWith("female")) {
            Prefs.get(this@MainActivity, Prefs.KEY_VOICE_FEMALE)
        } else {
            Prefs.get(this@MainActivity, Prefs.KEY_VOICE_MALE)
        }
        tts.speak(text, elevenKey, voiceId, voicePreset)
    }

    override fun onDestroy() {
        continuousListening = false
        speechRecognizer?.destroy()
        tts.release()
        super.onDestroy()
    }
}
