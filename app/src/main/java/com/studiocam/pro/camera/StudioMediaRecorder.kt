package com.studiocam.pro.camera

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hardware H.264 (video/avc) + AAC-LC (48 kHz, 192 kbps) MediaMuxer recorder.
 * Accepts GL-rendered frames on [inputSurface] and DSP-processed PCM audio on [encodeAudioPcm].
 */
class StudioMediaRecorder(
    private val context: Context,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val fps: Int,
    private val sampleRate: Int = 48000
) {
    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null

    var inputSurface: Surface? = null
        private set

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false

    private var outputFile: File? = null
    private val muxerLock = Object()
    private val videoBufferInfo = MediaCodec.BufferInfo()
    private val audioBufferInfo = MediaCodec.BufferInfo()
    private var audioStartPtsUs = -1L

    @Volatile var isRecording = false
        private set

    fun start(): Boolean {
        return try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(context.cacheDir, "StudioCam_$stamp.mp4")
            outputFile = file

            // Video encoder (H.264)
            val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val vEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            vEnc.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = vEnc.createInputSurface()
            vEnc.start()
            videoEncoder = vEnc

            // Audio encoder (AAC-LC 48kHz 192kbps)
            val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aEnc.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEnc.start()
            audioEncoder = aEnc

            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            audioStartPtsUs = -1L
            isRecording = true
            true
        } catch (e: Exception) {
            e.printStackTrace()
            releaseResources()
            false
        }
    }

    fun drainVideoEncoder(endOfStream: Boolean = false) {
        val enc = videoEncoder ?: return
        if (endOfStream) {
            runCatching { enc.signalEndOfInputStream() }
        }
        synchronized(muxerLock) {
            while (true) {
                val outIndex = enc.dequeueOutputBuffer(videoBufferInfo, if (endOfStream) 10_000 else 0)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            videoTrackIndex = muxer?.addTrack(enc.outputFormat) ?: -1
                            tryStartMuxer()
                        }
                    }
                    outIndex >= 0 -> {
                        val encoded = enc.getOutputBuffer(outIndex)
                        if (encoded != null && videoBufferInfo.size > 0 && muxerStarted &&
                            (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            encoded.position(videoBufferInfo.offset)
                            encoded.limit(videoBufferInfo.offset + videoBufferInfo.size)
                            muxer?.writeSampleData(videoTrackIndex, encoded, videoBufferInfo)
                        }
                        enc.releaseOutputBuffer(outIndex, false)
                        if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }
        }
    }

    fun encodeAudioPcm(samples: ShortArray, count: Int, ptsUs: Long) {
        if (!isRecording) return
        val enc = audioEncoder ?: return
        if (audioStartPtsUs < 0) audioStartPtsUs = ptsUs
        val relPtsUs = (ptsUs - audioStartPtsUs).coerceAtLeast(0L)

        try {
            val inIdx = enc.dequeueInputBuffer(5_000)
            if (inIdx >= 0) {
                val buf: ByteBuffer = enc.getInputBuffer(inIdx) ?: return
                buf.clear()
                val byteCount = count * 2
                for (i in 0 until count) {
                    val s = samples[i].toInt()
                    buf.put((s and 0xFF).toByte())
                    buf.put(((s shr 8) and 0xFF).toByte())
                }
                enc.queueInputBuffer(inIdx, 0, byteCount, relPtsUs, 0)
            }
            drainAudioEncoder()
        } catch (_: Exception) {
        }
    }

    private fun drainAudioEncoder() {
        val enc = audioEncoder ?: return
        synchronized(muxerLock) {
            while (true) {
                val outIndex = enc.dequeueOutputBuffer(audioBufferInfo, 0)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            audioTrackIndex = muxer?.addTrack(enc.outputFormat) ?: -1
                            tryStartMuxer()
                        }
                    }
                    outIndex >= 0 -> {
                        val encoded = enc.getOutputBuffer(outIndex)
                        if (encoded != null && audioBufferInfo.size > 0 && muxerStarted &&
                            (audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            encoded.position(audioBufferInfo.offset)
                            encoded.limit(audioBufferInfo.offset + audioBufferInfo.size)
                            muxer?.writeSampleData(audioTrackIndex, encoded, audioBufferInfo)
                        }
                        enc.releaseOutputBuffer(outIndex, false)
                    }
                }
            }
        }
    }

    private fun tryStartMuxer() {
        if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
            muxer?.start()
            muxerStarted = true
        }
    }

    /** Stops recording, finalizes MP4, and saves to Movies/StudioCamPro in Gallery. Returns Uri or null. */
    fun stopAndSave(): Uri? {
        if (!isRecording) return null
        isRecording = false

        runCatching { drainVideoEncoder(endOfStream = true) }
        runCatching { drainAudioEncoder() }

        val srcFile = outputFile
        releaseResources()

        if (srcFile == null || !srcFile.exists() || srcFile.length() < 1024L) {
            srcFile?.delete()
            return null
        }

        return saveToGallery(srcFile).also {
            srcFile.delete()
        }
    }

    private fun saveToGallery(file: File): Uri? {
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/StudioCamPro")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun releaseResources() {
        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        runCatching { inputSurface?.release() }
        runCatching {
            if (muxerStarted) muxer?.stop()
            muxer?.release()
        }
        videoEncoder = null
        audioEncoder = null
        inputSurface = null
        muxer = null
        muxerStarted = false
    }
}
