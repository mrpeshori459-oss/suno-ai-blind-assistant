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
            tapHandler.postDelayed({ startVoiceListening() }, 300L)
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
        tapHandler.postDelayed({ startVoiceListening() }, 1200L)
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
                    speak("Ji $who, is par likha hai:$clipped")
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
                val vibrator = getSystemService(VIBR
