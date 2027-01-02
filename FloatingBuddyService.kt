package com.jarvis.assistant.service

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.jarvis.assistant.Prefs
import com.jarvis.assistant.ai.GeminiClient
import com.jarvis.assistant.control.DeviceController
import com.jarvis.assistant.voice.ElevenLabsTts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

class FloatingBuddyService : Service() {

    companion object {
        const val ACTION_START = "com.jarvis.BUDDY_START"
        const val ACTION_STOP = "com.jarvis.BUDDY_STOP"
        const val ACTION_REFRESH = "com.jarvis.BUDDY_REFRESH"
        const val ACTION_POSE = "com.jarvis.BUDDY_POSE"
        const val EXTRA_POSE = "pose"

        fun sendPose(context: Context, pose: String) {
            val i = Intent(context, FloatingBuddyService::class.java).apply {
                action = ACTION_POSE
                putExtra(EXTRA_POSE, pose)
            }
            try { context.startService(i) } catch (_: Exception) {}
        }

        fun refresh(context: Context) {
            val i = Intent(context, FloatingBuddyService::class.java).apply { action = ACTION_REFRESH }
            try { context.startService(i) } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, FloatingBuddyService::class.java)) } catch (_: Exception) {}
        }
    }

    private lateinit var wm: WindowManager
    private var buddyView: GhostBuddyView? = null
    private var params: WindowManager.LayoutParams? = null
    private var tts: ElevenLabsTts? = null
    private var sr: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var waveAnim: ValueAnimator? = null
    private var posAnim: ValueAnimator? = null
    private var listening = false
    private var speaking = false
    private var screenW = 1080
    private var screenH = 2200

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        tts = ElevenLabsTts(this)
        val dm = resources.displayMetrics
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        createOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_REFRESH -> applyStyle()
            ACTION_POSE -> applyPose(intent.getStringExtra(EXTRA_POSE) ?: "center", speakLine = true)
            else -> {
                if (buddyView == null) createOverlay()
                applyStyle()
            }
        }
        return START_STICKY
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun createOverlay() {
        val size = dp(92)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - size - dp(16)
            y = screenH / 3
        }
        params = lp

        val view = GhostBuddyView(this).apply {
            colorMode = Prefs.get(this@FloatingBuddyService, "buddy_color", "purple")
        }
        buddyView = view

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = lp.x; startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        lp.x = (startX + dx).coerceIn(-dp(24), screenW - dp(24))
                        lp.y = (startY + dy).coerceIn(dp(16), screenH - dp(28))
                        try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onBuddyTapped()
                    true
                }
                else -> false
            }
        }

        try { wm.addView(view, lp) } catch (_: Exception) { stopSelf(); return }

        waveAnim = ValueAnimator.ofFloat(0f, 6.28318f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                view.phase = va.animatedValue as Float
                view.invalidate()
            }
            start()
        }

        val name = Prefs.get(this, "buddy_name", "Evi").ifBlank { "Evi" }
        speak("$name aa gayi hoon! Mujhe tap karke kuch bhi bolo.")
    }

    private fun applyStyle() {
        buddyView?.let { v ->
            v.colorMode = Prefs.get(this, "buddy_color", "purple")
            v.invalidate()
        }
    }

    private fun animateTo(targetX: Int, targetY: Int) {
        val v = buddyView ?: return
        val lp = params ?: return
        posAnim?.cancel()
        val fromX = lp.x
        val fromY = lp.y
        posAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                lp.x = (fromX + (targetX - fromX) * f).toInt()
                lp.y = (fromY + (targetY - fromY) * f).toInt()
                try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
            }
            start()
        }
    }

    private fun applyPose(pose: String, speakLine: Boolean) {
        val size = dp(92)
        val v = buddyView ?: return
        when (pose) {
            "side" -> {
                v.mood = "happy"
                animateTo(screenW - dp(54), screenH / 2 - size / 2)
                if (speakLine) speak("Theek hai, side mein chali jaati hoon!")
            }
            "hide" -> {
                v.mood = "peek"
                animateTo(screenW / 2 - size / 2, screenH - dp(26))
                if (speakLine) speak("Okay, neeche chhup jaati hoon!")
            }
            "peek" -> {
                v.mood = "peek"
                animateTo(screenW / 2 - size / 2, screenH - dp(62))
                if (speakLine) speak("Dekho, itna kaafi hai? Aankhen dikh rahi hain na!")
            }
            "attitude" -> {
                v.mood = "attitude"
                animateTo(screenW / 2 - size / 2, screenH / 3)
                if (speakLine) speak("Oh! Free Fire khel rahe ho? Mujhse zyada zaroori hai kya? Ab main thodi naaraz hoon!")
            }
            else -> {
                v.mood = "happy"
                animateTo(screenW - size - dp(16), screenH / 3)
                if (speakLine) speak("Haan, aa gayi main! Bolo kya karna hai?")
            }
        }
        v.invalidate()
    }

    private fun onBuddyTapped() {
        val v = buddyView ?: return
        // If peeking or hidden, pop back up first
        if (v.mood == "peek") {
            applyPose("center", speakLine = false)
        }
        if (listening || speaking) return
        startVoiceListen()
    }

    private fun startVoiceListen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        listening = true
        buddyView?.mood = "happy"
        buddyView?.isListening = true
        buddyView?.invalidate()
        mainHandler.post {
            try {
                sr?.destroy()
                sr = SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(p: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(r: Float) {}
                        override fun onBufferReceived(b: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            listening = false
                            buddyView?.isListening = false
                            buddyView?.invalidate()
                        }
                        override fun onPartialResults(p: Bundle?) {}
                        override fun onEvent(t: Int, p: Bundle?) {}
                        override fun onError(e: Int) {
                            listening = false
                            buddyView?.isListening = false
                            buddyView?.invalidate()
                        }
                        override fun onResults(res: Bundle?) {
                            listening = false
                            buddyView?.isListening = false
                            buddyView?.invalidate()
                            val text = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                            if (text.isNotBlank()) handleBuddyCommand(text)
                        }
                    })
                }
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                sr?.startListening(i)
            } catch (_: Exception) {
                listening = false
                buddyView?.isListening = false
            }
        }
    }

    private fun handleBuddyCommand(raw: String) {
        val c = raw.lowercase()
        val attitudeOn = Prefs.get(this, "buddy_attitude", "1") == "1"
        val buddyName = Prefs.get(this, "buddy_name", "Evi").ifBlank { "Evi" }

        when {
            c.contains("side") || c.contains("किनारे") || c.contains("साइड") -> {
                applyPose("side", true); return
            }
            c.contains("aankh") || c.contains("ankh") || c.contains("आंख") || c.contains("आँख") -> {
                applyPose("peek", true); return
            }
            c.contains("chhup") || c.contains("chup") || c.contains("छुप") || c.contains("hide") -> {
                applyPose("hide", true); return
            }
            c.contains("wapas") || c.contains("bahar") || c.contains("बाहर") || c.contains("वापस") || c.contains("aa jao") -> {
                applyPose("center", true); return
            }
            c.contains("band mat") || c.contains("sorry") || c.contains("maaf") || c.contains("सॉरी") || c.contains("माफ़") -> {
                buddyView?.mood = "happy"
                buddyView?.invalidate()
                speak("Achha theek hai, ab gussa nahi hoon! Aaram se khelo, main yahin hoon.")
                return
            }
            attitudeOn && (c.contains("free fire") || c.contains("game khel") || c.contains("disturb") || c.contains("डिस्टर्ब") || c.contains("गेम")) -> {
                applyPose("attitude", true)
                return
            }
            c.contains("tumhara naam") || c.contains("who are you") || c.contains("naam kya") -> {
                speak("Mera naam $buddyName hai, mujhe Krishna ne banaya hai!")
                return
            }
        }

        // Fallback to Gemini for any normal question / phone control
        val apiKey = Prefs.get(this, Prefs.KEY_GEMINI)
        if (apiKey.isBlank()) {
            speak("Pehle Settings mein Gemini API Key daalein.")
            return
        }
        scope.launch {
            val resp = GeminiClient.ask(apiKey, raw)
            val result = DeviceController.execute(this@FloatingBuddyService, resp.action, resp.target)
            val reply = if (result.isNotBlank()) result else resp.reply
            speak(reply)
        }
    }

    private fun speak(text: String) {
        val voice = Prefs.get(this, "buddy_voice", Prefs.get(this, Prefs.KEY_GENDER, "female_1"))
        scope.launch {
            speaking = true
            try { tts?.speak(text, "", "", voice) } catch (_: Exception) {}
            speaking = false
        }
    }

    override fun onDestroy() {
        waveAnim?.cancel()
        posAnim?.cancel()
        try { sr?.destroy() } catch (_: Exception) {}
        buddyView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        buddyView = null
        tts?.release()
        scope.cancel()
        super.onDestroy()
    }
}

