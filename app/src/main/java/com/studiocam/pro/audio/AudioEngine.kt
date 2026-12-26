package com.studiocam.pro.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.studiocam.pro.model.MicMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Low-latency 48 kHz mono AudioEngine powering:
 *  - PODCAST_ISOLATION: Hardware NS/AEC + 80Hz HPF + -32dB Adaptive Noise Gate + Clarity EQ + De-Esser + Broadcast Compressor
 *  - AUPHONIC_PRO: 50/60Hz Hum Notch + Adaptive Noise Gate + Auphonic -16 LUFS Leveler + Warmth/Air EQ + Limiter
 *  - QURAN_REVERB: Clean raw MIC + De-Esser BEFORE reverb + Dattorro Figure-8 Plate Reverb + Warm EQ + Compressor (makeup 6.8dB)
 */
class AudioEngine(
    private val sampleRate: Int = 48000,
    private val onAudioLevel: (Float) -> Unit,
    private val onPcmFrame: (ShortArray, Int, Long) -> Unit
) {
    @Volatile var micMode: MicMode = MicMode.PODCAST_ISOLATION
    @Volatile var micGainDb: Int = 0

    @Volatile private var running = false
    private var thread: Thread? = null

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var autoGain: AutomaticGainControl? = null

    // Shared / per-mode DSP modules
    private val hpf80 = BiquadFilter().apply { configureHighPass(sampleRate, 80f, 0.707f) }
    private val humNotch50 = BiquadFilter().apply { configureNotch(sampleRate, 50f, 12f) }
    private val humNotch60 = BiquadFilter().apply { configureNotch(sampleRate, 60f, 12f) }
    private val mudCut = BiquadFilter().apply { configurePeakingEq(sampleRate, 280f, 1.4f, -2.2f) }
    private val clarityEq = BiquadFilter().apply { configurePeakingEq(sampleRate, 3200f, 1.2f, 2.6f) }
    private val warmthEq = BiquadFilter().apply { configurePeakingEq(sampleRate, 145f, 1.0f, 1.8f) }
    private val airEq = BiquadFilter().apply { configurePeakingEq(sampleRate, 4600f, 1.1f, 2.0f) }

    private val isolator = AdaptiveNoiseIsolator(sampleRate, maxAttenuationDb = -32f)
    private val gentleIsolator = AdaptiveNoiseIsolator(sampleRate, maxAttenuationDb = -20f)
    private val auphonicLeveler = AuphonicAutoLeveler(sampleRate, targetRmsDb = -16.5f)
    private val deEsser = DeEsserDsp(sampleRate, thresholdDb = -23f, maxCutDb = 9f)

    private val podcastComp = VocalCompressor(sampleRate, thresholdDb = -18f, ratio = 3.6f, makeupDb = 4.2f)
    private val quranComp = VocalCompressor(sampleRate, thresholdDb = -20f, ratio = 2.6f, makeupDb = 6.8f)
    private val auphonicComp = VocalCompressor(sampleRate, thresholdDb = -15f, ratio = 3.0f, makeupDb = 3.0f)

    private val quranReverb = DattorroPlateReverb(
        sampleRate = sampleRate,
        wetMix = 0.46f,
        decay = 0.72f,
        bandwidth = 0.52f,
        damping = 0.38f,
        preDelayMs = 28f
    )

    private var activeSourceMode: MicMode? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "StudioAudioEngine").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        running = false
        thread?.join(600)
        thread = null
        releaseRecorder()
    }

    fun restartForModeChange(newMode: MicMode) {
        micMode = newMode
        resetDsp()
    }

    private fun resetDsp() {
        hpf80.reset(); humNotch50.reset(); humNotch60.reset()
        mudCut.reset(); clarityEq.reset(); warmthEq.reset(); airEq.reset()
        isolator.reset(); gentleIsolator.reset()
        auphonicLeveler.reset(); deEsser.reset()
        podcastComp.reset(); quranComp.reset(); auphonicComp.reset()
        quranReverb.reset()
    }

    @SuppressLint("MissingPermission")
    private fun initRecorder(mode: MicMode): Boolean {
        releaseRecorder()
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
        if (minBuf <= 0) return false

        // Use VOICE_COMMUNICATION for aggressive hardware noise suppression in Podcast/Isolation mode;
        // use raw MIC for Quran/Nasheed so Android hardware never cuts sustained recitation notes!
        val source = when (mode) {
            MicMode.PODCAST_ISOLATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            MicMode.AUPHONIC_PRO -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            MicMode.QURAN_REVERB -> MediaRecorder.AudioSource.MIC
        }

        val rec = AudioRecord(source, sampleRate, channelConfig, encoding, minBuf * 3)
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        // Enable Android hardware DSP effects only for isolation mode
        if (mode == MicMode.PODCAST_ISOLATION) {
            val session = rec.audioSessionId
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(session)?.apply { enabled = true }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(session)?.apply { enabled = true }
            }
            if (AutomaticGainControl.isAvailable()) {
                autoGain = AutomaticGainControl.create(session)?.apply { enabled = true }
            }
        }

        rec.startRecording()
        audioRecord = rec
        activeSourceMode = mode
        return true
    }

    private fun releaseRecorder() {
        runCatching { noiseSuppressor?.release() }
        runCatching { echoCanceler?.release() }
        runCatching { autoGain?.release() }
        noiseSuppressor = null
        echoCanceler = null
        autoGain = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        activeSourceMode = null
    }

    private fun loop() {
        val frameSize = 1024
        val inBuf = ShortArray(frameSize)
        val outBuf = ShortArray(frameSize)
        var lastLevelEmit = 0L

        while (running) {
            val targetMode = micMode
            if (audioRecord == null || activeSourceMode != targetMode) {
                if (!initRecorder(targetMode)) {
                    Thread.sleep(50)
                    continue
                }
            }

            val rec = audioRecord ?: continue
            val read = rec.read(inBuf, 0, frameSize)
            if (read <= 0) continue

            val gainLin = 10f.pow(micGainDb / 20f)
            var sumSq = 0.0
            var peak = 0f

            for (i in 0 until read) {
                val raw = (inBuf[i] / 32768f) * gainLin
                val processed = when (targetMode) {
                    MicMode.PODCAST_ISOLATION -> {
                        var s = hpf80.process(raw)
                        s = isolator.process(s)
                        s = mudCut.process(s)
                        s = clarityEq.process(s)
                        s = deEsser.process(s)
                        podcastComp.process(s)
                    }
                    MicMode.AUPHONIC_PRO -> {
                        var s = hpf80.process(raw)
                        s = humNotch50.process(s)
                        s = humNotch60.process(s)
                        s = gentleIsolator.process(s)
                        s = auphonicLeveler.process(s)
                        s = warmthEq.process(s)
                        s = airEq.process(s)
                        s = deEsser.process(s)
                        auphonicComp.process(s)
                    }
                    MicMode.QURAN_REVERB -> {
                        // De-Esser placed BEFORE reverb & compression to prevent metallic ringing
                        var s = hpf80.process(raw)
                        s = warmthEq.process(s)
                        s = deEsser.process(s)
                        s = quranReverb.processSample(s)
                        quranComp.process(s)
                    }
                }.coerceIn(-0.99f, 0.99f)

                val absS = abs(processed)
                if (absS > peak) peak = absS
                sumSq += processed * processed
                outBuf[i] = (processed * 32767f).toInt().toShort()
            }

            val ptsUs = System.nanoTime() / 1000L
            onPcmFrame(outBuf, read, ptsUs)

            val now = System.currentTimeMillis()
            if (now - lastLevelEmit > 45L) {
                lastLevelEmit = now
                val rms = sqrt(sumSq / read).toFloat()
                val meter = (rms * 3.8f + peak * 0.25f).coerceIn(0f, 1f)
                onAudioLevel(meter)
            }
        }
        releaseRecorder()
    }
}
