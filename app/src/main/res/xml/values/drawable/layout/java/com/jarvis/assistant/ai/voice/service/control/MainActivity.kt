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
    private var announcedAll = false
    private lateinit var audioManager: AudioManager
    private var savedNotifVol = -1
    private var savedSystemVol = -1
    private var idleAnimator: ObjectAnimator? = null
    private var micPulse: ObjectAnimator? = null
    private var chatMode = false
    private val history = mutableListOf<String>()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPerms() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        playWakeUpIntro()

        if (Prefs.get(this, Prefs.KEY_GENDER, "female_1").startsWith("male")) binding.rbMale.isChecked = true
        else binding.rbFemale.isChecked = true

        binding.rbFemale.setOnClickListener { pickVoice(true) }
        binding.rbMale.setOnClickListener { pickVoice(false) }
        binding.btnMenu.setOnClickListener { showMenu() }
        binding.btnEnergy.setOnClickListener { Toast.makeText(this, "Jarvis Energy: 1 • Ready!", Toast.LENGTH_SHORT).show() }
        binding.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.btnGrantPermissions.setOnClickListener { askPermissions() }
        binding.btnMic.setOnClickListener { if (!continuousListening) startListening() else stopListening() }
        binding.btnSend.setOnClickListener {
            val t = binding.etCommand.text.toString().trim()
            if (t.isNotBlank()) { binding.etCommand.text?.clear(); runCommand(t) }
        }

        val wake = "Ruko, main abhi neend se uthi hoon... Ab main tumko dekh pa rahi hoon! Allow button dabao, phir main sab fast karungi."
        binding.tvTranscript.text = "JARVIS: $wake"
        lifecycleScope.launch { delay(500); speakNow(wake) }
    }

    override fun onResume() { super.onResume(); refreshPerms() }

    private fun showMenu() {
        val items = arrayOf("🔑 API Key Setting", "🛡️ Permissions Allow", "👧 Ladki ki Awaaz (3)", "👦 Ladke ki Awaaz (2)", "🧹 Full Girl Mode", "ℹ️ About Jarvis")
        AlertDialog.Builder(this).setTitle("Jarvis Menu").setItems(items) { _, i ->
            when (i) {
                0 -> startActivity(Intent(this, SettingsActivity::class.java))
                1 -> askPermissions()
                2 -> pickVoice(true)
                3 -> pickVoice(false)
                4 -> resetFullGirl()
                5 -> lifecycleScope.launch { speakNow("Mujhe Krishna ne banaya hai. Unhone bahut dimaag aur mehnat se mujhe banaya hai.") }
            }
        }.show()
    }

    private fun pickVoice(isFemale: Boolean) {
        val list = ElevenLabsTts.BUILT_IN_VOICES.filter { it.isFemale == isFemale }
        AlertDialog.Builder(this).setTitle(if (isFemale) "Ladki ki Awaaz" else "Ladke ki Awaaz")
            .setItems(list.map { it.label }.toTypedArray()) { _, i ->
                Prefs.put(this, Prefs.KEY_GENDER, list[i].id)
                Toast.makeText(this, "Active: ${list[i].label}", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch { speakNow("Hello babu, shona, kya kholoon tumhare liye?") }
            }.show()
    }

    private fun startFloat(scale: Float, shiftY: Float) {
        idleAnimator?.cancel()
        val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, scale, scale + 0.025f)
        val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, scale, scale + 0.025f)
        val my = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, shiftY, shiftY - 10f)
        idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, sx, sy, my).apply {
            duration = 2400; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator(); start()
        }
    }

    private fun enterChatMode() {
        if (chatMode) return
        chatMode = true
        runOnUiThread {
            val up = -(binding.root.height * 0.24f)
            binding.ivAvatar.animate().scaleX(0.46f).scaleY(0.46f).translationY(up).setDuration(500)
                .withEndAction { startFloat(0.46f, up) }.start()
            binding.tvTranscript.maxLines = 10
            binding.tvTranscript.animate().translationY(-14f).setDuration(350).start()
        }
    }

    private fun resetFullGirl() {
        chatMode = false; history.clear()
        binding.tvTranscript.maxLines = 2
        binding.tvTranscript.text = "Hello babu, shona, kya kholoon tumhare liye?"
        binding.tvTranscript.animate().translationY(0f).setDuration(300).start()
        binding.ivAvatar.animate().scaleX(1f).scaleY(1f).translationY(0f).setDuration(450)
            .withEndAction { startFloat(1f, 0f) }.start()
    }

    private fun playWakeUpIntro() {
        val root = binding.root as FrameLayout
        val top = View(this).apply { setBackgroundColor(Color.parseColor("#080D18")); layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1, Gravity.TOP) }
        val bot = View(this).apply { setBackgroundColor(Color.parseColor("#080D18")); layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1, Gravity.BOTTOM) }
        root.addView(top); root.addView(bot)
        binding.ivAvatar.scaleX = 1.08f; binding.ivAvatar.scaleY = 1.08f
        root.post {
            val h = (root.height / 2f) + 40f
            top.layoutParams = (top.layoutParams as FrameLayout.LayoutParams).apply { height = h.toInt() }
            bot.layoutParams = (bot.layoutParams as FrameLayout.LayoutParams).apply { height = h.toInt() }
            top.animate().translationY(-h * 0.35f).setDuration(550).withEndAction {
                top.animate().translationY(0f).setDuration(200).withEndAction {
                    top.animate().translationY(-h * 1.15f).setDuration(700).withEndAction { root.removeView(top) }.start()
                }.start()
            }.start()
            bot.animate().translationY(h * 0.35f).setDuration(550).withEndAction {
                bot.animate().translationY(0f).setDuration(200).withEndAction {
                    bot.animate().translationY(h * 1.15f).setDuration(700).withEndAction { root.removeView(bot) }.start()
                }.start()
            }.start()
            binding.ivAvatar.animate().scaleX(1f).scaleY(1f).setDuration(1400)
                .withEndAction { if (!chatMode) startFloat(1f, 0f) }.start()
        }
    }

    private fun setGlow(on: Boolean) = runOnUiThread {
        if (on && micPulse == null) {
            val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f)
            val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)
            micPulse = ObjectAnimator.ofPropertyValuesHolder(binding.btnMic, sx, sy).apply {
                duration = 550; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
            }
        } else if (!on) {
            micPulse?.cancel(); micPulse = null; binding.btnMic.scaleX = 1f; binding.btnMic.scaleY = 1f
        }
    }

    private fun muteBeep(mute: Boolean) {
        try {
            if (mute) {
                if (savedNotifVol < 0) savedNotifVol = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
                if (savedSystemVol < 0) savedSystemVol = audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM)
                audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
                audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
            } else {
                if (savedNotifVol >= 0) { audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotifVol, 0); savedNotifVol = -1 }
                if (savedSystemVol >= 0) { audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, savedSystemVol, 0); savedSystemVol = -1 }
            }
        } catch (_: Exception) {}
    }

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun refreshPerms() {
        val m = hasPerm(Manifest.permission.RECORD_AUDIO); val c = hasPerm(Manifest.permission.CALL_PHONE)
        val s = hasPerm(Manifest.permission.SEND_SMS); val r = hasPerm(Manifest.permission.READ_CONTACTS)
        val a = JarvisAccessibilityService.instance != null
        binding.tvPermStatus.text = "Mic:${if (m) "ON" else "OFF"} Call:${if (c) "ON" else "OFF"} SMS:${if (s) "ON" else "OFF"} Name:${if (r) "ON" else "OFF"} Ctrl:${if (a) "ON" else "OFF"}"
        if (m && c && s && r && a && !announcedAll) {
            announcedAll = true; lifecycleScope.launch { speakNow("Sab permission ON hain! Ab main tezi se kaam karungi.") }
        }
    }

    private fun askPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        when {
            perms.any { !hasPerm(it) } -> { lifecycleScope.launch { speakNow("Mic, Call, SMS aur Contacts sab Allow karo.") }; permLauncher.launch(perms.toTypedArray()) }
            !Settings.canDrawOverlays(this) -> { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            JarvisAccessibilityService.instance == null -> { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            else -> lifecycleScope.launch { speakNow("Sabhi permissions pehle se ON hain!") }
        }
    }

    private fun startListening() {
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) { askPermissions(); return }
        enterChatMode(); continuousListening = true; setGlow(true); binding.tvStatus.text = "ON • Sun rahi hoon..."; listenOnce()
    }

    private fun stopListening() {
        continuousListening = false; setGlow(false); muteBeep(false); speechRecognizer?.destroy(); speechRecognizer = null
        binding.tvStatus.text = "Band hai • Mic dabao"
    }

    private fun listenOnce() {
        if (!continuousListening || isSpeaking || !SpeechRecognizer.isRecognitionAvailable(this)) return
        runOnUiThread {
            muteBeep(true); speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { binding.tvStatus.text = "Fast Sun rahi hoon..." }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { binding.tvStatus.text = "Jawab la rahi hoon..." }
                    override fun onPartialResults(p: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onError(e: Int) { if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(180); listenOnce() } }
                    override fun onResults(res: Bundle?) {
                        val sp = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (sp.isNotBlank()) runCommand(sp)
                        else if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(150); listenOnce() }
                    }
                })
            }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(i)
        }
    }

    private fun runCommand(cmd: String) {
        enterChatMode(); binding.tvStatus.text = "Soch rahi hoon..."
        history.add("YOU: $cmd"); if (history.size > 6) history.removeAt(0)
        binding.tvTranscript.text = history.joinToString("\n\n") + "\n\nJARVIS: ..."
        lifecycleScope.launch {
            val resp = GeminiClient.ask(Prefs.get(this@MainActivity, Prefs.KEY_GEMINI), cmd)
            val result = DeviceController.execute(this@MainActivity, resp.action, resp.target)
            val reply = if (result.isNotBlank()) result else resp.reply
            history.add("JARVIS: $reply"); if (history.size > 6) history.removeAt(0)
            binding.tvTranscript.text = history.joinToString("\n\n")
            binding.tvStatus.text = "Done: ${resp.action}"
            speakNow(reply)
            if (continuousListening) { delay(300); listenOnce() } else binding.tvStatus.text = "Ready • Mic dabao"
        }
    }

    private suspend fun speakNow(text: String) {
        isSpeaking = true; setGlow(true); muteBeep(false)
        tts.speak(text, "", "", Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female_1"))
        isSpeaking = false; if (!continuousListening) setGlow(false)
    }

    override fun onDestroy() {
        continuousListening = false; idleAnimator?.cancel(); micPulse?.cancel()
        muteBeep(false); speechRecognizer?.destroy(); tts.release(); super.onDestroy()
    }
}
