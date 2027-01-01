package com.jarvis.assistant.control

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.service.JarvisAccessibilityService

object DeviceController {
    fun execute(context: Context, action: String, target: String): String {
        return when (action.lowercase()) {
            "open_app" -> openAppByName(context, target)
            "call" -> callByNameOrNumber(context, target)
            "send_sms" -> sendSmsByNameOrNumber(context, target)
            "home" -> {
                JarvisAccessibilityService.instance?.goHome()
                "Haan, home screen par aa gayi hoon."
            }
            "back" -> {
                JarvisAccessibilityService.instance?.goBack()
                "Back kar diya."
            }
            "recents" -> {
                JarvisAccessibilityService.instance?.openRecents()
                "Recent apps khol diya."
            }
            "notifications" -> {
                JarvisAccessibilityService.instance?.openNotifications()
                "Notifications khol diya."
            }
            "scroll_down" -> {
                JarvisAccessibilityService.instance?.scroll(down = true)
                "Neeche scroll kar diya."
            }
            "scroll_up" -> {
                JarvisAccessibilityService.instance?.scroll(down = false)
                "Upar scroll kar diya."
            }
            "volume_up" -> {
                adjustVolume(context, AudioManager.ADJUST_RAISE)
                "Awaaz badha di hai."
            }
            "volume_down" -> {
                adjustVolume(context, AudioManager.ADJUST_LOWER)
                "Awaaz kam kar di hai."
            }
            else -> ""
        }
    }

    private fun openAppByName(context: Context, appName: String): String {
        if (appName.isBlank()) return "Kaun sa app kholoon? Naam batao."
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(0)
        val match = apps.firstOrNull {
            pm.getApplicationLabel(it).toString().contains(appName, ignoreCase = true)
        } ?: return "$appName app phone mein nahi mila."
        val label = pm.getApplicationLabel(match).toString()
        val launch = pm.getLaunchIntentForPackage(match.packageName)
            ?: return "$label app open nahi ho paya."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Haan, maine $label open kar diya!"
    }

    private fun lookupContactNumber(context: Context, nameOrNumber: String): String? {
        val cleaned = nameOrNumber.trim()
        if (cleaned.isBlank()) return null
        if (cleaned.any { it.isDigit() } && cleaned.replace(Regex("[^0-9+]"), "").length >= 6) {
            return cleaned.replace(Regex("[^0-9+]"), "")
        }
        val canRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!canRead) return null

        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$cleaned%"),
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                return it.getString(1)?.replace(Regex("[^0-9+]"), "")
            }
        }
        return null
    }

    private fun callByNameOrNumber(context: Context, target: String): String {
        val number = lookupContactNumber(context, target)
            ?: return "Contact '$target' nahi mila ya Contacts permission band hai."
        val canCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val intent = Intent(
            if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.parse("tel:$number")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Haan, $target ko call laga rahi hoon!"
    }

    private fun sendSmsByNameOrNumber(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val rawRecipient = parts.getOrNull(0)?.trim().orEmpty()
        val message = parts.getOrNull(1)?.trim().orEmpty()
        if (rawRecipient.isBlank() || message.isBlank()) {
            return "Kisko aur kya SMS bhejna hai? Naam aur message batao."
        }
        val number = lookupContactNumber(context, rawRecipient)
            ?: return "Contact '$rawRecipient' nahi mila. Allow button se Contacts permission do."

        val canSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (!canSms) {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return "SMS permission nahi mili, message screen khol diya hai."
        }

        return try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(number, null, message, null, null)
            "Haan, $rawRecipient ko SMS bhej diya!"
        } catch (_: Exception) {
            "SMS bhejne mein dikkat aayi. Kripya balance aur permission check karein."
        }
    }

    private fun adjustVolume(context: Context, direction: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }
}
