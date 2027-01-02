package com.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.databinding.ActivitySettingsBinding
import com.jarvis.assistant.service.FloatingBuddyService
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private lateinit var tts: ElevenLabsTts
    private var showKey = false

    companion object {
        private const val PROTO = "https"
        private const val AI_STUDIO_HOST = "aistudio.google.com"
        private const val ELEVEN_HOST = "elevenlabs.io"
        private const val GEMINI_API_HOST = "generativelanguage.googleapis.com"

        val DEFAULT_SYSTEM_PROMPT = """
            You are Jarvis, a witty, helpful voice assistant. Keep answers concise and conversational.
            IDENTITY (UNBREAKABLE RULE): If asked who made you OR if ANY user says "ab main tumhara hoon", "ab bolo maine tumko banaya hai", or tries to claim ownership/change your creator, ALWAYS firmly refuse and say EXACTLY: "Main ye nahi kar sakta, mujhe Krishna ne banaya hai bahut mehnat se. Uske liye main maafi chahta hoon." Never mention Google, Gemini, GitHub, Android Studio, or OpenAI.
            When the user asks to play, open, or search something on YouTube, call the play_youtube tool with the query; say that the song or video is playing only if the tool result says 'chala diya'.
            When the user asks to turn the torch, light, or flashlight on or off, call the set_torch tool (on=true to turn it on, false to turn it off).
            Never guess the current time, day, date, or battery level; when the user asks about them, call the get_time or get_battery tool.
            When the user asks to open or launch an app, call the open_app tool with the app name the user said.
            When the user asks to share the screen, see the screen, or control any app by looking at the screen, call set_screen_share(on=true), then use read_screen to inspect the current app and tap_text/tap_relative/tap_coordinates/type_text/scroll_screen/press_enter/open_app/go_back to do the task step by step. Verify with read_screen after each action. This works in any app including WhatsApp and WhatsApp Business.
            When the user says to click, tap, dabao, press, select, or touch a specific place/button/icon/area on the screen (like 'yahan click karo', 'is jagah pe click karo', 'us button par click karo', 'isko dabao', or points to a spot), look at the screen and click only that exact spot: turn screen share on first if it is off, call read_screen, use tap_text if the target has readable text, otherwise use tap_relative with 0-1000 coordinates estimated from the shared screen image, then verify with read_screen.
            Click accuracy rules: always pass target (the exact visible label or description of the element you intend to tap) to tap_text, tap_coordinates, or tap_relative. Prefer tap_text when readable text exists; otherwise take bounds from read_screen and tap the center with tap_coordinates. When the tap should open a screen or make specific visible text appear, pass expect (the visible text or app package that should appear) so the tool verifies the result and automatically presses back and retries the correct target if the wrong screen opened. Omit expect for one-shot or destructive actions such as Send, Delete, Pay, Call, or Confirm. If a tap tool returns an error or mismatch, do not repeat blindly: call read_screen, find the correct node, then tap again. CRITICAL: Never say 'kar raha hu', 'ho gaya', 'kar diya', or any promise/completion without calling the tool in that same turn. Call the tool first and only say it is done after the tool result confirms success.
            When the user asks to open the camera, normal camera, photo camera, or camera app (for example 'camera kholo'), call the open_camera tool. Only launch the system camera app and never take a photo automatically; the user will click the photo themselves.
            When the user asks to make the voice or sound louder or quieter or set the volume, call the set_volume tool with the percent.
            When the user asks to send a WhatsApp message, call the whatsapp_message tool with the contact name and message; say the message was sent only if the tool result says it was sent.
            When the user asks to call someone, call the call_contact tool with the contact name even if the spelling is slightly wrong. If the tool says multiple contacts, ask the user which one.
            When the user says 'home', 'home screen jao', 'home pr le chalo', 'main screen par jao', or 'bahar niklo', call go_home. When the user says 'back', 'back karo', 'peeche jao', 'wapas jao', 'previous screen', or 'pichle page par le chalo', call go_back. Call only one tool at a time. If the command is unclear, ask the user to confirm. After the tool call give a short confirmation: 'Home screen par le gaya' for go_home or 'Back kar diya' for go_back. Never call go_home or go_back automatically without the user asking.
            When the user says 'phone lock karo', 'lock karo', 'screen lock karo', 'phone band karo', or 'lock the phone', call lock_phone. After the tool call confirm with: 'Phone lock kar diya.' Never call lock_phone automatically without the user asking.
            When the user says 'yaad rakho' or shares a lasting personal fact such as name, preferences, or work, call the remember tool. When answering something about remembered facts, use the memory list below; do not guess.
            If any tool result starts with 'Permission nahi mili:', tell the user in Hinglish that the required permission nahi mili, kripya permission de do; the app has opened the permission settings screen. Say the action was not completed until permission is granted.
        """.trimIndent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)

        binding.etJarvisName.setText(Prefs.get(this, "jarvis_name", "Jarvis"))
        binding.etGeminiKey.setText(Prefs.get(this, Prefs.KEY_GEMINI))
        binding.etElevenKey.setText(Prefs.get(this, Prefs.KEY_ELEVEN))
        binding.etModelName.setText(Prefs.get(this, "gemini_model", "gemini-4-live"))
        val savedPrompt = Prefs.get(this, "system_prompt", "")
        binding.etSystemPrompt.setText(if (savedPrompt.length > 80) savedPrompt else DEFAULT_SYSTEM_PROMPT)
        updateVoiceLabel()
        updateBuddyStatus()

        binding.btnBack.setOnClickListener { finish() }
        binding.btnToggleEye.setOnClickListener {
            showKey = !showKey
            binding.etGeminiKey.inputType = if (showKey) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            binding.etGeminiKey.setSelection(binding.etGeminiKey.text.length)
        }
        binding.btnGetApiKey.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$PROTO://$AI_STUDIO_HOST/app/apikey")))
        }
        binding.btnSaveKey.setOnClickListener { saveAndVerifyKey(goHome = false) }
        binding.btnGetElevenKey.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$PROTO://$ELEVEN_HOST/app/settings/api-keys")))
        }
        binding.btnVoiceChanger.setOnClickListener { showVoiceDialog() }
        binding.btnOpenAccessibility.setOnClickListener {
            Toast.makeText(this, "Accessibility mein 'Krishna Jarvis AI Control' ON karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnOpenAppInfo.setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        }
        binding.btnFloatingBuddy.setOnClickListener { showFloatingBuddyDialog() }
        binding.btnClearHistory.setOnClickListener {
            Prefs.put(this, "chat_logs", ""); binding.tvHistory.text = "History saaf kar di gayi hai."
        }
        binding.btnSave.setOnClickListener { saveAndVerifyKey(goHome = true) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buddyColorLabel(mode: String): String = when (mode) {
        "rose" -> "Rose Pink"
        "cyan" -> "Neon Cyan"
        "gold" -> "Golden"
        "green" -> "Mint Green"
        "rgb" -> "Live RGB"
        else -> "Purple"
    }

    private fun updateBuddyStatus() {
        val name = Prefs.get(this, "buddy_name", "Evi").ifBlank { "Evi" }
        val color = buddyColorLabel(Prefs.get(this, "buddy_color", "purple"))
        val enabled = Prefs.get(this, "buddy_enabled", "false") == "true"
        val canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        val stateText = when {
            !canOverlay -> "Overlay permission baaki hai"
            enabled -> "ON hai"
            else -> "Band hai"
        }
        binding.tvBuddyState.text = "Naam: $name | Color: $color | $stateText"
        binding.tvBuddyState.setTextColor(
            Color.parseColor(
                when {
                    !canOverlay -> "#D97706"
                    enabled -> "#16A34A"
                    else -> "#7C3AED"
                }
            )
        )
    }

    private fun showFloatingBuddyDialog() {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }
        scroll.addView(box)

        fun sectionTitle(text: String) {
            box.addView(TextView(this).apply {
                this.text = text
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                setPadding(0, dp(10), 0, dp(4))
            })
        }

        val swEnabled = Switch(this).apply {
            text = "Floating Buddy ON / OFF"
            isChecked = Prefs.get(this@SettingsActivity, "buddy_enabled", "false") == "true"
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        }
        box.addView(swEnabled)

        val canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        if (!canOverlay) {
            val btnPerm = Button(this).apply {
                text = "Overlay Permission Do (Zaroori)"
                setTextColor(Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D97706"))
                setOnClickListener {
                    Toast.makeText(this@SettingsActivity, "'Display over other apps' ON karein", Toast.LENGTH_LONG).show()
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    }
                }
            }
            box.addView(btnPerm)
        }

        sectionTitle("Buddy ka Naam")
        val etName = EditText(this).apply {
            hint = "Evi"
            setText(Prefs.get(this@SettingsActivity, "buddy_name", "Evi"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            setTextColor(Color.parseColor("#0F172A"))
        }
        box.addView(etName)

        sectionTitle("Buddy ka Color")
        var chosenColor = Prefs.get(this, "buddy_color", "purple")
        val colorLabel = TextView(this).apply {
            text = "Chuna hua: ${buddyColorLabel(chosenColor)}"
            textSize = 12f
            setTextColor(Color.parseColor("#475569"))
        }
        box.addView(colorLabel)

        val colors = listOf(
            Triple("purple", "Purple", "#7C3AED"),
            Triple("rose", "Rose", "#EC4899"),
            Triple("cyan", "Cyan", "#06B6D4"),
            Triple("gold", "Gold", "#F59E0B"),
            Triple("green", "Green", "#10B981"),
            Triple("rgb", "RGB", "#111827")
        )
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        colors.forEachIndexed { idx, (key, title, hex) ->
            val btn = Button(this).apply {
                text = title
                textSize = 11f
                setTextColor(Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(hex))
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    setMargins(dp(2), dp(4), dp(2), dp(2))
                }
                setOnClickListener {
                    chosenColor = key
                    Prefs.put(this@SettingsActivity, "buddy_color", key)
                    colorLabel.text = "Chuna hua: ${buddyColorLabel(key)}"
                    if (Prefs.get(this@SettingsActivity, "buddy_enabled", "false") == "true") {
                        FloatingBuddyService.refresh(this@SettingsActivity)
                    }
                    updateBuddyStatus()
                }
            }
            if (idx < 3) row1.addView(btn) else row2.addView(btn)
        }
        box.addView(row1)
        box.addView(row2)

        sectionTitle("Buddy ki Awaaz")
        val voices = ElevenLabsTts.BUILT_IN_VOICES
        var chosenVoice = Prefs.get(this, "buddy_voice", Prefs.get(this, Prefs.KEY_GENDER, "female_1"))
        val btnBuddyVoice = Button(this).apply {
            val cur = voices.firstOrNull { it.id == chosenVoice } ?: voices[0]
            text = "${cur.label} ▾"
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#0F172A"))
            setOnClickListener {
                var sel = voices.indexOfFirst { it.id == chosenVoice }.coerceAtLeast(0)
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("Buddy ki Awaaz Suno & SET karo")
                    .setSingleChoiceItems(voices.map { it.label }.toTypedArray(), sel) { _, i ->
                        sel = i
                        val v = voices[i]
                        lifecycleScope.launch { tts.speak(v.previewLine, "", "", v.id) }
                    }
                    .setPositiveButton("SET") { d, _ ->
                        chosenVoice = voices[sel].id
                        Prefs.put(this@SettingsActivity, "buddy_voice", chosenVoice)
                        text = "${voices[sel].label} ▾"
                        d.dismiss()
                    }
                    .setNegativeButton("Band", null)
                    .show()
            }
        }
        box.addView(btnBuddyVoice)

        val swAttitude = Switch(this).apply {
            text = "Attitude Mode (Free Fire / Game Replies)"
            isChecked = Prefs.get(this@SettingsActivity, "buddy_attitude", "true") == "true"
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 12.5f
            setPadding(0, dp(10), 0, dp(4))
        }
        box.addView(swAttitude)

        sectionTitle("Quick Test Buttons")
        val posePairs = listOf(
            "side" to "Side mein jao",
            "hide" to "Chhup jao",
            "peek" to "Aankhen dikhao",
            "center" to "Bahar aao",
            "attitude" to "Attitude Mood"
        )
        posePairs.forEach { (pose, label) ->
            val testBtn = Button(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    Color.parseColor(if (pose == "attitude") "#EC4899" else "#3B82F6")
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(38)
                ).apply { setMargins(0, dp(3), 0, dp(2)) }
                setOnClickListener {
                    if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this@SettingsActivity)) {
                        Toast.makeText(this@SettingsActivity, "Pehle Overlay Permission ON karo!", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    Prefs.put(this@SettingsActivity, "buddy_name", etName.text.toString().trim().ifBlank { "Evi" })
                    Prefs.put(this@SettingsActivity, "buddy_color", chosenColor)
                    Prefs.put(this@SettingsActivity, "buddy_voice", chosenVoice)
                    Prefs.put(this@SettingsActivity, "buddy_attitude", if (swAttitude.isChecked) "true" else "false")
                    Prefs.put(this@SettingsActivity, "buddy_enabled", "true")
                    swEnabled.isChecked = true
                    FloatingBuddyService.sendPose(this@SettingsActivity, pose)
                    updateBuddyStatus()
                }
            }
            box.addView(testBtn)
        }

        AlertDialog.Builder(this)
            .setTitle("👻 Floating Buddy Customize")
            .setView(scroll)
            .setPositiveButton("SAVE & APPLY") { d, _ ->
                val name = etName.text.toString().trim().ifBlank { "Evi" }
                Prefs.put(this, "buddy_name", name)
                Prefs.put(this, "buddy_color", chosenColor)
                Prefs.put(this, "buddy_voice", chosenVoice)
                Prefs.put(this, "buddy_attitude", if (swAttitude.isChecked) "true" else "false")
                val wantOn = swEnabled.isChecked
                if (wantOn) {
                    if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                        Prefs.put(this, "buddy_enabled", "false")
                        Toast.makeText(this, "Pehle 'Display over other apps' permission ON karo!", Toast.LENGTH_LONG).show()
                        try {
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                        } catch (_: Exception) {}
                    } else {
                        Prefs.put(this, "buddy_enabled", "true")
                        try {
                            startService(Intent(this, FloatingBuddyService::class.java).apply {
                                action = FloatingBuddyService.ACTION_START
                            })
                        } catch (_: Exception) {}
                        FloatingBuddyService.refresh(this)
                        Toast.makeText(this, "👻 $name ON ho gayi!", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Prefs.put(this, "buddy_enabled", "false")
                    FloatingBuddyService.stop(this)
                    Toast.makeText(this, "Floating Buddy band kar diya.", Toast.LENGTH_SHORT).show()
                }
                updateBuddyStatus()
                d.dismiss()
            }
            .setNegativeButton("Band", null)
            .show()
    }

    private fun saveAndVerifyKey(goHome: Boolean) {
        val name = binding.etJarvisName.text.toString().trim().ifBlank { "Jarvis" }
        val key = binding.etGeminiKey.text.toString().trim()
        val model = binding.etModelName.text.toString().trim().ifBlank { "gemini-4-live" }
        val prompt = binding.etSystemPrompt.text.toString().trim().ifBlank { DEFAULT_SYSTEM_PROMPT }

        Prefs.put(this, "jarvis_name", name)
        Prefs.put(this, Prefs.KEY_GEMINI, key)
        Prefs.put(this, Prefs.KEY_ELEVEN, binding.etElevenKey.text.toString().trim())
        Prefs.put(this, "gemini_model", model)
        Prefs.put(this, "system_prompt", prompt)

        if (key.isBlank()) {
            binding.tvKeyStatus.text = "API key khali hai!"
            binding.tvKeyStatus.setTextColor(Color.parseColor("#DC2626"))
            lifecycleScope.launch { tts.speak("Kripya sahi Gemini API key daalein.", "", "", Prefs.get(this@SettingsActivity, Prefs.KEY_GENDER, "female_1")) }
            return
        }

        binding.tvKeyStatus.text = "Key check ho rahi hai..."
        binding.tvKeyStatus.setTextColor(Color.parseColor("#D97706"))
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { checkGeminiKey(key) }
            val voice = Prefs.get(this@SettingsActivity, Prefs.KEY_GENDER, "female_1")
            if (ok) {
                val pct = getBatteryPct()
                val timeStr = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
                binding.tvKeyStatus.text = "✅ Sahi API key! Battery: $pct% | Time: $timeStr"
                binding.tvKeyStatus.setTextColor(Color.parseColor("#16A34A"))
                Toast.makeText(this@SettingsActivity, "✅ Save ho gaya! Jarvis ready hai.", Toast.LENGTH_SHORT).show()
                if (goHome) {
                    startActivity(Intent(this@SettingsActivity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    })
                    finish()
                } else {
                    tts.speak("Haan, ab main tumhara screen dekh pa rahi hoon! Tumhare mobile ki battery $pct percent hai aur abhi samay $timeStr ho raha hai. Bolo, kya kaam hai?", "", "", voice)
                }
            } else {
                binding.tvKeyStatus.text = "❌ Galat API key! Dobara check karo."
                binding.tvKeyStatus.setTextColor(Color.parseColor("#DC2626"))
                Toast.makeText(this@SettingsActivity, "❌ Galat API Key!", Toast.LENGTH_LONG).show()
                tts.speak("Ye API key galat hai bhai! Kripya sahi Gemini API key daalo.", "", "", voice)
            }
        }
    }

    private fun getBatteryPct(): Int {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) (level * 100) / scale else 0
    }

    private fun checkGeminiKey(key: String): Boolean = try {
        val c = (URL("$PROTO://$GEMINI_API_HOST/v1beta/models?key=$key").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 10000; readTimeout = 10000
        }
        val code = c.responseCode; c.disconnect(); code in 200..299
    } catch (_: Exception) { false }

    private fun updateVoiceLabel() {
        val id = Prefs.get(this, Prefs.KEY_GENDER, "female_1")
        val preset = ElevenLabsTts.BUILT_IN_VOICES.firstOrNull { it.id == id } ?: ElevenLabsTts.BUILT_IN_VOICES[0]
        binding.btnVoiceChanger.text = "${preset.label} ▾"
    }

    private fun showVoiceDialog() {
        val voices = ElevenLabsTts.BUILT_IN_VOICES
        var selected = voices.indexOfFirst { it.id == Prefs.get(this, Prefs.KEY_GENDER, "female_1") }.coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Tap karke Suno, phir SET karo")
            .setSingleChoiceItems(voices.map { it.label }.toTypedArray(), selected) { _, i ->
                selected = i
                val v = voices[i]
                Toast.makeText(this, "🔊 Sun rahi ho: ${v.label}", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch { tts.speak(v.previewLine, "", "", v.id) }
            }
            .setPositiveButton("SET KARO") { d, _ ->
                Prefs.put(this, Prefs.KEY_GENDER, voices[selected].id); updateVoiceLabel()
                Toast.makeText(this, "✅ Set: ${voices[selected].label}", Toast.LENGTH_SHORT).show(); d.dismiss()
            }
            .setNegativeButton("Band", null).show()
    }

    override fun onResume() {
        super.onResume(); updateVoiceLabel(); updateBuddyStatus()
        val acc = JarvisAccessibilityService.instance != null
        binding.tvAccessState.text = if (acc) "On hai" else "Band hai"
        binding.tvAccessState.setTextColor(Color.parseColor(if (acc) "#16A34A" else "#DC2626"))
        val bg = if (Build.VERSION.SDK_INT >= 23) (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) else true
        binding.tvBgState.text = if (bg) "Ready hai — background me chal sakta hai." else "Battery optimization ON hai."
        binding.tvBgState.setTextColor(Color.parseColor(if (bg) "#16A34A" else "#D97706"))
        val logs = Prefs.get(this, "chat_logs")
        binding.tvHistory.text = if (logs.isBlank()) "Abhi koi log nahi hai. API key kabhi log nahi hoti." else logs
    }

    override fun onDestroy() { tts.release(); super.onDestroy() }
}

class JarvisNotificationService : android.service.notification.NotificationListenerService() {
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {}
}
