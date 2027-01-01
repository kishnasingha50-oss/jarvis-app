package com.jarvis.assistant

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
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
    private var isSpeaking = false
    private var announcedAllPermissions = false
    private lateinit var audioManager: AudioManager
    private var savedNotifVol = -1
    private var savedSystemVol = -1
    private var idleAnimator: ObjectAnimator? = null
    private var micPulseAnimator: ObjectAnimator? = null
    private var chatModeActive = false
    private val chatHistory = mutableListOf<String>()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionsUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        playWakeUpEyelidIntro()

        val savedVoice = Prefs.get(this, Prefs.KEY_GENDER, "female_1")
        if (savedVoice.startsWith("male")) {
            binding.rbMale.isChecked = true
        } else {
            binding.rbFemale.isChecked = true
        }

        binding.rbFemale.setOnClickListener { showVoicePicker(isFemale = true) }
        binding.rbMale.setOnClickListener { showVoicePicker(isFemale = false) }

        val wakeSpeech = "Ruko, main abhi neend se uthi hoon. Ek minute ruko... Bas haan, ab main tumko dekh pa rahi hoon! Kya karna hai mere ko batao? Pehle sab permission allow kar do, phir main tumhara mobile aur apps control karungi, tumhare saath baat karungi, YouTube par video chala dungi, aur call ya SMS bhi bhej dungi!"
        binding.tvTranscript.text = "Jarvis: $wakeSpeech"

        lifecycleScope.launch {
            delay(900)
            speakNow(wakeSpeech)
        }

        binding.btnMenu.setOnClickListener { showMainMenu() }

        binding.btnEnergy.setOnClickListener {
            Toast.makeText(this, "Jarvis Energy: 1 • Sab tayyar hai!", Toast.LENGTH_SHORT).show()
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

    private fun showMainMenu() {
        val options = arrayOf(
            "🔑 API Key Setting",
            "🛡️ Permissions Allow Karein",
            "👧 Ladki ki Awaaz (3 AI)",
            "👦 Ladke ki Awaaz (2 AI)",
            "🧹 Chat Saaf Karein (Full Girl)",
            "ℹ️ Jarvis ke baare mein"
        )
        AlertDialog.Builder(this)
            .setTitle("Jarvis Menu")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, SettingsActivity::class.java))
                    1 -> requestAllPermissions()
                    2 -> showVoicePicker(isFemale = true)
                    3 -> showVoicePicker(isFemale = false)
                    4 -> resetToFullGirl()
                    5 -> lifecycleScope.launch {
                        speakNow("Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur bahut mehnat karke mujhe banaya hai.")
                    }
                }
            }
            .show()
    }

    private fun enterChatMode() {
        if (chatModeActive) return
        chatModeActive = true
        runOnUiThread {
            idleAnimator?.cancel()
            idleAnimator = null
            val shiftUp = -(binding.root.height * 0.24f)
            binding.ivAvatar.animate()
                .scaleX(0.46f)
                .scaleY(0.46f)
                .translationY(shiftUp)
                .setDuration(600)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    val pScaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.46f, 0.48f)
                    val pScaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.46f, 0.48f)
                    val pMoveY = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, shiftUp, shiftUp - 8f)
                    idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, pScaleX, pScaleY, pMoveY).apply {
                        duration = 2400
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.REVERSE
                        interpolator = AccelerateDecelerateInterpolator()
                        start()
                    }
                }.start()

            binding.tvTranscript.maxLines = 10
            binding.tvTranscript.animate()
                .translationY(-14f)
                .setDuration(450)
                .start()
        }
    }

    private fun resetToFullGirl() {
        chatModeActive = false
        chatHistory.clear()
        idleAnimator?.cancel()
        idleAnimator = null
        binding.tvTranscript.maxLines = 2
        binding.tvTranscript.text = "Hello babu, shona, kya kholoon tumhare liye?"
        binding.tvTranscript.animate().translationY(0f).setDuration(350).start()
        binding.ivAvatar.animate()
            .scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(550)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                val pScaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.038f)
                val pScaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.038f)
                val pMoveY = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -15f)
                idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, pScaleX, pScaleY, pMoveY).apply {
                    duration = 2500
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }.start()
    }

    private fun playWakeUpEyelidIntro() {
        val root = binding.root as FrameLayout
        val topLid = View(this).apply {
            setBackgroundColor(Color.parseColor("#080D18"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.TOP
            )
        }
        val bottomLid = View(this).apply {
            setBackgroundColor(Color.parseColor("#080D18"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.BOTTOM
            )
        }
        root.addView(topLid)
        root.addView(bottomLid)

        binding.ivAvatar.scaleX = 1.10f
        binding.ivAvatar.scaleY = 1.10f

        root.post {
            val halfH = (root.height / 2f) + 40f
            topLid.layoutParams = (topLid.layoutParams as FrameLayout.LayoutParams).apply { height = halfH.toInt() }
            bottomLid.layoutParams = (bottomLid.layoutParams as FrameLayout.LayoutParams).apply { height = halfH.toInt() }
            root.requestLayout()

            topLid.animate().translationY(-halfH * 0.35f).setDuration(750).withEndAction {
                topLid.animate().translationY(0f).setDuration(260).withEndAction {
                    topLid.animate().translationY(-halfH * 1.15f).setDuration(950)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .withEndAction { root.removeView(topLid) }.start()
                }.start()
            }.start()

            bottomLid.animate().translationY(halfH * 0.35f).setDuration(750).withEndAction {
                bottomLid.animate().translationY(0f).setDuration(260).withEndAction {
                    bottomLid.animate().translationY(halfH * 1.15f).setDuration(950)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .withEndAction { root.removeView(bottomLid) }.start()
                }.start()
            }.start()

            binding.ivAvatar.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(1900)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    if (!chatModeActive) {
                        val pScaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.038f)
                        val pScaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.038f)
                        val pMoveY = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -15f)
                        idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, pScaleX, pScaleY, pMoveY).apply {
                            duration = 2500
                            repeatCount = ValueAnimator.INFINITE
                            repeatMode = ValueAnimator.REVERSE
                            interpolator = AccelerateDecelerateInterpolator()
                            start()
                        }
                    }
                }.start()
        }
    }

    private fun setActiveGlow(active: Boolean) {
        runOnUiThread {
            if (active) {
                if (micPulseAnimator == null) {
                    val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.12f)
                    val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.12f)
                    val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 1.0f, 0.85f)
                    micPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.btnMic, sx, sy, alpha).apply {
                        duration = 650
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.REVERSE
                        start()
                    }
                }
                idleAnimator?.duration = 950
            } else {
                micPulseAnimator?.cancel()
                micPulseAnimator = null
                binding.btnMic.scaleX = 1f
                binding.btnMic.scaleY = 1f
                binding.btnMic.alpha = 1f
                idleAnimator?.duration = 2500
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsUi()
    }

    private fun muteBeep(mute: Boolean) {
        try {
            if (mute) {
                if (savedNotifVol < 0) savedNotifVol = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
                if (savedSystemVol < 0) savedSystemVol = audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM)
                audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
                audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
            } else {
                if (savedNotifVol >= 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotifVol, 0)
                    savedNotifVol = -1
                }
                if (savedSystemVol >= 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, savedSystemVol, 0)
                    savedSystemVol = -1
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun showVoicePicker(isFemale: Boolean) {
        val presets = ElevenLabsTts.BUILT_IN_VOICES.filter { it.isFemale == isFemale }
        val labels = presets.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (isFemale) "Ladki ki Awaaz Chunein (3 AI)" else "Ladke ki Awaaz Chunein (2 AI)")
            .setItems(labels) { _, idx ->
                val chosen = presets[idx]
                Prefs.put(this, Prefs.KEY_GENDER, chosen.id)
                Toast.makeText(this, "Active: ${chosen.label}", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    speakNow("Hello babu, shona, kya kholoon tumhare liye? Mujhe Krishna ne banaya hai.")
                }
            }
            .show()
    }

    private fun refreshPermissionsUi() {
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val callOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val accessOk = JarvisAccessibilityService.instance != null
        binding.tvPermStatus.text =
            "Mic: ${if (micOk) "ON" else "OFF"} | Call: ${if (callOk) "ON" else "OFF"} | Overlay: ${if (overlayOk) "ON" else "OFF"} | Control: ${if (accessOk) "ON" else "OFF"}"

        if (micOk && callOk && overlayOk && accessOk && !announcedAllPermissions) {
            announcedAllPermissions = true
            lifecycleScope.launch {
                speakNow("Bahut accha, aapne poora permission de diya hai. Ab main sab kuch kar sakti hoon.")
            }
        }
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val callOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

        if (!micOk || !callOk) {
            lifecycleScope.launch { speakNow("Pehle Mic aur Call ka permission Allow karein.") }
            permLauncher.launch(perms.toTypedArray())
        } else if (!Settings.canDrawOverlays(this)) {
            lifecycleScope.launch { speakNow("Ab Display over other apps ko ON karein.") }
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Display Over Other Apps ON karein", Toast.LENGTH_SHORT).show()
        } else if (JarvisAccessibilityService.instance == null) {
            lifecycleScope.launch { speakNow("Aakhiri step: Accessibility mein Jarvis Phone Control ko ON karein.") }
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Accessibility mein 'Jarvis Phone Control' ON karein", Toast.LENGTH_LONG).show()
        } else {
            lifecycleScope.launch { speakNow("Sabhi permissions pehle se ON hain!") }
        }
    }

    private fun startHandsFree() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestAllPermissions()
            return
        }
        enterChatMode()
        continuousListening = true
        setActiveGlow(true)
        binding.tvStatus.text = "ON • Sun rahi hoon..."
        lifecycleScope.launch {
            speakNow("Hello babu, shona, kya kholoon tumhare liye?")
            delay(1400)
            listenOnce()
        }
    }

    private fun stopHandsFree() {
        continuousListening = false
        setActiveGlow(false)
        muteBeep(false)
        speechRecognizer?.destroy()
        speechRecognizer = null
        binding.tvStatus.text = "Band hai • Start karne ko dabaein"
    }

    private fun listenOnce() {
        if (!continuousListening || isSpeaking) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            binding.tvStatus.text = "Voice recognition available nahi hai."
            return
        }
        runOnUiThread {
            muteBeep(true)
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
                        binding.tvStatus.text = "Jawab la rahi hoon..."
                    }
                    override fun onError(error: Int) {
                        if (continuousListening && !isSpeaking) {
                            lifecycleScope.launch {
                                delay(250)
                                listenOnce()
                            }
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            handleCommand(spoken)
                        } else if (continuousListening && !isSpeaking) {
                            lifecycleScope.launch {
                                delay(200)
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
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(intent)
    
