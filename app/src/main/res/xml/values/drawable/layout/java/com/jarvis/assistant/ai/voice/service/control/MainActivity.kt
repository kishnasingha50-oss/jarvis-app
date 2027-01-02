package com.jarvis.assistant

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Dialog
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Base64
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ai.GeminiClient
import com.jarvis.assistant.ai.WebsiteBuilder
import com.jarvis.assistant.control.DeviceController
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.service.FloatingBuddyService
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var tts: ElevenLabsTts
    private lateinit var audioManager: AudioManager
    private var speechRecognizer: SpeechRecognizer? = null
    private var continuousListening = false
    private var isSpeaking = false
    private var announcedAll = false
    private var permDialog: Dialog? = null
    private var scanDialog: Dialog? = null
    private var idleAnimator: ObjectAnimator? = null
    private var micPulse: ObjectAnimator? = null
    private var themeAnimator: ValueAnimator? = null
    private var wave1: View? = null
    private var wave2: View? = null
    private var waveAnim1: ObjectAnimator? = null
    private var waveAnim2: ObjectAnimator? = null
    private var chatMode = false
    private val history = mutableListOf<String>()
    private var eviHero: EviHeroView? = null
    private var eviAnim: ValueAnimator? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var eviHidden = false

    private val lensLauncher = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        if (bmp != null) {
            analyzeCameraImage(bmp)
        } else {
            Toast.makeText(this, "Photo nahi li gayi.", Toast.LENGTH_SHORT).show()
        }
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshPerms(); if (permDialog?.isShowing == true) renderPermCards()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = ElevenLabsTts(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        setupCircleAvatar()
        applyTheme(Prefs.get(this, "app_theme", "sky"))
        binding.btnMenu.text = "⚙️"; binding.btnMenu.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.btnTheme.setOnClickListener { showThemePicker() }
        binding.btnEnergy.setOnClickListener { runNeonPhoneScan() }
        binding.btnTelegram.setOnClickListener {
            val u = Uri.parse("https://t.me/+jro8wqGuzAdkNTM9")
            try { startActivity(Intent(Intent.ACTION_VIEW, u).apply { setPackage("org.telegram.messenger") }) }
            catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, u)) }
        }
        binding.btnShare.setOnClickListener {
            val msg = "Main Krishna Jarvis AI use kar raha hoon! Bahut awesome voice assistant hai, Telegram se join karo: https://t.me/+jro8wqGuzAdkNTM9"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, msg) }, "Krishna Jarvis AI Share karo"))
        }
        binding.btnMic.setOnClickListener { if (!continuousListening) startListening() else stopListening() }
        binding.navHome.setOnClickListener { exitChatMode(); shrinkEviToSide(false) }
        binding.navLive.setOnClickListener { openCameraLens() }
        binding.navVoice.setOnClickListener { showCommandsSheet() }
        binding.navSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.btnLens.setOnClickListener { openCameraLens() }
        binding.btnCardNotes.setOnClickListener { showNotesSheet() }
        binding.btnCardTasks.setOnClickListener { showCommandsSheet() }
        binding.btnCardReminders.setOnClickListener { showReminderQuickDialog() }
        binding.btnGameZone.setOnClickListener { showGameZoneDialog() }
        binding.btnChatEvi.setOnClickListener {
            enterChatMode()
            shrinkEviToSide(true)
        }
        binding.eviHeroContainer.setOnClickListener {
            if (eviHidden) {
                revealEviFromTop()
            } else if (!continuousListening) {
                startListening()
            } else {
                stopListening()
            }
        }
        setupEviHero()
        setupNetworkMonitor()
        updateEviHeader()

        if (Prefs.get(this, "perms_confirmed") != "1") binding.root.post { showPermWizard() }
        else if (Prefs.get(this, Prefs.KEY_GEMINI).isNotBlank()) {
            lifecycleScope.launch {
                delay(450)
                if (Prefs.get(this@MainActivity, "scan_done_once") != "1") {
                    Prefs.put(this@MainActivity, "scan_done_once", "1")
                    runNeonPhoneScan()
                } else {
                    startListening()
                }
            }
        }
    }

    override fun onResume() { super.onResume(); refreshPerms(); updateEviHeader(); updateNetworkDot(isOnline()); if (permDialog?.isShowing == true) renderPermCards() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun notifOk() = if (Build.VERSION.SDK_INT >= 33) hasPerm(Manifest.permission.POST_NOTIFICATIONS) else true
    private fun batteryOk() = if (Build.VERSION.SDK_INT >= 23) (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) else true
    private fun notifListenerOk() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().contains(packageName)

    private data class PermItem(val t: String, val d: String, val ok: Boolean, val auto: Boolean, val go: (() -> Unit)? = null)

    private fun get18Perms(): List<PermItem> = listOf(
        PermItem("Microphone", "Awaaz sunne aur baat karne ke liye.", hasPerm(Manifest.permission.RECORD_AUDIO), false) { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
        PermItem("Contacts", "Call/WhatsApp me contact dhoondhne ke liye.", hasPerm(Manifest.permission.READ_CONTACTS), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS)) },
        PermItem("Phone", "Seedha call lagane ke liye.", hasPerm(Manifest.permission.CALL_PHONE), false) { permLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE)) },
        PermItem("Phone state", "Incoming call ka naam batane ke liye.", hasPerm(Manifest.permission.READ_PHONE_STATE), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE)) },
        PermItem("Call log", "Incoming call number pehchanne ke liye.", hasPerm(Manifest.permission.READ_CALL_LOG), false) { permLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG)) },
        PermItem("Notifications", "Status dikhane ke liye (Android 13+).", notifOk(), false) { if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
        PermItem("Battery optimization", "Background me band na ho isliye exempt rakho.", batteryOk(), false) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        },
        PermItem("Accessibility", "App dekhkar chalane aur auto-send ke liye.", JarvisAccessibilityService.instance != null, false) {
            Toast.makeText(this, "Accessibility mein 'Krishna Jarvis AI Control' ON karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        PermItem("Notification access", "WhatsApp/Instagram sender naam batane ke liye.", notifListenerOk(), false) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        PermItem("Internet", "Gemini AI API connection ke liye.", true, true),
        PermItem("Modify audio settings", "Speaker aur volume control ke liye.", true, true),
        PermItem("Foreground service", "Background me chalane ke liye.", true, true),
        PermItem("Foreground microphone", "Background mic service ke liye.", true, true),
        PermItem("Foreground media projection", "Screen recording ke liye.", true, true),
        PermItem("Wake lock", "Screen/session active rakhne ke liye.", true, true),
        PermItem("Wi-Fi state", "Wi-Fi status dekhne ke liye.", true, true),
        PermItem("Change Wi-Fi", "Wi-Fi on/off karne ke liye.", true, true),
        PermItem("Network state", "Network/data status dekhne ke liye.", true, true)
    )

    private fun showThemePicker() {
        val ids = arrayOf("sky", "rose", "rgb", "purple", "gold")
        val labels = arrayOf(
            "Sky Blue (Normal)",
            "Gulab Glow (गुलाबी चमकदार)",
            "Chikmak RGB (मल्टी-कलर लाइव)",
            "Purple Neon (जामुनी चमक)",
            "Golden Chamak (सुनहरी चमक)"
        )
        val current = Prefs.get(this, "app_theme", "sky")
        val checked = ids.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("🎨 Home Screen Color Chuno")
            .setSingleChoiceItems(labels, checked) { d, which ->
                val chosen = ids[which]
                Prefs.put(this, "app_theme", chosen)
                applyTheme(chosen)
                Toast.makeText(this, "Theme lag gaya: ${labels[which]}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Band", null)
            .show()
    }

    private fun setWaveColors(fill1: Int, fill2: Int, stroke: Int) {
        (wave1?.background as? GradientDrawable)?.apply { setColor(fill1); setStroke(dp(2), stroke) }
        (wave2?.background as? GradientDrawable)?.apply { setColor(fill2); setStroke(dp(2), stroke) }
    }

    private fun applyTheme(themeId: String) {
        themeAnimator?.cancel()
        themeAnimator = null
        val overlay = binding.themeOverlay

        when (themeId) {
            "rose" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#FFF0F5"),
                        Color.parseColor("#F9A8D4"),
                        Color.parseColor("#FB7185")
                    )
                )
                setWaveColors(Color.parseColor("#44F43F5E"), Color.parseColor("#28EC4899"), Color.parseColor("#F43F5E"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FDA4AF"))
            }
            "purple" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#F5F3FF"),
                        Color.parseColor("#C4B5FD"),
                        Color.parseColor("#A855F7")
                    )
                )
                setWaveColors(Color.parseColor("#44A855F7"), Color.parseColor("#287C3AED"), Color.parseColor("#A855F7"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#DDD6FE"))
            }
            "gold" -> {
                overlay.visibility = View.VISIBLE
                overlay.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#FFFBEB"),
                        Color.parseColor("#FDE68A"),
                        Color.parseColor("#F59E0B")
                    )
                )
                setWaveColors(Color.parseColor("#44F59E0B"), Color.parseColor("#28FBBF24"), Color.parseColor("#F59E0B"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FDE68A"))
            }
            "rgb" -> {
                overlay.visibility = View.VISIBLE
                val gd = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor("#F472B6"), Color.parseColor("#818CF8"), Color.parseColor("#38BDF8"))
                )
                overlay.background = gd
                val palette = intArrayOf(
                    Color.parseColor("#FF6B9E"),
                    Color.parseColor("#C084FC"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#34D399"),
                    Color.parseColor("#FACC15"),
                    Color.parseColor("#FB7185"),
                    Color.parseColor("#FF6B9E")
                )
                val evaluator = ArgbEvaluator()
                themeAnimator = ValueAnimator.ofFloat(0f, (palette.size - 1).toFloat()).apply {
                    duration = 6500L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    addUpdateListener { va ->
                        val v = va.animatedValue as Float
                        val idx = v.toInt().coerceIn(0, palette.size - 2)
                        val frac = v - idx
                        val c1 = evaluator.evaluate(frac, palette[idx], palette[idx + 1]) as Int
                        val idx2 = (idx + 2) % (palette.size - 1)
                        val c2 = evaluator.evaluate(frac, palette[idx2], palette[idx2 + 1]) as Int
                        val idx3 = (idx + 4) % (palette.size - 1)
                        val c3 = evaluator.evaluate(frac, palette[idx3], palette[idx3 + 1]) as Int
                        gd.colors = intArrayOf(c1, c2, c3)
                        val ring1 = Color.argb(85, Color.red(c2), Color.green(c2), Color.blue(c2))
                        val ring2 = Color.argb(55, Color.red(c3), Color.green(c3), Color.blue(c3))
                        setWaveColors(ring1, ring2, c1)
                    }
                    start()
                }
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#F9A8D4"))
            }
            else -> {
                overlay.visibility = View.GONE
                binding.rootLayout.setBackgroundColor(Color.parseColor("#E8F1FE"))
                setWaveColors(Color.parseColor("#3360A5FA"), Color.parseColor("#223B82F6"), Color.parseColor("#60A5FA"))
                binding.btnTheme.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFE4EC"))
            }
        }
    }

    private data class ScannedApp(
        val label: String,
        val pkg: String,
        val icon: Drawable,
        val isGame: Boolean
    )

    private fun scanInstalledApps(): List<ScannedApp> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val seen = HashSet<String>()
        val result = mutableListOf<ScannedApp>()
        val gameKeywords = listOf(
            "freefire", "free fire", "bgmi", "pubg", "callofduty", "codm", "cod ",
            "minecraft", "ludo", "roblox", "subway", "asphalt", "clash", "brawl",
            "candy", "temple", "chess", "carrom", "stumble", "genshin", "efootball"
        )
        for (ri in resolved) {
            val pkg = ri.activityInfo.packageName
            if (pkg == packageName || !seen.add(pkg)) continue
            val label = try { ri.loadLabel(pm).toString() } catch (_: Exception) { pkg.substringAfterLast('.') }
            val icon = try { ri.loadIcon(pm) } catch (_: Exception) { continue }
            val ai = ri.activityInfo.applicationInfo
            val lowLabel = label.lowercase()
            val lowPkg = pkg.lowercase()
            val catGame = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && ai.category == ApplicationInfo.CATEGORY_GAME
            val flagGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            val kwGame = gameKeywords.any { lowLabel.contains(it) || lowPkg.contains(it) }
            result.add(ScannedApp(label, pkg, icon, catGame || flagGame || kwGame))
        }
        return result.sortedBy { it.label.lowercase() }
    }

    private fun countMedia(uri: Uri): Int {
        return try {
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count } ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun runNeonPhoneScan() {
        if (scanDialog?.isShowing == true) return
        val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        scanDialog = dlg

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#040814"), Color.parseColor("#090F26"), Color.parseColor("#140B24"))
            )
        }

        // Top Neon Close Button (X)
        val btnClose = TextView(this).apply {
            text = "✕"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#33FFFFFF"))
                setStroke(dp(1), Color.parseColor("#88FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(22)
                marginEnd = dp(18)
            }
            setOnClickListener { dlg.dismiss() }
        }

        // Top Glowing AI Avatar with Rotating RGB Rings
        val avatarWrap = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(170), dp(170), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(28)
            }
        }
        val ringView = NeonRingView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val avatarImg = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(118), dp(118), Gravity.CENTER)
            setImageDrawable(binding.ivAvatar.drawable)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
            }
            clipToOutline = true
        }
        avatarWrap.addView(ringView)
        avatarWrap.addView(avatarImg)

        // Dynamic Stage Content Area
        val stageArea = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                topMargin = dp(212)
                bottomMargin = dp(128)
                leftMargin = dp(16)
                rightMargin = dp(16)
            }
        }

        // Bottom Live Caption + RGB Voice Wave
        val captionTv = TextView(this).apply {
            text = "Waking up Jarvis..."
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E0F2FE"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply {
                bottomMargin = dp(76)
                leftMargin = dp(22)
                rightMargin = dp(22)
            }
        }

        val waveView = NeonWaveView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(68),
                Gravity.BOTTOM
            ).apply {
                bottomMargin = dp(10)
            }
        }

        root.addView(avatarWrap)
        root.addView(stageArea)
        root.addView(captionTv)
        root.addView(waveView)
        root.addView(btnClose)
        dlg.setContentView(root)
        dlg.show()

        // Smooth continuous neon wave & rotating ring animations
        val ringAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                ringView.angle = it.animatedValue as Float
                ringView.invalidate()
            }
            start()
        }
        val waveAnim = ValueAnimator.ofFloat(0f, 100f).apply {
            duration = 3200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                waveView.phase += 0.16f
                waveView.invalidate()
            }
            start()
        }
        dlg.setOnDismissListener {
            ringAnim.cancel()
            waveAnim.cancel()
        }

        fun makeNodeCircle(iconDrawable: Drawable?, emoji: String, label: String, strokeColor: String, sizeDp: Int = 78): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val circle = FrameLayout(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#22FFFFFF"))
                        setStroke(dp(3), Color.parseColor(strokeColor))
                    }
                    elevation = dp(8).toFloat()
                    if (iconDrawable != null) {
                        addView(ImageView(this@MainActivity).apply {
                            setImageDrawable(iconDrawable)
                            layoutParams = FrameLayout.LayoutParams(dp(sizeDp - 24), dp(sizeDp - 24), Gravity.CENTER)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        })
                    } else {
                        addView(TextView(this@MainActivity).apply {
                            text = emoji
                            textSize = (sizeDp * 0.34f)
                            gravity = Gravity.CENTER
                            setTextColor(Color.WHITE)
                            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        })
                    }
                }
                addView(circle)
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#E2E8F0"))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(5), 0, 0)
                })
                scaleX = 0.5f; scaleY = 0.5f; alpha = 0f
                animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420).start()
            }
        }

        fun showConnectingLines(colorHex: String, targets: List<Pair<Float, Float>>) {
            val linesView = object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor(colorHex)
                    strokeWidth = dp(2).toFloat()
                    style = Paint.Style.STROKE
                }
                override fun onDraw(canvas: Canvas) {
                    val sx = width / 2f
                    val sy = 0f
                    for ((fx, fy) in targets) {
                        canvas.drawLine(sx, sy, width * fx, height * fy, p)
                    }
                }
            }.apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            stageArea.addView(linesView)
        }

        val scanJob = lifecycleScope.launch {
            val apps = scanInstalledApps()
            val games = apps.filter { it.isGame }

            // STAGE 0: Wake up
            captionTv.text = "Oho... main abhi jaag rahi hoon! Pura phone scan kar rahi hoon..."
            speakNow("Oho, mujhe abhi theek se dikhai nahi de raha hai, main abhi jaag rahi hoon! Ruko, tumhara pura mobile scan karke dekhti hoon.")
            if (!dlg.isShowing) return@launch

            // STAGE 1: All Installed Apps Grid
            stageArea.removeAllViews()
            val gridTitle = TextView(this@MainActivity).apply {
                text = "ALL APPS DETECTED (${apps.size})"
                textSize = 11.5f
                letterSpacing = 0.16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#38BDF8"))
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            }
            val grid = GridLayout(this@MainActivity).apply {
                columnCount = 5
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            }
            val previewApps = apps.take(25)
            previewApps.forEachIndexed { idx, app ->
                val iv = ImageView(this@MainActivity).apply {
                    setImageDrawable(app.icon)
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = dp(52); height = dp(52)
                        setMargins(dp(5), dp(6), dp(5), dp(6))
                    }
                    alpha = 0f; scaleX = 0.3f; scaleY = 0.3f
                    animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(idx * 45L).setDuration(300).start()
                    ObjectAnimator.ofFloat(this, View.TRANSLATION_Y, 0f, -6f, 0f).apply {
                        duration = 1600L + (idx % 4) * 200L
                        repeatCount = ValueAnimator.INFINITE
                        startDelay = idx * 60L
                        start()
                    }
                }
                grid.addView(iv)
            }
            stageArea.addView(gridTitle)
            stageArea.addView(grid)
            captionTv.text = "Total ${apps.size} apps mile! Sab ek-ek karke analyze kar rahi hoon."
            speakNow("Oh, tumhare mobile mein total ${apps.size} apps hain! Sab ek-ek karke check kar rahi hoon.")
            if (!dlg.isShowing) return@launch

            // STAGE 2: Spotlight Social / Browser Apps with neon connecting lines
            stageArea.removeAllViews()
            val priorityPkgs = listOf("com.android.chrome", "com.whatsapp", "com.google.android.youtube", "com.instagram.android", "org.telegram.messenger")
            val spotApps = priorityPkgs.mapNotNull { p -> apps.firstOrNull { it.pkg == p } }.ifEmpty { apps.take(3) }.take(3)
            showConnectingLines("#6638BDF8", listOf(0.5f to 0.28f, 0.24f to 0.64f, 0.76f to 0.64f))
            if (spotApps.isNotEmpty()) {
                val n1 = makeNodeCircle(spotApps[0].icon, "📱", spotApps[0].label, "#38BDF8", 92).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(48) }
                }
                stageArea.addView(n1)
            }
            if (spotApps.size >= 2) {
                val n2 = makeNodeCircle(spotApps[1].icon, "💬", spotApps[1].label, "#F472B6", 78).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(70); marginStart = dp(28) }
                }
                stageArea.addView(n2)
            }
            if (spotApps.size >= 3) {
                val n3 = makeNodeCircle(spotApps[2].icon, "▶️", spotApps[2].label, "#A855F7", 78).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(70); marginEnd = dp(28) }
                }
                stageArea.addView(n3)
            }
            val spotNames = spotApps.joinToString(", ") { it.label }
            captionTv.text = "Dekha! $spotNames bhi install hain."
            speakNow("Oh! Tumhare phone mein $spotNames bhi hain, sab mast chal rahe hain.")
            if (!dlg.isShowing) return@launch

            // STAGE 3: Game Detector Spotlight
            stageArea.removeAllViews()
            if (games.isNotEmpty()) {
                val g = games.first()
                val gWrap = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                }
                val iconBox = FrameLayout(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(146), dp(146))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(28).toFloat()
                        setColor(Color.parseColor("#2A1645"))
                        setStroke(dp(4), Color.parseColor("#C084FC"))
                    }
                    elevation = dp(12).toFloat()
                    addView(ImageView(this@MainActivity).apply {
                        setImageDrawable(g.icon)
                        layoutParams = FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER)
                    })
                }
                ObjectAnimator.ofPropertyValuesHolder(
                    iconBox,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.06f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.06f)
                ).apply {
                    duration = 800L; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
                }
                gWrap.addView(iconBox)
                gWrap.addView(TextView(this@MainActivity).apply {
                    text = "🎮  ${g.label}"
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#FDE68A"))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(14), 0, 0)
                })
                stageArea.addView(gWrap)
                captionTv.text = "Are wah! Aap ${g.label} game bhi khelte ho!"
                speakNow("Are wah! Aap ${g.label} game bhi khelte ho? Bahut badiya!")
            } else {
                stageArea.addView(makeNodeCircle(null, "🎮", "No Heavy Game", "#34D399", 104).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                })
                captionTv.text = "Koi heavy game nahi mila, phone bilkul clean hai!"
                speakNow("Tumhare phone mein koi heavy game nahi mila, phone bilkul clean hai!")
            }
            if (!dlg.isShowing) return@launch

            // STAGE 4: Phone Hardware & Health HUD
            stageArea.removeAllViews()
            val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scl = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (lvl >= 0 && scl > 0) (lvl * 100) / scl else 0
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L * 1024L)
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val freeRamGb = String.format(Locale.ENGLISH, "%.1f", mi.availMem / (1024.0 * 1024.0 * 1024.0))

            showConnectingLines("#66F472B6", listOf(0.22f to 0.25f, 0.78f to 0.25f, 0.22f to 0.72f, 0.78f to 0.72f))
            val phoneBox = View(this@MainActivity).apply {
                layoutParams = FrameLayout.LayoutParams(dp(92), dp(156), Gravity.CENTER)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#3338BDF8"), Color.parseColor("#33818CF8"))
                ).apply {
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(3), Color.parseColor("#E0F2FE"))
                }
            }
            stageArea.addView(phoneBox)
            stageArea.addView(makeNodeCircle(null, "🧠", "RAM ${freeRamGb}GB", "#38BDF8", 74).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { topMargin = dp(24); marginStart = dp(14) }
            })
            stageArea.addView(makeNodeCircle(null, "💾", "Free ${freeGb}GB", "#818CF8", 74).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { topMargin = dp(24); marginEnd = dp(14) }
            })
            stageArea.addView(makeNodeCircle(null, "🔋", "Battery $pct%", "#F472B6", 74).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(40); marginStart = dp(14) }
            })
            stageArea.addView(makeNodeCircle(null, "📱", Build.MODEL.take(10), "#FACC15", 74).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(40); marginEnd = dp(14) }
            })
            captionTv.text = "Battery $pct% • Storage $freeGb GB free • RAM $freeRamGb GB free"
            speakNow("Phone ki battery $pct percent hai, aur $freeGb GB storage abhi khaali hai.")
            if (!dlg.isShowing) return@launch

            // STAGE 5: Real Media Counter
            stageArea.removeAllViews()
            val photosCount = countMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            val videosCount = countMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            val audioCount = countMedia(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            val totalMedia = listOf(photosCount, videosCount, audioCount).filter { it >= 0 }.sum()

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat()
                    setColor(Color.parseColor("#CC0F172A"))
                    setStroke(dp(2), Color.parseColor("#38BDF8"))
                }
                setPadding(dp(22), dp(22), dp(22), dp(22))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            }
            val bigNum = TextView(this@MainActivity).apply {
                text = "0"
                textSize = 42f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            }
            card.addView(bigNum)
            card.addView(TextView(this@MainActivity).apply {
                text = if (totalMedia > 0) "FILES SCANNED" else "APPS SCANNED"
                textSize = 11f
                letterSpacing = 0.2f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, 0, 0, dp(16))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val statsList = listOf(
                Triple("🖼️", if (photosCount >= 0) "$photosCount" else "--", "#38BDF8"),
                Triple("🎬", if (videosCount >= 0) "$videosCount" else "--", "#818CF8"),
                Triple("🎵", if (audioCount >= 0) "$audioCount" else "--", "#F472B6"),
                Triple("📱", "${apps.size}", "#34D399")
            )
            statsList.forEach { (emo, cnt, col) ->
                val pill = makeNodeCircle(null, emo, cnt, col, 58).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        leftMargin = dp(6); rightMargin = dp(6)
                    }
                }
                row.addView(pill)
            }
            card.addView(row)
            stageArea.addView(card)

            val targetCount = if (totalMedia > 0) totalMedia else apps.size
            ValueAnimator.ofInt(0, targetCount).apply {
                duration = 1500L
                addUpdateListener { bigNum.text = "${it.animatedValue}" }
                start()
            }
            val mediaSpeech = if (photosCount >= 0) "Phone mein $photosCount photos, $videosCount videos aur $audioCount audio files mili hain."
            else "Storage aur media check poora hua, total ${apps.size} apps active hain."
            captionTv.text = mediaSpeech
            speakNow(mediaSpeech)
            if (!dlg.isShowing) return@launch

            // STAGE 6: Final System Hub
            stageArea.removeAllViews()
            val okPerms = get18Perms().count { it.ok }
            showConnectingLines("#66FACC15", listOf(0.5f to 0.22f, 0.22f to 0.50f, 0.78f to 0.50f, 0.5f to 0.78f))
            stageArea.addView(makeNodeCircle(null, "🔔", "Notif OK", "#FACC15", 72).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(18) }
            })
            stageArea.addView(makeNodeCircle(null, "📦", "${apps.size} Apps", "#F472B6", 72).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(18) }
            })
            stageArea.addView(makeNodeCircle(null, "📞", "Call Ready", "#38BDF8", 72).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(18) }
            })
            stageArea.addView(makeNodeCircle(null, "💬", "$okPerms/18 OK", "#34D399", 72).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(18) }
            })
            captionTv.text = "Scan poora ho gaya Krishna! Main bilkul ready hoon."
            speakNow("Scan poora ho gaya Krishna! Tumhara phone bilkul smart aur ready hai. Ab batao, kya karna hai?")
            delay(1400)
            if (dlg.isShowing) dlg.dismiss()
        }
        dlg.setOnCancelListener { scanJob.cancel() }
    }

    private fun refreshPerms() {
        val perms = get18Perms(); val ok = perms.count { it.ok }
        binding.tvPermStatus.text = "Permissions: $ok / ${perms.size} allowed"
        if (ok == perms.size && !announcedAll) { announcedAll = true; lifecycleScope.launch { speakNow("Sabhi permissions ON ho gayi hain!") } }
    }

    private fun showPermWizard() {
        if (permDialog?.isShowing == true) { renderPermCards(); return }
        permDialog = Dialog(this, android.R.style.Theme_Light_NoTitleBar_Fullscreen).apply { setCancelable(true) }
        renderPermCards(); permDialog?.show()
    }

    private fun cardBg(fill: String, stroke: String, r: Int = 20) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); cornerRadius = dp(r).toFloat(); setStroke(dp(1), Color.parseColor(stroke))
    }

    private fun renderPermCards() {
        val dlg = permDialog ?: return; val perms = get18Perms()
        val okCount = perms.count { it.ok }; val left = perms.size - okCount
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#EDF2FF")) }
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(8)) }
        hdr.addView(TextView(this).apply { text = "PERMISSIONS"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.18f; setTextColor(Color.parseColor("#0F172A")) })
        hdr.addView(TextView(this).apply { text = "Jarvis ko chalane se pehle sab permissions alag-alag allow karo, phir confirm karo."; textSize = 11.5f; setTextColor(Color.parseColor("#475569")) })
        hdr.addView(TextView(this).apply { text = "$okCount / ${perms.size} permissions allowed"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")); setPadding(0, dp(4), 0, 0) })
        hdr.addView(TextView(this).apply {
            text = if (left > 0) "Baaki $left permissions allow karke confirm karo." else "Sabhi permissions allowed hain!"
            textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (left > 0) "#D97706" else "#16A34A"))
        })
        root.addView(hdr)
        val sc = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(14)) }
        for (p in perms) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = cardBg("#F4F7FC", "#CBD5E1"); elevation = dp(3).toFloat()
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) }
            }
            c.addView(TextView(this).apply { text = p.t; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")) })
            c.addView(TextView(this).apply { text = p.d; textSize = 11f; setTextColor(Color.parseColor("#475569")) })
            c.addView(TextView(this).apply { text = if (p.auto) "Auto allowed" else if (p.ok) "Allowed" else "Not allowed"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor(if (p.ok) "#16A34A" else "#DC2626")) })
            if (!p.auto) c.addView(TextView(this).apply {
                text = if (p.ok) "ALLOWED ✓" else "ALLOW"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setTextColor(Color.parseColor(if (p.ok) "#64748B" else "#0F172A"))
                background = cardBg(if (p.ok) "#E5ECF5" else "#EDF4FC", "#94A3B8", 22); setPadding(0, dp(9), 0, dp(9))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                if (!p.ok) setOnClickListener { p.go?.invoke() }
            })
            list.addView(c)
        }
        sc.addView(list); root.addView(sc)
        val ftr = LinearLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(14)); setBackgroundColor(Color.parseColor("#E6EEFC")) }
        ftr.addView(TextView(this).apply {
            text = "CONFIRM & CONTINUE"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; letterSpacing = 0.08f
            setTextColor(Color.parseColor("#0F172A")); background = cardBg("#EDF4FC", "#94A3B8", 24); elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
            setOnClickListener { Prefs.put(this@MainActivity, "perms_confirmed", "1"); dlg.dismiss(); refreshPerms(); runNeonPhoneScan() }
        })
        root.addView(ftr); dlg.setContentView(root)
    }

    private fun pickAllVoices() {
        val voices = ElevenLabsTts.BUILT_IN_VOICES
        var sel = voices.indexOfFirst { it.id == Prefs.get(this, Prefs.KEY_GENDER, "female_1") }.coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Tap karke Suno, phir SET karo")
            .setSingleChoiceItems(voices.map { it.label }.toTypedArray(), sel) { _, i ->
                sel = i; lifecycleScope.launch { tts.speak(voices[i].previewLine, "", "", voices[i].id) }
            }
            .setPositiveButton("SET KARO") { d, _ -> Prefs.put(this, Prefs.KEY_GENDER, voices[sel].id); Toast.makeText(this, "Set: ${voices[sel].label}", Toast.LENGTH_SHORT).show(); d.dismiss() }
            .setNegativeButton("Band", null).show()
    }

    private fun startFloat(s: Float, y: Float) {
        idleAnimator?.cancel()
        idleAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.ivAvatar, PropertyValuesHolder.ofFloat(View.SCALE_X, s, s + 0.02f), PropertyValuesHolder.ofFloat(View.SCALE_Y, s, s + 0.02f), PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, y, y - 8f)).apply {
            duration = 2400; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; interpolator = AccelerateDecelerateInterpolator(); start()
        }
    }

    private fun enterChatMode() {
        if (chatMode) return
        chatMode = true
        stopWave()
        runOnUiThread {
            val up = -(binding.root.height * 0.25f)
            binding.ivAvatar.animate().scaleX(0.54f).scaleY(0.54f).translationY(up).setDuration(420).withEndAction { startFloat(0.54f, up) }.start()
            listOf(wave1, wave2).forEach { it?.animate()?.scaleX(0.5f)?.scaleY(0.5f)?.translationY(up)?.alpha(0f)?.setDuration(300)?.start() }
            binding.homeCards.visibility = View.GONE
            binding.chatScroll.visibility = View.VISIBLE
        }
    }

    private fun exitChatMode() {
        chatMode = false
        runOnUiThread {
            binding.chatScroll.visibility = View.GONE
            binding.homeCards.visibility = View.VISIBLE
            binding.ivAvatar.animate().scaleX(1f).scaleY(1f).translationY(0f).setDuration(400).withEndAction { startFloat(1f, 0f) }.start()
            listOf(wave1, wave2).forEach { it?.animate()?.scaleX(1f)?.scaleY(1f)?.translationY(0f)?.alpha(0.32f)?.setDuration(400)?.start() }
        }
    }

    private fun addChatBubble(role: String, message: String) {
        runOnUiThread {
            val maxW = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
                alpha = 0f
                translationY = dp(12).toFloat()
            }

            if (role == "ACTION") {
                wrapper.gravity = Gravity.CENTER_HORIZONTAL
                wrapper.addView(TextView(this).apply {
                    text = "✓ $message"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#166534"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#DCFCE7"))
                        cornerRadius = dp(20).toFloat()
                        setStroke(dp(1), Color.parseColor("#86EFAC"))
                    }
                    elevation = dp(3).toFloat()
                    setPadding(dp(16), dp(7), dp(16), dp(7))
                    maxWidth = maxW
                })
            } else {
                val isUser = role == "YOU"
                wrapper.gravity = if (isUser) Gravity.END else Gravity.START
                wrapper.addView(TextView(this).apply {
                    text = role
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.14f
                    setTextColor(Color.parseColor("#64748B"))
                    setPadding(dp(8), 0, dp(8), dp(3))
                })
                val bgColors = if (isUser) intArrayOf(Color.parseColor("#F1F6FD"), Color.parseColor("#DCE9FA"))
                               else intArrayOf(Color.parseColor("#FAFCFF"), Color.parseColor("#E9F1FC"))
                wrapper.addView(TextView(this).apply {
                    text = message
                    textSize = 14f
                    setTextColor(Color.parseColor("#0F172A"))
                    background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, bgColors).apply {
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1), Color.parseColor("#CBD5E1"))
                    }
                    elevation = dp(4).toFloat()
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    maxWidth = maxW
                })
            }

            binding.chatContainer.addView(wrapper)
            wrapper.animate().alpha(1f).translationY(0f).setDuration(260).start()
            if (binding.chatContainer.childCount > 30) binding.chatContainer.removeViewAt(0)
            binding.chatScroll.post { binding.chatScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun setupCircleAvatar() {
        val root = binding.root as FrameLayout; val sz = dp(228); val bm = dp(115)
        fun mkRing(col: String, extra: Int) = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(col)); setStroke(dp(2), Color.parseColor("#60A5FA")) }
            layoutParams = FrameLayout.LayoutParams(sz + dp(extra), sz + dp(extra), Gravity.CENTER).apply { bottomMargin = bm }; alpha = 0.35f
        }
        wave1 = mkRing("#3360A5FA", 30); wave2 = mkRing("#223B82F6", 70)
        root.removeView(binding.themeOverlay)
        root.addView(binding.themeOverlay, 0)
        root.addView(wave2, 1)
        root.addView(wave1, 2)
        binding.ivAvatar.apply {
            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER).apply { bottomMargin = bm }
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; elevation = dp(10).toFloat()
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
            clipToOutline = true
        }
        startFloat(1f, 0f)
    }

    private fun startWave() {
        if (chatMode || waveAnim1 != null) return
        fun pulse(v: View?, ms: Long, max: Float) = v?.let {
            ObjectAnimator.ofPropertyValuesHolder(it, PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, max), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, max), PropertyValuesHolder.ofFloat(View.ALPHA, 0.75f, 0.08f)).apply {
                duration = ms; repeatCount = ValueAnimator.INFINITE; interpolator = AccelerateDecelerateInterpolator(); start()
            }
        }
        waveAnim1 = pulse(wave1, 900, 1.28f); waveAnim2 = pulse(wave2, 1300, 1.48f)
    }

    private fun stopWave() {
        waveAnim1?.cancel(); waveAnim2?.cancel(); waveAnim1 = null; waveAnim2 = null
        listOf(wave1, wave2).forEach { it?.scaleX = 1f; it?.scaleY = 1f; it?.alpha = if (chatMode) 0f else 0.28f }
    }

    private fun setGlow(on: Boolean) = runOnUiThread {
        if (on) {
            if (micPulse == null) micPulse = ObjectAnimator.ofPropertyValuesHolder(binding.btnMic, PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)).apply { duration = 550; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start() }
            if (!chatMode) startWave()
        } else {
            micPulse?.cancel(); micPulse = null; binding.btnMic.scaleX = 1f; binding.btnMic.scaleY = 1f; stopWave()
        }
    }

    private fun muteBeep(mute: Boolean) { }

    private fun startListening() { if (Prefs.get(this, Prefs.KEY_GEMINI).isBlank()) { Toast.makeText(this, "Pehle Settings mein Gemini API Key daalein!", Toast.LENGTH_SHORT).show(); startActivity(Intent(this, SettingsActivity::class.java)); return }; if (!hasPerm(Manifest.permission.RECORD_AUDIO)) { showPermWizard(); return }; continuousListening = true; setGlow(true); binding.btnMic.text = "STOP"; binding.navLive.alpha = 1f; binding.tvStatus.text = "Sun raha hoon..."; binding.tvStatus.setTextColor(Color.parseColor("#16A34A")); lifecycleScope.launch { speakNow("Main sun raha hoon!"); listenOnce() } }
    private fun stopListening() { continuousListening = false; setGlow(false); muteBeep(false); speechRecognizer?.destroy(); speechRecognizer = null; binding.btnMic.text = "START"; binding.navLive.alpha = 0.5f; binding.tvStatus.text = "OFF"; binding.tvStatus.setTextColor(Color.parseColor("#DC2626")) }

    private fun listenOnce() {
        if (!continuousListening || isSpeaking || !SpeechRecognizer.isRecognitionAvailable(this)) return
        runOnUiThread {
            muteBeep(true); speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) { binding.tvStatus.text = "Sun raha hoon..." }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(r: Float) { if (chatMode) return; val k = (1f + (r.coerceIn(0f, 10f) / 30f)); wave1?.scaleX = k; wave1?.scaleY = k; wave2?.scaleX = k + 0.1f; wave2?.scaleY = k + 0.1f }
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { binding.tvStatus.text = "Jawab la rahi hoon..." }
                    override fun onPartialResults(p: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onError(e: Int) { if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(180); listenOnce() } }
                    override fun onResults(res: Bundle?) { val sp = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(); if (sp.isNotBlank()) runCommand(sp) else if (continuousListening && !isSpeaking) lifecycleScope.launch { delay(150); listenOnce() } }
                })
            }
            speechRecognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN"); putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1) })
        }
    }

    private fun localStatusReply(cmd: String): String? {
        val c = cmd.lowercase()
        val isScanAsk = c.contains("phone scan") || c.contains("mobile scan") || c.contains("scan karo") ||
            c.contains("analyze karo") || c.contains("स्कैन") || c.contains("एनालाइज")
        if (isScanAsk) {
            runNeonPhoneScan()
            return "__SCAN__"
        }
        val ytWord = c.contains("gaana") || c.contains("gana") || c.contains("song") || c.contains("video") || c.contains("play") || c.contains("chalao") || c.contains("lagao") || c.contains("tap")
        if (ytWord && (c.contains("dusra") || c.contains("doosra") || c.contains("second") || c.contains("next") || c.contains("change") || c.contains("badlo") || c.contains("back karke"))) {
            return DeviceController.execute(this, "youtube_play", "back_next")
        }
        if (ytWord && (c.contains("beech") || c.contains("middle") || c.contains("mid"))) {
            return DeviceController.execute(this, "youtube_play", "middle")
        }
        if (ytWord && (c.contains("neeche") || c.contains("niche") || c.contains("bottom") || c.contains("last"))) {
            return DeviceController.execute(this, "youtube_play", "bottom")
        }
        if (ytWord && (c.contains("pehla") || c.contains("first") || c.contains("upar") || c.contains("top"))) {
            return DeviceController.execute(this, "youtube_play", "first")
        }
        if (c.contains("chhup") || c.contains("chup ja") || c.contains("hide")) {
            hideEviUp()
            return "Theek hai, main upar chhup jaati hoon! Jab bulaana ho to bolna: Evi tum kidhar ho?"
        }
        if (c.contains("kidhar ho") || c.contains("kahan ho") || c.contains("dikhai nahi") || c.contains("wapas aao") || c.contains("bahar aao")) {
            revealEviFromTop()
            return "Haan boliye, main to yahan par hi hoon!"
        }
        if (c.contains("dance") || c.contains("naacho") || c.contains("naach")) {
            eviHero?.mood = "dance"
            return "Yay! Dekho main kaise naach rahi hoon!"
        }
        if (c.contains("sad") || c.contains("dukhi") || c.contains("kahani") || c.contains("rula") || c.contains("dard") || c.contains("bura hua")) {
            eviHero?.mood = "sad"
        } else if (c.contains("gussa") || c.contains("dhamki") || c.contains("maaro") || c.contains("daant") || c.contains("angry") || c.contains("bekaar")) {
            eviHero?.mood = "angry"
        } else if (c.contains("love") || c.contains("pyaar") || c.contains("cute") || c.contains("miss you")) {
            eviHero?.mood = "love"
        } else {
            eviHero?.mood = "happy"
        }
        if (c.contains("whatsapp") && c.contains("chat") && (c.contains("clear") || c.contains("delete") || c.contains("saaf") || c.contains("hata"))) {
            return DeviceController.execute(this, "clear_whatsapp_chat", cmd)
        }
        if ((c.contains("notebook") || c.contains("notes") || c.contains("note")) && (c.contains("add") || c.contains("likh") || c.contains("save") || c.contains("daal"))) {
            return DeviceController.execute(this, "add_note_app", cmd)
        }
        val isBatteryAsk = (c.contains("battery") || c.contains("बैटरी") || c.contains("charge")) &&
            (c.contains("kitn") || c.contains("percent") || c.contains("status") || c.contains("कितन") || c.contains("है") || c.contains("batao") || c.length <= 22)
        if (isBatteryAsk) {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scl = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (lvl >= 0 && scl > 0) (lvl * 100) / scl else 0
            val ch = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING
            return "Abhi tumhare mobile ki battery $pct percent hai" + if (ch) " aur charge ho rahi hai." else "."
        }
        val isTimeAsk = (c.contains("time") || c.contains("samay") || c.contains("baje") || c.contains("टाइम") || c.contains("समय") || c.contains("बजे")) &&
            (c.contains("kya") || c.contains("kitn") || c.contains("abhi") || c.contains("क्या") || c.contains("कितन") || c.contains("अभी") || c.length <= 18)
        if (isTimeAsk) {
            val t = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
            val d = SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(Date())
            return "Abhi samay $t ho raha hai aur aaj $d hai."
        }
        val isAppUsageAsk = c.contains("app usage") || c.contains("screen time") ||
            (c.contains("app") && (c.contains("zyada") || c.contains("jyada") || c.contains("usage") || c.contains("use") || c.contains("ज़्यादा") || c.contains("यूज़")))
        if (isAppUsageAsk) {
            val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
            if (mode != AppOpsManager.MODE_ALLOWED) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                return "App usage dekhne ke liye settings mein Krishna Jarvis AI ko Usage Access allow kar do."
            }
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86400000L, now)
                .filter { it.totalTimeInForeground > 60000L && it.packageName != packageName }
                .sortedByDescending { it.totalTimeInForeground }.take(4)
            val total = stats.sumOf { it.totalTimeInForeground }.coerceAtLeast(1L)
            if (stats.isEmpty()) return "Aaj ka koi app usage data abhi nahi mila."
            val pm = packageManager
            val summary = stats.joinToString(", ") {
                val nm = try { pm.getApplicationLabel(pm.getApplicationInfo(it.packageName, 0)).toString() } catch (_: Exception) { it.packageName.substringAfterLast('.') }
                "$nm ${(it.totalTimeInForeground * 100 / total)} percent"
            }
            return "Aaj tumne sabse zyada ye apps use kiye hain: $summary."
        }
        return null
    }

    private fun runCommand(cmd: String) {
        enterChatMode()
        binding.tvStatus.text = "Soch rahi hoon..."
        val prevHistory = history.toList()
        history.add("YOU: $cmd"); if (history.size > 8) history.removeAt(0)
        addChatBubble("YOU", cmd)

        lifecycleScope.launch {
            val local = localStatusReply(cmd)
            if (local == "__SCAN__") return@launch
            val reply: String
            if (local != null) {
                binding.tvStatus.text = "Done: info"
                reply = local
                addChatBubble("JARVIS", reply)
            } else {
                val apiKey = Prefs.get(this@MainActivity, Prefs.KEY_GEMINI)
                val resp = GeminiClient.ask(apiKey, cmd, prevHistory)
                if (resp.action == "build_website") {
                    val startMsg = "Ruko, abhi banati hoon! Website banana chalu ho raha hai, ek minute ruko."
                    binding.tvStatus.text = "Website ban rahi hai..."
                    addChatBubble("JARVIS", startMsg)
                    addChatBubble("ACTION", "Website banana chalu ho gaya... code likha ja raha hai")
                    speakNow(startMsg)
                    val topic = resp.target.ifBlank { cmd }
                    val res = WebsiteBuilder.generateWebsite(apiKey, topic)
                    if (res.isSuccess) {
                        val url = WebsiteBuilder.openInChrome(this@MainActivity)
                        binding.tvStatus.text = "Done: build_website"
                        reply = "Lo, tumhara website ready ho gaya! Ab jo karna hai karo."
                        addChatBubble("JARVIS", reply)
                        addChatBubble("ACTION", if (url.isNotBlank()) "Website ready! Chrome mein khol diya" else "Website ready hai!")
                    } else {
                        val err = res.exceptionOrNull()?.message ?: "error"
                        binding.tvStatus.text = "Failed: build_website"
                        reply = "Website banane mein dikkat aayi: $err. Internet ya API Key check karke dubara bolo."
                        addChatBubble("JARVIS", reply)
                    }
                } else {
                    val result = DeviceController.execute(this@MainActivity, resp.action, resp.target)
                    binding.tvStatus.text = "Done: ${resp.action}"
                    reply = if (result.isNotBlank()) result else resp.reply
                    addChatBubble("JARVIS", resp.reply.ifBlank { reply })
                    if (resp.action != "none" && result.isNotBlank()) {
                        addChatBubble("ACTION", "${resp.action}: $result")
                    }
                }
            }
            history.add("JARVIS: $reply")
            Prefs.put(this@MainActivity, "chat_logs", history.joinToString("\n\n"))
            speakNow(reply)
            if (continuousListening) { delay(300); listenOnce() } else { binding.tvStatus.text = "OFF"; binding.tvStatus.setTextColor(Color.parseColor("#DC2626")) }
        }
    }

    private suspend fun speakNow(text: String) { isSpeaking = true; eviHero?.speaking = true; setGlow(true); muteBeep(false); tts.speak(text, "", "", Prefs.get(this@MainActivity, Prefs.KEY_GENDER, "female_1")); isSpeaking = false; eviHero?.speaking = false; if (!continuousListening) setGlow(false) }
    private fun setupEviHero() {
        val hero = EviHeroView(this)
        eviHero = hero
        binding.eviHeroContainer.removeAllViews()
        binding.eviHeroContainer.addView(hero, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        eviAnim?.cancel()
        eviAnim = ValueAnimator.ofFloat(0f, 6.28318f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                hero.phase = va.animatedValue as Float
                hero.invalidate()
            }
            start()
        }
        binding.root.post {
            binding.root.foreground = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Color.parseColor("#38BDF8"))
                cornerRadius = dp(18).toFloat()
            }
        }
    }

    private fun hideEviUp() {
        eviHidden = true
        eviHero?.mood = "peek"
        binding.eviHeroContainer.animate().translationY(-dp(260).toFloat()).scaleX(0.42f).scaleY(0.42f).alpha(0.15f).setDuration(480L).start()
    }

    private fun revealEviFromTop() {
        eviHidden = false
        eviHero?.mood = "happy"
        binding.eviHeroContainer.alpha = 0.25f
        binding.eviHeroContainer.translationY = -dp(260).toFloat()
        binding.eviHeroContainer.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(750L).setInterpolator(AccelerateDecelerateInterpolator()).start()
    }

    private fun shrinkEviToSide(small: Boolean) {
        if (small) {
            binding.eviHeroContainer.animate().translationX(dp(110).toFloat()).translationY(-dp(160).toFloat()).scaleX(0.36f).scaleY(0.36f).alpha(0.95f).setDuration(420L).start()
        } else {
            binding.eviHeroContainer.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(420L).start()
        }
    }

    private fun updateEviHeader() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        binding.tvGreeting.text = when {
            h < 12 -> "Good Morning"
            h < 17 -> "Good Afternoon"
            else -> "Good Evening"
        }
        binding.tvUserName.text = Prefs.get(this, "jarvis_name", "Krishna").ifBlank { "Krishna" }
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scl = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (lvl >= 0 && scl > 0) (lvl * 100) / scl else 0
        val t = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
        val icon = if (h in 6..17) "☀️" else "🌙"
        binding.tvLiveClock.text = "$icon $t\n🔋 $pct%"
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun updateNetworkDot(online: Boolean) {
        runOnUiThread {
            binding.tvNetworkDot.text = if (online) "📶" else "📵"
            binding.tvNetworkDot.setTextColor(Color.parseColor(if (online) "#10B981" else "#EF4444"))
        }
    }

    private fun setupNetworkMonitor() {
        updateNetworkDot(isOnline())
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { updateNetworkDot(true) }
            override fun onLost(network: Network) { updateNetworkDot(false) }
        }
        netCallback = cb
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb)
        } catch (_: Exception) {}
    }

    private fun openCameraLens() {
        try {
            lensLauncher.launch(null)
        } catch (_: Exception) {
            Toast.makeText(this, "Camera permission allow karo!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun analyzeCameraImage(bmp: Bitmap) {
        enterChatMode()
        shrinkEviToSide(true)
        addChatBubble("YOU", "📷 Lens scan bheja...")
        binding.tvStatus.text = "Lens scanning..."
        lifecycleScope.launch {
            val key = Prefs.get(this@MainActivity, Prefs.KEY_GEMINI)
            if (key.isBlank()) {
                addChatBubble("JARVIS", "Pehle Settings mein Gemini API Key daalo.")
                return@launch
            }
            val reply = withContext(Dispatchers.IO) {
                try {
                    val out = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    val proto = "https"
                    val host = "generativelanguage.googleapis.com"
                    val url = URL("$proto://$host/v1beta/models/gemini-2.0-flash:generateContent?key=$key")
                    val body = JSONObject().put("contents", JSONArray().put(
                        JSONObject().put("parts", JSONArray()
                            .put(JSONObject().put("text", "Is photo mein kya-kya dikh raha hai aur kya likha hai? Simple Hinglish mein short aur clear batao."))
                            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
                        )
                    )).toString()
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 15000
                        readTimeout = 25000
                    }
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    val txt = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                    conn.disconnect()
                    JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                } catch (e: Exception) {
                    "Photo scan mein dikkat aayi: ${e.message}"
                }
            }
            addChatBubble("JARVIS", reply)
            binding.tvStatus.text = "Ready"
            speakNow(reply)
        }
    }

    private fun showNotesSheet() {
        val saved = Prefs.get(this, "quick_notes", "").trim()
        AlertDialog.Builder(this)
            .setTitle("📝 Saved Notes")
            .setMessage(if (saved.isBlank()) "Abhi koi note nahi hai. Bolo: Notes mein likho..." else saved)
            .setPositiveButton("Theek hai", null)
            .setNeutralButton("Saaf karo") { _, _ -> Prefs.put(this, "quick_notes", "") }
            .show()
    }

    private fun showReminderQuickDialog() {
        val items = arrayOf("⏰ 5 min Timer", "⏰ 10 min Timer", "⏰ 30 min Timer", "🔔 Subah 7:00 baje Alarm")
        AlertDialog.Builder(this)
            .setTitle("🔔 Quick Reminder")
            .setItems(items) { _, i ->
                val res = when (i) {
                    0 -> DeviceController.execute(this, "set_timer", "5")
                    1 -> DeviceController.execute(this, "set_timer", "10")
                    2 -> DeviceController.execute(this, "set_timer", "30")
                    else -> DeviceController.execute(this, "set_alarm", "7:00")
                }
                Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun showGameZoneDialog() {
        val items = arrayOf("🔥 Free Fire Kholo", "💃 Evi Dance Mode", "😂 Joke Sunao", "👻 Floating Buddy ON")
        AlertDialog.Builder(this)
            .setTitle("🎮 Game Zone")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> Toast.makeText(this, DeviceController.execute(this, "open_app", "Free Fire"), Toast.LENGTH_SHORT).show()
                    1 -> { eviHero?.mood = "dance"; lifecycleScope.launch { speakNow("Yay! Dekho main dance kar rahi hoon!") } }
                    2 -> runCommand("Ek mast chhota Hindi joke sunao")
                    3 -> {
                        Prefs.put(this, "buddy_enabled", "true")
                        FloatingBuddyService.sendPose(this, "center")
                    }
                }
            }.show()
    }

    private fun showCommandsSheet() {
        val cmds = arrayOf(
            "🔦 Torch ON", "🌑 Torch OFF", "📶 Wi-Fi Settings", "🦷 Bluetooth Settings",
            "📸 Screenshot Lo", "🔒 Phone Lock", "⚡ Phone Scan", "💃 Evi Dance Mode",
            "😢 Evi Sad Mood", "😡 Evi Angry Mood", "❤️ Evi Love Mood", "👻 Floating Buddy Settings"
        )
        AlertDialog.Builder(this)
            .setTitle("☰ Control & Commands")
            .setItems(cmds) { _, i ->
                val msg = when (i) {
                    0 -> DeviceController.execute(this, "torch_on", "")
                    1 -> DeviceController.execute(this, "torch_off", "")
                    2 -> DeviceController.execute(this, "wifi_settings", "")
                    3 -> DeviceController.execute(this, "bluetooth_settings", "")
                    4 -> DeviceController.execute(this, "take_screenshot", "")
                    5 -> DeviceController.execute(this, "lock_phone", "")
                    6 -> { runNeonPhoneScan(); "Phone Scan start!" }
                    7 -> { eviHero?.mood = "dance"; "Dance mode ON!" }
                    8 -> { eviHero?.mood = "sad"; "Sad mode ON!" }
                    9 -> { eviHero?.mood = "angry"; "Angry mode ON!" }
                    10 -> { eviHero?.mood = "love"; "Love mode ON!" }
                    else -> { startActivity(Intent(this, SettingsActivity::class.java)); "Settings khol di!" }
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }.show()
    }

    override fun onDestroy() { eviAnim?.cancel(); try { netCallback?.let { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } } catch (_: Exception) {}; scanDialog?.dismiss(); permDialog?.dismiss(); continuousListening = false; themeAnimator?.cancel(); idleAnimator?.cancel(); micPulse?.cancel(); muteBeep(false); speechRecognizer?.destroy(); tts.release(); super.onDestroy() }
}

private class NeonRingView(context: Context) : View(context) {
    var angle = 0f
    private val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#38BDF8") }
    private val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7f; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#F472B6") }
    private val p3 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#FACC15") }
    private val r1 = RectF()
    private val r2 = RectF()
    private val r3 = RectF()

    override fun onDraw(canvas: Canvas) {
        val m = 18f
        r1.set(m, m, width - m, height - m)
        r2.set(m + 14f, m + 14f, width - m - 14f, height - m - 14f)
        r3.set(m + 26f, m + 26f, width - m - 26f, height - m - 26f)
        canvas.save(); canvas.rotate(angle, width / 2f, height / 2f); canvas.drawArc(r1, 0f, 210f, false, p1); canvas.restore()
        canvas.save(); canvas.rotate(-angle * 1.4f, width / 2f, height / 2f); canvas.drawArc(r2, 40f, 190f, false, p2); canvas.restore()
        canvas.save(); canvas.rotate(angle * 0.9f, width / 2f, height / 2f); canvas.drawArc(r3, 180f, 140f, false, p3); canvas.restore()
    }
}

private class NeonWaveView(context: Context) : View(context) {
    var phase = 0f
    private val path = Path()
    private val paint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f }
    private val paint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cy = h / 2f
        paint1.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#F472B6"), Color.parseColor("#FACC15"), Color.parseColor("#38BDF8")), null, Shader.TileMode.CLAMP)
        paint2.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(Color.parseColor("#A855F7"), Color.parseColor("#38BDF8"), Color.parseColor("#F472B6")), null, Shader.TileMode.CLAMP)

        path.reset()
        var x = 0f
        while (x <= w) {
            val env = sin((x / w) * Math.PI).toFloat()
            val y = cy + sin(x * 0.025f + phase).toFloat() * (h * 0.34f) * env
            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            x += 8f
        }
        canvas.drawPath(path, paint1)

        path.reset()
        x = 0f
        while (x <= w) {
            val env = sin((x / w) * Math.PI).toFloat()
            val y = cy + sin(x * 0.032f - phase * 1.3f).toFloat() * (h * 0.24f) * env
            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            x += 8f
        }
        canvas.drawPath(path, paint2)
    }
}


