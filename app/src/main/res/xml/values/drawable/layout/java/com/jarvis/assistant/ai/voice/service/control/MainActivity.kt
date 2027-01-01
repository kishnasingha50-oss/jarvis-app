package com.jarvis.assistant

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private var permDialog: Dialog? = null
    private lateinit var audioManager: AudioManager
    private var savedNotifVol = -1
    private var savedSystemVol = -1
    private var idleAnimator: ObjectAnimator? = null
    private var micPulse: ObjectAnimator? = null
    private var chatMode = false
    private val history = mutableListOf<String>()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPerms(); if (permDialog?.isShowing == true) renderPermCards() }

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
        binding.btnGrantPermissions.setOnClickListener { showPermWizard() }
        binding.btnMic.setOnClickListener { if (!continuousListening) startListening() else stopListening() }
        binding.btnSend.setOnClickListener {
            val t = binding.etCommand.text.toString().trim()
            if (t.isNotBlank()) { binding.etCommand.text?.clear(); runCommand(t) }
        }

        val wake = "Ruko, main abhi neend se uthi hoon... Pehle sab permissions allow kar do, phir main tumhara phone fast control karungi!"
        binding.tvTranscript.text = "JARVIS: $wake"
        if (Prefs.get(this, "perms_confirmed") != "1") {
            binding.root.post { showPermWizard() }
        } else {
            lifecycleScope.launch { delay(500); speakNow(wake) }
        }
    }

    override fun onResume() {
        super.onResume(); refreshPerms()
        if (permDialog?.isShowing == true) renderPermCards()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun notifOk() = if (Build.VERSION.SDK_INT >= 33) hasPerm(Manifest.permission.POST_NOTIFICATIONS) else true
    private fun batteryOk(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return if (Build.VERSION.SDK_INT >= 23) pm.isIgnoringBatteryOptimizations(packageName) else true
    }
    private fun notifListenerOk(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        return flat.contains(packageName)
    }

    private data class PermItem(val title: String, val desc: String, val ok: Boolean, val auto: Boolean, val onAllow: (() -> Unit)? = null)

    private fun get18Perms(): List<PermItem> = listOf(
        PermItem("Microphone", "Aapki awaaz sunne aur baat karne ke liye zaroori.", hasPerm(Manifest.permission.RECORD_AUDIO), false) {
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        },
        PermItem("Contacts", "WhatsApp message aur call me contact dhoondhne ke liye.", hasPerm(Manifest.permission.READ_CONTACTS), false) {
            permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
        },
        PermItem("Phone", "Seedha call lagane ke liye.", hasPerm(Manifest.permission.CALL_PHONE), false) {
            permLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE))
        },
        PermItem("Phone state", "Incoming call aane par caller ka naam batane ke liye.", hasPerm(Manifest.permission.READ_PHONE_STATE), false) {
            permLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
        },
        PermItem("Call log", "Incoming call ka number pehchanne ke liye.", hasPerm(Manifest.permission.READ_CALL_LOG), false) {
            permLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG))
        },
        PermItem("Notifications", "Background me chalne aur status dikhane ke liye (Android 13+).", notifOk(), false) {
            if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        },
        PermItem("Battery optimization", "Jarvis background me band na ho, isliye exempt rakho.", batteryOk(), false) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        },
        PermItem("Accessibility", "Kisi bhi app ko dekhkar chalane, WhatsApp/Instagram auto-send ke liye.", JarvisAccessibilityService.instance != null, false) {
            Toast.makeText(this, "Accessibility mein 'Krishna Jarvis AI Control' ON karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        PermItem("Notification access", "WhatsApp aur Instagram message sender ka naam announce karne ke liye.", notifListenerOk(), false) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        PermItem("Internet", "Gemini AI API connection ke liye.", true, true),
        PermItem("Modify audio settings", "Speaker, communication audio aur volume control ke liye.", true, true),
        PermItem("Foreground service", "Session ko background me chalane ke liye.", true, true),
        PermItem("Foreground microphone", "Background me microphone service chalane ke liye.", true, true),
        PermItem("Foreground media projection", "Screen recording chalane ke liye.", true, true),
        PermItem("Wake lock", "Screen/session ko zaroorat ke waqt active rakhne ke liye.", true, true),
        PermItem("Wi-Fi state", "Wi-Fi on/off state dekhne ke liye.", true, true),
        PermItem("Change Wi-Fi", "Wi-Fi on/off karne ki koshish ke liye.", true, true),
        PermItem("Network state", "Mobile data/network state dekhne ke liye.", true, true)
    )

    private fun refreshPerms() {
        val perms = get18Perms()
        val ok = perms.count { it.ok }
        binding.tvPermStatus.text = "Permissions: $ok / ${perms.size} allowed"
        if (ok == perms.size && !announcedAll) {
            announcedAll = true; lifecycleScope.launch { speakNow("Sabhi permissions ON ho gayi hain! Ab main bilkul ready hoon.") }
        }
    }

    private fun showPermWizard() {
        if (permDialog?.isShowing == true) { renderPermCards(); return }
        permDialog = Dialog(this, android.R.style.Theme_Light_NoTitleBar_Fullscreen).apply { setCancelable(true) }
        renderPermCards()
        permDialog?.show()
    }

    private fun cardBg(fill: String, stroke: String, radius: Int = 20) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Color.parseColor(stroke))
    }

    private fun renderPermCards() {
        val dlg = permDialog ?: return
        val perms = get18Perms()
        val allowed = perms.count { it.ok }
        val left = perms.size - allowed

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#EDF2FF")) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(10)) }
        header.addView(TextView(this).apply {
            text = "PERMISSIONS"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.18f; setTextColor(Color.parseColor("#0F172A"))
        })
        header.addView(TextView(this).apply {
            text = "Jarvis ko chalane se pehle sab permissions alag-alag allow karo, phir confirm karo."
            textSize = 11.5f; setTextColor(Color.parseColor("#475569")); setPadding(0, dp(4), 0, dp(6))
        })
        header.addView(TextView(this).apply {
            text = "$allowed / ${perms.size} permissions allowed"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A"))
        })
        header.addView(TextView(this).apply {
            text = if (left > 0) "Baaki $left permissions allow karke confirm karo." else "Sabhi permissions allowed hain! Ab confirm karo."
            textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (left > 0) "#D97706" else "#16A34A"))
        })
        root.addView(header)

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(14)) }
        for (p in perms) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = cardBg("#F4F7FC", "#CBD5E1", 20); elevation = dp(3).toFloat()
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
            }
            card.addView(TextView(this).apply { text = p.title; textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")) })
            card.addView(TextView(this).apply { text = p.desc; textSize = 11.5f; setTextColor(Color.parseColor("#475569")); setPadding(0, dp(2), 0, dp(6)) })
            card.addView(TextView(this).apply {
                text = when { p.auto -> "Auto allowed"; p.ok -> "Allowed"; else -> "Not allowed" }
                textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (p.ok) "#16A34A" else "#DC2626"))
            })
            if (!p.auto) {
                card.addView(TextView(this).apply {
                    text = if (p.ok) "ALLOWED ✓" else "ALLOW"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(if (p.ok) "#64748B" else "#0F172A"))
                    background = cardBg(if (p.ok) "#E5ECF5" else "#EDF4FC", "#94A3B8", 22); elevation = if (p.ok) 0f else dp(2).toFloat()
                    setPadding(0, dp(10), 0, dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                    if (!p.ok) setOnClickListener { p.onAllow?.invoke() }
                })
            }
            list.addView(card)
        }
        scroll.addView(list)
        root.addView(scroll)

        val footer = LinearLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(14)); setBackgroundColor(Color.parseColor("#E6EEFC")) }
        footer.addView(TextView(this).apply {
            text = "CONFIRM & CONTINUE"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; letterSpacing = 0.08f
            setTextColor(Color.parseColor("#0F172A")); background = cardBg("#EDF4FC", "#94A3B8", 24); elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
            setOnClickListener {
                Prefs.put(this@MainActivity, "perms_confirmed", "1")
                dlg.dismiss(); refreshPerms()
                lifecycleScope.launch { speakNow("Main bilkul ready hoon Krishna!") }
            }
        })
        root.addView(footer)
        dlg.setContentView(root)
    }

    private fun showMenu() {
        val items = arrayOf("🔑 API Key / Settings", "🎙️ Voice Changer (6 Awaaz / Venom)", "🛡️ Permissions (${binding.tvPermStatus.text})", "🧹 Full Girl Mode", "ℹ️ About Jarvis")
        AlertDialog.Builder(this).setTitle("Jarvis Menu").setItems(items) { _, i ->
            when (i) {
                0, 1 -> startActivity(Intent(this, SettingsActivity::class.java))
                2 -> showPermWizard()
                3 -> resetFullGirl()
                4 -> lifecycleScope.launch { speakNow("Mujhe Krishna ne banaya hai. Unhone bahut dimaag se aur mehnat karke mujhe banaya hai.") }
            }
        }.show()
    }

    private fun pickVoice(isFemale: Boolean) {
        val list = ElevenLabsTts.BUILT_IN_VOICES.filter { it.isFemale == isFemale }
        AlertDialog.Builder(this).setTitle(if (isFemale) "Ladki ki Awaaz" else "Ladke / Venom Awaaz")
            .setItems(list.map { it.label }.toTypedArray()) { _, i ->
                Prefs.put(this, Prefs.KEY_GENDER, list[i].id)
                Toast.makeText(this, "Active: ${list[i].label}", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch { speakNow("Hello Krishna, kya kholoon tumhare liye?") }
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
        } else if (!on) { micPulse?.cancel(); micPulse = null; binding.btnMic.scaleX = 1f; binding.btnMic.scaleY = 1f }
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

    private fun startListening() {
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) { showPermWizard(); return }
        enterChatMode(); continuousListening = true; setGlow(true); binding.tvStatus.text = "ON • 
