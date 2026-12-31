package com.jarvis.assistant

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
        binding.etElevenKey.setText(Prefs.get(this, Prefs.KEY_ELEVEN))
        binding.etFemaleVoiceId.setText(Prefs.get(this, Prefs.KEY_VOICE_FEMALE))
        binding.etMaleVoiceId.setText(Prefs.get(this, Prefs.KEY_VOICE_MALE))

        binding.btnSave.setOnClickListener {
            Prefs.put(this, Prefs.KEY_GEMINI, binding.etGeminiKey.text.toString().trim())
            Prefs.put(this, Prefs.KEY_ELEVEN, binding.etElevenKey.text.toString().trim())
            Prefs.put(this, Prefs.KEY_VOICE_FEMALE, binding.etFemaleVoiceId.text.toString().trim())
            Prefs.put(this, Prefs.KEY_VOICE_MALE, binding.etMaleVoiceId.text.toString().trim())
            Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