private class EviHeroView(context: Context) : View(context) {
    var phase = 0f
    var mood = "happy"
    var speaking = false

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2B1E5C") }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FF66B2") }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2B1E5C")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val browPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2B1E5C")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FDE047"); typeface = Typeface.DEFAULT_BOLD }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val isDance = mood == "dance"
        val bobY = if (isDance) sin(phase * 2.5f) * h * 0.045f else sin(phase) * h * 0.015f
        val swayX = if (isDance) sin(phase * 1.8f) * w * 0.045f else 0f
        val cy = h * 0.50f + bobY

        val glowCol = when (mood) {
            "sad" -> "#3338BDF8"
            "angry" -> "#38EF4444"
            "love" -> "#38EC4899"
            "dance" -> "#38FACC15"
            else -> "#30A855F7"
        }
        glowPaint.color = Color.parseColor(glowCol)
        canvas.drawCircle(cx + swayX, cy, w * 0.42f, glowPaint)

        val colors = when (mood) {
            "sad" -> intArrayOf(Color.parseColor("#E0F2FE"), Color.parseColor("#93C5FD"), Color.parseColor("#6366F1"))
            "angry" -> intArrayOf(Color.parseColor("#FFE4E6"), Color.parseColor("#FB7185"), Color.parseColor("#DC2626"))
            "love" -> intArrayOf(Color.parseColor("#FCE7F3"), Color.parseColor("#F472B6"), Color.parseColor("#9333EA"))
            else -> intArrayOf(Color.parseColor("#FFFFFF"), Color.parseColor("#F0ABFC"), Color.parseColor("#7C3AED"))
        }
        bodyPaint.shader = LinearGradient(cx - w * 0.3f, cy - h * 0.3f, cx + w * 0.3f, cy + h * 0.35f, colors, null, Shader.TileMode.CLAMP)

        val bw = w * 0.31f
        val topY = cy - h * 0.28f
        val botY = cy + h * 0.25f
        val ripple = sin(phase * 2f) * h * 0.015f
        path.reset()
        path.moveTo(cx + swayX - bw, botY)
        path.cubicTo(cx + swayX - bw * 1.15f, cy + h * 0.05f, cx + swayX - bw * 0.92f, topY, cx + swayX, topY)
        path.cubicTo(cx + swayX + bw * 0.92f, topY, cx + swayX + bw * 1.15f, cy + h * 0.05f, cx + swayX + bw, botY)
        // 3 soft wavy ghost scallops
        path.quadTo(cx + swayX + bw * 0.65f, botY + h * 0.08f + ripple, cx + swayX + bw * 0.33f, botY)
        path.quadTo(cx + swayX, botY + h * 0.08f - ripple, cx + swayX - bw * 0.33f, botY)
        path.quadTo(cx + swayX - bw * 0.65f, botY + h * 0.08f + ripple, cx + swayX - bw, botY)
        path.close()
        canvas.drawPath(path, bodyPaint)

        // Eyes with cute blink
        val blink = sin(phase * 0.5f) > 0.96f
        val eyeY = cy - h * 0.05f
        val eyeDX = w * 0.105f
        val eyeR = w * 0.048f

        if (mood == "love") {
            notePaint.textSize = w * 0.12f
            notePaint.color = Color.parseColor("#EC4899")
            canvas.drawText("♥", cx + swayX - eyeDX - w * 0.045f, eyeY + w * 0.04f, notePaint)
            canvas.drawText("♥", cx + swayX + eyeDX - w * 0.045f, eyeY + w * 0.04f, notePaint)
        } else if (blink) {
            mouthPaint.strokeWidth = w * 0.02f
            canvas.drawLine(cx + swayX - eyeDX - eyeR, eyeY, cx + swayX - eyeDX + eyeR, eyeY, mouthPaint)
            canvas.drawLine(cx + swayX + eyeDX - eyeR, eyeY, cx + swayX + eyeDX + eyeR, eyeY, mouthPaint)
        } else {
            canvas.drawCircle(cx + swayX - eyeDX, eyeY, eyeR, eyePaint)
            canvas.drawCircle(cx + swayX + eyeDX, eyeY, eyeR, eyePaint)
            canvas.drawCircle(cx + swayX - eyeDX - eyeR * 0.3f, eyeY - eyeR * 0.3f, eyeR * 0.32f, shinePaint)
            canvas.drawCircle(cx + swayX + eyeDX - eyeR * 0.3f, eyeY - eyeR * 0.3f, eyeR * 0.32f, shinePaint)
        }

        // Eyebrows for sad / angry
        browPaint.strokeWidth = w * 0.018f
        if (mood == "angry") {
            canvas.drawLine(cx + swayX - eyeDX - eyeR, eyeY - eyeR * 1.6f, cx + swayX - eyeDX + eyeR * 0.8f, eyeY - eyeR * 1.0f, browPaint)
            canvas.drawLine(cx + swayX + eyeDX + eyeR, eyeY - eyeR * 1.6f, cx + swayX + eyeDX - eyeR * 0.8f, eyeY - eyeR * 1.0f, browPaint)
        } else if (mood == "sad") {
            canvas.drawLine(cx + swayX - eyeDX - eyeR, eyeY - eyeR * 1.1f, cx + swayX - eyeDX + eyeR * 0.8f, eyeY - eyeR * 1.6f, browPaint)
            canvas.drawLine(cx + swayX + eyeDX + eyeR, eyeY - eyeR * 1.1f, cx + swayX + eyeDX - eyeR * 0.8f, eyeY - eyeR * 1.6f, browPaint)
            val tearDropY = eyeY + eyeR * 1.6f + ((phase * 14f) % (h * 0.11f))
            canvas.drawCircle(cx + swayX - eyeDX, tearDropY, w * 0.018f, tearPaint)
        }

        // Blush cheeks
        blushPaint.color = if (mood == "angry") Color.parseColor("#88EF4444") else Color.parseColor("#66FF66B2")
        canvas.drawOval(cx + swayX - eyeDX - eyeR * 1.4f, eyeY + eyeR * 0.9f, cx + swayX - eyeDX - eyeR * 0.2f, eyeY + eyeR * 1.5f, blushPaint)
        canvas.drawOval(cx + swayX + eyeDX + eyeR * 0.2f, eyeY + eyeR * 0.9f, cx + swayX + eyeDX + eyeR * 1.4f, eyeY + eyeR * 1.5f, blushPaint)

        // Lip-sync Mouth
        mouthPaint.strokeWidth = w * 0.022f
        val my = cy + h * 0.06f
        val mw = w * 0.06f
        if (speaking) {
            val openH = (kotlin.math.abs(sin(phase * 6f)) * h * 0.042f) + h * 0.012f
            canvas.drawOval(cx + swayX - mw * 0.7f, my - openH / 2f, cx + swayX + mw * 0.7f, my + openH / 2f, eyePaint)
        } else if (mood == "sad" || mood == "angry") {
            val mp = Path()
            mp.moveTo(cx + swayX - mw, my + h * 0.025f)
            mp.quadTo(cx + swayX, my - h * 0.02f, cx + swayX + mw, my + h * 0.025f)
            canvas.drawPath(mp, mouthPaint)
        } else {
            val mp = Path()
            mp.moveTo(cx + swayX - mw, my)
            mp.quadTo(cx + swayX, my + h * 0.055f, cx + swayX + mw, my)
            canvas.drawPath(mp, mouthPaint)
        }

        // Dancing music notes
        if (isDance) {
            notePaint.color = Color.parseColor("#FDE047")
            notePaint.textSize = w * 0.09f
            canvas.drawText("♪", cx - w * 0.36f, cy - h * 0.16f + sin(phase * 3f) * 14f, notePaint)
            canvas.drawText("♫", cx + w * 0.27f, cy - h * 0.20f - sin(phase * 3f) * 14f, notePaint)
        }
    }
}
