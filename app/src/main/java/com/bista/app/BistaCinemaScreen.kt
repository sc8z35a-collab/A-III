package com.bista.app

import android.graphics.PixelFormat
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bista.cinema.BistaLens
import com.bista.cinema.CinemaConfig
import com.bista.cinema.CinemaTelemetry
import com.bista.cinema.CinemaVideoMode
import com.bista.cinema.ColorScienceMode
import com.bista.cinema.HyperGimbalMode
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val OledPitchBlack = Color(0xFF000000)
private val PanelDark = Color(0xFF0E1117)
private val PanelBorder = Color(0xFF212836)
private val NeonCyan = Color(0xFF00F0FF)
private val CinemaRed = Color(0xFFFF2442)
private val NeonGreen = Color(0xFF00FF88)
private val AmberGold = Color(0xFFFFB800)
private val MutedText = Color(0xFF8C97AB)

@Composable
fun BistaCinemaScreen(
    viewModel: BistaCinemaViewModel,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onSwitchToLab: () -> Unit,
    onOpenMediaUri: (String) -> Unit,
    onSetWindowMaxBrightness: (Boolean) -> Unit
) {
    val cfg by viewModel.config.collectAsState()
    val tel by viewModel.telemetry.collectAsState()
    val waveform by viewModel.waveformBins.collectAsState()

    var proDrawerOpen by remember { mutableStateOf(false) }
    var proTab by remember { mutableIntStateOf(0) } // 0=EXP, 1=FOCUS, 2=WB/OIS, 3=MODE
    var focusReticlePos by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(cfg.frontSoftboxOn, cfg.lens) {
        onSetWindowMaxBrightness(cfg.frontSoftboxOn && cfg.lens.isFront)
    }

    LaunchedEffect(focusReticlePos) {
        if (focusReticlePos != null) {
            delay(1100L)
            focusReticlePos = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onSetWindowMaxBrightness(false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (cfg.frontSoftboxOn && cfg.lens.isFront) Color.White else OledPitchBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1) Top Cinema Telemetry Bar
        TopCinemaHeader(
            cfg = cfg,
            onCycleMode = viewModel::cycleVideoMode,
            onCycleColor = viewModel::cycleColorMode,
            onCycleBitrate = viewModel::cycleBitrate,
            onCycleGimbal = viewModel::cycleGimbalMode,
            onSwitchToLab = {
                viewModel.forceStopCamera()
                onSwitchToLab()
            }
        )

        if (!hasRequiredPermissions) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(OledPitchBlack),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(
                        "BISTA APEX CINEMA",
                        color = NeonCyan,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "POCO F7 Android 17 完全無音カメラ・4K60 10-bit 録画・画面オフ FGS を起動するにはカメラ/マイク/通知権限が必要です。",
                        color = Color(0xFFD0D8E8),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onRequestPermissions,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = Color.Black)
                    ) {
                        Text("権限を許可して起動", fontWeight = FontWeight.Bold)
                    }
                }
            }
            return@Column
        }

        // 2) Live Pure-Vulkan 120Hz Viewfinder + Non-Overlapping HUD + Horizon Level + Waveform
        val softboxPadding = if (cfg.frontSoftboxOn && cfg.lens.isFront) 16.dp else 0.dp
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(softboxPadding)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val nx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ny = (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        focusReticlePos = offset
                        viewModel.tapToFocus(nx, ny)
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (abs(zoomChange - 1f) > 0.005f) {
                            viewModel.multiplyZoom(zoomChange)
                        }
                    }
                }
        ) {
            // Pure Vulkan Swapchain SurfaceView (no Compose .clip() over SurfaceView layer!)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        isSoundEffectsEnabled = false
                        holder.setFormat(PixelFormat.RGBA_8888)
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                viewModel.attachPreviewSurface(holder.surface)
                            }
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                viewModel.attachPreviewSurface(holder.surface)
                            }
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                viewModel.detachPreviewSurface()
                            }
                        })
                    }
                }
            )

            // Center Artificial Horizon Level Indicator (corrected for Portrait & Landscape display orientation!)
            HorizonLevelOverlay(
                rollDeg = tel.horizonRollDeg,
                displayRotationDeg = tel.displayRotationDeg,
                gimbalMode = cfg.gimbalMode,
                modifier = Modifier.fillMaxSize()
            )

            // Tap-to-Focus Cyan Reticle
            focusReticlePos?.let { pt ->
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = 28.dp.toPx()
                    drawCircle(
                        color = NeonCyan,
                        radius = r,
                        center = pt,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                    )
                    drawLine(NeonCyan, Offset(pt.x - r - 8f, pt.y), Offset(pt.x - r + 6f, pt.y), 2.dp.toPx())
                    drawLine(NeonCyan, Offset(pt.x + r - 6f, pt.y), Offset(pt.x + r + 8f, pt.y), 2.dp.toPx())
                    drawLine(NeonCyan, Offset(pt.x, pt.y - r - 8f), Offset(pt.x, pt.y - r + 6f), 2.dp.toPx())
                    drawLine(NeonCyan, Offset(pt.x, pt.y + r - 6f), Offset(pt.x, pt.y + r + 8f), 2.dp.toPx())
                }
            }

            // Top Non-Overlapping Row: Left Telemetry + REC Badge | Right Audio VU Meter
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (tel.isRecording) {
                        val sec = tel.recordingElapsedMs / 1000L
                        val mm = sec / 60L
                        val ss = sec % 60L
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(CinemaRed.copy(alpha = 0.92f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "● REC %02d:%02d | %df%s".format(
                                    mm, ss, tel.recordedFrames,
                                    if (tel.screenOffFrames > 0) " (Off:${tel.screenOffFrames}f)" else ""
                                ),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (tel.isPreRecordArmed) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AmberGold.copy(alpha = 0.92f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "⏱ PRE-REC %.1fs / 15s".format(tel.preRecordBufferedSec),
                                color = Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1
                            )
                        }
                    }

                    // Compact 2-line Silicon Telemetry Pill (NEVER overlaps Audio VU!)
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "%.1ffps • GPU %.2fms • IMU %.0fHz".format(
                                tel.measuredFps, tel.gpuMs, tel.gyroHz
                            ),
                            color = NeonCyan,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val shutterLabel = formatShutter(tel.liveShutterNs)
                        val oisTag = if (cfg.effectiveOisOn) "OIS:ON" else if (cfg.gimbalMode.forceOisOff) "OIS:LOCK" else "OIS:OFF"
                        Text(
                            text = "ISO %d • %s • %s • T%d".format(
                                tel.liveIso, shutterLabel, oisTag, tel.thermalStatus
                            ),
                            color = Color(0xFFDDE7F5),
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (cfg.audioEnabled && !cfg.mode.isHighSpeedSession) {
                    AudioVuBadge(db = tel.audioDb)
                }
            }

            // Bottom Non-Overlapping Row: Left GPU Waveform | Right Status / Saved Media Play / Error Pill
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                if (cfg.showWaveform) {
                    GpuWaveformOverlay(
                        bins = waveform,
                        clippedPct = tel.clippedPct,
                        avgLuma = tel.avgLuma,
                        modifier = Modifier
                            .width(152.dp)
                            .height(72.dp)
                    )
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Clickable 1-tap Play / Gallery chip whenever a video or DNG was just saved!
                    val savedLabel = tel.lastSavedMedia
                    val savedUri = tel.lastSavedUri
                    if (!savedLabel.isNullOrBlank() && !tel.isRecording) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF0A3324).copy(alpha = 0.90f))
                                .border(1.dp, NeonGreen, RoundedCornerShape(6.dp))
                                .then(
                                    if (!savedUri.isNullOrBlank()) {
                                        Modifier.clickable { onOpenMediaUri(savedUri) }
                                    } else Modifier
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (!savedUri.isNullOrBlank()) "✓ $savedLabel [開く]" else "✓ $savedLabel",
                                color = NeonGreen,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    val errText = tel.lastError
                    val noteText = errText ?: tel.statusBanner
                    if (noteText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (errText != null) CinemaRed.copy(alpha = 0.90f)
                                    else Color.Black.copy(alpha = 0.68f)
                                )
                                .then(if (errText != null) Modifier.clickable { viewModel.clearError() } else Modifier)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (errText != null) "⚠ $errText (タップで閉じる)" else noteText,
                                color = Color.White,
                                fontSize = 9.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // 3) Quick Tools Ribbon
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelDark)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolChip("LUT", cfg.previewLutOn, NeonCyan, viewModel::togglePreviewLut)
            ToolChip("PEAK", cfg.peakingOn, NeonCyan, viewModel::togglePeaking)
            ToolChip("ZEBRA", cfg.zebraOn, CinemaRed, viewModel::toggleZebra)
            ToolChip("WAVE", cfg.showWaveform, NeonGreen, viewModel::toggleWaveform)
            ToolChip("PRE-15s", cfg.preRecordEnabled, AmberGold, viewModel::togglePreRecord)
            ToolChip("SCR-OFF", cfg.screenOffRecordAllowed, NeonGreen, viewModel::toggleScreenOffRec)
            ToolChip(if (cfg.audioEnabled) "MIC:ON" else "MIC:OFF", cfg.audioEnabled, NeonGreen, viewModel::toggleAudio)
            if (cfg.lens.isFront) {
                ToolChip("3200nit", cfg.frontSoftboxOn, Color.White, viewModel::toggleFrontSoftbox)
            }
            ToolChip(if (proDrawerOpen) "PRO ▲" else "PRO ▼", proDrawerOpen, NeonCyan) {
                proDrawerOpen = !proDrawerOpen
            }
        }

        // 4) Collapsible Pro Manual Drawer
        if (proDrawerOpen) {
            ProManualDrawer(
                cfg = cfg,
                tel = tel,
                activeTab = proTab,
                onSelectTab = { proTab = it },
                viewModel = viewModel
            )
        }

        // 5) Lens & TAA-SR HyperZoom Selector Rail
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OledPitchBlack)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LensPill(
                label = "0.6× UW",
                selected = cfg.lens == BistaLens.ULTRAWIDE_06X,
                onClick = { viewModel.selectLens(BistaLens.ULTRAWIDE_06X, 1.0f) }
            )
            LensPill(
                label = "1× MAIN",
                selected = cfg.lens == BistaLens.MAIN_1X && cfg.zoomFactor < 1.5f,
                onClick = { viewModel.selectLens(BistaLens.MAIN_1X, 1.0f) }
            )
            LensPill(
                label = "2× SR",
                selected = cfg.lens == BistaLens.MAIN_1X && cfg.zoomFactor in 1.5f..3.0f,
                onClick = { viewModel.selectLens(BistaLens.MAIN_1X, 2.0f) }
            )
            LensPill(
                label = "4× SR",
                selected = cfg.lens == BistaLens.MAIN_1X && cfg.zoomFactor > 3.0f,
                onClick = { viewModel.selectLens(BistaLens.MAIN_1X, 4.0f) }
            )
            LensPill(
                label = "FRONT 4K",
                selected = cfg.lens == BistaLens.FRONT_4K,
                onClick = { viewModel.selectLens(BistaLens.FRONT_4K, 1.0f) }
            )
        }

        // 6) Cinema Transport Deck (padded cleanly above navigation bar!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OledPitchBlack)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(PanelDark)
                        .border(1.5.dp, NeonCyan, CircleShape)
                        .clickable { viewModel.captureSilentDng() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "DNG",
                        color = NeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (tel.dngSnapCount > 0) "無音RAW (${tel.dngSnapCount})" else "無音RAW",
                    color = MutedText,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            val outerBorderColor = when {
                tel.isRecording -> CinemaRed
                tel.isPreRecordArmed -> AmberGold
                else -> Color.White
            }
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .border(3.dp, outerBorderColor, CircleShape)
                    .clickable { viewModel.toggleRecording() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (tel.isRecording) 30.dp else 58.dp)
                        .clip(if (tel.isRecording) RoundedCornerShape(6.dp) else CircleShape)
                        .background(CinemaRed)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(PanelDark)
                    .border(1.dp, PanelBorder, RoundedCornerShape(10.dp))
                    .clickable { viewModel.cycleVideoMode() }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = cfg.mode.shortLabel,
                    color = NeonCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "%.1f× | %s".format(cfg.zoomFactor, cfg.colorMode.label),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun TopCinemaHeader(
    cfg: CinemaConfig,
    onCycleMode: () -> Unit,
    onCycleColor: () -> Unit,
    onCycleBitrate: () -> Unit,
    onCycleGimbal: () -> Unit,
    onSwitchToLab: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OledPitchBlack)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
        ) {
            HeaderBadge("BISTA", NeonCyan, Color.Black, onClick = null)
            HeaderBadge(cfg.mode.shortLabel, PanelDark, Color.White, onClick = onCycleMode)
            HeaderBadge(
                cfg.colorMode.label,
                if (cfg.colorMode == ColorScienceMode.REC709) PanelDark else Color(0xFF19283B),
                if (cfg.colorMode == ColorScienceMode.BISTA_LOG) AmberGold else NeonCyan,
                onClick = onCycleColor
            )
            HeaderBadge("${cfg.bitrateMbps}M", PanelDark, Color(0xFFD0D8E8), onClick = onCycleBitrate)
            HeaderBadge(
                "HG:${cfg.gimbalMode.label}",
                if (cfg.gimbalMode == HyperGimbalMode.HORIZON_360) Color(0xFF0A3324) else PanelDark,
                if (cfg.gimbalMode == HyperGimbalMode.OFF) MutedText else NeonGreen,
                onClick = onCycleGimbal
            )
        }
        Spacer(Modifier.width(6.dp))
        HeaderBadge("LAB", Color(0xFF1A1F2C), NeonCyan, onClick = onSwitchToLab)
    }
}

