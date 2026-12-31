package com.jarvis.assistant

import android.content.Context

object Prefs {
    private const val FILE = "jarvis_prefs"

    fun get(ctx: Context, key: String, default: String = ""): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(key, default) ?: default

    fun put(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    const val KEY_GEMINI = "gemini_api_key"
    const val KEY_ELEVEN = "eleven_api_key"
    const val KEY_VOICE_FEMALE = "eleven_female_voice_id"
    const val KEY_VOICE_MALE = "eleven_male_voice_id"
    const val KEY_GENDER = "voice_gender"
}
