package com.jarvis.assistant.control

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import com.jarvis.assistant.service.JarvisAccessibilityService

object DeviceController {
    fun execute(context: Context, action: String, target: String) {
        when (action.lowercase()) {
            "open_app" -> openAppByName(context, target)
            "call" -> dialNumber(context, target)
            "home" -> JarvisAccessibilityService.instance?.goHome()
            "back" -> JarvisAccessibilityService.instance?.goBack()
            "recents" -> JarvisAccessibilityService.instance?.openRecents()
            "notifications" -> JarvisAccessibilityService.instance?.openNotifications()
            "scroll_down" -> JarvisAccessibilityService.instance?.scroll(down = true)
            "scroll_up" -> JarvisAccessibilityService.instance?.scroll(down = false)
            "volume_up" -> adjustVolume(context, AudioManager.ADJUST_RAISE)
            "volume_down" -> adjustVolume(context, AudioManager.ADJUST_LOWER)
        }
    }

    private fun openAppByName(context: Context, appName: String) {
        if (appName.isBlank()) return
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(0)
        val match = apps.firstOrNull {
            pm.getApplicationLabel(it).toString().contains(appName, ignoreCase = true)
        } ?: return
        val launch = pm.getLaunchIntentForPackage(match.packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
    }

    private fun dialNumber(context: Context, number: String) {
        if (number.isBlank()) return
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun adjustVolume(context: Context, direction: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }
}