@Composable
private fun HeaderBadge(
    text: String,
    bg: Color,
    fg: Color,
    onClick: (() -> Unit)?
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, PanelBorder, RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun ToolChip(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) accent.copy(alpha = 0.22f) else Color(0xFF151922))
            .border(1.dp, if (active) accent else PanelBorder, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (active) accent else MutedText,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun LensPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) NeonCyan else PanelDark)
            .border(1.dp, if (selected) NeonCyan else PanelBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else Color(0xFFD5DCE8),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun ProManualDrawer(
    cfg: CinemaConfig,
    tel: CinemaTelemetry,
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    viewModel: BistaCinemaViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelDark)
            .border(1.dp, PanelBorder)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("EXPOSURE", activeTab == 0, NeonCyan) { onSelectTab(0) }
            ToolChip("FOCUS", activeTab == 1, NeonCyan) { onSelectTab(1) }
            ToolChip("WB & OIS", activeTab == 2, NeonCyan) { onSelectTab(2) }
            ToolChip("MODE/DIAG", activeTab == 3, NeonCyan) { onSelectTab(3) }
        }
        Spacer(Modifier.height(8.dp))

        when (activeTab) {
            0 -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(if (cfg.autoExposure) "AE: AUTO" else "AE: MANUAL", !cfg.autoExposure, AmberGold, viewModel::toggleAutoExposure)
                    Text(
                        "ISO ${cfg.manualIso} | SS ${formatShutter(cfg.manualShutterNs)} | EV ${"%+.1f".format(cfg.evComp)}",
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (cfg.autoExposure) {
                    BistaSlider(
                        value = cfg.evComp,
                        onValueChange = viewModel::setEvComp,
                        valueRange = -3f..3f,
                        accent = NeonCyan
                    )
                } else {
                    Text("ISO (純アナログ上限 2239)", color = MutedText, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    BistaSlider(
                        value = cfg.manualIso.toFloat(),
                        onValueChange = { viewModel.setManualIso(it.roundToInt()) },
                        valueRange = 50f..2239f,
                        accent = AmberGold
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val presets = listOf(
                            "1/30" to 33_333_333L,
                            "1/60" to 16_666_666L,
                            "1/120" to 8_333_333L,
                            "1/240" to 4_166_666L,
                            "1/500" to 2_000_000L,
                            "1/1000" to 1_000_000L,
                            "1/4000" to 250_000L
                        )
                        for ((lbl, ns) in presets) {
                            ToolChip(lbl, abs(cfg.manualShutterNs - ns) < 400_000L, AmberGold) {
                                viewModel.setManualShutterNs(ns)
                            }
                        }
                    }
                }
            }
            1 -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(if (cfg.autoFocus) "AF: CONT" else "MF: LOCK", !cfg.autoFocus, NeonCyan, viewModel::toggleAutoFocus)
                    Text(
                        "Focus: %.2f diopters (0=∞, 10=Macro)".format(cfg.focusDiopters),
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                BistaSlider(
                    value = cfg.focusDiopters,
                    onValueChange = viewModel::setFocusDiopters,
                    valueRange = 0f..10f,
                    accent = NeonCyan
                )
            }
            2 -> {
                val kelvin = (5250 + (cfg.wbTemp * 2750)).roundToInt()
                Text("WB Temp: ${kelvin}K  |  Tint: ${"%+.2f".format(cfg.wbTint)}", color = Color.White, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                BistaSlider(
                    value = cfg.wbTemp,
                    onValueChange = viewModel::setWbTemp,
                    valueRange = -1f..1f,
                    accent = AmberGold
                )
                BistaSlider(
                    value = cfg.wbTint,
                    onValueChange = viewModel::setWbTint,
                    valueRange = -1f..1f,
                    accent = NeonGreen
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(
                        label = if (cfg.effectiveOisOn) "OIS: ON" else "OIS: OFF",
                        active = cfg.effectiveOisOn,
                        accent = NeonGreen,
                        onClick = viewModel::toggleOisRequested
                    )
                    Text(
                        text = if (cfg.gimbalMode.forceOisOff) "HyperGimbal/360°ロック時はOIS自動OFF (Exp-11準拠)"
                        else "OIS 光学手ぶれ補正トグル (IMX882)",
                        color = MutedText,
                        fontSize = 10.sp
                    )
                }
            }
            3 -> {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (m in CinemaVideoMode.entries) {
                        ToolChip(m.label, cfg.mode == m, NeonCyan) { viewModel.setVideoMode(m) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (g in HyperGimbalMode.entries) {
                        ToolChip("HG: ${g.label}", cfg.gimbalMode == g, NeonGreen) { viewModel.setGimbalMode(g) }
                    }
                }
                if (tel.engineDiag.isNotBlank() || tel.activeCodecName.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Engine: ${tel.engineDiag} | Codec: ${tel.activeCodecName.ifBlank { "Standby" }}",
                        color = MutedText,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun GpuWaveformOverlay(
    bins: IntArray,
    clippedPct: Float,
    avgLuma: Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.70f))
            .border(1.dp, PanelBorder, RoundedCornerShape(6.dp))
            .padding(4.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            for (frac in listOf(0.25f, 0.5f, 0.75f)) {
                drawLine(
                    color = Color.White.copy(alpha = 0.14f),
                    start = Offset(0f, h * (1f - frac)),
                    end = Offset(w, h * (1f - frac)),
                    strokeWidth = 1f
                )
            }
            var maxBin = 1
            for (v in bins) if (v > maxBin) maxBin = v
            val invMax = 1f / maxBin.toFloat()

            val cellW = w / 64f
            val cellH = h / 32f
            for (row in 0 until 32) {
                val y = h - (row + 1) * cellH
                val baseColor = if (row >= 30) CinemaRed else NeonGreen
                for (col in 0 until 64) {
                    val count = bins[row * 64 + col]
                    if (count > 0) {
                        val intensity = (count * invMax * 3.5f).coerceIn(0.15f, 1.0f)
                        drawRect(
                            color = baseColor.copy(alpha = intensity),
                            topLeft = Offset(col * cellW, y),
                            size = androidx.compose.ui.geometry.Size(cellW + 0.5f, cellH + 0.5f)
                        )
                    }
                }
            }
        }
        Text(
            text = "IRE %.0f%% | CLIP %.1f%%".format(avgLuma * 100f, clippedPct),
            color = if (clippedPct > 2.0f) CinemaRed else Color(0xFFB7C5D9),
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.TopEnd)
        )
    }
}

@Composable
private fun HorizonLevelOverlay(
    rollDeg: Float,
    displayRotationDeg: Int,
    gimbalMode: HyperGimbalMode,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val barHalf = 48.dp.toPx()

        // Convert sensor-landscape roll (-90° in upright portrait) into screen-relative tilt (0° when level!)
        val screenTiltDeg = if (gimbalMode == HyperGimbalMode.HORIZON_360) {
            0f
        } else {
            var raw = rollDeg + (90f - displayRotationDeg.toFloat())
            while (raw > 180f) raw -= 360f
            while (raw < -180f) raw += 360f
            raw
        }

        val mod90 = ((screenTiltDeg % 90f) + 90f) % 90f
        val distToLevel = minOf(mod90, 90f - mod90)
        val isLevel = distToLevel < 1.8f || gimbalMode == HyperGimbalMode.HORIZON_360
        val color = if (isLevel) NeonGreen.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.45f)

        val rad = Math.toRadians(screenTiltDeg.toDouble()).toFloat()
        val dx = cos(rad) * barHalf
        val dy = sin(rad) * barHalf
        drawLine(
            color = color,
            start = Offset(cx - dx, cy - dy),
            end = Offset(cx + dx, cy + dy),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(cx, cy))
    }
}

@Composable
private fun AudioVuBadge(db: Float, modifier: Modifier = Modifier) {
    val norm = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End
    ) {
        Text(
            text = "MIC %+.0fdB".format(db),
            color = if (db > -3f) CinemaRed else NeonGreen,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .width(54.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF222834))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(norm)
                    .height(4.dp)
                    .background(if (norm > 0.9f) CinemaRed else if (norm > 0.75f) AmberGold else NeonGreen)
            )
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun BistaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
    )
}

private fun formatShutter(ns: Long): String {
    if (ns <= 0L) return "AUTO"
    val sec = ns / 1_000_000_000.0
    return if (sec >= 0.5) {
        "%.2fs".format(sec)
    } else {
        "1/${(1.0 / sec).roundToInt().coerceAtLeast(1)}"
    }
}

