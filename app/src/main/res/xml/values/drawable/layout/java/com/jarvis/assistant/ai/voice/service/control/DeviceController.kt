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
        val svc = JarvisAccessibilityService.instance
        return when (action.lowercase()) {
            "open_app" -> openAppByName(context, target)
            "call" -> callByNameOrNumber(context, target)
            "send_sms" -> sendSmsByNameOrNumber(context, target)
            "tap_text" -> {
                if (svc == null) "Pehle Accessibility mein Krishna Jarvis AI Control ON karo."
                else if (svc.tapText(target)) "Haan, maine '$target' par tap kar diya!"
                else "Screen par '$target' nahi mila."
            }
            "type_text" -> {
                if (svc == null) "Pehle Accessibility ON karo."
                else if (svc.typeText(target)) "Message likh diya: '$target'. Send bolne par bhej dungi!"
                else "Type karne wala box nahi mila."
            }
            "tap_send" -> {
                if (svc == null) "Pehle Accessibility ON karo."
                else if (svc.tapSendButton()) "Haan, Send button daba diya!"
                else "Screen par Send button nahi mila."
            }
            "read_screen" -> {
                if (svc == null) "Pehle Accessibility ON karo."
                else {
                    val items = svc.readScreenLabels().take(8)
                    if (items.isEmpty()) "Screen par koi text nahi dikh raha."
                    else "Screen par ye dikh raha hai: ${items.joinToString(", ")}"
                }
            }
            "home" -> { svc?.goHome(); "Haan, home screen par aa gayi hoon." }
            "back" -> { svc?.goBack(); "Back kar diya." }
            "recents" -> { svc?.openRecents(); "Recent apps khol diya." }
            "notifications" -> { svc?.openNotifications(); "Notifications khol diya." }
            "scroll_down" -> { svc?.scroll(down = true); "Neeche scroll kar diya." }
            "scroll_up" -> { svc?.scroll(down = false); "Upar scroll kar diya." }
            "volume_up" -> { adjustVolume(context, AudioManager.ADJUST_RAISE); "Awaaz badha di hai." }
            "volume_down" -> { adjustVolume(context, AudioManager.ADJUST_LOWER); "Awaaz kam kar di hai." }
            else -> ""
        }
    }

    private fun openAppByName(context: Context, appName: String): String {
        if (appName.isBlank()) return "Kaun sa app kholoon? Naam batao."
        val pm = context.packageManager
        val match = pm.getInstalledApplications(0).firstOrNull {
            pm.getApplicationLabel(it).toString().contains(appName, ignoreCase = true)
        } ?: return "$appName app phone mein nahi mila."
        val label = pm.getApplicationLabel(match).toString()
        val launch = pm.getLaunchIntentForPackage(match.packageName) ?: return "$label open nahi ho paya."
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
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$cleaned%"), null
        )
        cursor?.use { if (it.moveToFirst()) return it.getString(1)?.replace(Regex("[^0-9+]"), "") }
        return null
    }

    private fun callByNameOrNumber(context: Context, target: String): String {
        val number = lookupContactNumber(context, target) ?: return "Contact '$target' nahi mila."
        val canCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        context.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return "Haan, $target ko call laga rahi hoon!"
    }

    private fun sendSmsByNameOrNumber(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val rawRecipient = parts.getOrNull(0)?.trim().orEmpty()
        val message = parts.getOrNull(1)?.trim().orEmpty()
        if (rawRecipient.isBlank() || message.isBlank()) return "Kisko aur kya SMS bhejna hai? Naam aur message batao."
        val number = lookupContactNumber(context, rawRecipient) ?: return "Contact '$rawRecipient' nahi mila."
        val canSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        if (!canSms) {
            context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                putExtra("sms_body", message); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            return "SMS permission nahi mili, message screen khol diya hai."
        }
        return try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            smsManager.sendTextMessage(number, null, message, null, null)
            "Haan, $rawRecipient ko SMS bhej diya!"
        } catch (_: Exception) { "SMS bhejne mein dikkat aayi." }
    }

    private fun adjustVolume(context: Context, direction: Int) {
        (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }
}
