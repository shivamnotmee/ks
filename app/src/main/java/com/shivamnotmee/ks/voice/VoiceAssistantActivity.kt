package com.shivamnotmee.ks.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.databinding.ActivityVoiceAssistantBinding
import com.shivamnotmee.ks.launcher.LauncherAppEntry
import com.shivamnotmee.ks.launcher.LauncherAppRepository
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class VoiceAssistantActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var binding: ActivityVoiceAssistantBinding
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private var installedApps: List<LauncherAppEntry> = emptyList()
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isListening = false
    private var pendingMode = 0 // 0=none, 1=command, 2=enroll, 3=verify

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVoiceAssistantBinding.inflate(layoutInflater)
        setContentView(binding.root)
        KsTheme.applySafeSystemBarPadding(binding.voiceContent, extraTopDp = 8f, extraBottomDp = 16f)

        tts = TextToSpeech(this, this)
        bgExecutor.execute {
            installedApps = LauncherAppRepository.loadAllApps(applicationContext)
        }

        binding.btnBackVoice.setOnClickListener { finish() }
        binding.btnVoiceOrb.setOnClickListener {
            pendingMode = 1
            ensureMicAndRun()
        }
        binding.btnEnrollVoice.setOnClickListener {
            pendingMode = 2
            ensureMicAndRun()
        }
        binding.btnVerifyVoice.setOnClickListener {
            pendingMode = 3
            ensureMicAndRun()
        }
        binding.btnRunTypedCommand.setOnClickListener {
            val txt = binding.etVoiceCommand.text?.toString().orEmpty().trim()
            if (txt.isNotEmpty()) {
                executeCommandText(txt)
            }
        }
        binding.etVoiceCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                val txt = binding.etVoiceCommand.text?.toString().orEmpty().trim()
                if (txt.isNotEmpty()) executeCommandText(txt)
                true
            } else {
                false
            }
        }

        binding.swRequireVoiceMatch.isChecked = VoiceProfileEngine.isRequireVoiceMatch(this)
        binding.swRequireVoiceMatch.setOnCheckedChangeListener { _, checked ->
            if (checked && !VoiceProfileEngine.isVoiceEnrolled(this)) {
                binding.swRequireVoiceMatch.isChecked = false
                Toast.makeText(this, "Enroll your voice first (3s sample).", Toast.LENGTH_SHORT).show()
            } else {
                VoiceProfileEngine.setRequireVoiceMatch(this, checked)
            }
        }

        buildQuickChips()
        applyTheme()
        refreshProfileStatus()
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        refreshProfileStatus()
    }

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            ttsReady = true
        }
    }

    private fun ensureMicAndRun() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 202)
            return
        }
        when (pendingMode) {
            1 -> startVoiceCommandFlow()
            2 -> recordSpeakerSample(isEnroll = true)
            3 -> recordSpeakerSample(isEnroll = false)
        }
        pendingMode = 0
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 202 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            ensureMicAndRun()
        } else if (requestCode == 202) {
            Toast.makeText(this, "Microphone permission needed for KS Voice.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startVoiceCommandFlow() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            binding.tvVoiceTranscript.text = "System speech service unavailable — use typed box below."
            return
        }
        if (VoiceProfileEngine.isRequireVoiceMatch(this) && VoiceProfileEngine.isVoiceEnrolled(this)) {
            // Capture short 1.6s PCM sample for speaker match before speech recognizer
            binding.tvVoiceTranscript.text = "Verifying your voice…"
            LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.10f)
            capturePcmSample(durationMs = 1500) { pcm ->
                val enrolled = VoiceProfileEngine.loadProfile(this)
                val live = pcm?.let { VoiceProfileEngine.extractFeatureVector(it) }
                val sim = if (enrolled != null && live != null) {
                    VoiceProfileEngine.cosineSimilarity(enrolled, live)
                } else 0f
                val pct = (sim * 100f).roundToInt()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.0f)
                    if (sim >= 0.78f) {
                        binding.tvVoiceResult.text = "Voice recognized ($pct% match) — listening…"
                        beginSpeechRecognizer()
                    } else {
                        binding.tvVoiceTranscript.text = "Voice not matched ($pct%)"
                        binding.tvVoiceResult.text = "Speak closer or disable 'Require My Voice Match' in noisy rooms."
                        speak("Voice not recognized.")
                    }
                }
            }
        } else {
            beginSpeechRecognizer()
        }
    }

    private fun beginSpeechRecognizer() {
        if (isListening) return
        speechRecognizer?.destroy()
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = sr
        isListening = true
        LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.12f)
        binding.tvVoiceTranscript.text = "Listening…"

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening = false
                LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.0f)
            }
            override fun onError(error: Int) {
                isListening = false
                LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.0f)
                binding.tvVoiceTranscript.text = "Didn't catch that — tap mic to retry"
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                LiquidGlassHelper.springScale(binding.btnVoiceOrb, 1.0f)
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!heard.isNullOrBlank()) {
                    executeCommandText(heard)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!p.isNullOrBlank()) binding.tvVoiceTranscript.text = "\"$p\""
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        sr.startListening(intent)
    }

    private fun recordSpeakerSample(isEnroll: Boolean) {
        binding.btnEnrollVoice.isEnabled = false
        binding.btnVerifyVoice.isEnabled = false
        binding.tvProfileStatus.text = if (isEnroll) {
            "Speak naturally for 3 seconds (e.g. 'Hey KS, open my phone')…"
        } else {
            "Speak for 2 seconds to test voice recognition…"
        }
        capturePcmSample(durationMs = if (isEnroll) 2800 else 1800) { pcm ->
            val vec = pcm?.let { VoiceProfileEngine.extractFeatureVector(it) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnEnrollVoice.isEnabled = true
                binding.btnVerifyVoice.isEnabled = true
                if (vec == null) {
                    binding.tvProfileStatus.text = "Audio too quiet — please speak louder and try again."
                    return@runOnUiThread
                }
                if (isEnroll) {
                    VoiceProfileEngine.saveProfile(this, vec)
                    refreshProfileStatus()
                    speak("Your voice profile is saved.")
                } else {
                    val saved = VoiceProfileEngine.loadProfile(this)
                    if (saved == null) {
                        binding.tvProfileStatus.text = "Enroll your voice first."
                    } else {
                        val pct = (VoiceProfileEngine.cosineSimilarity(saved, vec) * 100f).roundToInt()
                        val verdict = if (pct >= 78) "Recognized as You" else "Low match"
                        binding.tvProfileStatus.text = "$verdict ($pct% similarity)"
                    }
                }
            }
        }
    }

    private fun capturePcmSample(durationMs: Int, onDone: (ShortArray?) -> Unit) {
        if (bgExecutor.isShutdown) {
            onDone(null)
            return
        }
        bgExecutor.execute {
            val sr = 16_000
            val totalSamples = (sr * durationMs) / 1000
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            var recorder: AudioRecord? = null
            val out = ShortArray(totalSamples)
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, 4096)
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    onDone(null)
                    return@execute
                }
                recorder.startRecording()
                var readTotal = 0
                while (readTotal < totalSamples && !isFinishing && !isDestroyed) {
                    val n = recorder.read(out, readTotal, minOf(1024, totalSamples - readTotal))
                    if (n <= 0) break
                    readTotal += n
                }
                recorder.stop()
                onDone(if (readTotal >= 1024) out.copyOf(readTotal) else null)
            } catch (_: SecurityException) {
                onDone(null)
            } catch (_: Exception) {
                onDone(null)
            } finally {
                try {
                    recorder?.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun executeCommandText(raw: String) {
        binding.tvVoiceTranscript.text = "\"$raw\""
        val reply = VoiceCommandRouter.execute(this, raw, installedApps)
        binding.tvVoiceResult.text = reply
        speak(reply)
    }

    private fun speak(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ks_voice_reply")
        }
    }

    private fun buildQuickChips() {
        val cmds = listOf(
            "Battery and RAM status",
            "Clean cache",
            "Torch on",
            "Torch off",
            "Theme creamy",
            "Icons clear",
            "Open PDF",
            "Lock screen"
        )
        val palette = KsTheme.getPalette(this)
        val d = resources.displayMetrics.density
        binding.quickChipsContainer.removeAllViews()
        for (pair in cmds.chunked(2)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * d).toInt() }
            }
            for ((idx, cmd) in pair.withIndex()) {
                val chip = TextView(this).apply {
                    text = cmd
                    gravity = android.view.Gravity.CENTER
                    textSize = 12f
                    paint.isFakeBoldText = true
                    setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                    KsTheme.stylePill(this, palette)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx == 0 && pair.size > 1) marginEnd = (6 * d).toInt()
                    }
                    setOnClickListener { executeCommandText(cmd) }
                }
                row.addView(chip)
            }
            binding.quickChipsContainer.addView(row)
        }
    }

    private fun refreshProfileStatus() {
        val enrolled = VoiceProfileEngine.isVoiceEnrolled(this)
        binding.tvProfileStatus.text = if (enrolled) {
            "Personal voiceprint enrolled. KS recognizes your voice!"
        } else {
            "Voiceprint not enrolled yet. Record 3 seconds so KS recognizes your voice."
        }
    }

    private fun applyTheme() {
        val palette = KsTheme.getPalette(this)
        KsTheme.applyWindowChrome(this, palette, solidBackground = true)
        binding.voiceRoot.setBackgroundColor(palette.backgroundColor)
        KsTheme.stylePill(binding.btnBackVoice, palette)
        binding.btnBackVoice.setTextColor(palette.accentColor)
        binding.tvVoiceTitle.setTextColor(palette.textPrimary)
        binding.tvVoiceSub.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.cardVoiceOrb, palette, 24f)
        KsTheme.stylePill(binding.btnVoiceOrb, palette, fillColor = palette.accentColor, strokeColor = palette.accentColor)
        binding.tvVoiceTranscript.setTextColor(palette.textPrimary)
        binding.tvVoiceResult.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.cardTypeCommand, palette, 18f)
        binding.etVoiceCommand.setTextColor(palette.textPrimary)
        binding.etVoiceCommand.setHintTextColor(palette.textSecondary)
        KsTheme.stylePill(binding.btnRunTypedCommand, palette)
        binding.btnRunTypedCommand.setTextColor(palette.accentColor)

        KsTheme.styleGlassCard(binding.cardVoiceProfile, palette, 22f)
        binding.tvProfileHeader.setTextColor(palette.textPrimary)
        binding.tvProfileStatus.setTextColor(palette.textSecondary)
        KsTheme.stylePill(binding.btnEnrollVoice, palette)
        binding.btnEnrollVoice.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnVerifyVoice, palette)
        binding.btnVerifyVoice.setTextColor(palette.positiveColor)
        KsTheme.styleSwitch(binding.swRequireVoiceMatch, palette)

        KsTheme.styleGlassCard(binding.cardQuickVoiceChips, palette, 22f)
        binding.tvQuickChipsHeader.setTextColor(palette.textPrimary)
        buildQuickChips()
    }
}
