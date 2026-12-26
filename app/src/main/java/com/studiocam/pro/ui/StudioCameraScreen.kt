package com.studiocam.pro.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.studiocam.pro.model.BeautySettings
import com.studiocam.pro.model.CameraMode
import com.studiocam.pro.model.CinemaFilter
import com.studiocam.pro.model.MicMode
import com.studiocam.pro.model.StudioUiState
import com.studiocam.pro.model.VideoResolution

private enum class StudioPanel { NONE, MICS, BEAUTY, FILTERS }

private val AccentGold = Color(0xFFF5A623)
private val GlassDark = Color(0x990D1117)
private val GlassBorder = Color(0x33FFFFFF)
private val RecRed = Color(0xFFFF3B30)

@Composable
fun StudioCameraScreen(
    state: StudioUiState,
    onSurfaceCreated: (android.view.Surface, Int, Int) -> Unit,
    onSurfaceChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onSelectCameraMode: (CameraMode) -> Unit,
    onSelectMicMode: (MicMode) -> Unit,
    onSelectFilter: (CinemaFilter) -> Unit,
    onToggleResolution: () -> Unit,
    onToggleTorch: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleCaptions: (Boolean) -> Unit,
    onMicGainChange: (Int) -> Unit,
    onBeautyChange: (BeautySettings) -> Unit,
    onBokehChange: (Float) -> Unit,
    onZoomChange: (Float) -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleRecord: () -> Unit,
    onTogglePause: () -> Unit
) {
    var activePanel by remember { mutableStateOf(StudioPanel.NONE) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // 1) Full-bleed OpenGL Camera Preview Surface
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                onSurfaceCreated(holder.surface, width, height)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                onSurfaceChanged(width, height)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                onSurfaceDestroyed()
                            }
                        })
                    }
                }
            )

            // 2) Rule-of-Thirds Studio Grid
            if (state.gridEnabled) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val c = Color.White.copy(alpha = 0.16f)
                    val w = size.width
                    val h = size.height
                    drawLine(c, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1.5f)
                    drawLine(c, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1.5f)
                    drawLine(c, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1.5f)
                    drawLine(c, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1.5f)
                }
            }

            // 3) Subtle Top & Bottom Scrim Gradients for Readability
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent)))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDC000000))))
            )

            // 4) Top Control Bar + Live VU Meter
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Resolution badge
                    GlassPill(onClick = onToggleResolution) {
                        Text(
                            text = "${state.resolution.label} · ${state.fps}fps",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Recording Timer OR Mode Badge
                    if (state.isRecording) {
                        GlassPill(borderColor = RecRed.copy(alpha = 0.7f)) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (state.isPaused) AccentGold else RecRed)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = formatDuration(state.recordingSeconds),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        GlassPill(borderColor = AccentGold.copy(alpha = 0.55f)) {
                            Text(
                                text = state.cameraMode.badgeAr,
                                color = AccentGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Flash & Grid icons
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = onToggleGrid,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (state.gridEnabled) AccentGold.copy(alpha = 0.25f) else GlassDark)
                        ) {
                            Icon(
                                Icons.Rounded.GridOn,
                                contentDescription = "الشبكة",
                                tint = if (state.gridEnabled) AccentGold else Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = onToggleTorch,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (state.torchEnabled) AccentGold.copy(alpha = 0.25f) else GlassDark)
                        ) {
                            Icon(
                                if (state.torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = "الفلاش",
                                tint = if (state.torchEnabled) AccentGold else Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                // Live Audio Meter Strip
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(50))
                        .background(GlassDark)
                        .border(1.dp, GlassBorder, RoundedCornerShape(50))
                        .clickable { activePanel = if (activePanel == StudioPanel.MICS) StudioPanel.NONE else StudioPanel.MICS }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = AccentGold,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = state.micMode.shortAr,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    // 8-segment live VU bar
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (i in 1..8) {
                            val active = state.audioLevel >= (i / 8.5f)
                            val col = when {
                                !active -> Color.White.copy(alpha = 0.16f)
                                i >= 7 -> RecRed
                                i >= 5 -> AccentGold
                                else -> Color(0xFF34C759)
                            }
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height((6 + i).dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(col)
                            )
                        }
                    }
                }

                // Status toast banner (e.g. Video saved to Gallery)
                AnimatedVisibility(visible = state.statusBanner != null, enter = fadeIn(), exit = fadeOut()) {
                    state.statusBanner?.let { msg ->
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xD91A2233))
                                .border(1.dp, AccentGold.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(msg, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // 5) Bottom Deck (Panels + Modes + Record Controls)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Live preview caption pill when captions are enabled and NOT burned in yet
                if (state.captionsEnabled && state.liveCaptionText.isNotBlank() && !state.burnCaptionsInVideo) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xC80D1117))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = state.liveCaptionText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Expandable Studio Control Panels
                AnimatedVisibility(visible = activePanel != StudioPanel.NONE) {
                    when (activePanel) {
                        StudioPanel.MICS -> MicControlPanel(
                            state = state,
                            onSelectMic = onSelectMicMode,
                            onGainChange = onMicGainChange,
                            onToggleCaptions = onToggleCaptions
                        )
                        StudioPanel.BEAUTY -> BeautyControlPanel(
                            beauty = state.beauty,
                            bokehStrength = state.bokehStrength,
                            showBokeh = state.cameraMode == CameraMode.PORTRAIT,
                            zoomRatio = state.zoomRatio,
                            onBeautyChange = onBeautyChange,
                            onBokehChange = onBokehChange,
                            onZoomChange = onZoomChange
                        )
                        StudioPanel.FILTERS -> FilterStripPanel(
                            selected = state.filter,
                            onSelect = onSelectFilter
                        )
                        StudioPanel.NONE -> {}
                    }
                }

                // Quick Tool Buttons Row (Mics / Beauty / Filters / Captions)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    StudioToolButton(
                        icon = Icons.Rounded.Mic,
                        label = "المايكات",
                        selected = activePanel == StudioPanel.MICS,
                        onClick = { activePanel = if (activePanel == StudioPanel.MICS) StudioPanel.NONE else StudioPanel.MICS }
                    )
                    StudioToolButton(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "البشرة",
                        selected = activePanel == StudioPanel.BEAUTY,
                        onClick = { activePanel = if (activePanel == StudioPanel.BEAUTY) StudioPanel.NONE else StudioPanel.BEAUTY }
                    )
                    StudioToolButton(
                        icon = Icons.Rounded.FilterVintage,
                        label = "الفلاتر",
                        selected = activePanel == StudioPanel.FILTERS,
                        onClick = { activePanel = if (activePanel == StudioPanel.FILTERS) StudioPanel.NONE else StudioPanel.FILTERS }
                    )
                    StudioToolButton(
                        icon = Icons.Rounded.ClosedCaption,
                        label = "كابشن",
                        selected = state.captionsEnabled,
                        onClick = { onToggleCaptions(!state.captionsEnabled) }
                    )
                }

                // Camera Mode Selector Strip
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CameraMode.entries.forEach { mode ->
                        val selected = state.cameraMode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) AccentGold else GlassDark)
                                .clickable { onSelectCameraMode(mode) }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = mode.labelAr,
                                color = if (selected) Color.Black else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                // Main Shutter Controls Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 36.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Pause / Resume while recording OR subtle spacer button
                    if (state.isRecording) {
                        IconButton(
                            onClick = onTogglePause,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(GlassDark)
                                .border(1.dp, GlassBorder, CircleShape)
                        ) {
                            Icon(
                                if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = "إيقاف مؤقت",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    } else {
                        Box(modifier = Modifier.size(52.dp))
                    }

                    // Giant Cinema Record Button
                    Box(
                        modifier = Modifier
                            .size(78.dp)
                            .clip(CircleShape)
                            .border(4.dp, Color.White, CircleShape)
                            .clickable(onClick = onToggleRecord)
                            .padding(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (state.isRecording) 30.dp else 62.dp)
                                .clip(if (state.isRecording) RoundedCornerShape(8.dp) else CircleShape)
                                .background(RecRed),
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.isRecording) {
                                Icon(Icons.Rounded.Stop, contentDescription = "إيقاف", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Front / Back Camera Switch (works even mid-recording!)
                    IconButton(
                        onClick = onSwitchCamera,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(GlassDark)
                            .border(1.dp, GlassBorder, CircleShape)
                    ) {
                        Icon(
                            Icons.Rounded.Cameraswitch,
                            contentDescription = "تبديل الكاميرا",
                            tint = Color.White,
                            modifier = Modifier.size(25.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MicControlPanel(
    state: StudioUiState,
    onSelectMic: (MicMode) -> Unit,
    onGainChange: (Int) -> Unit,
    onToggleCaptions: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xE60E131B))
            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("أوضاع المايكروفون والاستوديو", color = AccentGold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        MicMode.entries.forEach { mode ->
            val selected = state.micMode == mode
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) AccentGold.copy(alpha = 0.16f) else Color(0x22FFFFFF))
                    .border(1.dp, if (selected) AccentGold else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { onSelectMic(mode) }
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(mode.labelAr, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(mode.shortAr, color = if (selected) AccentGold else Color.LightGray, fontSize = 11.sp)
                }
                Spacer(Modifier.height(2.dp))
                Text(mode.descriptionAr, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
            }
        }

        // Gain Boost Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("تعزيز صوت المايك", color = Color.White, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 3, 6).forEach { db ->
                    val sel = state.micGainDb == db
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) AccentGold else Color(0x22FFFFFF))
                            .clickable { onGainChange(db) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            if (db == 0) "0 dB" else "+$db dB",
                            color = if (sel) Color.Black else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Live Captions Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("مايك كابشنات عربي فوري داخل الفيديو", color = Color.White, fontSize = 12.sp)
            Switch(
                checked = state.captionsEnabled,
                onCheckedChange = onToggleCaptions,
                colors = SwitchDefaults.colors(checkedTrackColor = AccentGold, checkedThumbColor = Color.Black)
            )
        }
    }
}

@Composable
private fun BeautyControlPanel(
    beauty: BeautySettings,
    bokehStrength: Float,
    showBokeh: Boolean,
    zoomRatio: Float,
    onBeautyChange: (BeautySettings) -> Unit,
    onBokehChange: (Float) -> Unit,
    onZoomChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xE60E131B))
            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("تحسين البشرة والعدسة", color = AccentGold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        LabeledSlider("تنعيم البشرة", beauty.smoothing) { onBeautyChange(beauty.copy(smoothing = it)) }
        LabeledSlider("إشراقة الوجه", beauty.brighten) { onBeautyChange(beauty.copy(brighten = it)) }
        LabeledSlider("توريد طبيعي", beauty.warmth) { onBeautyChange(beauty.copy(warmth = it)) }
        if (showBokeh) {
            LabeledSlider("عزل الخلفية (بورتريه)", bokehStrength, onBokehChange)
        }
        LabeledSlider("الزوم (${String.format("%.1fx", zoomRatio)})", (zoomRatio - 1f) / 3f) {
            onZoomChange(1f + it * 3f)
        }
    }
}

