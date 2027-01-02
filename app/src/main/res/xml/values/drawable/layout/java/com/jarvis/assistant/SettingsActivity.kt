package com.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.databinding.ActivitySettingsBinding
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
            When the user asks to open the camera, call the open_camera tool.
            When the user asks to make the voice or sound louder or quieter or set the volume, call the set_volume tool with the percent.
            When the user asks to send a WhatsApp message, call the whatsapp_message tool with the contact name and message.
            When the user asks to call someone, call the call_contact tool with the contact name.
            When the user says 'home', call go_home. When the user says 'back', call go_back.
            When the user says 'phone lock karo', call lock_phone.
            When the user says 'yaad rakho', call the remember tool.
        """.trimIndent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)

        binding.etJarvisName.setText(Prefs.get(this, "jarvis_name", "Krishna"))
        binding.etGeminiKey.setText(Prefs.get(this, Prefs.KEY_GEMINI))
        binding.etElevenKey.setText(Prefs.get(this, Prefs.KEY_ELEVEN))
        binding.etModelName.setText(Prefs.get(this, "gemini_model", "gemini-4-live"))
        val savedPrompt = Prefs.get(this, "system_prompt", "")
        binding.etSystemPrompt.setText(if (savedPrompt.length > 80) savedPrompt else DEFAULT_SYSTEM_PROMPT)
        updateVoiceLabel()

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
        binding.btnClearHistory.setOnClickListener {
            Prefs.put(this, "chat_logs", ""); binding.tvHistory.text = "History saaf kar di gayi hai."
        }
        binding.btnSave.setOnClickListener { saveAndVerifyKey(goHome = true) }
    }

    private fun saveAndVerifyKey(goHome: Boolean) {
        val name = binding.etJarvisName.text.toString().trim().ifBlank { "Krishna" }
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
            binding.tvKeyStatus.setTextColor(Color.parseColor("#F87171"))
            lifecycleScope.launch { tts.speak("Kripya sahi Gemini API key daalein.", "", "", Prefs.get(this@SettingsActivity, Prefs.KEY_GENDER, "female_1")) }
            return
        }

        binding.tvKeyStatus.text = "Key check ho rahi hai..."
        binding.tvKeyStatus.setTextColor(Color.parseColor("#FBBF24"))
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { checkGeminiKey(key) }
            val voice = Prefs.get(this@SettingsActivity, Prefs.KEY_GENDER, "female_1")
            if (ok) {
                val pct = getBatteryPct()
                val timeStr = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
                binding.tvKeyStatus.text = "✅ Sahi API key! Battery: $pct% | Time: $timeStr"
                binding.tvKeyStatus.setTextColor(Color.parseColor("#34D399"))
                Toast.makeText(this@SettingsActivity, "✅ Save ho gaya! Evi ready hai.", Toast.LENGTH_SHORT).show()
                if (goHome) {
                    startActivity(Intent(this@SettingsActivity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    })
                    finish()
                } else {
                    tts.speak("Haan Krishna, sab save ho gaya! Battery $pct percent hai aur abhi samay $timeStr ho raha hai. Bolo kya kaam hai?", "", "", voice)
                }
            } else {
                binding.tvKeyStatus.text = "❌ Galat API key! Dobara check karo."
                binding.tvKeyStatus.setTextColor(Color.parseColor("#F87171"))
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
        super.onResume(); updateVoiceLabel()
        val acc = JarvisAccessibilityService.instance != null
        binding.tvAccessState.text = if (acc) "On hai" else "Band hai"
        binding.tvAccessState.setTextColor(Color.parseColor(if (acc) "#34D399" else "#F87171"))
        val bg = if (Build.VERSION.SDK_INT >= 23) (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) else true
        binding.tvBgState.text = if (bg) "Ready hai — background me chal sakta hai." else "Battery optimization ON hai."
        binding.tvBgState.setTextColor(Color.parseColor(if (bg) "#34D399" else "#FBBF24"))
        val logs = Prefs.get(this, "chat_logs")
        binding.tvHistory.text = if (logs.isBlank()) "Abhi koi log nahi hai. API key kabhi log nahi hoti." else logs
    }

    override fun onDestroy() { tts.release(); super.onDestroy() }
}

class JarvisNotificationService : android.service.notification.NotificationListenerService() {
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {}
}
