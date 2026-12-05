package com.sunoai.blindassistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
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
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var greenSphereView: GreenSphereView
    private lateinit var statusText: TextView
    private lateinit var setupButton: Button
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private var isActiveMode = false
    private var tapCount = 0
    private val tapHandler = Handler(Looper.getMainLooper())
    private val tapResetRunnable = Runnable {
        handleTapSequence(tapCount)
        tapCount = 0
    }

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
        ensureBackgroundAndSystemSetup()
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
            text = "SUNO AI"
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
            ensureBackgroundAndSystemSetup()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ur", "PK")
        }
    }

    private fun speak(message: String) {
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "suno_utt")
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
                speak("Active")
                startVoiceListening()
            }
            3 -> {
                isActiveMode = false
                greenSphereView.setListeningState(false)
                statusText.text = "OFF"
                vibrateAlert(longArrayOf(0L, 140L))
                speak("Off")
                stopVoiceListening()
            }
            else -> {
                greenSphereView.triggerAlertFlash("#7F1D1D")
                vibrateAlert(longArrayOf(0L, 80L, 50L, 80L, 50L, 80L))
                speak("Wrong tap")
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

    private fun ensureBackgroundAndSystemSetup() {
        setupButton.visibility = View.GONE
        val serviceIntent = Intent(this, SunoBackgroundService::class.java)
        ContextCompat.startForegroundService(this, serviceIntent)

        if (SunoAccessibilityService.instance == null) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
            }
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
                        tapHandler.postDelayed({ startVoiceListening() }, 250L)
                    }
                }
                override fun onError(error: Int) {
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 500L)
                    }
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val command = matches?.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
                    if (command.isNotEmpty() && isActiveMode) {
                        executeVoiceCommand(command)
                    }
                    if (isActiveMode) {
                        tapHandler.postDelayed({ startVoiceListening() }, 250L)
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

    private fun executeVoiceCommand(cmd: String) {
        val acc = SunoAccessibilityService.instance
        when {
            cmd.contains("neeche") || cmd.contains("down") || cmd.contains("scroll down") -> {
                acc?.scrollScreen(down = true)
                speak("Down")
            }
            cmd.contains("upar") || cmd.contains("up") || cmd.contains("scroll up") -> {
                acc?.scrollScreen(down = false)
                speak("Up")
            }
            cmd.contains("back") || cmd.contains("wapas") -> {
                acc?.goBack()
                speak("Back")
            }
            cmd.contains("home") -> {
                acc?.goHome()
                speak("Home")
            }
            cmd.contains("whatsapp") -> {
                val waIntent = packageManager.getLaunchIntentForPackage("com.whatsapp")
                if (waIntent != null) {
                    startActivity(waIntent)
                    speak("WhatsApp")
                }
            }
            cmd.contains("call") -> {
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))
                startActivity(dialIntent)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tapHandler.removeCallbacks(tapResetRunnable)
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
