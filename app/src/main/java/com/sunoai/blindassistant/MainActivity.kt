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
    private val voiceSpeed = 1.15f

    private lateinit var orbView: SmoothOrbView
    private lateinit var statusText: TextView
    private lateinit var modeBadgeText: TextView
    private lateinit var setupButton: Button

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var mediaPlayer: MediaPlayer? = null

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
        ensureBackgroundService()
        promptForNameIfNeeded()
    }

    @Suppress("DEPRECATION")
    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val who = nameTag()
        val bitmap = result.data?.extras?.get("data") as? Bitmap

        if (cameraPurpose == "parchi") {
            if (bitmap != null) {
                readTextFromBitmap(bitmap, who, isRoadMode = false)
            } else {
                speak("Ji $who, parchi ki tasveer saaf nahi aayi")
            }
        } else {
            if (bitmap != null) {
                readTextFromBitmap(bitmap, who, isRoadMode = true)
            } else {
                speak("Ji $who, samne ka rasta capture ho gaya")
            }
        }

        if (isActiveMode) {
            tapHandler.postDelayed({ startVoiceListening() }, 450L)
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
            setPadding(dpToPx(24), dpToPx(44), dpToPx(24), dpToPx(12))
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

        modeBadgeText = TextView(this).apply {
            text = "2 TAPS: ON  •  3 TAPS: OFF"
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dpToPx(6), 0, 0)
        }

        topHeader.addView(titleText)
        topHeader.addView(modeBadgeText)

        orbView = SmoothOrbView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dpToPx(270),
                dpToPx(270),
                Gravity.CENTER
            )
        }

        val bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(24), dpToPx(20), dpToPx(24), dpToPx(42))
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
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dpToPx(16))
        }

        setupButton = Button(this).apply {
            text = "ALLOW SETUP"
            setTextColor(Color.parseColor("#ECFDF5"))
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpToPx(28), dpToPx(14), dpToPx(28), dpToPx(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#065F46"))
                cornerRadius = dpToPx(28).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#34D399"))
            }
            setOnClickListener { requestAllPermissionsOnce() }
        }

        bottomPanel.addView(statusText)
        bottomPanel.addView(setupButton)

        root.addView(orbView)
        root.addView(topHeader)
        root.addView(bottomPanel)
        setContentView(root)

        root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                tapCount++
                tapHandler.removeCallbacks(tapResetRunnable)
                tapHandler.postDelayed(tapResetRunnable, 400L)
                true
            } else {
                false
            }
        }

        setupSpeechRecognizer()
        if (hasAllRuntimePermissions()) {
            setupButton.visibility = View.GONE
            ensureBackgroundService()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ur", "PK")
            tts?.setSpeechRate(voiceSpeed)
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
        orbView.setListeningMode(true)
        statusText.text = "APNA NAAM BATAEIN"
        speak("Main Zimal AI hoon. Aapka naam kya hai?")
        tapHandler.postDelayed({ startVoiceListening() }, 1500L)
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
        statusText.text = "READY • ${finalName.uppercase()}"
        speak("Theek hai $finalName. Do baar tap karein aur bolein.")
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
                    speak("Ji $who, samne rasta khula lag raha hai, koi likhai nahi mili")
                } else {
                    speak("Ji $who, parchi par koi saaf likhai nazar nahi aayi")
                }
            }
            .addOnFailureListener {
                speak("Ji $who, tasveer padhne mein masla aaya")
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
                    connectTimeout = 7000
                    readTimeout = 10000
                    doOutput = true
                    setRequestProperty("xi-api-key", elevenApiKey)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "audio/mpeg")
                }

                val payload = JSONObject().apply {
                    put("text", message)
                    put("model_id", "eleven_multilingual_v2")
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
                    playbackParams = PlaybackParams().setSpeed(voiceSpeed)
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
        tts?.setSpeechRate(voiceSpeed)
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

    private fun handleTapSequence(count: Int) {
        val who = nameTag()
        when (count) {
            2 -> {
                isActiveMode = true
                orbView.setListeningMode(true)
                statusText.text = "ACTIVE • ${who.uppercase()}"
                vibrateAlert(longArrayOf(0L, 55L, 55L, 55L))
                speak("Ji $who")
                startVoiceListening()
            }
            3 -> {
                isActiveMode = false
                isAskingUserName = false
                orbView.setListeningMode(false)
                statusText.text = "OFF • ${who.uppercase()}"
                vibrateAlert(longArrayOf(0L, 130L))
                speak("Off $who")
                stopVoiceListening()
            }
            else -> {
                orbView.triggerPulseFlash()
                vibrateAlert(longArrayOf(0L, 70L, 45L, 70L))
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

    private fun ensureBackgroundService() {
        setupButton.visibility = View.GONE
        val serviceIntent = Intent(this, SunoBackgroundService::class.java)
        ContextCompat.startForegroundService(this, serviceIntent)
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
            speak("Ji $who, sadak aur rasta dekhne ke liye camera khol rahi hoon")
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
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 200L)
                    }
                }
                override fun onError(error: Int) {
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 400L)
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
                        tapHandler.postDelayed({ startVoiceListening() }, 200L)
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
