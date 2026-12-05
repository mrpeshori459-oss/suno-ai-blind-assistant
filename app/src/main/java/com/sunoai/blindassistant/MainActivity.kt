package com.sunoai.blindassistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import org.json.JSONObject

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val elevenApiKey = "Sk_358b381303945fcdd78756533eb5559da6501f4c9f3931e0"
    private val femaleVoiceId = "Qdco8xGXiMJZ4OMhnmh8"
    private val voiceSpeed = 1.15f

    private lateinit var greenSphereView: GreenSphereView
    private lateinit var statusText: TextView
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

    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val who = nameTag()
        if (cameraPurpose == "parchi") {
            speak("Ji $who, parchi ka photo capture ho gaya")
        } else {
            speak("Ji $who, rasta aur samne ka view capture ho gaya")
        }
        if (isActiveMode) {
            tapHandler.postDelayed({ startVoiceListening() }, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#040806"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        greenSphereView = GreenSphereView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dpToPx(240),
                dpToPx(240),
                Gravity.CENTER
            )
        }

        val controlsLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(24), dpToPx(36), dpToPx(24), dpToPx(36))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        statusText = TextView(this).apply {
            text = "ZIMAL AI"
            setTextColor(Color.parseColor("#86EFAC"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dpToPx(14))
        }

        setupButton = Button(this).apply {
            text = "ALLOW SETUP"
            setBackgroundColor(Color.parseColor("#14532D"))
            setTextColor(Color.parseColor("#DCFCE7"))
            setOnClickListener { requestAllPermissionsOnce() }
        }

        controlsLayout.addView(statusText)
        controlsLayout.addView(setupButton)

        root.addView(greenSphereView)
        root.addView(controlsLayout)
        setContentView(root)

        root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                tapCount++
                tapHandler.removeCallbacks(tapResetRunnable)
                tapHandler.postDelayed(tapResetRunnable, 420L)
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
        greenSphereView.setListeningState(true)
        statusText.text = "NAAM BATAEIN"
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
        speak("Theek hai $finalName. Do baar tap karein aur bolein.")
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
        when (count) {
            2 -> {
                isActiveMode = true
                greenSphereView.setListeningState(true)
                statusText.text = "ACTIVE"
                vibrateAlert(longArrayOf(0L, 60L, 60L, 60L))
                speak("Ji ${nameTag()}")
                startVoiceListening()
            }
            3 -> {
                isActiveMode = false
                isAskingUserName = false
                greenSphereView.setListeningState(false)
                statusText.text = "OFF"
                vibrateAlert(longArrayOf(0L, 140L))
                speak("Off ${nameTag()}")
                stopVoiceListening()
            }
            else -> {
                greenSphereView.triggerAlertFlash("#7F1D1D")
                vibrateAlert(longArrayOf(0L, 80L, 50L, 80L, 50L, 80L))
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
                override fun onRmsChanged(rmsdB: Float) {}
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
        mediaPlayer?.release()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
