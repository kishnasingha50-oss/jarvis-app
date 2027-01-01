package com.jarvis.assistant.control

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.Prefs
import com.jarvis.assistant.service.JarvisAccessibilityService

object DeviceController {
    fun execute(context: Context, action: String, target: String): String {
        val svc = JarvisAccessibilityService.instance
        return when (action.lowercase()) {
            "open_app" -> openAppByName(context, target)
            "play_youtube" -> playYouTube(context, target)
            "torch_on" -> setTorch(context, true)
            "torch_off" -> setTorch(context, false)
            "open_camera" -> openCamera(context)
            "lock_phone" -> lockPhone(svc)
            "set_volume" -> setVolumePercent(context, target)
            "wifi_settings" -> openWifiPanel(context)
            "bluetooth_settings" -> openBluetoothSettings(context)
            "set_alarm" -> setAlarm(context, target)
            "remember" -> rememberFact(context, target)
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

    private fun playYouTube(context: Context, query: String): String {
        val q = query.trim()
        if (q.isBlank()) {
            return openAppByName(context, "YouTube")
        }
        val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
        return try {
            val ytIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(ytIntent)
            "YouTube par '$q' search karke chala diya!"
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "YouTube mein '$q' khol diya!"
            } catch (_: Exception) {
                "YouTube open nahi ho paya."
            }
        }
    }

    private fun setTorch(context: Context, on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return "Torch camera nahi mila."
            cm.setTorchMode(id, on)
            if (on) "Torch ON kar diya!" else "Torch band kar diya!"
        } catch (_: Exception) {
            "Torch control mein dikkat aayi."
        }
    }

    private fun openCamera(context: Context): String {
        return try {
            context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Camera khol diya hai! Photo aap khud click kar lo."
        } catch (_: Exception) {
            openAppByName(context, "Camera")
        }
    }

    private fun lockPhone(svc: JarvisAccessibilityService?): String {
        if (svc == null) return "Phone lock karne ke liye pehle Accessibility mein Krishna Jarvis AI Control ON karo."
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "Phone lock kar diya."
        } else {
            "Screen lock Android 9 ya usse upar mein kaam karta hai."
        }
    }

    private fun setVolumePercent(context: Context, target: String): String {
        val pct = target.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100)
            ?: return "Kitna percent volume set karoon?"
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val level = (max * pct) / 100
        am.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
        return "Volume $pct percent set kar diya!"
    }

    private fun openWifiPanel(context: Context): String {
        return try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Wi-Fi settings khol diya hai!"
        } catch (_: Exception) {
            "Wi-Fi settings open nahi ho paya."
        }
    }

    private fun openBluetoothSettings(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Bluetooth settings khol diya hai!"
        } catch (_: Exception) {
            "Bluetooth settings open nahi ho paya."
        }
    }

    private fun setAlarm(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val timePart = parts.getOrNull(0)?.trim().orEmpty()
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "Jarvis Alarm" }
        val hm = timePart.split(":")
        val hour = hm.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull()
        val min = hm.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        if (hour == null || hour !in 0..23 || min !in 0..59) {
            return "Alarm ke liye sahi samay batao (jaise subah 6 baje)."
        }
        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, min)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            val formatted = String.format("%02d:%02d", hour, min)
            "$formatted ka alarm set kar diya!"
        } catch (_: Exception) {
            "Alarm app open nahi ho paya."
        }
    }

    private fun rememberFact(context: Context, fact: String): String {
        val clean = fact.trim()
        if (clean.isBlank()) return "Kya yaad rakhna hai? Phir se batao."
        val old = Prefs.get(context, "user_memory", "")
        val lines = old.lines().filter { it.isNotBlank() }.toMutableList()
        lines.add(clean)
        val updated = lines.takeLast(20).joinToString("\n")
        Prefs.put(context, "user_memory", updated)
        return "Haan, yaad rakh liya: $clean"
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
