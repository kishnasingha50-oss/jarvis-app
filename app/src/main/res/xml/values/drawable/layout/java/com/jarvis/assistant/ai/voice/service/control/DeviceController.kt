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
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.Prefs
import com.jarvis.assistant.service.JarvisAccessibilityService

object DeviceController {
    private const val PROTO = "https"
    private const val YT_HOST = "www.youtube.com"
    private const val WA_HOST = "api.whatsapp.com"
    private val mainHandler = Handler(Looper.getMainLooper())

    fun execute(context: Context, action: String, target: String): String {
        val svc = JarvisAccessibilityService.instance
        return when (action.lowercase()) {
            "open_app" -> openAppByName(context, target)
            "play_youtube" -> playYouTube(context, target)
            "youtube_play" -> playYouTubeResult(svc, target)
            "torch_on" -> setTorch(context, true)
            "torch_off" -> setTorch(context, false)
            "open_camera" -> openCamera(context)
            "lock_phone" -> lockPhone(svc)
            "take_screenshot" -> takeScreenshot(svc)
            "set_volume" -> setVolumePercent(context, target)
            "wifi_settings" -> openWifiPanel(context)
            "bluetooth_settings" -> openBluetoothSettings(context)
            "set_alarm" -> setAlarm(context, target)
            "set_timer" -> setTimer(context, target)
            "open_maps" -> openMaps(context, target)
            "whatsapp_message" -> sendWhatsApp(context, target)
            "clear_whatsapp_chat" -> clearWhatsAppChat(context, svc, target)
            "add_note_app" -> addNoteInApp(context, svc, target)
            "save_note" -> saveNote(context, target)
            "read_notes" -> readNotes(context)
            "remember" -> rememberFact(context, target)
            "call" -> callByNameOrNumber(context, target)
            "call_history" -> readCallHistory(context)
            "call_last" -> callLastOrMissed(context, target)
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
        if (q.isBlank()) return openAppByName(context, "YouTube")
        val uri = Uri.parse("$PROTO://$YT_HOST/results?search_query=" + Uri.encode(q))
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            if (JarvisAccessibilityService.instance != null) {
                mainHandler.postDelayed({
                    try {
                        val ok = JarvisAccessibilityService.instance?.tapYouTubeVideo("first") ?: false
                        if (!ok) {
                            mainHandler.postDelayed({
                                try { JarvisAccessibilityService.instance?.tapYouTubeVideo("first") } catch (_: Exception) {}
                            }, 1600L)
                        }
                    } catch (_: Exception) {}
                }, 2600L)
                "YouTube par '$q' search karke pehla gaana chala rahi hoon!"
            } else {
                "YouTube par '$q' search kar diya! Auto-play ke liye Accessibility ON karo."
            }
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                "YouTube mein '$q' khol diya!"
            } catch (_: Exception) { "YouTube open nahi ho paya." }
        }
    }

    private fun playYouTubeResult(svc: JarvisAccessibilityService?, position: String): String {
        if (svc == null) return "YouTube gaana tap karne ke liye pehle Accessibility ON karo."
        val p = position.lowercase().trim()
        if (p.contains("back") || p.contains("next") || p.contains("dusra") || p.contains("change")) {
            svc.goBack()
            mainHandler.postDelayed({
                try { svc.tapYouTubeVideo(if (p.contains("middle") || p.contains("beech")) "middle" else if (p.contains("bottom") || p.contains("neeche")) "bottom" else "second") } catch (_: Exception) {}
            }, 950L)
            return "Back karke doosra gaana chala rahi hoon!"
        }
        val ok = svc.tapYouTubeVideo(p.ifBlank { "first" })
        return if (ok) "Haan, YouTube par gaana play kar diya!" else "Video result nahi mila, thoda neeche scroll karke bolo."
    }

    private fun setTorch(context: Context, on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return "Torch camera nahi mila."
            cm.setTorchMode(id, on)
            if (on) "Torch ON kar diya!" else "Torch band kar diya!"
        } catch (_: Exception) { "Torch control mein dikkat aayi." }
    }

    private fun openCamera(context: Context): String = try {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        "Camera khol diya hai! Photo aap khud click kar lo."
    } catch (_: Exception) { openAppByName(context, "Camera") }

    private fun lockPhone(svc: JarvisAccessibilityService?): String {
        if (svc == null) return "Phone lock karne ke liye pehle Accessibility mein Krishna Jarvis AI Control ON karo."
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "Phone lock kar diya."
        } else "Screen lock Android 9 ya usse upar mein kaam karta hai."
    }

    private fun takeScreenshot(svc: JarvisAccessibilityService?): String {
        if (svc == null) return "Screenshot ke liye pehle Accessibility ON karo."
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            "Screenshot le liya!"
        } else "Screenshot Android 9 ya usse upar mein kaam karta hai."
    }

    private fun setVolumePercent(context: Context, target: String): String {
        val pct = target.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100)
            ?: return "Kitna percent volume set karoon?"
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct) / 100, AudioManager.FLAG_SHOW_UI)
        return "Volume $pct percent set kar diya!"
    }

    private fun openWifiPanel(context: Context): String = try {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI)
        else Intent(Settings.ACTION_WIFI_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        "Wi-Fi settings khol diya hai!"
    } catch (_: Exception) { "Wi-Fi settings open nahi ho paya." }

    private fun openBluetoothSettings(context: Context): String = try {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        "Bluetooth settings khol diya hai!"
    } catch (_: Exception) { "Bluetooth settings open nahi ho paya." }

    private fun setAlarm(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val hm = parts.getOrNull(0)?.trim().orEmpty().split(":")
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "Jarvis Alarm" }
        val hour = hm.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull()
        val min = hm.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        if (hour == null || hour !in 0..23 || min !in 0..59) return "Alarm ke liye sahi samay batao (jaise subah 6 baje)."
        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, min)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "${String.format("%02d:%02d", hour, min)} ka alarm set kar diya!"
        } catch (_: Exception) { "Alarm app open nahi ho paya." }
    }

    private fun setTimer(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val secs = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull()
            ?: return "Kitne minute ya second ka timer lagana hai?"
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "Jarvis Timer" }
        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, secs)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            if (secs >= 60) "${secs / 60} minute ka timer laga diya!" else "$secs second ka timer laga diya!"
        } catch (_: Exception) { "Timer open nahi ho paya." }
    }

    private fun openMaps(context: Context, query: String): String {
        val q = query.trim()
        if (q.isBlank()) return "Kahan ka rasta dikhaoon? Jagah ka naam batao."
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q))).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Google Maps mein '$q' ka rasta khol diya!"
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q))).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "Maps mein '$q' khol diya!"
            } catch (_: Exception) { "Maps open nahi ho paya." }
        }
    }

    private fun sendWhatsApp(context: Context, target: String): String {
        val parts = target.split("|", limit = 2)
        val rawName = parts.getOrNull(0)?.trim().orEmpty()
            .replace(Regex("(?i)\\b(ko|sms|message|msg|bhejo|karo|bhai)\\b"), "")
            .replace(Regex("\\s+"), " ").trim()
        val msg = parts.getOrNull(1)?.trim().orEmpty()
        if (rawName.isBlank() || msg.isBlank()) return "Kisko aur kya WhatsApp bhejna hai? Naam aur message batao."
        val num = lookupContactNumber(context, rawName)?.replace(Regex("[^0-9]"), "")
        return try {
            if (!num.isNullOrBlank()) {
                val intl = if (num.length == 10) "91$num" else num
                val uri = Uri.parse("$PROTO://$WA_HOST/send?phone=$intl&text=" + Uri.encode(msg))
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(intent)
                } catch (_: Exception) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                }
                if (JarvisAccessibilityService.instance != null) {
                    mainHandler.postDelayed({
                        try {
                            val sent = JarvisAccessibilityService.instance?.tapSendButton() ?: false
                            if (!sent) {
                                mainHandler.postDelayed({
                                    try { JarvisAccessibilityService.instance?.tapSendButton() } catch (_: Exception) {}
                                }, 1200L)
                            }
                        } catch (_: Exception) {}
                    }, 1800L)
                    "WhatsApp par '$rawName' ko message bhej rahi hoon!"
                } else {
                    "WhatsApp chat khol diya '$rawName' ke liye! Send dabakar bhej do."
                }
            } else {
                context.startActivity(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, msg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "Contact '$rawName' save number nahi mila, WhatsApp khol diya hai."
            }
        } catch (_: Exception) { "WhatsApp open nahi ho paya." }
    }

    private fun clearWhatsAppChat(context: Context, svc: JarvisAccessibilityService?, nameRaw: String): String {
        if (svc == null) return "Auto clear chat ke liye pehle Accessibility mein Krishna Jarvis AI Control ON karo."
        val cleanName = nameRaw
            .replace(Regex("(?i)\\b(whatsapp|me|mein|ka|ki|ke|chat|poora|pura|saara|sara|clear|delete|hata|kar|do|karo|bhai)\\b"), "")
            .replace(Regex("\\s+"), " ").trim()
        if (cleanName.isBlank()) return "Kiska WhatsApp chat clear karna hai? Naam batao."
        val num = lookupContactNumber(context, cleanName)?.replace(Regex("[^0-9]"), "")
        return try {
            if (!num.isNullOrBlank()) {
                val intl = if (num.length == 10) "91$num" else num
                val uri = Uri.parse("$PROTO://$WA_HOST/send?phone=$intl")
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                svc.runFastSequence(
                    listOf(
                        "tap_any" to listOf("More options", "अधिक विकल्प", "Menu"),
                        "tap_any" to listOf("More", "अधिक"),
                        "tap_any" to listOf("Clear chat", "चैट साफ़ करें", "चैट हटाएं"),
                        "tap_any" to listOf("Clear chat", "Clear", "साफ़ करें")
                    ),
                    startDelayMs = 1100L
                )
                "Fast mode mein '$cleanName' ka WhatsApp chat clear kar rahi hoon!"
            } else {
                val wa = context.packageManager.getLaunchIntentForPackage("com.whatsapp")
                if (wa != null) {
                    wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(wa)
                    svc.runFastSequence(
                        listOf(
                            "tap_any" to listOf(cleanName),
                            "tap_any" to listOf("More options", "अधिक विकल्प", "Menu"),
                            "tap_any" to listOf("More", "अधिक"),
                            "tap_any" to listOf("Clear chat", "चैट साफ़ करें", "चैट हटाएं"),
                            "tap_any" to listOf("Clear chat", "Clear", "साफ़ करें")
                        ),
                        startDelayMs = 900L
                    )
                    "WhatsApp kholkar '$cleanName' ka chat clear kar rahi hoon!"
                } else "WhatsApp phone mein nahi mila."
            }
        } catch (_: Exception) { "WhatsApp chat clear karne mein dikkat aayi." }
    }

    private fun addNoteInApp(context: Context, svc: JarvisAccessibilityService?, noteRaw: String): String {
        val text = noteRaw
            .replace(Regex("(?i)\\b(notebook|notebooks|note|notes|mein|me|jakar|jao|add|likh|likho|save|kar|do|karo|ye|sab)\\b"), "")
            .replace(Regex("\\s+"), " ").trim().ifBlank { noteRaw.trim() }
        if (text.isBlank()) return "Note mein kya likhna hai? Batao."
        saveNote(context, text)
        if (svc == null) return "Note save kar diya: $text"
        val pm = context.packageManager
        val notePkgs = listOf("com.google.android.keep", "com.miui.notes", "com.samsung.android.app.notes", "com.coloros.note", "com.transsion.notebook")
        val launch = notePkgs.firstNotNullOfOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) }
        return if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            svc.runFastSequence(
                listOf(
                    "tap_any" to listOf("New text note", "Create", "New note", "Add", "Plus", "+"),
                    "type" to listOf(text),
                    "tap_any" to listOf("Save", "Done", "Navigate up", "Back")
                ),
                startDelayMs = 900L
            )
            "Notes kholkar '$text' likh aur save kar rahi hoon!"
        } else {
            "Note save kar diya: $text"
        }
    }

    private fun saveNote(context: Context, note: String): String {
        val clean = note.trim()
        if (clean.isBlank()) return "Kya note likhna hai? Phir se batao."
        val old = Prefs.get(context, "quick_notes", "")
        val lines = old.lines().filter { it.isNotBlank() }.toMutableList()
        lines.add(clean)
        Prefs.put(context, "quick_notes", lines.takeLast(30).joinToString("\n"))
        return "Note save kar diya: $clean"
    }

    private fun readNotes(context: Context): String {
        val old = Prefs.get(context, "quick_notes", "").trim()
        return if (old.isBlank()) "Abhi koi note save nahi hai."
        else "Tumhare notes hain: " + old.lines().takeLast(5).joinToString(", ")
    }

    private fun rememberFact(context: Context, fact: String): String {
        val clean = fact.trim()
        if (clean.isBlank()) return "Kya yaad rakhna hai? Phir se batao."
        val old = Prefs.get(context, "user_memory", "")
        val lines = old.lines().filter { it.isNotBlank() }.toMutableList()
        lines.add(clean)
        Prefs.put(context, "user_memory", lines.takeLast(20).joinToString("\n"))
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

    private fun normalizeForMatch(input: String): String {
        val map = mapOf(
            'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u",
            'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
            'ष' to "sh", 'स' to "s", 'ह' to "h",
            'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
            'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", '्' to ""
        )
        val sb = StringBuilder()
        for (ch in input.lowercase()) {
            sb.append(map[ch] ?: ch)
        }
        return sb.toString().trim()
    }

    private fun lookupContactNumber(context: Context, nameOrNumber: String): String? {
        val cleaned = nameOrNumber.trim()
        if (cleaned.isBlank()) return null
        val digitsOnly = cleaned.replace(Regex("[^0-9+]"), "")
        if (cleaned.any { it.isDigit() } && digitsOnly.length >= 6) return digitsOnly

        val queryLow = normalizeForMatch(cleaned)
        val rawLow = cleaned.lowercase()
        val queryWords = (queryLow.split(" ") + rawLow.split(" ")).filter { it.length >= 2 }.distinct()

        // 1. Search Contacts (fuzzy case-insensitive match)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            var bestNum: String? = null
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )
            cursor?.use {
                while (it.moveToNext()) {
                    val name = it.getString(0).orEmpty().lowercase()
                    val num = it.getString(1).orEmpty().replace(Regex("[^0-9+]"), "")
                    if (num.isBlank()) continue
                    if (name == queryLow) return num
                    if (bestNum == null && (name.contains(queryLow) || queryWords.any { w -> name.contains(w) })) {
                        bestNum = num
                    }
                }
            }
            if (!bestNum.isNullOrBlank()) return bestNum
        }

        // 2. Fallback: Search Call History (READ_CALL_LOG)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
            val cursor = context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                null, null, "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                var checked = 0
                while (it.moveToNext() && checked < 60) {
                    checked++
                    val cname = it.getString(0).orEmpty().lowercase()
                    val num = it.getString(1).orEmpty().replace(Regex("[^0-9+]"), "")
                    if (num.isNotBlank() && cname.isNotBlank() && (cname.contains(queryLow) || queryWords.any { w -> cname.contains(w) })) {
                        return num
                    }
                }
            }
        }
        return null
    }

    private fun readCallHistory(context: Context): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return "Call history padhne ke liye Call log permission allow karo."
        }
        val items = mutableListOf<String>()
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
            null, null, "${CallLog.Calls.DATE} DESC"
        )
        cursor?.use {
            while (it.moveToNext() && items.size < 5) {
                val nm = it.getString(0).orEmpty().ifBlank { it.getString(1).orEmpty() }
                val tp = when (it.getInt(2)) {
                    CallLog.Calls.INCOMING_TYPE -> "incoming"
                    CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                    CallLog.Calls.MISSED_TYPE -> "missed"
                    else -> "call"
                }
                if (nm.isNotBlank()) items.add("$nm ($tp)")
            }
        }
        return if (items.isEmpty()) "Call history khali hai."
        else "Aakhiri calls: ${items.joinToString(", ")}."
    }

    private fun callLastOrMissed(context: Context, filter: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return "Call history ke liye Call log permission allow karo."
        }
        val wantMissed = filter.lowercase().contains("miss")
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
            null, null, "${CallLog.Calls.DATE} DESC"
        )
        cursor?.use {
            while (it.moveToNext()) {
                val tp = it.getInt(2)
                if (wantMissed && tp != CallLog.Calls.MISSED_TYPE) continue
                val num = it.getString(1).orEmpty().replace(Regex("[^0-9+]"), "")
                val nm = it.getString(0).orEmpty().ifBlank { num }
                if (num.isNotBlank()) {
                    val canCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                    context.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$num")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    return if (canCall) "Haan, $nm ko call laga rahi hoon!" else "Dialer khol diya $nm ke liye."
                }
            }
        }
        return if (wantMissed) "Koi missed call nahi mila." else "Call history mein koi number nahi mila."
    }

    private fun callByNameOrNumber(context: Context, target: String): String {
        val number = lookupContactNumber(context, target) ?: return "Contact '$target' na contacts mein mila na call history mein."
        val canCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        return try {
            context.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            if (canCall) "Haan, $target ko call laga rahi hoon!" else "Phone permission nahi mili, dialer khol diya hai."
        } catch (_: Exception) {
            "Call lagane mein dikkat aayi."
        }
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
