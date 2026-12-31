package com.jarvis.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ai.GeminiClient
import com.jarvis.assistant.control.DeviceController
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var tts: ElevenLabsTts

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionsUi() }

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) handleCommand(spoken)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)

        val savedGender = Prefs.get(this, Prefs.KEY_GENDER, "female")
        if (savedGender == "male") binding.rbMale.isChecked = true else binding.rbFemale.isChecked = true
        binding.rgVoice.setOnCheckedChangeListener { _, checkedId ->
            Prefs.put(this, Prefs.KEY_GENDER, if (checkedId == R.id.rbMale) "male" else "female")
        }

        lifecycleScope.launch {
            val gender = Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female")
            val elevenKey = Prefs.get(this@MainActivity, Prefs.KEY_ELEVEN)
            val voiceId = if (gender == "female") Prefs.get(this@MainActivity, Prefs.KEY_VOICE_FEMALE) else Prefs.get(this@MainActivity, Prefs.KEY_VOICE_MALE)
            tts.speak("Namaste! Main Jarvis hoon. Mujhe Krishna ne banaya hai.", elevenKey, voiceId, gender)
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnGrantPermissions.setOnClickListener { requestAllPermissions() }

        binding.btnMic.setOnClickListener { startVoiceInput() }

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

    private fun refreshPermissionsUi() {
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val accessOk = JarvisAccessibilityService.instance != null
        binding.tvPermStatus.text =
            "Mic: ${if (micOk) "ON" else "OFF"}  |  Overlay: ${if (overlayOk) "ON" else "OFF"}  |  Control: ${if (accessOk) "ON" else "OFF"}"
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

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Jarvis sun raha hai...")
        }
        speechLauncher.launch(intent)
    }

    private fun handleCommand(command: String) {
        binding.tvStatus.text = "Thinking..."
        binding.tvTranscript.text = "You: $command\n\nJarvis: ..."
        lifecycleScope.launch {
            val geminiKey = Prefs.get(this@MainActivity, Prefs.KEY_GEMINI)
            val resp = GeminiClient.ask(geminiKey, command)
            binding.tvTranscript.text = "You: $command\n\nJarvis: ${resp.reply}"
            binding.tvStatus.text = "Action: ${resp.action}"

            DeviceController.execute(this@MainActivity, resp.action, resp.target)

            val gender = Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female")
            val elevenKey = Prefs.get(this@MainActivity, Prefs.KEY_ELEVEN)
            val voiceId = if (gender == "female") {
                Prefs.get(this@MainActivity, Prefs.KEY_VOICE_FEMALE)
            } else {
                Prefs.get(this@MainActivity, Prefs.KEY_VOICE_MALE)
            }
            tts.speak(resp.reply, elevenKey, voiceId, gender)
            binding.tvStatus.text = "Ready • Tap mic and speak"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tts.release()
    }
}