private class GhostBuddyView(context: Context) : View(context) {
    var phase = 0f
    var mood = "happy" // happy | peek | attitude
    var colorMode = "purple" // purple | rose | cyan | gold | green | rgb
    var isListening = false

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E1038") }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FF6B9E") }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E1038")
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    private fun paletteFor(mode: String): Triple<Int, Int, Int> {
        return when (mode) {
            "rose" -> Triple(Color.parseColor("#FFE4EC"), Color.parseColor("#FB7185"), Color.parseColor("#BE123C"))
            "cyan" -> Triple(Color.parseColor("#E0F2FE"), Color.parseColor("#38BDF8"), Color.parseColor("#0369A1"))
            "gold" -> Triple(Color.parseColor("#FEF9C3"), Color.parseColor("#FBBF24"), Color.parseColor("#B45309"))
            "green" -> Triple(Color.parseColor("#DCFCE7"), Color.parseColor("#34D399"), Color.parseColor("#047857"))
            "rgb" -> {
                val hue = ((phase * 57.3f) % 360f + 360f) % 360f
                val c1 = Color.HSVToColor(floatArrayOf(hue, 0.25f, 1f))
                val c2 = Color.HSVToColor(floatArrayOf(hue, 0.72f, 0.98f))
                val c3 = Color.HSVToColor(floatArrayOf((hue + 45f) % 360f, 0.85f, 0.85f))
                Triple(c1, c2, c3)
            }
            else -> Triple(Color.parseColor("#F3E8FF"), Color.parseColor("#C084FC"), Color.parseColor("#7E22CE"))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val bob = sin(phase.toDouble()).toFloat() * (h * 0.035f)
        val (topCol, midCol, botCol) = if (mood == "attitude" && colorMode == "purple")
            Triple(Color.parseColor("#FCE7F3"), Color.parseColor("#E879F9"), Color.parseColor("#9333EA"))
        else paletteFor(colorMode)

        // Soft glowing outer halo
        val haloR = w * (if (isListening) 0.48f else 0.43f)
        glowPaint.color = Color.argb(if (isListening) 110 else 75, Color.red(midCol), Color.green(midCol), Color.blue(midCol))
        canvas.drawCircle(cx, h * 0.50f + bob, haloR, glowPaint)

        // Cute wavy ghost body (matching EVI photo silhouette)
        val top = h * 0.14f + bob
        val bot = h * 0.84f + bob
        val left = w * 0.18f
        val right = w * 0.82f
        val sway = sin((phase * 1.4f).toDouble()).toFloat() * (w * 0.03f)

        path.reset()
        // Rounded dome head
        path.moveTo(left, h * 0.46f + bob)
        path.cubicTo(left, top - h * 0.02f, right, top - h * 0.02f, right, h * 0.46f + bob)
        // Little floating wavy right arm
        path.cubicTo(right + w * 0.11f, h * 0.52f + bob, right + w * 0.11f, h * 0.67f + bob + sway, right - w * 0.01f, h * 0.72f + bob)
        // Wavy scalloped bottom skirt (3 cute waves)
        val seg = (right - left) / 3f
        path.quadTo(right - seg * 0.5f, bot + h * 0.06f - sway, right - seg, bot - h * 0.02f)
        path.quadTo(cx, bot + h * 0.08f + sway, left + seg, bot - h * 0.02f)
        path.quadTo(left + seg * 0.5f, bot + h * 0.06f - sway, left + w * 0.01f, h * 0.72f + bob)
        // Little floating wavy left arm
        path.cubicTo(left - w * 0.11f, h * 0.67f + bob - sway, left - w * 0.11f, h * 0.52f + bob, left, h * 0.46f + bob)
        path.close()

        bodyPaint.shader = LinearGradient(cx, top, cx, bot, intArrayOf(topCol, midCol, botCol), null, Shader.TileMode.CLAMP)
        canvas.drawPath(path, bodyPaint)

        // Blinking logic
        val blinking = sin((phase * 0.9f).toDouble()) > 0.96
        val eyeY = h * 0.47f + bob
        val eyeOff = w * 0.12f
        val eyeR = w * 0.056f

        if (blinking) {
            canvas.drawLine(cx - eyeOff - eyeR, eyeY, cx - eyeOff + eyeR, eyeY, mouthPaint)
            canvas.drawLine(cx + eyeOff - eyeR, eyeY, cx + eyeOff + eyeR, eyeY, mouthPaint)
        } else {
            canvas.drawCircle(cx - eyeOff, eyeY, eyeR, eyePaint)
            canvas.drawCircle(cx + eyeOff, eyeY, eyeR, eyePaint)
            // White glossy sparkles inside eyes
            canvas.drawCircle(cx - eyeOff - eyeR * 0.28f, eyeY - eyeR * 0.28f, eyeR * 0.32f, shinePaint)
            canvas.drawCircle(cx + eyeOff - eyeR * 0.28f, eyeY - eyeR * 0.28f, eyeR * 0.32f, shinePaint)
        }

        // Cute pink blush cheeks
        canvas.drawOval(cx - eyeOff - eyeR * 1.4f, eyeY + eyeR * 0.8f, cx - eyeOff + eyeR * 0.1f, eyeY + eyeR * 1.6f, blushPaint)
        canvas.drawOval(cx + eyeOff - eyeR * 0.1f, eyeY + eyeR * 0.8f, cx + eyeOff + eyeR * 1.4f, eyeY + eyeR * 1.6f, blushPaint)

        // Cute eyebrows & mouth per mood
        if (mood == "attitude") {
            canvas.drawLine(cx - eyeOff - eyeR, eyeY - eyeR * 1.6f, cx - eyeOff + eyeR, eyeY - eyeR * 1.0f, mouthPaint)
            canvas.drawLine(cx + eyeOff + eyeR, eyeY - eyeR * 1.6f, cx + eyeOff - eyeR, eyeY - eyeR * 1.0f, mouthPaint)
            rect.set(cx - w * 0.06f, eyeY + eyeR * 1.6f, cx + w * 0.06f, eyeY + eyeR * 2.5f)
            canvas.drawArc(rect, 200f, 140f, false, mouthPaint)
        } else {
            rect.set(cx - w * 0.07f, eyeY + eyeR * 0.9f, cx + w * 0.07f, eyeY + eyeR * 2.1f)
            canvas.drawArc(rect, 15f, 150f, false, mouthPaint)
        }
    }
}
