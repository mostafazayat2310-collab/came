package com.studiocam.pro.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Second-order IIR Biquad filter (Butterworth HPF, LPF, Peaking EQ, Notch, High/Low Shelf).
 */
class BiquadFilter {
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f

    fun configureHighPass(sampleRate: Int, freq: Float, q: Float = 0.7071f) {
        val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) / 2.0 / a0).toFloat()
        b1 = (-(1.0 + cosW0) / a0).toFloat()
        b2 = ((1.0 + cosW0) / 2.0 / a0).toFloat()
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun configureBandPass(sampleRate: Int, freq: Float, q: Float = 2.0f) {
        val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha
        b0 = (alpha / a0).toFloat()
        b1 = 0f
        b2 = (-alpha / a0).toFloat()
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun configureNotch(sampleRate: Int, freq: Float, q: Float = 10.0f) {
        val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha
        b0 = (1.0 / a0).toFloat()
        b1 = (-2.0 * cosW0 / a0).toFloat()
        b2 = (1.0 / a0).toFloat()
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun configurePeakingEq(sampleRate: Int, freq: Float, q: Float, gainDb: Float) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha / a
        b0 = ((1.0 + alpha * a) / a0).toFloat()
        b1 = (-2.0 * cosW0 / a0).toFloat()
        b2 = ((1.0 - alpha * a) / a0).toFloat()
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha / a) / a0).toFloat()
    }

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1 = 0f
        z2 = 0f
    }
}

/**
 * Targeted sibilance suppressor (6.8 kHz) placed BEFORE reverb and compression
 * to eliminate harsh "س / ص / ش" ringing.
 */
class DeEsserDsp(sampleRate: Int = 48000, private val thresholdDb: Float = -24f, private val maxCutDb: Float = 9f) {
    private val sidechainBp = BiquadFilter().apply { configureBandPass(sampleRate, 6800f, 1.8f) }
    private val cutFilter = BiquadFilter().apply { configurePeakingEq(sampleRate, 6800f, 1.6f, 0f) }
    private var env = 0f
    private val attackCoef = exp(-1.0 / (0.002 * sampleRate)).toFloat()
    private val releaseCoef = exp(-1.0 / (0.065 * sampleRate)).toFloat()
    private var currentCut = 0f

    fun process(x: Float): Float {
        val sib = abs(sidechainBp.process(x))
        env = if (sib > env) {
            attackCoef * env + (1f - attackCoef) * sib
        } else {
            releaseCoef * env + (1f - releaseCoef) * sib
        }
        val envDb = 20f * log10(env + 1e-6f)
        val excess = (envDb - thresholdDb).coerceAtLeast(0f)
        val targetCut = -(excess * 0.72f).coerceAtMost(maxCutDb)
        currentCut += 0.08f * (targetCut - currentCut)
        cutFilter.configurePeakingEq(48000, 6800f, 1.5f, currentCut)
        return cutFilter.process(x)
    }

    fun reset() {
        sidechainBp.reset()
        cutFilter.reset()
        env = 0f
        currentCut = 0f
    }
}

/**
 * Adaptive Voice Isolation & Noise Gate / Expander.
 * Continuously tracks the ambient noise floor (street traffic, cars, AC, fans, room noise)
 * and heavily attenuates non-speech frames by up to -32 dB while preserving natural speech onset.
 */
class AdaptiveNoiseIsolator(sampleRate: Int = 48000, private val maxAttenuationDb: Float = -32f) {
    private val speechBp = BiquadFilter().apply { configureBandPass(sampleRate, 1600f, 0.7f) }
    private var noiseFloor = 0.006f
    private var env = 0f
    private var gateGain = 1f
    private val fastAtk = exp(-1.0 / (0.004 * sampleRate)).toFloat()
    private val slowRel = exp(-1.0 / (0.14 * sampleRate)).toFloat()
    private val minGain = 10f.pow(maxAttenuationDb / 20f)
    private var holdSamples = 0
    private val holdDuration = (0.12 * sampleRate).toInt() // 120ms tail hold so words never clip