@Composable
private fun FilterStripPanel(
    selected: CinemaFilter,
    onSelect: (CinemaFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xE00E131B))
            .border(1.dp, GlassBorder, RoundedCornerShape(18.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CinemaFilter.entries.forEach { filter ->
            val isSel = selected == filter
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSel) AccentGold else Color(0x28FFFFFF))
                    .clickable { onSelect(filter) }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text(
                    text = filter.labelAr,
                    color = if (isSel) Color.Black else Color.White,
                    fontSize = 12.sp,
                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color.White, fontSize = 11.sp)
            Text("${(value * 100).toInt()}%", color = AccentGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            colors = SliderDefaults.colors(
                thumbColor = AccentGold,
                activeTrackColor = AccentGold,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
            ),
            modifier = Modifier.height(26.dp)
        )
    }
}

@Composable
private fun StudioToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (selected) AccentGold.copy(alpha = 0.26f) else GlassDark)
                .border(1.dp, if (selected) AccentGold else GlassBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = if (selected) AccentGold else Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = if (selected) AccentGold else Color.White, fontSize = 11.sp)
    }
}

@Composable
private fun GlassPill(
    borderColor: Color = GlassBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val mod = Modifier
        .clip(RoundedCornerShape(50))
        .background(GlassDark)
        .border(1.dp, borderColor, RoundedCornerShape(50))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 12.dp, vertical = 6.dp)
    Row(modifier = mod, verticalAlignment = Alignment.CenterVertically, content = content)
}

private fun formatDuration(totalSec: Long): String {
    val m = totalSec / 60
    val s = totalSec % 60
    return String.format("%02d:%02d", m, s)
}
