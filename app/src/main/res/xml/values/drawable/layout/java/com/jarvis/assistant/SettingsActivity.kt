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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)

        binding.etJarvisName.setText(Prefs.get(this, "jarvis_name", "Jarvis"))
        binding.etGeminiKey.setText(Prefs.get(this, Prefs.KEY_GEMINI))
        binding.etElevenKey.setText(Prefs.get(this, Prefs.KEY_ELEVEN))
        binding.etModelName.setText(Prefs.get(this, "gemini_model", "gemini-2.5-flash"))
        binding.etSystemPrompt.setText(Prefs.get(this, "system_prompt", "Tum helpful voice assistant ho. Mujhe Krishna ne banaya hai."))
        updateVoiceLabel()

        binding.btnBack.setOnClickListener { finish() }
        binding.btnToggleEye.setOnClickListener {
            showKey = !showKey
            binding.etGeminiKey.inputType = if (showKey) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            binding.etGeminiKey.setSelection(binding.etGeminiKey.text.length)
        }
        binding.btnGetApiKey.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
        }
        binding.btnGetElevenKey.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://elevenlabs.io/app/settings/api-keys")))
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
        binding.btnSave.setOnClickListener { saveAndVerifyKey() }
    }

    private fun saveAndVerifyKey() {
        val name = binding.etJarvisName.text.toString().trim().ifBlank { "Jarvis" }
        val key = binding.etGeminiKey.text.toString().trim()
        val model = binding.etModelName.text.toString().trim().ifBlank { "gemini-2.5-flash" }
        val prompt = binding.etSystemPrompt.text.toString().trim()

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
                Toast.makeText(this@SettingsActivity, "✅ Sahi Gemini API Key!", Toast.LENGTH_SHORT).show()
                tts.speak("Haan, ab main tumhara screen dekh pa rahi hoon! Tumhare mobile ki battery $pct percent hai aur abhi samay $timeStr ho raha hai. Main aapke apps check karke bata sakti hoon ki kaunsa app kitna percent chala hai.", "", "", voice)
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
        val c = (URL("https://generativelanguage.googleapis.com/v1beta/models?key=$key").openConnection() as HttpURLConnection).apply {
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
