package com.sunoai.blindassistant

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONObject

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val elevenApiKey = "Sk_358b381303945fcdd78756533eb5559da6501f4c9f3931e0"
    private val femaleVoiceId = "Qdco8xGXiMJZ4OMhnmh8"
    private val voiceSpeed = 1.04f

    private lateinit var orbView: SmoothOrbView
    private lateinit var statusText: TextView
    private lateinit var nameInput: EditText
    private lateinit var setupButton: Button

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var mediaPlayer: MediaPlayer? = null

    private var overlayView: SmoothOrbView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayDriftAnimator: ValueAnimator? = null
    private var overlayAdded = false
    private var overlayTapCount = 0
    private val overlayTapHandler = Handler(Looper.getMainLooper())
    private val overlayTapRunnable = Runnable {
        handleTapSequence(overlayTapCount)
        overlayTapCount = 0
    }

    private var isActiveMode = false
    private var isAskingUserName = false
    private var cameraPurpose: String = "general"

    private var tapCount = 0
    private val tapHandler = Handler(Looper.getMainLooper())
    private val tapResetRunnable = Runnable {
        handleTapSequence(tapCount)
        tapCount = 0
    }

    private val prefs by lazy {
        getSharedPreferences("zimal_ai_prefs", MODE_PRIVATE)
    }

    private val savedUserName: String
        get() = prefs.getString("user_name", "")?.trim().orEmpty()

    private val requiredPermissions: Array<String>
        get() {
            val base = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                base.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            return base.toTypedArray()
        }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        ensureOverlayAndBackground()
        promptForNameIfNeeded()
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        showFloatingOrbIfPermitted()
    }

    @Suppress("DEPRECATION")
    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val who = nameTag()
        val bitmap = result.data?.extras?.get("data") as? Bitmap
        if (bitmap != null) {
            readTextFromBitmap(bitmap, who, isRoadMode = cameraPurpose != "parchi")
        } else if (cameraPurpose == "parchi") {
            speak("Ji $who, parchi ki tasveer saaf nahi aayi")
        } else {
            speak("Ji $who, samne ka rasta capture ho gaya")
        }
        if (isActiveMode) {
            tapHandler.postDelayed({ startVoiceListening() }, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tts = TextToSpeech(this, this)

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#040907"),
                    Color.parseColor("#071510"),
                    Color.parseColor("#030705")
                )
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(24), dpToPx(36), dpToPx(24), dpToPx(10))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val titleText = TextView(this).apply {
            text = "ZIMAL AI"
            setTextColor(Color.parseColor("#ECFDF5"))
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
        }

        val badgeText = TextView(this).apply {
            text = "2 TAPS: ON  •  3 TAPS: OFF"
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dpToPx(4), 0, 0)
        }

        topHeader.addView(titleText)
        topHeader.addView(badgeText)

        orbView = SmoothOrbView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dpToPx(240),
                dpToPx(240),
                Gravity.CENTER
            )
        }

        val bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(24), dpToPx(14), dpToPx(24), dpToPx(34))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        statusText = TextView(this).apply {
            text = if (savedUserName.isNotEmpty()) "READY • ${savedUserName.uppercase()}" else "TAYAR"
            setTextColor(Color.parseColor("#A7F3D0"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dpToPx(10))
        }

        nameInput = EditText(this).apply {
            hint = "Apna naam likhein"
            setText(savedUserName)
            setTextColor(Color.parseColor("#ECFDF5"))
            setHintTextColor(Color.parseColor("#6EE7B7"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dpToPx(16), dpToPx(10), dpToPx(16), dpToPx(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B241B"))
                cornerRadius = dpToPx(20).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#10B981"))
            }
            setOnEditorActionListener { _, _, _ ->
                saveUserName(text.toString())
                true
            }
        }

        setupButton = Button(this).apply {
            text = "ALLOW SETUP"
            setTextColor(Color.parseColor("#ECFDF5"))
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpToPx(26), dpToPx(12), dpToPx(26), dpToPx(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#065F46"))
                cornerRadius = dpToPx(26).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#34D399"))
            }
            setOnClickListener {
                if (nameInput.text.toString().trim().isNotEmpty()) {
                    saveUserName(nameInput.text.toString())
                }
                requestAllPermissionsOnce()
            }
        }

        val nameParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dpToPx(12)
        }

        bottomPanel.addView(statusText)
        bottomPanel.addView(nameInput, nameParams)
        bottomPanel.addView(setupButton)

        root.addView(orbView)
        root.addView(topHeader)
        root.addView(bottomPanel)
        setContentView(root)

        root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                tapCount++
                tapHandler.removeCallbacks(tapResetRunnable)
                tapHandler.postDelayed(tapResetRunnable, 360L)
                true
            } else {
                false
            }
        }

        setupSpeechRecognizer()
        if (hasAllRuntimePermissions()) {
            setupButton.visibility = View.GONE
            ensureOverlayAndBackground()
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasAllRuntimePermissions()) {
            showFloatingOrbIfPermitted()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.ENGLISH
            tts?.setPitch(1.08f)
            tts?.setSpeechRate(1.0f)
            ttsReady = true
            if (savedUserName.isEmpty()) {
                promptForNameIfNeeded()
            } else {
                speak("Ji ${nameTag()}, tayar hoon")
            }
        }
    }

    private fun nameTag(): String {
        return if (savedUserName.isNotEmpty()) savedUserName else "Farhaz"
    }

    private fun promptForNameIfNeeded() {
        if (savedUserName.isNotEmpty() || !hasAllRuntimePermissions()) return
        isAskingUserName = true
        isActiveMode = true
        setActiveVisuals(true)
        statusText.text = "NAAM BATAEIN"
        speak("Main Zimal AI hoon. Aapka naam kya hai?")
        tapHandler.postDelayed({ startVoiceListening() }, 1100L)
    }

    private fun saveUserName(rawName: String) {
        val cleaned = rawName
            .replace("mera naam", "", ignoreCase = true)
            .replace("main", "", ignoreCase = true)
            .replace("hoon", "", ignoreCase = true)
            .trim()
        val finalName = if (cleaned.isNotEmpty()) cleaned.replaceFirstChar { it.uppercase() } else "Farhaz"
        prefs.edit().putString("user_name", finalName).apply()
        isAskingUserName = false
        nameInput.setText(finalName)
        statusText.text = "READY • ${finalName.uppercase()}"
        speak("Theek hai $finalName.")
    }

    private fun readTextFromBitmap(bitmap: Bitmap, who: String, isRoadMode: Boolean = false) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                val extracted = visionText.text.trim().replace("\n", ", ")
                if (extracted.isNotEmpty()) {
                    val clipped = extracted.take(240)
                    speak("Ji $who, is par likha hai: $clipped")
                } else if (isRoadMode) {
                    speak("Ji $who, samne rasta khula lag raha hai")
                } else {
                    speak("Ji $who, parchi par saaf likhai nahi mili")
                }
            }
            .addOnFailureListener {
                speak("Ji $who, padhne mein masla aaya")
            }
    }

    private fun speak(message: String) {
        if (elevenApiKey.startsWith("YOUR_") || femaleVoiceId.startsWith("YOUR_")) {
            speakFallback(message)
            return
        }

        Thread {
            try {
                val url = URL("https://api.elevenlabs.io/v1/text-to-speech/$femaleVoiceId")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("xi-api-key", elevenApiKey)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "audio/mpeg")
                }

                val voiceSettings = JSONObject().apply {
                    put("stability", 0.45)
                    put("similarity_boost", 0.85)
                    put("style", 0.20)
                    put("use_speaker_boost", true)
                }

                val payload = JSONObject().apply {
                    put("text", message)
                    put("model_id", "eleven_multilingual_v2")
                    put("voice_settings", voiceSettings)
                }.toString()

                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val tempFile = File(cacheDir, "zimal_female_voice.mp3")
                    conn.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                    }
                    runOnUiThread { playMp3(tempFile) }
                } else {
                    runOnUiThread { speakFallback(message) }
                }
                conn.disconnect()
            } catch (_: Exception) {
                runOnUiThread { speakFallback(message) }
            }
        }.start()
    }

    private fun playMp3(file: File) {
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    playbackParams = PlaybackParams()
                        .setSpeed(voiceSpeed)
                        .setPitch(1.02f)
                }
                start()
                setOnCompletionListener { mp ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                }
            }
        } catch (_: Exception) {
            speakFallback("Tayar")
        }
    }

    private fun speakFallback(message: String) {
        if (!ttsReady) return
        tts?.language = Locale.ENGLISH
        tts?.setPitch(1.08f)
        tts?.setSpeechRate(1.0f)
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "zimal_utt")
    }

    private fun vibrateAlert(pattern: LongArray) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(VibratorManager::class.java)
                manager?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
        }
    }

    private fun setActiveVisuals(active: Boolean) {
        orbView.setListeningMode(active)
        overlayView?.setListeningMode(active)
    }

    private fun handleTapSequence(count: Int) {
        val who = nameTag()
        when (count) {
            2 -> {
                isActiveMode = true
                setActiveVisuals(true)
                statusText.text = "ACTIVE • ${who.uppercase()}"
                vibrateAlert(longArrayOf(0L, 50L, 50L, 50L))
                speak("Ji $who")
                startVoiceListening()
            }
            3 -> {
                isActiveMode = false
                isAskingUserName = false
                setActiveVisuals(false)
                statusText.text = "OFF • ${who.uppercase()}"
                vibrateAlert(longArrayOf(0L, 120L))
                speak("Off $who")
                stopVoiceListening()
            }
            else -> {
                orbView.triggerPulseFlash()
                overlayView?.triggerPulseFlash()
                vibrateAlert(longArrayOf(0L, 65L, 40L, 65L))
            }
        }
    }

    private fun hasAllRuntimePermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAllPermissionsOnce() {
        permissionLauncher.launch(requiredPermissions)
    }

    private fun ensureOverlayAndBackground() {
        setupButton.visibility = View.GONE
        val serviceIntent = Intent(this, SunoBackgroundService::class.java)
        ContextCompat.startForegroundService(this, serviceIntent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlaySettingsLauncher.launch(intent)
        } else {
            showFloatingOrbIfPermitted()
        }
    }

    private fun startTopOrbAnimation(wm: WindowManager, orb: View, params: WindowManager.LayoutParams) {
        overlayDriftAnimator?.cancel()
        val screenW = resources.displayMetrics.widthPixels
        val orbSize = params.width.coerceAtLeast(dpToPx(96))
        val minX = dpToPx(12)
        val maxX = (screenW - orbSize - dpToPx(12)).coerceAtLeast(minX + 20)
        val baseY = dpToPx(34)

        overlayDriftAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 6200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                if (!overlayAdded) return@addUpdateListener
                val phase = anim.animatedValue as Float
                val span = (maxX - minX) / 2f
                val centerX = minX + span
                params.x = (centerX + span * cos(phase.toDouble())).toInt()
                params.y = (baseY + dpToPx(10) * abs(sin(phase.toDouble()))).toInt()
                try {
                    wm.updateViewLayout(orb, params)
                } catch (_: Exception) {
                }
            }
            start()
        }
    }

    private fun showFloatingOrbIfPermitted() {
        if (overlayAdded) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            dpToPx(104),
            dpToPx(104),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(24)
            y = dpToPx(34)
        }

        val orb = SmoothOrbView(this).apply {
            alpha = 0.78f
            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var moved = false

            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        overlayDriftAnimator?.pause()
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 12 || abs(dy) > 12) {
                            moved = true
                            params.x = initialX + dx
                            params.y = initialY + dy
                            wm.updateViewLayout(this, params)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        overlayDriftAnimator?.resume()
                        if (!moved) {
                            overlayTapCount++
                            overlayTapHandler.removeCallbacks(overlayTapRunnable)
                            overlayTapHandler.postDelayed(overlayTapRunnable, 360L)
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        try {
            wm.addView(orb, params)
            overlayView = orb
            overlayParams = params
            overlayAdded = true
            startTopOrbAnimation(wm, orb, params)
        } catch (_: Exception) {
        }
    }

    private fun openCameraForScene(purpose: String) {
        val who = nameTag()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestAllPermissionsOnce()
            return
        }
        cameraPurpose = purpose
        if (purpose == "parchi") {
            speak("Ji $who, parchi dekhne ke liye camera khol rahi hoon")
        } else {
            speak("Ji $who, rasta dekhne ke liye camera khol rahi hoon")
        }
        try {
            val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            cameraCaptureLauncher.launch(camIntent)
        } catch (_: Exception) {
            speak("Camera khul nahi saka $who")
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    orbView.setAudioLevel(rmsdB)
                    overlayView?.setAudioLevel(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 150L)
                    }
                }
                override fun onError(error: Int) {
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 250L)
                    }
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty() && isActiveMode) {
                        if (isAskingUserName) {
                            saveUserName(spoken)
                        } else {
                            executeVoiceCommand(spoken.lowercase(Locale.ROOT))
                        }
                    }
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 150L)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startVoiceListening() {
        if (!hasAllRuntimePermissions()) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
        }
    }

    private fun stopVoiceListening() {
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
    }

    private fun isHarmfulCommand(cmd: String): Boolean {
        val blockedWords = listOf(
            "hack", "password", "otp", "pin", "fraud", "scam",
            "bomb", "weapon", "kill", "harm", "nuqsan", "dhoka"
        )
        return blockedWords.any { cmd.contains(it) }
    }

    private fun stripWakeWord(cmd: String): String {
        return cmd
            .replace("zimal", "", ignoreCase = true)
            .replace("aap", "", ignoreCase = true)
            .trim()
    }

    private fun executeVoiceCommand(rawCmd: String) {
        val who = nameTag()
        if (isHarmfulCommand(rawCmd)) {
            speak("Nahi $who, is se nuqsan ho sakta hai")
            return
        }

        val cmd = stripWakeWord(rawCmd)
        val acc = SunoAccessibilityService.instance

        when {
            cmd.contains("parchi") || cmd.contains("likha") || cmd.contains("read") || cmd.contains("padho") -> {
                openCameraForScene("parchi")
            }
            cmd.contains("camera") || cmd.contains("sadak") || cmd.contains("rasta") || cmd.contains("deko") || cmd.contains("dekho") -> {
                openCameraForScene("road")
            }
            cmd.contains("youtube") -> {
                val queryPart = cmd.substringAfter("search", "").ifBlank {
                    cmd.substringAfter("youtube", "")
                }.replace("kholo", "").replace("karo", "").replace("aur", "").replace("is mein", "").replace("is me", "").trim()

                if (queryPart.isNotEmpty()) {
                    val encoded = URLEncoder.encode(queryPart, "UTF-8")
                    val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded"))
                    startActivity(ytIntent)
                    speak("Ji $who, $queryPart search kar rahi hoon")
                } else {
                    val launchYt = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
                    startActivity(launchYt)
                    speak("Ji $who, YouTube")
                }
            }
            cmd.contains("neeche") || cmd.contains("down") || cmd.contains("scroll down") -> {
                acc?.scrollScreen(down = true)
                speak("Ji $who, neeche")
            }
            cmd.contains("upar") || cmd.contains("up") || cmd.contains("scroll up") -> {
                acc?.scrollScreen(down = false)
                speak("Ji $who, upar")
            }
            cmd.contains("back") || cmd.contains("wapas") -> {
                acc?.goBack()
                speak("Ji $who, wapas")
            }
            cmd.contains("home") -> {
                acc?.goHome()
                speak("Ji $who, home")
            }
            cmd.contains("whatsapp") -> {
                val waIntent = packageManager.getLaunchIntentForPackage("com.whatsapp")
                if (waIntent != null) {
                    startActivity(waIntent)
                    speak("Ji $who, WhatsApp")
                }
            }
            cmd.contains("call") -> {
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))
                startActivity(dialIntent)
                speak("Ji $who, call")
            }
            else -> {
                speak("Ji $who")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tapHandler.removeCallbacks(tapResetRunnable)
        overlayTapHandler.removeCallbacks(overlayTapRunnable)
        overlayDriftAnimator?.cancel()
        mediaPlayer?.release()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        orbView.releaseAnimators()
        overlayView?.let { v ->
            v.releaseAnimators()
            if (overlayAdded) {
                try {
                    (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}

class SmoothOrbView(context: Context) : View(context) {

    private var rotationAngle = 0f
    private var pulseScale = 1f
    private var audioBoost = 0f
    private var listening = false
    private var flashAlpha = 0

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val rotAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 6500L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rotationAngle = it.animatedValue as Float
            invalidate()
        }
    }

    private val breathAnimator = ValueAnimator.ofFloat(0.92f, 1.10f).apply {
        duration = 1300L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            pulseScale = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        rotAnimator.start()
        breathAnimator.start()
    }

    fun setListeningMode(active: Boolean) {
        listening = active
        rotAnimator.duration = if (active) 2400L else 6500L
        invalidate()
    }

    fun setAudioLevel(rmsdB: Float) {
        audioBoost = ((rmsdB - 1f).coerceIn(0f, 10f)) / 10f * 0.18f
        invalidate()
    }

    fun triggerPulseFlash() {
        flashAlpha = 150
        invalidate()
    }

    fun releaseAnimators() {
        rotAnimator.cancel()
        breathAnimator.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = (minOf(width, height) * 0.34f) * (pulseScale + audioBoost)

        val coreColor = if (listening) Color.parseColor("#34D399") else Color.parseColor("#10B981")
        val edgeColor = Color.TRANSPARENT

        glowPaint.shader = RadialGradient(
            cx,
            cy,
            baseRadius * 1.48f,
            intArrayOf(coreColor, Color.parseColor("#3310B981"), edgeColor),
            floatArrayOf(0.15f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseRadius * 1.48f, glowPaint)

        ringPaint.color = if (listening) Color.parseColor("#A7F3D0") else Color.parseColor("#6EE7B7")
        canvas.drawCircle(cx, cy, baseRadius, ringPaint)

        val dotCount = 24
        dotPaint.color = if (listening) Color.parseColor("#ECFDF5") else Color.parseColor("#86EFAC")
        for (i in 0 until dotCount) {
            val theta = Math.toRadians((i * (360.0 / dotCount)) + rotationAngle)
            val orbitR = baseRadius * (0.82f + 0.15f * sin(theta * 3.0).toFloat())
            val dx = cx + (orbitR * cos(theta)).toFloat()
            val dy = cy + (orbitR * sin(theta)).toFloat()
            val dotRadius = if (i % 3 == 0) 6.5f else 4f
            canvas.drawCircle(dx, dy, dotRadius, dotPaint)
        }

        if (flashAlpha > 0) {
            dotPaint.color = Color.argb(flashAlpha, 52, 211, 153)
            canvas.drawCircle(cx, cy, baseRadius * 0.72f, dotPaint)
            flashAlpha = (flashAlpha - 18).coerceAtLeast(0)
            postInvalidateDelayed(30L)
        }
    }
}