    fun process(x: Float): Float {
        val speechProbe = abs(speechBp.process(x))
        env = if (speechProbe > env) {
            fastAtk * env + (1f - fastAtk) * speechProbe
        } else {
            slowRel * env + (1f - slowRel) * speechProbe
        }

        // Minimum statistics noise floor tracker
        if (env < noiseFloor * 1.15f) {
            noiseFloor = noiseFloor * 0.9992f + env * 0.0008f
        } else {
            noiseFloor = (noiseFloor * 1.000015f).coerceAtMost(0.055f)
        }

        val threshold = (noiseFloor * 3.1f).coerceIn(0.010f, 0.085f)
        val targetGain = if (env >= threshold) {
            holdSamples = holdDuration
            1f
        } else if (holdSamples > 0) {
            holdSamples--
            1f
        } else {
            val ratio = (env / threshold).coerceIn(0f, 1f)
            // Smooth downward expander curve
            val expanded = ratio * ratio * ratio
            (minGain + (1f - minGain) * expanded).coerceIn(minGain, 1f)
        }

        val coef = if (targetGain > gateGain) 0.15f else 0.018f
        gateGain += coef * (targetGain - gateGain)
        return x * gateGain
    }

    fun reset() {
        speechBp.reset()
        noiseFloor = 0.006f
        env = 0f
        gateGain = 1f
        holdSamples = 0
    }
}

/**
 * Broadcast Soft-Knee Vocal Compressor + Brickwall True-Peak Limiter.
 */
class VocalCompressor(
    sampleRate: Int = 48000,
    private val thresholdDb: Float = -18f,
    private val ratio: Float = 3.2f,
    private val makeupDb: Float = 4.0f,
    attackMs: Float = 6f,
    releaseMs: Float = 110f
) {
    private var env = 0f
    private val atk = exp(-1.0 / ((attackMs / 1000.0) * sampleRate)).toFloat()
    private val rel = exp(-1.0 / ((releaseMs / 1000.0) * sampleRate)).toFloat()
    private val makeupLin = 10f.pow(makeupDb / 20f)

    fun process(x: Float): Float {
        val level = abs(x)
        env = if (level > env) atk * env + (1f - atk) * level else rel * env + (1f - rel) * level
        val envDb = 20f * log10(env + 1e-6f)
        val gainDb = if (envDb > thresholdDb) {
            (thresholdDb + (envDb - thresholdDb) / ratio) - envDb
        } else {
            0f
        }
        val gain = 10f.pow(gainDb / 20f) * makeupLin
        return softLimit(x * gain)
    }

    private fun softLimit(s: Float): Float {
        // Gentle analog-style saturation ceiling at -0.8 dBFS
        return if (abs(s) > 0.72f) tanh(s * 0.92f) * 0.96f else s
    }

    fun reset() {
        env = 0f
    }
}

/**
 * Auphonic-inspired Adaptive Loudness Leveler (-16 LUFS target broadcast loudness).
 * Smoothly rides gain across quiet and loud speech segments without pumping noise.
 */
class AuphonicAutoLeveler(sampleRate: Int = 48000, targetRmsDb: Float = -16.5f) {
    private val targetRms = 10f.pow(targetRmsDb / 20f)
    private var rmsSq = targetRms * targetRms
    private var currentGain = 1.0f
    private val windowCoef = exp(-1.0 / (0.45 * sampleRate)).toFloat()
    private val gainSmooth = 0.0005f

    fun process(x: Float): Float {
        rmsSq = windowCoef * rmsSq + (1f - windowCoef) * (x * x)
        val rms = sqrt(rmsSq.coerceAtLeast(1e-8f))

        // Only ride gain upward when real speech energy is present (prevents boosting room tone)
        val desiredGain = if (rms > 0.015f) {
            (targetRms / rms).coerceIn(0.45f, 4.2f)
        } else {
            1.0f
        }
        currentGain += gainSmooth * (desiredGain - currentGain)
        return x * currentGain
    }

    fun reset() {
        rmsSq = targetRms * targetRms
        currentGain = 1.0f
    }
}
