package com.jarvis.assistant

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.etGeminiKey.setText(Prefs.get(this, Prefs.KEY_GEMINI))

        binding.btnGetApiKey.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey"))
            startActivity(intent)
        }

        binding.btnSave.setOnClickListener {
            val key = binding.etGeminiKey.text.toString().trim()
            Prefs.put(this, Prefs.KEY_GEMINI, key)
            Prefs.put(this, Prefs.KEY_ELEVEN, "")
            Prefs.put(this, Prefs.KEY_VOICE_FEMALE, "")
            Prefs.put(this, Prefs.KEY_VOICE_MALE, "")
            Toast.makeText(this, "Google Gemini API Key saved!", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
