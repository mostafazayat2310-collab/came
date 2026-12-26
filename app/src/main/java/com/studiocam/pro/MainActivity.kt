package com.studiocam.pro

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.studiocam.pro.audio.AudioEngine
import com.studiocam.pro.audio.LiveCaptionRecognizer
import com.studiocam.pro.camera.CameraGlPipeline
import com.studiocam.pro.camera.PortraitSegmenter
import com.studiocam.pro.camera.StudioMediaRecorder
import com.studiocam.pro.model.CameraMode
import com.studiocam.pro.model.StudioUiState
import com.studiocam.pro.model.VideoResolution
import com.studiocam.pro.ui.StudioCameraScreen
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private var uiState by mutableStateOf(StudioUiState())
    private var hasPermissions by mutableStateOf(false)

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()

    private lateinit var glPipeline: CameraGlPipeline
    private lateinit var audioEngine: AudioEngine
    private lateinit var portraitSegmenter: PortraitSegmenter
    private lateinit var captionRecognizer: LiveCaptionRecognizer

    @Volatile private var activeRecorder: StudioMediaRecorder? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermissions = result[Manifest.permission.CAMERA] == true &&
            result[Manifest.permission.RECORD_AUDIO] == true
        if (hasPermissions) {
            audioEngine.start()
            bindCameraIfReady()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        portraitSegmenter = PortraitSegmenter()
        captionRecognizer = LiveCaptionRecognizer(this) { text ->
            updateState { it.copy(liveCaptionText = text) }
        }

        audioEngine = AudioEngine(
            sampleRate = 48000,
            onAudioLevel = { level ->
                runOnUiThread {
                    uiState = uiState.copy(audioLevel = level)
                }
            },
            onPcmFrame = { pcm, count, ptsUs ->
                val rec = activeRecorder
                if (rec != null && rec.isRecording && !uiState.isPaused) {
                    rec.encodeAudioPcm(pcm, count, ptsUs)
                }
            }
        )

        glPipeline = CameraGlPipeline(
            onCameraSurfaceReady = { st ->
                cameraSurfaceTexture = st
                runOnUiThread { bindCameraIfReady() }
            }
        )
        glPipeline.segmenter = portraitSegmenter
        glPipeline.uiState = uiState

        hasPermissions = checkRequiredPermissions()
        if (hasPermissions) {
            audioEngine.start()
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }

        setContent {
            MaterialTheme {
                // Recording timer tick
                LaunchedEffect(uiState.isRecording, uiState.isPaused) {
                    while (uiState.isRecording) {
                        delay(1000L)
                        if (!uiState.isPaused) {
                            updateState { it.copy(recordingSeconds = it.recordingSeconds + 1L) }
                        }
                    }
                }

                // Auto-clear status toast
                LaunchedEffect(uiState.statusBanner) {
                    if (uiState.statusBanner != null) {
                        delay(2600L)
                        updateState { it.copy(statusBanner = null) }
                    }
                }

                if (!hasPermissions) {
                    PermissionPromptScreen {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                        )
                    }
                } else {
                    StudioCameraScreen(
                        state = uiState,
                        onSurfaceCreated = { surface, w, h ->
                            glPipeline.attachPreviewSurface(surface, w, h)
                        },
                        onSurfaceChanged = { w, h ->
                            glPipeline.updatePreviewSize(w, h)
                        },
                        onSurfaceDestroyed = {
                            glPipeline.detachPreviewSurface()
                        },
                        onSelectCameraMode = { mode ->
                            updateState {
                                it.copy(
                                    cameraMode = mode,
                                    micMode = mode.recommendedMic ?: it.micMode,
                                    filter = mode.recommendedFilter ?: it.filter,
                                    letterboxEnabled = (mode == CameraMode.CINEMA),
                                    statusBanner = "تم التبديل إلى: ${mode.labelAr}"
                                )
                            }
                            audioEngine.restartForModeChange(uiState.micMode)
                            bindCameraIfReady()
                        },
                        onSelectMicMode = { mic ->
                            updateState { it.copy(micMode = mic, statusBanner = "المايك: ${mic.labelAr}") }
                            audioEngine.restartForModeChange(mic)
                        },
                        onSelectFilter = { filter ->
                            updateState { it.copy(filter = filter) }
                        },
                        onToggleResolution = {
                            val next = if (uiState.resolution == VideoResolution.FHD_1080P) {
                                VideoResolution.HD_720P
                            } else {
                                VideoResolution.FHD_1080P
                            }
                            updateState { it.copy(resolution = next) }
                        },
                        onToggleTorch = {
                            val next = !uiState.torchEnabled
                            activeCamera?.cameraControl?.enableTorch(next)
                            updateState { it.copy(torchEnabled = next) }
                        },
                        onToggleGrid = {
                            updateState { it.copy(gridEnabled = !it.gridEnabled) }
                        },
                        onToggleCaptions = { enabled ->
                            updateState {
                                it.copy(
                                    captionsEnabled = enabled,
                                    liveCaptionText = if (enabled) it.liveCaptionText else "",
                                    statusBanner = if (enabled) "تم تفعيل مايك الكابشنات العربي" else "تم إيقاف الكابشنات"
                                )
                            }
                            if (enabled) captionRecognizer.start() else captionRecognizer.stop()
                        },
                        onMicGainChange = { db ->
                            audioEngine.micGainDb = db
                            updateState { it.copy(micGainDb = db) }
                        },
                        onBeautyChange = { beauty ->
                            updateState { it.copy(beauty = beauty) }
                        },
                        onBokehChange = { bokeh ->
                            updateState { it.copy(bokehStrength = bokeh) }
                        },
                        onZoomChange = { zoom ->
                            activeCamera?.cameraControl?.setZoomRatio(zoom)
                            updateState { it.copy(zoomRatio = zoom) }
                        },
                        onSwitchCamera = {
                            updateState { it.copy(isFrontCamera = !it.isFrontCamera, torchEnabled = false) }
                            bindCameraIfReady()
                        },
                        onToggleRecord = {
                            if (uiState.isRecording) stopRecording() else startRecording()
                        },
                        onTogglePause = {
                            updateState {
                                val p = !it.isPaused
                                it.copy(
                                    isPaused = p,
                                    statusBanner = if (p) "تم الإيقاف المؤقت" else "تم الاستئناف"
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    private fun updateState(transform: (StudioUiState) -> StudioUiState) {
        val next = transform(uiState)
        uiState = next
        glPipeline.uiState = next
    }

    private fun startRecording() {
        val res = uiState.resolution
        val recorder = StudioMediaRecorder(
            context = this,
            width = res.width,
            height = res.height,
            bitrate = res.bitrate,
            fps = uiState.fps,
            sampleRate = 48000
        )
        if (!recorder.start()) {
            updateState { it.copy(statusBanner = "تعذر بدء التسجيل، حاول مرة أخرى") }
            return
        }
        activeRecorder = recorder
        glPipeline.attachRecorder(recorder)
        updateState {
            it.copy(isRecording = true, isPaused = false, recordingSeconds = 0L)
        }
    }

    private fun stopRecording() {
        val rec = activeRecorder ?: return
        activeRecorder = null
        updateState { it.copy(isRecording = false, isPaused = false, statusBanner = "جاري حفظ الفيديو...") }
        glPipeline.detachRecorder {
            val savedUri = rec.stopAndSave()
            runOnUiThread {
                updateState {
                    it.copy(
                        recordingSeconds = 0L,
                        statusBanner = if (savedUri != null) "تم الحفظ في المعرض (Movies/StudioCamPro)" else "فشل حفظ الفيديو"
                    )
                }
            }
        }
    }

    private fun bindCameraIfReady() {
        if (!hasPermissions) return
        val st = cameraSurfaceTexture ?: return

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider
            provider.unbindAll()

            val selector = if (uiState.isFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            val preview = Preview.Builder().build().also { p ->
                p.setSurfaceProvider { req ->
                    st.setDefaultBufferSize(req.resolution.width, req.resolution.height)
                    val surface = Surface(st)
                    req.provideSurface(surface, ContextCompat.getMainExecutor(this)) {
                        surface.release()
                    }
                }
            }

            val uses = mutableListOf<androidx.camera.core.UseCase>(preview)

            if (uiState.cameraMode == CameraMode.PORTRAIT) {
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    val img = proxy.image
                    if (img != null) {
                        portraitSegmenter.processImage(
                            image = img,
                            rotationDegrees = proxy.imageInfo.rotationDegrees,
                            mirrorHorizontally = uiState.isFrontCamera
                        )
                    }
                    proxy.close()
                }
                uses.add(analysis)
            }

            runCatching {
                activeCamera = provider.bindToLifecycle(this, selector, *uses.toTypedArray())
                activeCamera?.cameraControl?.setZoomRatio(uiState.zoomRatio)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun checkRequiredPermissions(): Boolean {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        return cam && mic
    }

    override fun onDestroy() {
        super.onDestroy()
        if (uiState.isRecording) {
            stopRecording()
        }
        captionRecognizer.stop()
        audioEngine.stop()
        glPipeline.release()
        portraitSegmenter.close()
        cameraProvider?.unbindAll()
        analysisExecutor.shutdown()
    }
}

@androidx.compose.runtime.Composable
private fun PermissionPromptScreen(onGrantClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1117)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "StudioCam Pro",
                color = Color(0xFFF5A623),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "التطبيق يحتاج صلاحية الكاميرا والمايكروفون للتصوير السينمائي ومعالجة الصوت الاحترافية.",
                color = Color.White,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onGrantClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF5A623), contentColor = Color.Black)
            ) {
                Text("تفعيل الصلاحيات", fontWeight = FontWeight.Bold)
            }
        }
    }
}
