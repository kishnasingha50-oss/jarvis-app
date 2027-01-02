package com.jarvis.assistant

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.AppOpsManager
import android.app.Dialog
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import com.jarvis.assistant.ai.WebsiteBuilder
import com.jarvis.assistant.control.DeviceController
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var tts: ElevenLabsTts
    private lateinit var audioManager: AudioManager
    private var speechRecognizer: SpeechRecognizer? = null
    private var continuousListening = false
    private var isSpeaking = false
    private var announcedAll = false
    private var permDialog: Dialog? = null
    private var savedNotifVol = -1
    private var savedSystemVol = -1
    private var idleAnimator: ObjectAnimator? = null
    private var micPulse: ObjectAnimator? = null
    private var themeAnimator: ValueAnimator? = null
    private var wave1: View? = null
    private var wave2: View? = null
    private var waveAnim1: ObjectAnimator? = null
    private var waveAnim2: ObjectAnimator? = null
    private var chatMode = false
    private val history = mutableListOf<String>()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshPerms(); if (permDialog?.isShowing == true) renderPermCards()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        setupCircleAvatar()
        applyTheme(Prefs.get(this, "app_theme", "sky"))
        binding.btnMenu.text = "⚙️"; binding.btnMenu.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.btnTheme.setOnClickListener { showThemePicker() }
        binding.btnEnergy.setOnClickListener { Toast.makeText(this, "Jarvis Energy: 1 • Ready!", Toast.LENGTH_SHORT).show() }
        binding.btnTelegram.setOnClickListener {
            val u = Uri.parse("https://t.me/+jro8wqGuzAdkNTM9")
            try { startActivity(Intent(Intent.ACTION_VIEW, u).apply { setPackage("org.telegram.messenger") }) }
            catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, u)) }
        }
        binding.btnShare.setOnClickListener {
            val msg = "Main Krishna Jarvis AI use kar raha hoon! Bahut awesome voice assistant hai, Telegram se join karo: https://t.me/+jro8wqGuzAdkNTM9"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, msg) }, "Krishna Jarvis AI Share karo"))
        }
        binding.btnMic.setOnClickListener { if (!continuousListening) startListening() else stopListening() }
        binding.navHome.setOnClickListener { exitChatMode() }
        binding.navLive.setOnClickListener {
            if (!continuousListening) startListening() else stopListening()
        }
        binding.navVoice.setOnClickListener { pickAllVoices() }
        binding.navSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        if (Prefs.get(this, "perms_confirmed") != "1") binding.root.post { showPermWizard() }
        else if (Prefs.get(this, Prefs.KEY_GEMINI).isNotBlank()) lifecycleScope.launch { delay(400); startListening() }
    }

    override fun onResume() { super.onResume(); refreshPerms(); if (permDialog?.isShowing == true) renderPermCards() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun notifOk() = if (Build.VERSION.SDK_INT >= 33) hasPerm(Manifest.permission.POST_NOTIFICATIONS) else true
    private fun batteryOk() = if (Build.VERSION.SDK_INT >= 23) (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) else true
    private fun notifListenerOk() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().contains(packageName)

    private data class PermItem(val t: String, val d: String, val ok: Boolean, val auto: Boolean, val go: (() -> Unit)? = null)

    private fun get18Perms(): List<PermItem> = listOf(
        PermItem("Microphone", "Awaaz sunne aur baat karne ke liye.", hasPerm(Manifest.permission.RECORD_AUDIO), false) { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
        PermItem("Contacts", "Call/WhatsApp me contact dhoondhne ke liye.", hasPerm(Manifest.permission.READ_CONTACTS), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS)) },
        PermItem("Phone", "Seedha call lagane ke liye.", hasPerm(Manifest.permission.CALL_PHONE), false) { permLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE)) },
        PermItem("Phone state", "Incoming call ka naam batane ke liye.", hasPerm(Manifest.permission.READ_PHONE_STATE), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE)) },
        PermItem("Call log", "Incoming call number pehchanne ke liye.", hasPerm(Manifest.permission.READ_CALL_LOG), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG)) },
        PermItem("Notifications", "Status dikhane ke liye (Android 13+).", notifOk(), false) { if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
        PermItem("Battery optimization", "Background me band na ho isliye exempt rakho.", batteryOk(), false) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        },
        PermItem("Accessibility", "App dekhkar chalane aur auto-send ke liye.", JarvisAccessibilityService.instance != null, false) {
            Toast.makeText(this, "Accessibility mein 'Krishna Jarvis AI Control' ON karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        PermItem("Notification access", "WhatsApp/Instagram sender naam batane ke liye.", notifListenerOk(), false) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        PermItem("Internet", "Gemini AI API connection ke liye.", true, true),
        PermItem("Modify audio settings", "Speaker aur volume control ke liye.", true, true),
        PermItem("Foreground service", "Background me chalane ke liye.", true, true),
        PermItem("Foreground microphone", "Background mic service ke liye.", true, true),
        PermItem("Foreground media projection", "Screen recording ke liye.", true, true),
        PermItem("Wake lock", "Screen/session active rakhne ke liye.", true, true),
        PermItem("Wi-Fi state", "Wi-Fi status dekhne ke liye.", true, true),
        PermItem("Change Wi-Fi", "Wi-Fi on/off karne ke liye.", true, true),
        PermItem("Network state", "Network/data status dekhne ke liye.", true, true)
    )

    private fun showThemePicker() {
        val ids = arrayOf("sky", "rose", "rgb", "purple", "gold")
        val labels = arrayOf(
            "Sky Blue (Normal)",
            "Gulab Glow (गुलाबी चमकदार)",
            "Chikmak RGB (मल्टी-कलर लाइव)",
            "Purple Neon (जामुनी चमक)",
            "Golden Chamak (सुनहरी चमक)"
        )
        val current = Prefs.get(this, "app_theme", "sky")
        val checked = ids.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("🎨 Home Screen Color Chuno")
            .setSingleChoiceItems(labels, checked) { d, which ->
                val chosen = ids[which]
                Prefs.put(this, "app_theme", chosen)
                applyTheme(chosen)
                Toast.makeText(this, "Theme lag gaya: ${labels[which]}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Band", null)
            .show()
    }

    private fun setWaveColors(fill1: Int, fill2: Int, stroke: Int) {
        (wave1?.background as? GradientDrawable)?.apply { setColor(fill1); setStroke(dp(2), stroke) }
        (wave2?.background as? GradientDrawable)?.apply { setColor(fill2); setStroke(dp(2), stroke) }
    }

    private fun applyTheme(themeId: String) {
        themeAnimator?.cancel()
        themeAnimator = null
        val overlay = binding.themeOverlay

        when (themeId) {
            "rose" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#FFF0F5"),
                        Color.parseColor("#F9A8D4"),
                        Color.parseColor("#FB7185")
                    )
                )
                setWaveColors(Color.parseColor("#44F43F5E"), Color.parseColor("#28EC4899"), Color.parseColor("#F43F5E"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FDA4AF"))
            }
            "purple" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#F5F3FF"),
                        Color.parseColor("#C4B5FD"),
                        Color.parseColor("#A855F7")
                    )
                )
                setWaveColors(Color.parseColor("#44A855F7"), Color.parseColor("#287C3AED"), Color.parseColor("#A855F7"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#DDD6FE"))
            }
            "gold" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#FFFBEB"),
                        Color.parseColor("#FDE68A"),
                        Color.parseColor("#F59E0B")
                    )
                )
                setWaveColors(Color.parseColor("#44F59E0B"), Color.parseColor("#28FBBF24"), Color.parseColor("#F59E0B"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FDE68A"))
            }
            "rgb" -> {
                overlay.visibility = View.VISIBLE
                val gd = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor("#F472B6"), Color.parseColor("#818CF8"), Color.parseColor("#38BDF8"))
                )
                overlay.background = gd
                val palette = intArrayOf(
                    Color.parseColor("#FF6B9E"),
                    Color.parseColor("#C084FC"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#34D399"),
                    Color.parseColor("#FACC15"),
                    Color.parseColor("#FB7185"),
                    Color.parseColor("#FF6B9E")
                )
                val evaluator = ArgbEvaluator()
                themeAnimator = ValueAnimator.ofFloat(0f, (palette.size - 1).toFloat()).apply {
                    duration = 6500L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    addUpdateListener { va ->
                        val v = va.animatedValue as Float
                        val idx = v.toInt().coerceIn(0, palette.size - 2)
                        val frac = v - idx
                        val c1 = evaluator.evaluate(frac, palette[idx], palette[idx + 1]) as Int
                        val idx2 = (idx + 2) % (palette.size - 1)
                        val c2 = evaluator.evaluate(frac, palette[idx2], palette[idx2 + 1]) as Int
                        val idx3 = (idx + 4) % (palette.size - 1)
                        val c3 = evaluator.evaluate(frac, palette[idx3], palette[idx3 + 1]) as Int
                        gd.colors = intArrayOf(c1, c2, c3)
                        val ring1 = Color.argb(85, Color.red(c2), Color.green(c2), Color.blue(c2))
                        val ring2 = Color.argb(55, Color.red(c3), Color.green(c3), Color.blue(c3))
                        setWaveColors(ring1, ring2, c1)
                    }
                    start()
                }
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#F9A8D4"))
            }
            else -> {
                overlay.visibility = View.GONE
                binding.rootLayout.setBackgroundColor(Color.parseColor("#E8F1FE"))
                setWaveColors(Color.parseColor("#3360A5FA"), Color.parseColor("#223B82F6"), Color.parseColor("#60A5FA"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFE4EC"))
            }
        }
    }

    private fun refreshPerms() {
        val perms = get18Perms(); val ok = perms.count { it.ok }
        binding.tvPermStatus.text = "Permissions: $ok / ${perms.size} allowed"
        if (ok == perms.size && !announcedAll) { announcedAll = true; lifecycleScope.launch { speakNow("Sabhi permissions ON ho gayi hain!") } }
    }

    private fun showPermWizard() {
        if (permDialog?.isShowing == true) { renderPermCards(); return }
        permDialog = Dialog(this, android.R.style.Theme_Light_NoTitleBar_Fullscreen).apply { setCancelable(true) }
        renderPermCards(); permDialog?.show()
    }

    private fun cardBg(fill: String, stroke: String, r: Int = 20) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); cornerRadius = dp(r).toFloat(); setStroke(dp(1), Color.parseColor(stroke))
    }

    private fun renderPermCards() {
        val dlg = permDialog ?: return; val perms = get18Perms()
        val okCount = perms.count { it.ok }; val left = perms.size - okCount
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#EDF2FF")) }
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(8)) }
        hdr.addView(TextView(this).apply { text = "PERMISSIONS"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.18f; setTextColor(Color.parseColor("#0F172A")) })
        hdr.addView(TextView(this).apply { text = "Jarvis ko chalane se pehle sab permissions alag-alag allow karo, phir confirm karo."; textSize = 11.5f; setTextColor(Color.parseColor("#475569")) })
        hdr.addView(TextView(this).apply { text = "$okCount / ${perms.size} permissions allowed"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")); setPadding(0, dp(4), 0, 0) })
        hdr.addView(TextView(this).apply {
            text = if (left > 0) "Baaki $left permissions allow karke confirm karo." else "Sabhi permissions allowed hain!"
            textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (left > 0) "#D97706" else "#16A34A"))
        })
        root.addView(hdr)
        val sc = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(14)) }
        for (p in perms) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = cardBg("#F4F7FC", "#CBD5E1"); elevation = dp(3).toFloat()
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) }
            }
            c.addView(TextView(this).apply { text = p.t; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")) })
            c.addView(TextView(this).apply { text = p.d; textSize = 11f; setTextColor(Color.parseColor("#475569")) })
            c.addView(TextView(this).apply { text = if (p.auto) "Auto allowed" else if (p.ok) "Allowed" else "Not allowed"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (p.ok) "#16A34A" else "#DC2626")) })
            if (!p.auto) c.addView(TextView(this).apply {
                text = if (p.ok) "ALLOWED ✓" else "ALLOW"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setTextColor(Color.parseColor(if (p.ok) "#64748B" else "#0F172A"))
                background = cardBg(if (p.ok) "#E5ECF5" else "#EDF4FC", "#94A3B8", 22); setPadding(0, dp(9), 0, dp(9))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                if (!p.ok) setOnClickListener { p.go?.invoke() }
            })
            list.addView(c)
        }
        sc.addView(list); root.addView(sc)
        val ftr = LinearLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(14)); setBackgroundColor(Color.parseColor("#E6EEFC")) }
        ftr.addView(TextView(this).apply {
            text = "CONFIRM & CONTINUE"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; letterSpacing = 0.08f
            setTextColor(Color.parseColor("#0F172A")); background = cardBg("#EDF4FC", "#94A3B8", 24); elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
            setOnClickListener { Prefs.put(this@MainActivity, "perms_confirmed", "1"); dlg.dismiss(); refreshPerms(); lifecycleScope.launch { speakNow("Main bilkul ready hoon Krishna!") } }
        })
        root.addView(ftr); dlg.setContentView(root)
    }

    private fun pickAllVoices() {
        val voices = ElevenLabsTts.BUILT_IN_VOICES
        var sel = voices.indexOfFirst { it.id == Prefs.get(this, Prefs.KEY_GENDER, "female_1") }.coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Tap karke Suno, phir SET karo")
            .setSingleChoiceItems(voices.map { it.label }.toTypedArray(), sel) { _, i ->
                sel = i; lifecycleScope.launch { tts.speak(voices[i].previewLine, "", "", voices[i].id) }
            }
            .setPositiveButton("SET KARO") { d, _ -> Prefs.put(this, Prefs.KEY_GENDER, voices[sel].id); Toast.makeText(this, "Set: ${voices[sel].label}", Toast.LENGTH_SHORT).show(); d.dismiss() }
            .setNegativeButton("Band", null).show()
    }

    private fun startFloat(s: Float, y: Float) {
        idleAnimator?.cancel()
        idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, PropertyValuesHolder.ofFloat(View.SCALE_X, s, s + 0.02f), PropertyValuesHolder.ofFloat(View.SCALE_Y, s, s + 0.02f), PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, y, y - 8f)).apply {
            duration = 2400; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; interpolator = AccelerateDecelerateInterpolator(); start()
        }
    }

    private fun enterChatMode() {
        if (chatMode) return
        chatMode = true
        stopWave()
        runOnUiThread {
            val up = -(binding.root.height * 0.25f)
            binding.ivAvatar.animate().scaleX(0.54f).scaleY(0.54f).translationY(up).setDuration(420).withEndAction { startFloat(0.54f, up) }.start()
            listOf(wave1, wave2).forEach { it?.animate()?.scaleX(0.5f)?.scaleY(0.5f)?.translationY(up)?.alpha(0f)?.setDuration(300)?.start() }
            binding.homeCards.visibility = View.GONE
            binding.chatScroll.visibility = View.VISIBLE
        }
    }

    private fun exitChatMode() {
        chatMode = false
        runOnUiThread {
            binding.chatScroll.visibility = View.GONE
            binding.homeCards.visibility = View.VISIBLE
            binding.ivAvatar.animate().scaleX(1f).scaleY(1f).translationY(0f).setDuration(400).withEndAction { startFloat(1f, 0f) }.start()
            listOf(wave1, wave2).forEach { it?.animate()?.scaleX(1f)?.scaleY(1f)?.translationY(0f)?.alpha(0.32f)?.setDuration(400)?.start() }
        }
    }

    private fun addChatBubble(role: String, message: String) {
        runOnUiThread {
            val maxW = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
                alpha = 0f
                translationY = dp(12).toFloat()
            }

            if (role == "ACTION") {
                wrapper.gravity = Gravity.CENTER_HORIZONTAL
                wrapper.addView(TextView(this).apply {
                    text = "✓ $message"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#166534"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#DCFCE7"))
                        cornerRadius = dp(20).toFloat()
                        setStroke(dp(1), Color.parseColor("#86EFAC"))
                    }
                    elevation = dp(3).toFloat()
                    setPadding(dp(16), dp(7), dp(16), dp(7))
                    maxWidth = maxW
                })
            } else {
                val isUser = role == "YOU"
                wrapper.gravity = if (isUser) Gravity.END else Gravity.START
                wrapper.addView(TextView(this).apply {
                    text = role
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.14f
                    setTextColor(Color.parseColor("#64748B"))
                    setPadding(dp(8), 0, dp(8), dp(3))
                })
                val bgColors = if (isUser) intArrayOf(Color.parseColor("#F1F6FD"), Color.parseColor("#DCE9FA"))
                               else intArrayOf(Color.parseColor("#FAFCFF"), Color.parseColor("#E9F1FC"))
                wrapper.addView(TextView(this).apply {
                    text = message
                    textSize = 14f
                    setTextColor(Color.parseColor("#0F172A"))
                    background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, bgColors).apply {
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1), Color.parseColor("#CBD5E1"))
                    }
                    elevation = dp(4).toFloat()
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    maxWidth = maxW
                })
            }

            binding.chatContainer.addView(wrapper)
            wrapper.animate().alpha(1f).translationY(0f).setDuration(260).start()
            if (binding.chatContainer.childCount > 30) binding.chatContainer.removeViewAt(0)
            binding.chatScroll.post { binding.chatScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun setupCircleAvatar() {
        val root = binding.root as FrameLayout; val sz = dp(228); val bm = dp(115)
        fun mkRing(col: String, extra: Int) = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(col)); setStroke(dp(2), Color.parseColor("#60A5FA")) }
            layoutParams = FrameLayout.LayoutParams(sz + dp(extra), sz + dp(extra), Gravity.CENTER).apply { bottomMargin = bm }; alpha = 0.35f
        }
        wave1 = mkRing("#3360A5FA", 30); wave2 = mkRing("#223B82F6", 70)
        // Keep themeOverlay strictly at the very back so the girl avatar stays crisp & untouched
        root.removeView(binding.themeOverlay)
        root.addView(binding.themeOverlay, 0)
        root.addView(wave2, 1)
        root.addView(wave1, 2)
        binding.ivAvatar.apply {
            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER).apply { bottomMargin = bm }
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; elevation = dp(10).toFloat()
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
            clipToOutline = true
        }
        startFloat(1f, 0f)
    }

    private fun startWave() {
        if (chatMode || waveAnim1 != null) return
        fun pulse(v: View?, ms: Long, max: Float) = v?.let {
            ObjectAnimator.ofPropertyValuesHolder(it, PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, max), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, max), PropertyValuesHolder.ofFloat(View.ALPHA, 0.75f, 0.08f)).apply {
                duration = ms; repeatCount = ValueAnimator.INFINITE; interpolator = AccelerateDecelerateInterpolator(); start()
            }
        }
        waveAnim1 = pulse(wave1, 900, 1.28f); waveAnim2 = pulse(wave2, 1300, 1.48f)
    }

    private fun stopWave() {
        waveAnim1?.cancel(); waveAnim2?.cancel(); waveAnim1 = null; waveAnim2 = null
        listOf(wave1, wave2).forEach { it?.scaleX = 1f; it?.scaleY = 1f; it?.alpha = if (chatMode) 0f else 0.28f }
    }

    private fun setGlow(on: Boolean) = runOnUiThread {
        if (on) {
            if (micPulse == null) micPulse = ObjectAnimator.ofPropertyValuesHolder(binding.btnMic, PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)).apply { duration = 550; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start() }
            if (!chatMode) startWave()
        } else {
            micPulse?.cancel(); micPulse = null; binding.btnMic.scaleX = 1f; binding.btnMic.scaleY = 1f; stopWave()
        }
    }

    private fun muteBeep(mute: Boolean) { }

    private fun startListening() { if (Prefs.get(this, Prefs.KEY_GEMINI).isBlank()) { Toast.makeText(this, "Pehle Settings mein Gemini API Key daalein!", Toast.LENGTH_SHORT).show(); startActivity(Intent(this, SettingsActivity::class.java)); return }; if (!hasPerm(Manifest.permission.RECORD_AUDIO)) { showPermWizard(); return }; continuousListening = true; setGlow(true); binding.btnMic.text = "STOP"; binding.navLive.alpha = 1f; binding.tvStatus.text = "Sun raha hoon..."; binding.tvStatus.setTextColor(Color.parseColor("#16A34A")); lifecycleScope.launch { speakNow("Main sun raha hoon!"); listenOnce() } }
    private fun stopListening() { continuousListening = false; setGlow(false); muteBeep(false); speechRecognizer?.destroy(); speechRecognizer = null; binding.btnMic.text = "START"; binding.navLive.alpha = 0.5f; binding.tvStatus.text = "OFF"; binding.tvStatus.setTextColor(Color.parseColor("#DC2626")) }

    private fun listenOnce() {
        if (!continuousListening || isSpeaking || !SpeechRecognizer.isRecognitionAvailable(this)) return
        runOnUiThread {
            muteBeep(true); speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) { binding.tvStatus.text = "Sun raha hoon..." }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(r: Float) { if (chatMode) return; val k = (1f + (r.coerceIn(0f, 10f) / 30f)); wave1?.scaleX = k; wave1?.scaleY = k; wave2?.scaleX = k + 0.1f; wave2?.scaleY = k + 0.1f }
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { binding.tvStatus.text = "Jawab la rahi hoon..." }
                    override fun onPartialResults(p: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onError(e: Int) { if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(180); listenOnce() } }
                    override fun onResults(res: Bundle?) { val sp = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(); if (sp.isNotBlank()) runCommand(sp) else if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(150); listenOnce() } }
                })
            }
            speechRecognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN"); putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1) })
        }
    }

    private fun localStatusReply(cmd: String): String? {
        val c = cmd.lowercase()
        val isBatteryAsk = (c.contains("battery") || c.contains("बैटरी") || c.contains("charge")) &&
            (c.contains("kitn") || c.contains("percent") || c.contains("status") || c.contains("कितन") || c.contains("है") || c.contains("batao") || c.length <= 22)
        if (isBatteryAsk) {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scl = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (lvl >= 0 && scl > 0) (lvl * 100) / scl else 0
            val ch = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING
            return "Abhi tumhare mobile ki battery $pct percent hai" + if (ch) " aur charge ho rahi hai." else "."
        }
        val isTimeAsk = (c.contains("time") || c.contains("samay") || c.contains("baje") || c.contains("टाइम") || c.contains("समय") || c.contains("बजे")) &&
            (c.contains("kya") || c.contains("kitn") || c.contains("abhi") || c.contains("क्या") || c.contains("कितन") || c.contains("अभी") || c.length <= 18)
        if (isTimeAsk) {
            val t = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
            val d = SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(Date())
            return "Abhi samay $t ho raha hai aur aaj $d hai."
        }
        val isAppUsageAsk = c.contains("app usage") || c.contains("screen time") ||
            (c.contains("app") && (c.contains("zyada") || c.contains("jyada") || c.contains("usage") || c.contains("use") || c.contains("ज़्यादा") || c.contains("यूज़")))
        if (isAppUsageAsk) {
            val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
            if (mode != AppOpsManager.MODE_ALLOWED) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                return "App usage dekhne ke liye settings mein Krishna Jarvis AI ko Usage Access allow kar do."
            }
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86400000L, now)
                .filter { it.totalTimeInForeground > 60000L && it.packageName != packageName }
                .sortedByDescending { it.totalTimeInForeground }.take(4)
            val total = stats.sumOf { it.totalTimeInForeground }.coerceAtLeast(1L)
            if (stats.isEmpty()) return "Aaj ka koi app usage data abhi nahi mila."
            val pm = packageManager
            val summary = stats.joinToString(", ") {
                val nm = try { pm.getApplicationLabel(pm.getApplicationInfo(it.packageName, 0)).toString() } catch (_: Exception) { it.packageName.substringAfterLast('.') }
                "$nm ${(it.totalTimeInForeground * 100 / total)} percent"
            }
            return "Aaj tumne sabse zyada ye apps use kiye hain: $summary."
        }
        return null
    }

    private fun runCommand(cmd: String) {
        enterChatMode()
        binding.tvStatus.text = "Soch rahi hoon..."
        val prevHistory = history.toList()
        history.add("YOU: $cmd"); if (history.size > 8) history.removeAt(0)
        addChatBubble("YOU", cmd)

        lifecycleScope.launch {
            val local = localStatusReply(cmd)
            val reply: String
            if (local != null) {
                binding.tvStatus.text = "Done: info"
                reply = local
                addChatBubble("JARVIS", reply)
            } else {
                val apiKey = Prefs.get(this@MainActivity, Prefs.KEY_GEMINI)
                val resp = GeminiClient.ask(apiKey, cmd, prevHistory)
                if (resp.action == "build_website") {
                    val startMsg = "Ruko, abhi banati hoon! Website banana chalu ho raha hai, ek minute ruko."
                    binding.tvStatus.text = "Website ban rahi hai..."
                    addChatBubble("JARVIS", startMsg)
                    addChatBubble("ACTION", "Website banana chalu ho gaya... code likha ja raha hai")
                    speakNow(startMsg)
                    val topic = resp.target.ifBlank { cmd }
                    val res = WebsiteBuilder.generateWebsite(apiKey, topic)
                    if (res.isSuccess) {
                        val url = WebsiteBuilder.openInChrome(this@MainActivity)
                        binding.tvStatus.text = "Done: build_website"
                        reply = "Lo, tumhara website ready ho gaya! Ab jo karna hai karo."
                        addChatBubble("JARVIS", reply)
                        addChatBubble("ACTION", if (url.isNotBlank()) "Website ready! Chrome mein khol diya" else "Website ready hai!")
                    } else {
                        val err = res.exceptionOrNull()?.message ?: "error"
                        binding.tvStatus.text = "Failed: build_website"
                        reply = "Website banane mein dikkat aayi: $err. Internet ya API Key check karke dubara bolo."
                        addChatBubble("JARVIS", reply)
                    }
                } else {
                    val result = DeviceController.execute(this@MainActivity, resp.action, resp.target)
                    binding.tvStatus.text = "Done: ${resp.action}"
                    reply = if (result.isNotBlank()) result else resp.reply
                    addChatBubble("JARVIS", resp.reply.ifBlank { reply })
                    if (resp.action != "none" && result.isNotBlank()) {
                        addChatBubble("ACTION", "${resp.action}: $result")
                    }
                }
            }
            history.add("JARVIS: $reply")
            Prefs.put(this@MainActivity, "chat_logs", history.joinToString("\n\n"))
            speakNow(reply)
            if (continuousListening) { delay(300); listenOnce() } else { binding.tvStatus.text = "OFF"; binding.tvStatus.setTextColor(Color.parseColor("#DC2626")) }
        }
    }

    private suspend fun speakNow(text: String) { isSpeaking = true; setGlow(true); muteBeep(false); tts.speak(text, "", "", Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female_1")); isSpeaking = false; if (!continuousListening) setGlow(false) }
    override fun onDestroy() { permDialog?.dismiss(); continuousListening = false; themeAnimator?.cancel(); idleAnimator?.cancel(); micPulse?.cancel(); muteBeep(false); speechRecognizer?.destroy(); tts.release(); super.onDestroy() }
}
