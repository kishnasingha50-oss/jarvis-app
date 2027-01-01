package com.jarvis.assistant

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.databinding.ActivitySettingsBinding
import com.jarvis.assistant.service.JarvisAccessibilityService

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private var showKey = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.etGeminiKey.setText(Prefs.get(this, Prefs.KEY_GEMINI))

        binding.btnBack.setOnClickListener { finish() }

        binding.btnToggleEye.setOnClickListener {
            showKey = !showKey
            binding.etGeminiKey.inputType = if (showKey) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            binding.etGeminiKey.setSelection(binding.etGeminiKey.text.length)
        }

        binding.btnGetApiKey.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
        }

        binding.btnOpenAccessibility.setOnClickListener {
            Toast.makeText(this, "Accessibility mein 'Krishna Jarvis AI Control' ON karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnOpenAppInfo.setOnClickListener {
            Toast.makeText(this, "Upar 3-dot (⋮) → Allow restricted settings dabayein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        binding.btnClearHistory.setOnClickListener {
            Prefs.put(this, "chat_logs", "")
            binding.tvHistory.text = "History saaf kar di gayi hai."
        }

        binding.btnSave.setOnClickListener {
            Prefs.put(this, Prefs.KEY_GEMINI, binding.etGeminiKey.text.toString().trim())
            Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        val ok = JarvisAccessibilityService.instance != null
        binding.tvAccessState.text = if (ok) "On hai" else "Band hai"
        binding.tvAccessState.setTextColor(Color.parseColor(if (ok) "#16A34A" else "#DC2626"))
        val logs = Prefs.get(this, "chat_logs")
        binding.tvHistory.text = if (logs.isBlank()) "Abhi koi history nahi hai." else logs
    }
}
