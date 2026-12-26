package com.studiocam.pro.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * Jon Dattorro (1997) Figure-8 Modulated Plate Reverb.
 * Tuned specifically for warm, lush, zero-ringing Quran recitation & Nasheed vocals.
 * Fixed studio preset: wetMix = 0.39f, decay = 0.65f, bandwidth = 0.52f, damping = 0.44f
 */
class DattorroPlateReverb(
    sampleRate: Int = 48000,
    private val wetMix: Float = 0.39f,
    private val decay: Float = 0.65f,
    private val bandwidth: Float = 0.52f,
    private val damping: Float = 0.44f,
    preDelayMs: Float = 28f
) {
    private val scale = sampleRate / 29761.0

    private fun scaled(len: Int): Int = (len * scale).toInt().coerceAtLeast(16)

    // Pre-delay line for crisp articulation before reverb tail blooms
    private val preDelaySize = ((preDelayMs / 1000.0) * sampleRate).toInt().coerceAtLeast(64)
    private val preDelayBuf = FloatArray(preDelaySize)
    private var preDelayIdx = 0

    // Input low-pass bandwidth filter
    private var inputLp = 0f

    // Input diffusion (4 cascaded allpass filters)
    private val inAp1 = AllPass(scaled(142), 0.75f)
    private val inAp2 = AllPass(scaled(107), 0.75f)
    private val inAp3 = AllPass(scaled(379), 0.625f)
    private val inAp4 = AllPass(scaled(277), 0.625f)

    // Figure-8 tank A & B
    private val tankModApA = ModAllPass(scaled(672), 0.70f, scaled(16), 0.10f / sampleRate)
    private val tankDelayA1 = DelayLine(scaled(4453))
    private var tankLpA = 0f
    private val tankApA2 = AllPass(scaled(1800), 0.50f)
    private val tankDelayA2 = DelayLine(scaled(3720))

    private val tankModApB = ModAllPass(scaled(908), 0.70f, scaled(16), 0.08f / sampleRate)
    private val tankDelayB1 = DelayLine(scaled(4217))
    private var tankLpB = 0f
    private val tankApB2 = AllPass(scaled(2656), 0.50f)
    private val tankDelayB2 = DelayLine(scaled(3163))

    private var prevTankOutA = 0f
    private var prevTankOutB = 0f

    fun processSample(input: Float): Float {
        // Pre-delay
        val delayed = preDelayBuf[preDelayIdx]
        preDelayBuf[preDelayIdx] = input
        preDelayIdx = (preDelayIdx + 1) % preDelaySize

        // Input bandwidth smoothing (prevents harsh metallic high-end buildup)
        inputLp += bandwidth * (delayed - inputLp)

        // Input diffusion
        var diffused = inAp1.process(inputLp)
        diffused = inAp2.process(diffused)
        diffused = inAp3.process(diffused)
        diffused = inAp4.process(diffused)

        // Tank branch A (fed by diffused input + decayed output of branch B)
        var a = diffused + decay * prevTankOutB
        a = tankModApA.process(a)
        a = tankDelayA1.process(a)
        tankLpA = (1f - damping) * a + damping * tankLpA
        a = tankApA2.process(tankLpA * decay)
        prevTankOutA = tankDelayA2.process(a)

        // Tank branch B (fed by diffused input + decayed output of branch A)
        var b = diffused + decay * prevTankOutA
        b = tankModApB.process(b)
        b = tankDelayB1.process(b)
        tankLpB = (1f - damping) * b + damping * tankLpB
        b = tankApB2.process(tankLpB * decay)
        prevTankOutB = tankDelayB2.process(b)

        // Balanced stereo-summed tap output for smooth mono vocal tail
        val wet = (prevTankOutA + prevTankOutB + tankDelayA1.tap(scaled(266)) + tankDelayB1.tap(scaled(353))) * 0.34f
        val dry = 1f - (wetMix * 0.42f)
        return input * dry + wet * wetMix
    }

    fun reset() {
        preDelayBuf.fill(0f)
        preDelayIdx = 0
        inputLp = 0f
        tankLpA = 0f
        tankLpB = 0f
        prevTankOutA = 0f
        prevTankOutB = 0f
        inAp1.clear(); inAp2.clear(); inAp3.clear(); inAp4.clear()
        tankModApA.clear(); tankModApB.clear()
        tankDelayA1.clear(); tankDelayA2.clear()
        tankDelayB1.clear(); tankDelayB2.clear()
        tankApA2.clear(); tankApB2.clear()
    }

    private class DelayLine(val size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun process(input: Float): Float {
            val out = buf[idx]
            buf[idx] = input
            idx = (idx + 1) % size
            return out
        }

        fun tap(offset: Int): Float {
            var pos = idx - offset
            while (pos < 0) pos += size
            return buf[pos % size]
        }

        fun clear() {
            buf.fill(0f)
            idx = 0
        }
    }

    private class AllPass(val size: Int, private val g: Float) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun process(input: Float): Float {
            val delayed = buf[idx]
            val v = input - g * delayed
            buf[idx] = v
            idx = (idx + 1) % size
            return delayed + g * v
        }

        fun clear() {
            buf.fill(0f)
            idx = 0
        }
    }

    private class ModAllPass(
        private val baseSize: Int,
        private val g: Float,
        private val modDepth: Int,
        private val phaseInc: Double
    ) {
        private val maxSize = baseSize + modDepth * 2 + 8
        private val buf = FloatArray(maxSize)
        private var writeIdx = 0
        private var phase = 0.0

        fun process(input: Float): Float {
            val mod = sin(phase * 2.0 * PI) * modDepth
            phase += phaseInc
            if (phase >= 1.0) phase -= 1.0

            val readOffset = baseSize + mod
            var readPos = writeIdx - readOffset
            while (readPos < 0.0) readPos += maxSize
            val i0 = readPos.toInt() % maxSize
            val i1 = (i0 + 1) % maxSize
            val frac = (readPos - readPos.toInt()).toFloat()
            val delayed = buf[i0] * (1f - frac) + buf[i1] * frac

            val v = input - g * delayed
            buf[writeIdx] = v
            writeIdx = (writeIdx + 1) % maxSize
            return delayed + g * v
        }

        fun clear() {
            buf.fill(0f)
            writeIdx = 0
            phase = 0.0
        }
    }
}
