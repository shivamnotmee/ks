package com.shivamnotmee.ks.voice

import android.content.Context
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin, zero-bloat Speaker Voiceprint Engine.
 * Extracts normalized pitch (F0), zero-crossing rate, and 6-band spectral energy features
 * from 16 kHz mono PCM frames to verify the enrolled owner's voice.
 */
object VoiceProfileEngine {

    private const val PREFS_NAME = "ks_voice_prefs"
    private const val KEY_PROFILE = "voiceprint_vec"
    private const val KEY_REQUIRE_MATCH = "require_voice_match"
    private const val SAMPLE_RATE = 16_000
    private val BAND_FREQS = floatArrayOf(180f, 340f, 650f, 1200f, 2200f, 3800f)

    fun isVoiceEnrolled(context: Context): Boolean = loadProfile(context) != null

    fun isRequireVoiceMatch(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REQUIRE_MATCH, false)

    fun setRequireVoiceMatch(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_REQUIRE_MATCH, enabled).apply()
    }

    fun clearProfile(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_PROFILE).putBoolean(KEY_REQUIRE_MATCH, false).apply()
    }

    fun saveProfile(context: Context, vector: FloatArray) {
        val raw = vector.joinToString(",")
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_PROFILE, raw).apply()
    }

    fun loadProfile(context: Context): FloatArray? {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PROFILE, null) ?: return null
        val parts = raw.split(",")
        if (parts.size != 8) return null
        return try {
            FloatArray(8) { parts[it].toFloat() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Extracts an 8-element speaker signature [normPitch, normZcr, band0..band5] from PCM samples.
     */
    fun extractFeatureVector(pcm: ShortArray, sampleRate: Int = SAMPLE_RATE): FloatArray? {
        if (pcm.size < 1024) return null
        // Skip leading/trailing silence by taking active frames
        val frameSize = 512
        val activeFrames = ArrayList<FloatArray>()
        var offset = 0
        while (offset + frameSize <= pcm.size) {
            var energy = 0.0
            for (i in 0 until frameSize) {
                val s = pcm[offset + i] / 32768.0
                energy += s * s
            }
            val rms = sqrt(energy / frameSize)
            if (rms > 0.015) {
                activeFrames.add(analyzeFrame(pcm, offset, frameSize, sampleRate))
            }
            offset += frameSize / 2
        }
        if (activeFrames.isEmpty()) return null

        val avg = FloatArray(8)
        for (f in activeFrames) {
            for (i in 0 until 8) avg[i] += f[i]
        }
        val n = activeFrames.size.toFloat()
        for (i in 0 until 8) avg[i] /= n
        return normalize(avg)
    }

    private fun analyzeFrame(pcm: ShortArray, offset: Int, len: Int, sampleRate: Int): FloatArray {
        val out = FloatArray(8)
        // 1) Zero-crossing rate
        var zcr = 0
        for (i in 1 until len) {
            val a = pcm[offset + i - 1]
            val b = pcm[offset + i]
            if ((a >= 0 && b < 0) || (a < 0 && b >= 0)) zcr++
        }
        out[1] = (zcr.toFloat() / len).coerceIn(0f, 1f)

        // 2) Pitch F0 estimate via autocorrelation over 75..360 Hz
        val minLag = (sampleRate / 360).coerceAtLeast(20)
        val maxLag = (sampleRate / 75).coerceAtMost(len / 2)
        var bestLag = minLag
        var bestCorr = -1.0
        for (lag in minLag..maxLag) {
            var num = 0.0
            var d1 = 0.0
            var d2 = 0.0
            for (i in 0 until (len - lag)) {
                val x = pcm[offset + i].toDouble()
                val y = pcm[offset + i + lag].toDouble()
                num += x * y
                d1 += x * x
                d2 += y * y
            }
            val denom = sqrt(d1 * d2)
            val corr = if (denom > 1.0) num / denom else 0.0
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        val f0 = if (bestCorr > 0.25) (sampleRate.toFloat() / bestLag) else 150f
        out[0] = ((f0 - 70f) / 300f).coerceIn(0f, 1f)

        // 3) 6 Goertzel frequency band energies
        for (bIdx in BAND_FREQS.indices) {
            val freq = BAND_FREQS[bIdx]
            val omega = 2.0 * PI * freq / sampleRate
            val coeff = 2.0 * cos(omega)
            var q0: Double
            var q1 = 0.0
            var q2 = 0.0
            for (i in 0 until len) {
                val sample = pcm[offset + i] / 32768.0
                q0 = coeff * q1 - q2 + sample
                q2 = q1
                q1 = q0
            }
            val mag = sqrt((q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(0.0))
            out[2 + bIdx] = (mag / len).toFloat()
        }
        return out
    }

    fun normalize(v: FloatArray): FloatArray {
        var norm = 0.0
        for (x in v) norm += x * x
        val mag = sqrt(norm).toFloat()
        if (mag <= 1e-6f) return v.copyOf()
        return FloatArray(v.size) { v[it] / mag }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt((na * nb).toDouble()).toFloat()
        return if (denom <= 1e-6f) 0f else (dot / denom).coerceIn(0f, 1f)
    }
}
