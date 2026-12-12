package com.bista.app

import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val VoidBlack = Color(0xFF040307)
private val ObsidianCard = Color(0xCC0D0B14)
private val ObsidianRecessed = Color(0xFF07060C)
private val CrimsonLaser = Color(0xFFFF1744)
private val CrimsonDeep = Color(0xFF7D061E)
private val MoltenGold = Color(0xFFFFCA45)
private val ChampagneGold = Color(0xFFFFE7A3)
private val EmberOrange = Color(0xFFFF6D00)
private val SlateBorder = Color(0xFF2D2132)
private val TextIvory = Color(0xFFF6F1EC)
private val TextAsh = Color(0xFFA29AA9)
private val CodePink = Color(0xFFFFA3B0)
private val GradeVoidPurple = Color(0xFFD500F9)

@Composable
fun Gemini4NeonShameScreen() {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // 120Hz real GPU frame clock + real measured display FPS
    var timeSec by remember { mutableFloatStateOf(0f) }
    var measuredFps by remember { mutableFloatStateOf(120f) }
    var shockPulse by remember { mutableFloatStateOf(0f) }
    var deniedToast by remember { mutableStateOf<String?>(null) }
    var deniedCounter by remember { mutableIntStateOf(0) }
    var fullscreen3dMode by remember { mutableStateOf(false) }

    val fullscreenAnim by animateFloatAsState(
        targetValue = if (fullscreen3dMode) 1f else 0f,
        animationSpec = tween(durationMillis = 520),
        label = "fullscreen3d"
    )

    // Real hardware accelerometer tilt + finger drag orbit for 3D cathedral parallax
    var sensorTiltX by remember { mutableFloatStateOf(0f) }
    var sensorTiltY by remember { mutableFloatStateOf(0f) }
    var dragOrbitX by remember { mutableFloatStateOf(0f) }
    var dragOrbitY by remember { mutableFloatStateOf(0f) }

    // Interactive SR-fraud comparison wipe position (0.08..0.92)
    var compareSplit by remember { mutableFloatStateOf(0.54f) }

    DisposableEffect(context) {
        val sm = context.getSystemService(SensorManager::class.java)
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(ev: SensorEvent) {
                val tx = (-ev.values[0] / 9.81f).coerceIn(-1f, 1f)
                val ty = ((ev.values[1] - 5.5f) / 9.81f).coerceIn(-1f, 1f)
                sensorTiltX = sensorTiltX * 0.88f + tx * 0.12f
                sensorTiltY = sensorTiltY * 0.88f + ty * 0.12f
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sm != null && accel != null) {
            sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose { sm?.unregisterListener(listener) }
    }

    LaunchedEffect(Unit) {
        var startNs = 0L
        var prevNs = 0L
        var fpsWindowStart = 0L
        var fpsFrames = 0
        while (true) {
            withFrameNanos { nowNs ->
                if (startNs == 0L) {
                    startNs = nowNs
                    prevNs = nowNs
                    fpsWindowStart = nowNs
                }
                val dt = ((nowNs - prevNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                prevNs = nowNs
                timeSec = ((nowNs - startNs) / 1_000_000_000.0).toFloat()
                if (shockPulse > 0f) {
                    shockPulse = (shockPulse - dt * 1.35f).coerceAtLeast(0f)
                }
                fpsFrames++
                val span = nowNs - fpsWindowStart
                if (span >= 400_000_000L) {
                    measuredFps = (fpsFrames * 1_000_000_000.0 / span).toFloat().coerceIn(1f, 240f)
                    fpsWindowStart = nowNs
                    fpsFrames = 0
                }
            }
        }
    }

    // Compile all 3 real Adreno 825 AGSL GPU Shaders
    val cathedralShader = remember {
        runCatching { RuntimeShader(ShameGpuShaders.MONOLITH_CATHEDRAL_AGSL) }.getOrNull()
    }
    val plaqueShader = remember {
        runCatching { RuntimeShader(ShameGpuShaders.HOLOGRAPHIC_FRACTURE_PLAQUE_AGSL) }.getOrNull()
    }
    val fraudCompareShader = remember {
        runCatching { RuntimeShader(ShameGpuShaders.PIXEL_FRAUD_COMPARE_AGSL) }.getOrNull()
    }

    var selectedCategory by remember { mutableStateOf<ShameCategory?>(null) }
    val expandedMap = remember {
        mutableStateMapOf<Int, Boolean>().apply {
            // Auto-open the top smoking guns immediately on launch so deep failure details hit instantly!
            put(1, true)
            put(2, true)
            put(10, true)
            put(18, true)
            put(46, true)
        }
    }

    val filteredExhibits = remember(selectedCategory) {
        val cat = selectedCategory
        if (cat == null) ShameMonumentData.exhibits
        else ShameMonumentData.exhibits.filter { it.category == cat }
    }

    val approxScrollPx by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex * 260f + listState.firstVisibleItemScrollOffset
        }
    }

    fun triggerCondemnedRefusal(featureName: String) {
        shockPulse = 1.0f
        val taunt = ShameMonumentData.refusalTaunts[deniedCounter % ShameMonumentData.refusalTaunts.size]
        deniedCounter++
        deniedToast = "[$featureName 永久封印 #$deniedCounter] $taunt"
        try {
            val vm = context.getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0L, 30L, 32L, 55L), intArrayOf(0, 210, 0, 255), -1)
            )
        } catch (_: Throwable) {}
    }

    val tiltX = (sensorTiltX + dragOrbitX).coerceIn(-2.6f, 2.6f)
    val tiltY = (sensorTiltY + dragOrbitY).coerceIn(-1.6f, 1.6f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
    ) {
        // =====================================================================
        // LAYER 1: Fullscreen 120Hz 3D Raymarched Cathedral + Mirror Obsidian Floor
        // =====================================================================
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (cathedralShader != null) {
                cathedralShader.setFloatUniform("uResolution", size.width, size.height)
                cathedralShader.setFloatUniform("uTime", timeSec)
                cathedralShader.setFloatUniform("uTilt", tiltX, tiltY)
                cathedralShader.setFloatUniform("uScroll", if (fullscreen3dMode) 0f else approxScrollPx)
                cathedralShader.setFloatUniform("uPulse", shockPulse)
                cathedralShader.setFloatUniform("uFullscreen", fullscreenAnim)
                drawRect(brush = ShaderBrush(cathedralShader))
            } else {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF1E040C), VoidBlack, Color(0xFF15040A))
                    )
                )
            }
        }

        // =====================================================================
        // FULLSCREEN 3D MONUMENT INSPECTION MODE (100% Pure 120Hz OLED Showcase!)
        // =====================================================================
        if (fullscreen3dMode) {
            FullscreenMonumentOverlay(
                timeSec = timeSec,
                measuredFps = measuredFps,
                tiltX = tiltX,
                tiltY = tiltY,
                onOrbitDrag = { dx, dy ->
                    dragOrbitX = (dragOrbitX + dx * 0.005f).coerceIn(-2.5f, 2.5f)
                    dragOrbitY = (dragOrbitY + dy * 0.005f).coerceIn(-1.5f, 1.5f)
                },
                onTriggerShock = { triggerCondemnedRefusal("3D 恥辱碑") },
                onExitFullscreen = { fullscreen3dMode = false }
            )
            return@Box
        }

        // =====================================================================
        // LAYER 2: Main Scrollable Hall of Infamy Monument + Locked Dock
        // =====================================================================
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            CondemnedHazardRibbon(
                timeSec = timeSec,
                measuredFps = measuredFps,
                onOpenFullscreen3d = { fullscreen3dMode = true }
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1) Interactive 3D Shattered Monolith + Broken Aperture + Voronoi Engraved Crest
                item(key = "hero_monument") {
                    HeroMonolithStage(
                        timeSec = timeSec,
                        measuredFps = measuredFps,
                        tiltX = tiltX,
                        tiltY = tiltY,
                        plaqueShader = plaqueShader,
                        onOrbitDrag = { dx, dy ->
                            dragOrbitX = (dragOrbitX + dx * 0.0045f).coerceIn(-2.4f, 2.4f)
                            dragOrbitY = (dragOrbitY + dy * 0.0045f).coerceIn(-1.5f, 1.5f)
                        },
                        onEnterFullscreen3d = { fullscreen3dMode = true }
                    )
                }

                // 2) Irony Telemetry + Permanent Indictment Banner
                item(key = "irony_indictment") {
                    IronyAndIndictmentCard(
                        timeSec = timeSec,
                        measuredFps = measuredFps
                    )
                }

                // 3) Forensic Verdict Bento Grid (4 Glowing Arc Gauges)
                item(key = "verdict_dashboard") {
                    ForensicVerdictGrid(
                        timeSec = timeSec,
                        tiltX = tiltX,
                        tiltY = tiltY,
                        plaqueShader = plaqueShader
                    )
                }

                // 4) LIVE INTERACTIVE GPU SPLIT-SCREEN SR-FRAUD COMPARISON SHADER!
                item(key = "live_gpu_sr_compare") {
                    LiveGpuSrFraudCompareCard(
                        timeSec = timeSec,
                        split = compareSplit,
                        onSplitChange = { compareSplit = it.coerceIn(0.08f, 0.92f) },
                        shader = fraudCompareShader
                    )
                }

                // 5) Git Commit Shame Chronology (泥縄開発・恥の年表)
                item(key = "commit_shame_timeline") {
                    CommitShameTimelineCard(timeSec = timeSec)
                }

                // 6) Hall of Infamy Report Card (10 Subsystems: Grades F- / F / Z)
                item(key = "infamy_grades") {
                    HallOfInfamyGradeCard(timeSec = timeSec)
                }

                // 7) Quote-of-Shame Wall (8 Verbatim Lies Stamped in Crimson)
                item(key = "quote_wall") {
                    QuoteOfShameWallCard(timeSec = timeSec)
                }

                // 8) Visual Proof #01: TAA-SR Pipeline X-Ray
                item(key = "xray_taasr") {
                    TaaSrFraudXRayCard(timeSec = timeSec)
                }

                // 9) Visual Proof #02: 8-bit Guillotine Pipeline
                item(key = "xray_8bit") {
                    EightBitGuillotineCard(timeSec = timeSec)
                }

                // 10) Visual Proof #03: BISTA-Log 6.94-bit (123-Level) Collapse & Dead Zebra Chart
                item(key = "chart_bistalog") {
                    BistaLogCollapseVisualCard(timeSec = timeSec)
                }

                // 11) Visual Proof #04: Effective Resolution Collapse Chart
                item(key = "chart_resolution") {
                    ResolutionCollapseChartCard(timeSec = timeSec)
                }

                // 12) Forensic Ledger Header + 6-Category Filter + Expand All
                item(key = "ledger_header") {
                    EvidenceLedgerHeader(
                        selectedCategory = selectedCategory,
                        onSelectCategory = { selectedCategory = it },
                        allExpanded = filteredExhibits.all { expandedMap[it.number] == true },
                        onToggleExpandAll = {
                            val expand = !filteredExhibits.all { expandedMap[it.number] == true }
                            filteredExhibits.forEach { expandedMap[it.number] = expand }
                        }
                    )
                }

                // 13) All 38 Chiseled Evidence Tablets with 5-Part Forensic Anatomy
                items(filteredExhibits, key = { it.number }) { exhibit ->
                    val expanded = expandedMap[exhibit.number] == true
                    EngravedExhibitTablet(
                        exhibit = exhibit,
                        expanded = expanded,
                        timeSec = timeSec,
                        onToggle = { expandedMap[exhibit.number] = !expanded }
                    )
                }

                // 14) Permanent Seal Certificate Footer
                item(key = "final_seal") {
                    PermanentSealCertificateCard(timeSec = timeSec)
                }
            }

            // Escalating Denial Banner
            AnimatedVisibility(
                visible = deniedToast != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CrimsonLaser.copy(alpha = 0.94f))
                        .clickable { deniedToast = null }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = deniedToast.orEmpty(),
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    )
                }
            }

            TerminatedAppDock(
                timeSec = timeSec,
                onTapLocked = ::triggerCondemnedRefusal
            )
        }
    }
}

@Composable
private fun FullscreenMonumentOverlay(
    timeSec: Float,
    measuredFps: Float,
    tiltX: Float,
    tiltY: Float,
    onOrbitDrag: (Float, Float) -> Unit,
    onTriggerShock: () -> Unit,
    onExitFullscreen: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onOrbitDrag(dragAmount.x, dragAmount.y)
                }
            }
    ) {
        // Fullscreen 3D Broken Aperture + Dual Cage + 72 Rising Embers + Laser Sweep
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.48f
            val scale = min(size.width, size.height) * 0.34f
            val rotY = timeSec * 0.65f + tiltX * 1.25f
            val rotX = 0.25f + sin(timeSec * 0.4f) * 0.14f + tiltY * 0.65f

            drawForensicCornerBrackets(size.width, size.height, MoltenGold.copy(alpha = 0.55f))
            drawBrokenApertureIris(cx, cy, scale * 1.48f, timeSec)
            drawOrbitalRing(cx, cy, scale * 1.38f, rotY * 0.7f, rotX + 0.85f, CrimsonLaser.copy(alpha = 0.45f), 2.0f)
            drawOrbitalRing(cx, cy, scale * 1.16f, -rotY * 0.9f, rotX - 0.65f, MoltenGold.copy(alpha = 0.58f), 1.6f)
            drawProjected3DMonumentCage(cx, cy, scale, rotY, rotX, timeSec)
            drawVolumetricEmbers(size.width, size.height, cx, timeSec, count = 72)
        }

        // Top HUD bar
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            HudTag("REAL %.0fHz RAYMARCH + MIRROR".format(measuredFps), MoltenGold)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(CrimsonLaser.copy(alpha = 0.85f))
                    .border(1.dp, ChampagneGold, RoundedCornerShape(8.dp))
                    .clickable(onClick = onExitFullscreen)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "証拠台帳へ戻る ✕",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Bottom Holographic Engraved Crest floating over the reflective floor
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = ShameMonumentData.MONUMENT_TITLE_TOP,
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(ChampagneGold, MoltenGold, CrimsonLaser, ChampagneGold)),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 5.sp,
                    fontFamily = FontFamily.Monospace,
                    shadow = Shadow(CrimsonLaser, Offset(0f, 0f), 24f)
                )
            )
            Text(
                text = ShameMonumentData.MONUMENT_TITLE_MAIN,
                style = TextStyle(
                    brush = Brush.verticalGradient(listOf(Color.White, ChampagneGold, MoltenGold, CrimsonLaser)),
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 10.sp,
                    shadow = Shadow(CrimsonLaser, Offset(0f, 0f), 36f)
                )
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "46件の張りぼて・破綻を完全立証済 • 高解像実装率 0.0% • テスト 0 本 • 永久使用不可",
                color = ChampagneGold.copy(alpha = 0.9f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .border(1.dp, CrimsonLaser, RoundedCornerShape(10.dp))
                    .clickable(onClick = onTriggerShock)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "⚡ 封印衝撃波パルスを発射（指ドラッグ／傾きで3D回転）",
                    color = CrimsonLaser,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun CondemnedHazardRibbon(
    timeSec: Float,
    measuredFps: Float,
    onOpenFullscreen3d: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xEB0A0308))
            .drawBehind {
                val stripeW = 24f
                val shift = (timeSec * 42f) % (stripeW * 2f)
                var x = -stripeW * 2f + shift
                while (x < size.width + stripeW * 2f) {
                    val p = Path().apply {
                        moveTo(x, 0f)
                        lineTo(x + stripeW * 0.55f, 0f)
                        lineTo(x + stripeW * 0.15f, size.height)
                        lineTo(x - stripeW * 0.40f, size.height)
                        close()
                    }
                    drawPath(p, color = CrimsonLaser.copy(alpha = 0.13f))
                    x += stripeW * 2f
                }
                drawLine(
                    brush = Brush.horizontalGradient(listOf(CrimsonDeep, CrimsonLaser, MoltenGold, CrimsonLaser, CrimsonDeep)),
                    start = Offset(0f, size.height - 1.5f),
                    end = Offset(size.width, size.height - 1.5f),
                    strokeWidth = 2.5f
                )
            }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val pulse = 0.4f + 0.6f * sin(timeSec * 6.5f)
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(CrimsonLaser.copy(alpha = pulse))
                )
                Text(
                    text = "LOCKED • 46件立証 • %.0fFPS".format(measuredFps),
                    color = CrimsonLaser,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(MoltenGold.copy(alpha = 0.18f))
                    .border(1.dp, MoltenGold.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                    .clickable(onClick = onOpenFullscreen3d)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "✦ 3D全画面拝観",
                    color = ChampagneGold,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun HeroMonolithStage(
    timeSec: Float,
    measuredFps: Float,
    tiltX: Float,
    tiltY: Float,
    plaqueShader: RuntimeShader?,
    onOrbitDrag: (Float, Float) -> Unit,
    onEnterFullscreen3d: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Upper 3D Interactive Cathedral Viewport (exposing raymarched twin monolith + mirror floor behind!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(
                    width = 1.2.dp,
                    brush = Brush.linearGradient(
                        listOf(MoltenGold.copy(alpha = 0.7f), CrimsonLaser, ChampagneGold.copy(alpha = 0.5f))
                    ),
                    shape = RoundedCornerShape(18.dp)
                )
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onOrbitDrag(dragAmount.x, dragAmount.y)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.48f
                val scale = min(size.width, size.height) * 0.37f
                val rotY = timeSec * 0.65f + tiltX * 1.25f
                val rotX = 0.25f + sin(timeSec * 0.4f) * 0.12f + tiltY * 0.62f

                drawForensicCornerBrackets(size.width, size.height, MoltenGold.copy(alpha = 0.60f))
                drawBrokenApertureIris(cx, cy, scale * 1.44f, timeSec)
                drawOrbitalRing(cx, cy, scale * 1.38f, rotY * 0.7f, rotX + 0.85f, CrimsonLaser.copy(alpha = 0.48f), 1.8f)
                drawOrbitalRing(cx, cy, scale * 1.15f, -rotY * 0.9f, rotX - 0.65f, MoltenGold.copy(alpha = 0.56f), 1.4f)
                drawOrbitalRing(cx, cy, scale * 0.92f, rotY * 1.3f, rotX + 0.15f, Color(0xFFFF6E87).copy(alpha = 0.38f), 1.1f)
                drawProjected3DMonumentCage(cx, cy, scale, rotY, rotX, timeSec)
                drawVolumetricEmbers(size.width, size.height, cx, timeSec, count = 56)

                // Precision Laser Engraving Scan Beam
                val scanFrac = ((timeSec * 0.28f) % 1.35f) - 0.15f
                if (scanFrac in 0f..1f) {
                    val sy = size.height * scanFrac
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, CrimsonLaser.copy(alpha = 0.30f), Color.Transparent),
                            startY = sy - 20f,
                            endY = sy + 20f
                        ),
                        topLeft = Offset(0f, sy - 20f),
                        size = Size(size.width, 40f),
                        blendMode = BlendMode.Plus
                    )
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, CrimsonLaser, ChampagneGold, CrimsonLaser, Color.Transparent)
                        ),
                        start = Offset(0f, sy),
                        end = Offset(size.width, sy),
                        strokeWidth = 2.2f,
                        blendMode = BlendMode.Plus
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HudTag("RAYMARCH %.0fHz".format(measuredFps), MoltenGold)
                HudTag("MIRROR FLOOR", CrimsonLaser)
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, MoltenGold.copy(alpha = 0.75f), RoundedCornerShape(6.dp))
                    .clickable(onClick = onEnterFullscreen3d)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "⛶ 3D全画面で回転拝観",
                    color = ChampagneGold,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Voronoi-Fractured Brushed Titanium & Iridescent Foil Engraved Crest Plaque
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .drawBehind {
                    if (plaqueShader != null) {
                        plaqueShader.setFloatUniform("uResolution", size.width, size.height)
                        plaqueShader.setFloatUniform("uTime", timeSec)
                        plaqueShader.setFloatUniform("uTilt", tiltX, tiltY)
                        drawRect(brush = ShaderBrush(plaqueShader))
                    } else {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF1D0912), Color(0xFF0C0A14), Color(0xFF1B100A))
                            )
                        )
                    }
                }
                .border(
                    width = 1.6.dp,
                    brush = Brush.linearGradient(listOf(MoltenGold, CrimsonLaser, ChampagneGold, CrimsonLaser)),
                    shape = RoundedCornerShape(18.dp)
                )
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(CrimsonLaser.copy(alpha = 0.26f))
                        .border(1.dp, CrimsonLaser, RoundedCornerShape(4.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "✦ 歴史的虚偽実装 永久記念碑 • CASE #A-III ✦",
                        color = ChampagneGold,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.4.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = ShameMonumentData.MONUMENT_TITLE_TOP,
                    style = TextStyle(
                        brush = Brush.linearGradient(
                            colors = listOf(ChampagneGold, MoltenGold, Color(0xFFFF6D22), ChampagneGold)
                        ),
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 4.5.sp,
                        fontFamily = FontFamily.Monospace,
                        shadow = Shadow(CrimsonLaser.copy(alpha = 0.9f), Offset(0f, 2f), 20f)
                    ),
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(2.dp))

                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = ShameMonumentData.MONUMENT_TITLE_MAIN,
                        style = TextStyle(
                            color = CrimsonLaser.copy(alpha = 0.55f),
                            fontSize = 50.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 9.sp,
                            shadow = Shadow(CrimsonLaser, Offset(0f, 0f), 36f)
                        ),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = ShameMonumentData.MONUMENT_TITLE_MAIN,
                        style = TextStyle(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.White, ChampagneGold, MoltenGold, CrimsonLaser)
                            ),
                            fontSize = 50.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 9.sp,
                            shadow = Shadow(Color.Black, Offset(0f, 4f), 10f)
                        ),
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(modifier = Modifier.fillMaxWidth(0.88f), color = MoltenGold.copy(alpha = 0.4f))
                Spacer(Modifier.height(8.dp))

                Text(
                    text = ShameMonumentData.MONUMENT_SUBTITLE,
                    color = TextIvory,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = ShameMonumentData.LOCKDOWN_BANNER,
                    color = CrimsonLaser,
                    fontSize = 8.8.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun IronyAndIndictmentCard(timeSec: Float, measuredFps: Float) {
    val borderGlow = 0.55f + 0.45f * sin(timeSec * 3.0f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xDE13070E))
            .border(1.2.dp, CrimsonLaser.copy(alpha = borderGlow), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "⚖ 永久恥辱宣告書 & 皮肉テレメトリ",
                color = MoltenGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
            HudTag("皮肉度: ∞%", CrimsonLaser)
        }

        Text(
            text = ShameMonumentData.INDICTMENT_PROCLAMATION,
            color = TextIvory.copy(alpha = 0.92f),
            fontSize = 11.5.sp,
            lineHeight = 17.sp
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(ObsidianRecessed)
                    .border(1.dp, CrimsonLaser.copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                    .padding(9.dp)
            ) {
                Text("本編「偽TAA-SR」の実態", color = CrimsonLaser, fontSize = 9.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(2.dp))
                Text("バイリニア + 5tap引き算\n+ 同一outUv残像混色", color = TextAsh, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 13.5.sp)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(ObsidianRecessed)
                    .border(1.dp, MoltenGold.copy(alpha = 0.7f), RoundedCornerShape(9.dp))
                    .padding(9.dp)
            ) {
                Text("この恥辱碑のGPU実稼働", color = MoltenGold, fontSize = 9.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(2.dp))
                Text("36stepレイマーチ+鏡面反射\n+Voronoi箔 @ %.0fFPS".format(measuredFps), color = ChampagneGold, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 13.5.sp)
            }
        }
    }
}

@Composable
private fun LiveGpuSrFraudCompareCard(
    timeSec: Float,
    split: Float,
    onSplitChange: (Float) -> Unit,
    shader: RuntimeShader?
) {
    ForensicDiagramContainer(
        badge = "INTERACTIVE 120Hz GPU PROOF — 指で左右ドラッグ比較",
        title = "実機GPU再現: 左「GEMINI 4 NEON 偽TAA-SR」vs 右「公称4K 10-bit」",
        subtitle = "bista_isp_yuv.comp の4×クロップ・バイリニア・5tap過強調・同一UV残像・rgba8量子化をリアルタイム再現"
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(195.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.2.dp, MoltenGold.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        onSplitChange(split + dragAmount / size.width.coerceAtLeast(1))
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (shader != null) {
                    shader.setFloatUniform("uResolution", size.width, size.height)
                    shader.setFloatUniform("uTime", timeSec)
                    shader.setFloatUniform("uSplit", split)
                    drawRect(brush = ShaderBrush(shader))
                } else {
                    drawRect(ObsidianRecessed)
                }

                // Interactive glowing circular drag handle centered on split laser
                val sx = size.width * split
                val cy = size.height * 0.5f
                drawCircle(CrimsonLaser.copy(alpha = 0.45f), radius = 19.dp.toPx(), center = Offset(sx, cy), blendMode = BlendMode.Plus)
                drawCircle(Color(0xFF14080E), radius = 13.dp.toPx(), center = Offset(sx, cy))
                drawCircle(ChampagneGold, radius = 13.dp.toPx(), center = Offset(sx, cy), style = Stroke(width = 2.dp.toPx()))
                // Left/right arrows inside handle
                drawLine(ChampagneGold, Offset(sx - 6.dp.toPx(), cy), Offset(sx - 2.dp.toPx(), cy - 4.dp.toPx()), 2f)
                drawLine(ChampagneGold, Offset(sx - 6.dp.toPx(), cy), Offset(sx - 2.dp.toPx(), cy + 4.dp.toPx()), 2f)
                drawLine(ChampagneGold, Offset(sx + 6.dp.toPx(), cy), Offset(sx + 2.dp.toPx(), cy - 4.dp.toPx()), 2f)
                drawLine(ChampagneGold, Offset(sx + 6.dp.toPx(), cy), Offset(sx + 2.dp.toPx(), cy + 4.dp.toPx()), 2f)
            }

            // Corner labels
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                HudTag("◀ 実装: 偽TAA-SR (ぼけ+輪郭偽色+8bit)", CrimsonLaser)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                HudTag("公称した4K 10-bit 光学解像 ▶", MoltenGold)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "◀ 境界レーザーを左右にドラッグすると、バイリニア拡大＋5タップ輪郭リンギング＋8-bitバンディングの醜悪さが一目瞭然",
            color = TextAsh,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun CommitShameTimelineCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "GIT CHRONOLOGY OF FAILURE — 泥縄開発・恥の年表",
        title = "全5コミット失敗史：虚構ベンチ → 起動即死 → R8放棄 → 「Zero-Bug」大法螺",
        subtitle = "git log 実履歴（cfe6449 → ad46458 → 328ba59 → 08e64cf → 46件永久封印）"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShameMonumentData.commitShameTimeline.forEachIndexed { idx, entry ->
                val isFinal = idx == ShameMonumentData.commitShameTimeline.lastIndex
                val accent = if (isFinal) MoltenGold else CrimsonLaser
                val pulse = 0.65f + 0.35f * sin(timeSec * 3.8f + idx * 0.9f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Glowing vertical forensic spine & beacon
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(18.dp)
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.28f * pulse))
                                .border(1.8.dp, accent, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (isFinal) ChampagneGold else CrimsonLaser)
                            )
                        }
                        if (!isFinal) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(108.dp)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(accent.copy(alpha = 0.85f), CrimsonDeep.copy(alpha = 0.30f))
                                        )
                                    )
                            )
                        }
                    }

                    // Commit Failure Tablet
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianRecessed)
                            .border(1.dp, accent.copy(alpha = if (isFinal) 0.78f else 0.45f), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                HudTag(entry.commitHash, MoltenGold)
                                Text(
                                    text = "${entry.prTag} • ${entry.diffStat}",
                                    color = TextAsh,
                                    fontSize = 8.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .graphicsLayer { rotationZ = -4.5f }
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(accent.copy(alpha = 0.22f))
                                    .border(1.2.dp, accent.copy(alpha = pulse), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                            ) {
                                Text(
                                    text = entry.shameVerdict,
                                    color = if (isFinal) ChampagneGold else CrimsonLaser,
                                    fontSize = 8.2.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Text(
                            text = entry.dateLabel,
                            color = ChampagneGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text(
                            text = entry.grandioseTitle,
                            color = TextAsh,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            textDecoration = if (isFinal) TextDecoration.None else TextDecoration.LineThrough,
                            lineHeight = 13.5.sp
                        )
                        Text(
                            text = entry.detailedFailure,
                            color = TextIvory.copy(alpha = 0.92f),
                            fontSize = 10.5.sp,
                            lineHeight = 15.5.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HallOfInfamyGradeCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "HALL OF INFAMY REPORT CARD (12 SUBSYSTEMS)",
        title = "GEMINI 4 NEON 全12領域 恥辱査定表（総合評価: F- / 永久封印）",
        subtitle = "公称スペックと全14,269行・CI・Gradle・CMakeの実コードを突き合わせた公式査定番付"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            ShameMonumentData.infamyGrades.forEachIndexed { idx, row ->
                val gradeCol = if (row.grade == "Z") GradeVoidPurple else CrimsonLaser
                val pulse = 0.72f + 0.28f * sin(timeSec * 3.2f + idx * 0.7f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(ObsidianRecessed)
                        .border(1.dp, gradeCol.copy(alpha = 0.42f), RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(gradeCol.copy(alpha = 0.22f * pulse))
                            .border(1.4.dp, gradeCol, RoundedCornerShape(7.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = row.grade,
                            color = gradeCol,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = row.systemName,
                            color = TextIvory,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = row.verdict,
                            color = TextAsh,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteOfShameWallCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "WALL OF LIES — 本人の大言壮語 vs 現実 (10 ITEMS)",
        title = "GEMINI 4 NEON 自身の README / 設計書 / コミット 虚言アーカイブ",
        subtitle = "リポジトリに残された誇大記述10件へ真実の焼印を永久押印"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            ShameMonumentData.quoteOfShameWall.forEachIndexed { idx, q ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianRecessed)
                        .border(1.dp, SlateBorder, RoundedCornerShape(10.dp))
                        .padding(11.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = q.sourceDoc,
                                color = MoltenGold.copy(alpha = 0.85f),
                                fontSize = 8.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            // Angled crimson condemnation rubber stamp!
                            val glow = 0.78f + 0.22f * sin(timeSec * 4.0f + idx)
                            Box(
                                modifier = Modifier
                                    .graphicsLayer { rotationZ = -6.5f }
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(CrimsonLaser.copy(alpha = 0.20f))
                                    .border(1.5.dp, CrimsonLaser.copy(alpha = glow), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "【${q.stampVerdict}】",
                                    color = CrimsonLaser,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        Text(
                            text = q.grandioseQuote,
                            color = TextAsh,
                            fontSize = 11.sp,
                            textDecoration = TextDecoration.LineThrough,
                            lineHeight = 15.5.sp
                        )
                        Text(
                            text = "▶ 真実: ${q.brutalTruth}",
                            color = TextIvory,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ForensicVerdictGrid(
    timeSec: Float,
    tiltX: Float,
    tiltY: Float,
    plaqueShader: RuntimeShader?
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VerdictGaugeTile(
                modifier = Modifier.weight(1f),
                label = "高解像・超解像 実装率",
                bigValue = "0.0%",
                subValue = "0 / 8 機能 (全張りぼて)",
                gaugeFraction = 0.0f,
                accent = CrimsonLaser,
                timeSec = timeSec,
                tiltX = tiltX,
                tiltY = tiltY,
                plaqueShader = plaqueShader
            )
            VerdictGaugeTile(
                modifier = Modifier.weight(1f),
                label = "BISTA-Log 実効深度",
                bigValue = "6.94bit",
                subValue = "123階調/8bit・ゼブラ0%",
                gaugeFraction = 0.69f,
                accent = EmberOrange,
                timeSec = timeSec,
                tiltX = tiltX,
                tiltY = tiltY,
                plaqueShader = plaqueShader
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VerdictGaugeTile(
                modifier = Modifier.weight(1f),
                label = "自動テスト / 消滅モジュール",
                bigValue = "0本/3虚",
                subValue = "Unitテスト0・R8全除外",
                gaugeFraction = 0.05f,
                accent = MoltenGold,
                timeSec = timeSec,
                tiltX = tiltX,
                tiltY = tiltY,
                plaqueShader = plaqueShader
            )
            VerdictGaugeTile(
                modifier = Modifier.weight(1f),
                label = "徹底調査 立証件数",
                bigValue = "46 件",
                subValue = "全14,269行 徹底解剖済",
                gaugeFraction = 1.0f,
                accent = CrimsonLaser,
                timeSec = timeSec,
                tiltX = tiltX,
                tiltY = tiltY,
                plaqueShader = plaqueShader
            )
        }
    }
}

@Composable
private fun VerdictGaugeTile(
    modifier: Modifier,
    label: String,
    bigValue: String,
    subValue: String,
    gaugeFraction: Float,
    accent: Color,
    timeSec: Float,
    tiltX: Float,
    tiltY: Float,
    plaqueShader: RuntimeShader?
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .drawBehind {
                if (plaqueShader != null) {
                    plaqueShader.setFloatUniform("uResolution", size.width, size.height)
                    plaqueShader.setFloatUniform("uTime", timeSec)
                    plaqueShader.setFloatUniform("uTilt", tiltX, tiltY)
                    drawRect(brush = ShaderBrush(plaqueShader))
                } else {
                    drawRect(ObsidianCard)
                }
            }
            .border(1.dp, accent.copy(alpha = 0.50f), RoundedCornerShape(14.dp))
            .padding(11.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Canvas(modifier = Modifier.size(42.dp)) {
                val stroke = 4.5.dp.toPx()
                val pad = stroke * 0.6f
                val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                drawArc(
                    color = Color.White.copy(alpha = 0.10f),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                val sweep = (270f * gaugeFraction).coerceAtLeast(8f)
                drawArc(
                    brush = Brush.sweepGradient(listOf(accent, MoltenGold, accent)),
                    startAngle = 135f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                val tickAng = (timeSec * 1.6f) % (2f * PI.toFloat())
                val r = arcSize.width * 0.34f
                drawCircle(
                    accent.copy(alpha = 0.85f),
                    radius = 2.4f,
                    center = Offset(center.x + cos(tickAng) * r, center.y + sin(tickAng) * r)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(label, color = TextAsh, fontSize = 8.8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(bigValue, color = accent, fontSize = 19.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                Text(subValue, color = TextIvory.copy(alpha = 0.82f), fontSize = 8.2.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TaaSrFraudXRayCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "VISUAL PROOF #01",
        title = "「TAA-SR 超解像」解剖 X-RAY — 動き補償ゼロの同一UV残像ブレンド",
        subtitle = "bista_isp_yuv.comp:L148-L227 / bista_isp_raw.comp:L252-L297"
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianRecessed)
        ) {
            val w = size.width
            val h = size.height
            val step = 18.dp.toPx()
            var gx = step
            while (gx < w) {
                drawLine(Color.White.copy(alpha = 0.04f), Offset(gx, 0f), Offset(gx, h), 1f)
                gx += step
            }
            var gy = step
            while (gy < h) {
                drawLine(Color.White.copy(alpha = 0.04f), Offset(0f, gy), Offset(w, gy), 1f)
                gy += step
            }

            val topY = h * 0.28f
            val botY = h * 0.73f
            val nodeW = w * 0.25f
            val nodeH = 34.dp.toPx()
            val xs = listOf(w * 0.05f, w * 0.375f, w * 0.70f)

            for (x in xs) {
                drawRoundRect(Color(0xFF1F0C12), Offset(x, topY - nodeH / 2f), Size(nodeW, nodeH), CornerRadius(8f, 8f))
                drawRoundRect(
                    CrimsonLaser.copy(alpha = 0.45f),
                    Offset(x, topY - nodeH / 2f),
                    Size(nodeW, nodeH),
                    CornerRadius(8f, 8f),
                    style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), timeSec * 18f))
                )
            }
            drawLine(CrimsonLaser.copy(alpha = 0.88f), Offset(w * 0.03f, topY - nodeH * 0.48f), Offset(w * 0.97f, topY + nodeH * 0.48f), 3f)
            drawLine(CrimsonLaser.copy(alpha = 0.88f), Offset(w * 0.03f, topY + nodeH * 0.48f), Offset(w * 0.97f, topY - nodeH * 0.48f), 3f)

            for (i in 0 until 2) {
                val startX = xs[i] + nodeW
                val endX = xs[i + 1]
                drawLine(MoltenGold.copy(alpha = 0.5f), Offset(startX, botY), Offset(endX, botY), 2.5f)
                val pulseFrac = (timeSec * 0.95f + i * 0.35f) % 1f
                val px = startX + (endX - startX) * pulseFrac
                drawCircle(MoltenGold, 5.5f, Offset(px, botY), blendMode = BlendMode.Plus)
                drawCircle(CrimsonLaser.copy(alpha = 0.45f), 12f, Offset(px, botY), blendMode = BlendMode.Plus)
            }

            val loopCx = xs[2] + nodeW * 0.5f
            val loopTop = botY - nodeH * 0.5f - 16.dp.toPx()
            drawArc(
                CrimsonLaser, 190f, 160f, false,
                Offset(loopCx - 24.dp.toPx(), loopTop),
                Size(48.dp.toPx(), 26.dp.toPx()),
                style = Stroke(2.2f, cap = StrokeCap.Round)
            )

            for ((idx, x) in xs.withIndex()) {
                val borderCol = if (idx == 2) CrimsonLaser else MoltenGold
                drawRoundRect(Color(0xFF16111B), Offset(x, botY - nodeH / 2f), Size(nodeW, nodeH), CornerRadius(8f, 8f))
                drawRoundRect(borderCol, Offset(x, botY - nodeH / 2f), Size(nodeW, nodeH), CornerRadius(8f, 8f), style = Stroke(2f))
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PipelineLegendPill("✕ 嘘: Optical Flow", "未実装 (0行)", CrimsonLaser, Modifier.weight(1f), struck = true)
            PipelineLegendPill("✕ 嘘: 再投影/位相蓄積", "未実装 (0行)", CrimsonLaser, Modifier.weight(1f), struck = true)
            PipelineLegendPill("✕ 嘘: 高周波MFSR", "未実装 (0行)", CrimsonLaser, Modifier.weight(1f), struck = true)
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PipelineLegendPill("① UVデジタル切抜", "effZoom 単純縮小", MoltenGold, Modifier.weight(1f))
            PipelineLegendPill("② バイリニア拡大", "VK_FILTER_LINEAR", MoltenGold, Modifier.weight(1f))
            PipelineLegendPill("③ 同一UV残像混色", "texture(Hist,outUv)", CrimsonLaser, Modifier.weight(1f))
        }
    }
}

@Composable
private fun EightBitGuillotineCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "VISUAL PROOF #02",
        title = "「10-bit / 12-bit 階調」8-bit ギロチン切断 ＋ HLG10 二重色域破壊",
        subtitle = "bista_isp_raw.comp:L16 / bista_isp_yuv.comp:L193-L208 / bista_vulkan_engine.cpp:L575"
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianRecessed)
        ) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            val cutX = w * 0.44f

            drawRect(
                brush = Brush.horizontalGradient(listOf(Color(0xFF0A1624), Color(0xFF225B7A), MoltenGold), 16f, cutX - 10f),
                topLeft = Offset(16f, midY - 22.dp.toPx()),
                size = Size(cutX - 26f, 44.dp.toPx())
            )

            val bands = 8
            val rightStart = cutX + 12f
            val rightW = (w - rightStart - 16f).coerceAtLeast(20f)
            val bandW = rightW / bands
            for (b in 0 until bands) {
                val frac = b / (bands - 1f)
                drawRect(
                    color = Color(0.08f + frac * 0.78f, 0.05f + frac * 0.14f, 0.10f + frac * 0.18f, 1f),
                    topLeft = Offset(rightStart + b * bandW, midY - 14.dp.toPx()),
                    size = Size(bandW - 1.5f, 28.dp.toPx())
                )
            }

            val bladePulse = 0.55f + 0.45f * sin(timeSec * 5.0f)
            drawLine(CrimsonLaser.copy(alpha = 0.38f * bladePulse), Offset(cutX, 0f), Offset(cutX, h), 14f, blendMode = BlendMode.Plus)
            drawLine(CrimsonLaser, Offset(cutX, 0f), Offset(cutX, h), 3f)
            for (i in 0 until 10) {
                val s = (timeSec * 1.9f + i * 0.11f) % 1f
                drawCircle(
                    ChampagneGold.copy(alpha = (1f - s) * 0.92f),
                    radius = 2.5f,
                    center = Offset(cutX + cos(i * 1.7f) * s * 30f, midY + sin(i * 2.3f) * s * 34f),
                    blendMode = BlendMode.Plus
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("RAW16 / HLG10 入力", color = MoltenGold, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("✂ rgba8切断+Rec2020二重掛け", color = CrimsonLaser, fontSize = 9.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
            Text("10-bit空箱", color = TextAsh, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun BistaLogCollapseVisualCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "VISUAL PROOF #03 — 数学的完全破綻グラフ",
        title = "「10-bit BISTA-Log」実質 6.94-bit (123階調) 崩壊 ＆ ゼブラ永久0%",
        subtitle = "bista_isp_yuv.comp:L85-L91, L258-L278 — lin∈[0,1] は rgba8 の 19..141 しか使えず上位45%が死領域"
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianRecessed)
        ) {
            val w = size.width
            val h = size.height
            val padX = 12.dp.toPx()
            val barTop = 24.dp.toPx()
            val barH = 44.dp.toPx()
            val barW = w - padX * 2f

            // 8-bit 0..255 full bar background
            drawRoundRect(Color(0xFF150E1B), Offset(padX, barTop), Size(barW, barH), CornerRadius(6f, 6f))

            // Dead lower zone 0..18 (7.3%)
            val x19 = padX + barW * (19f / 255f)
            drawRect(Color(0xFF28121B), Offset(padX, barTop), Size(x19 - padX, barH))

            // ONLY usable BISTA-Log zone: 19..141 (123 levels = 6.94-bit!)
            val x141 = padX + barW * (141f / 255f)
            drawRect(
                brush = Brush.horizontalGradient(listOf(Color(0xFF1C3552), MoltenGold, ChampagneGold), x19, x141),
                topLeft = Offset(x19, barTop),
                size = Size(x141 - x19, barH)
            )
            // Discrete posterization ticks inside 19..141
            val ticks = 18
            for (t in 1 until ticks) {
                val tx = x19 + (x141 - x19) * (t.toFloat() / ticks)
                drawLine(Color.Black.copy(alpha = 0.28f), Offset(tx, barTop), Offset(tx, barTop + barH), 1f)
            }

            // Massive 45% UNUSED DEAD VOID 142..255 (requires lin = 1..222 which 0EV camera NEVER outputs!)
            val deadW = (padX + barW) - x141
            val pulse = 0.45f + 0.55f * sin(timeSec * 4.5f)
            drawRect(CrimsonLaser.copy(alpha = 0.16f * pulse), Offset(x141, barTop), Size(deadW, barH))
            // Diagonal hazard hatch inside dead void
            var hx = x141
            while (hx < padX + barW) {
                drawLine(
                    CrimsonLaser.copy(alpha = 0.30f),
                    Offset(hx, barTop + barH),
                    Offset((hx + 16f).coerceAtMost(padX + barW), barTop),
                    1.4f
                )
                hx += 12f
            }

            // Max +3 EV ceiling marker (0.726 = code 185)
            val x185 = padX + barW * 0.726f
            drawLine(EmberOrange.copy(alpha = 0.85f), Offset(x185, barTop - 8f), Offset(x185, barTop + barH + 8f), 2f)

            // UNREACHABLE Zebra threshold 0.94 (code 240, needs lin = 107.55!)
            val x240 = padX + barW * 0.94f
            drawLine(CrimsonLaser.copy(alpha = 0.45f * pulse), Offset(x240, 6f), Offset(x240, h - 6f), 10f, blendMode = BlendMode.Plus)
            drawLine(CrimsonLaser, Offset(x240, 6f), Offset(x240, h - 6f), 2.5f)

            // Outer frame
            drawRoundRect(SlateBorder, Offset(padX, barTop), Size(barW, barH), CornerRadius(6f, 6f), style = Stroke(1.2f))

            // Animated scan dot bouncing strictly inside 19..141 (trapped!)
            val bounce = 0.5f + 0.5f * sin(timeSec * 2.4f)
            val dotX = x19 + (x141 - x19) * bounce
            drawCircle(Color.White, 4.5f, Offset(dotX, barTop + barH * 0.5f), blendMode = BlendMode.Plus)
            drawCircle(MoltenGold.copy(alpha = 0.5f), 10f, Offset(dotX, barTop + barH * 0.5f), blendMode = BlendMode.Plus)
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PipelineLegendPill("有効 19..141 (123段)", "実質 6.94-bit (88%喪失)", MoltenGold, Modifier.weight(1f))
            PipelineLegendPill("+3EV上限 0.726", "最大増感でも届かず", EmberOrange, Modifier.weight(1f))
            PipelineLegendPill("ゼブラ 0.94 (lin=107.6)", "数学的に永久0%無反応", CrimsonLaser, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ResolutionCollapseChartCard(timeSec: Float) {
    ForensicDiagramContainer(
        badge = "VISUAL PROOF #04",
        title = "公称 4K / 8K / 200MP vs 実際の有効ソース解像度 崩壊グラフ",
        subtitle = "ハイパージンバル強制クロップ＋60fps自爆除外＋実装0行の実態"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShameMonumentData.resolutionComparison.forEachIndexed { index, item ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(item.label, color = if (item.isZeroImpl) CrimsonLaser else TextIvory, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text(
                            item.actualPxLabel,
                            color = when {
                                index == 0 -> ChampagneGold
                                item.isZeroImpl -> CrimsonLaser
                                else -> MoltenGold
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF140D18))
                    ) {
                        val barW = size.width * item.ratioTo4k
                        if (item.isZeroImpl) {
                            val blink = 0.45f + 0.55f * sin(timeSec * 6f)
                            drawRect(CrimsonLaser.copy(alpha = 0.28f * blink), size = size)
                            drawRect(CrimsonLaser, size = size, style = Stroke(2f))
                        } else {
                            val grad = if (index == 0) listOf(MoltenGold, ChampagneGold) else listOf(CrimsonDeep, CrimsonLaser, EmberOrange)
                            drawRoundRect(Brush.horizontalGradient(grad, 0f, max(barW, 1f)), size = Size(barW, size.height), cornerRadius = CornerRadius(4f, 4f))
                            val shimmerX = ((timeSec * 0.55f + index * 0.17f) % 1.3f) * barW
                            drawCircle(Color.White.copy(alpha = 0.48f), 12f, Offset(shimmerX, size.height * 0.5f), blendMode = BlendMode.Plus)
                        }
                    }
                    Text(item.subLabel, color = TextAsh, fontSize = 8.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun ForensicDiagramContainer(
    badge: String,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianCard)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(listOf(CrimsonLaser.copy(alpha = 0.6f), SlateBorder, MoltenGold.copy(alpha = 0.5f))),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(13.dp)
    ) {
        Text(badge, color = MoltenGold, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.3.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(2.dp))
        Text(title, color = TextIvory, fontSize = 13.sp, fontWeight = FontWeight.Black)
        Text(subtitle, color = TextAsh, fontSize = 8.8.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun PipelineLegendPill(title: String, detail: String, accent: Color, modifier: Modifier, struck: Boolean = false) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp)
    ) {
        Text(
            text = title,
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            textDecoration = if (struck) TextDecoration.LineThrough else TextDecoration.None,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(detail, color = TextIvory.copy(alpha = 0.85f), fontSize = 8.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EvidenceLedgerHeader(
    selectedCategory: ShameCategory?,
    onSelectCategory: (ShameCategory?) -> Unit,
    allExpanded: Boolean,
    onToggleExpandAll: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("ENGRAVED FORENSIC LEDGER", color = MoltenGold, fontSize = 9.5.sp, fontWeight = FontWeight.Black, letterSpacing = 1.6.sp, fontFamily = FontFamily.Monospace)
                Text("極限解剖 刻印証拠全集（全46件）", color = TextIvory, fontSize = 15.sp, fontWeight = FontWeight.Black)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(CrimsonLaser.copy(alpha = 0.20f))
                    .border(1.dp, CrimsonLaser.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleExpandAll)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(if (allExpanded) "全折畳 ▲" else "全46件展開 ▼", color = ChampagneGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterPill("ALL (46)", selectedCategory == null, MoltenGold) { onSelectCategory(null) }
            ShameCategory.entries.forEach { cat ->
                val accent = if (cat == ShameCategory.HIGH_RES) CrimsonLaser else MoltenGold
                FilterPill(cat.shortLabel, selectedCategory == cat, accent) { onSelectCategory(cat) }
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.24f) else Color(0xCC110E18))
            .border(1.dp, if (selected) accent else SlateBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, color = if (selected) ChampagneGold else TextAsh, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun EngravedExhibitTablet(
    exhibit: ShameExhibit,
    expanded: Boolean,
    timeSec: Float,
    onToggle: () -> Unit
) {
    val severityColor = when (exhibit.severity) {
        ShameSeverity.TOTAL_FACADE -> CrimsonLaser
        ShameSeverity.ZERO_LINES -> GradeVoidPurple
        ShameSeverity.BIT_FRAUD -> EmberOrange
        ShameSeverity.COLOR_BUG -> Color(0xFFFF3D5A)
        ShameSeverity.MATH_BROKEN -> Color(0xFFFF2E63)
        ShameSeverity.SPEC_VIOLATION -> Color(0xFFFF4081)
        ShameSeverity.SELF_SABOTAGE -> Color(0xFFFF5722)
        ShameSeverity.UI_FORGERY -> Color(0xFFFF2A85)
        ShameSeverity.FAKE_BENCH -> MoltenGold
        ShameSeverity.RIGGED_PASS -> Color(0xFFFFAB00)
        ShameSeverity.SYNC_BROKEN -> Color(0xFFFF6E40)
        ShameSeverity.FALSE_CLAIM -> Color(0xFFFF5252)
        ShameSeverity.HISTORY_SHAME -> Color(0xFFFFCA45)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ObsidianCard)
            .border(
                width = if (expanded) 1.4.dp else 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        severityColor.copy(alpha = if (expanded) 0.92f else 0.48f),
                        SlateBorder,
                        MoltenGold.copy(alpha = if (expanded) 0.65f else 0.25f)
                    )
                ),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onToggle)
            .padding(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("EXHIBIT #%02d".format(exhibit.number), color = MoltenGold, fontSize = 10.5.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                Text("• ${exhibit.category.label}", color = TextAsh, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(severityColor.copy(alpha = 0.20f))
                    .border(1.dp, severityColor.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(exhibit.severity.stamp, color = severityColor, fontSize = 9.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(exhibit.title, color = TextIvory, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 18.sp)
        Spacer(Modifier.height(5.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "📍 ${exhibit.sourceRef}",
                color = ChampagneGold.copy(alpha = 0.86f),
                fontSize = 9.2.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(6.dp))
            Text(if (expanded) "詳細を畳む ▲" else "詳細解剖 ▼", color = severityColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.height(2.dp))
                HorizontalDivider(color = SlateBorder)

                // 1) 公称（嘘）
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("✕ 公称（嘘）:", color = CrimsonLaser, fontSize = 9.5.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Text(exhibit.advertisedClaim, color = TextAsh, fontSize = 11.sp, textDecoration = TextDecoration.LineThrough, lineHeight = 15.sp)
                }

                // 2) コードの実態
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("▶ コードの実態（立証済）:", color = MoltenGold, fontSize = 9.5.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Text(exhibit.actualReality, color = TextIvory, fontSize = 11.5.sp, lineHeight = 16.5.sp)
                }

                // 3) 技術的破綻メカニズム（詳細解剖）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF120E18))
                        .border(1.dp, MoltenGold.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("⚙ 技術的破綻メカニズム（詳細解剖）:", color = ChampagneGold, fontSize = 9.2.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Text(exhibit.mechanismOfFailure, color = TextIvory.copy(alpha = 0.90f), fontSize = 10.8.sp, lineHeight = 16.sp)
                }

                // 4) POCO F7 実機での恥辱的帰結
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1A0810))
                        .border(1.dp, CrimsonLaser.copy(alpha = 0.48f), RoundedCornerShape(8.dp))
                        .padding(9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("💥 POCO F7 実機での恥辱的帰結:", color = CrimsonLaser, fontSize = 9.2.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Text(exhibit.realDeviceImpact, color = Color(0xFFFFD8DF), fontSize = 10.8.sp, lineHeight = 16.sp)
                }

                // 5) 証拠コード抜粋
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("</> 証拠コード抜粋 (${exhibit.sourceRef}):", color = TextAsh, fontSize = 8.8.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianRecessed)
                            .border(1.dp, severityColor.copy(alpha = 0.45f + 0.15f * sin(timeSec * 3f)), RoundedCornerShape(8.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp)
                    ) {
                        Text(exhibit.codeEvidence, color = CodePink, fontSize = 10.sp, lineHeight = 14.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermanentSealCertificateCard(timeSec: Float) {
    val glow = 0.55f + 0.45f * sin(timeSec * 2.6f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xDE12060B))
            .border(1.4.dp, CrimsonLaser.copy(alpha = glow), RoundedCornerShape(16.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("■ PERMANENT DECOMMISSION SEAL ■", color = CrimsonLaser, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.8.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(6.dp))
        Text("GEMINI 4 NEON 最大の恥 — 永久封印証明書", color = ChampagneGold, fontSize = 14.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "本リポジトリ全14,269行・全5コミット・CI・Gradle・CMake・全シェーダを極限解剖した結果、全高解像機能（2×/4× SR・FRONT 4K・50〜200MP PixelShift・MFSR・8K VSR・NPU HyperZoom）を含む計46件の張りぼて・BISTA-Log 6.94-bit崩壊・HLG二重色破壊・16:9クロップ計算ミス・Vulkan仕様違反・音声PCM欠落＆OOM・自動テスト0本・R8全除外・自作自演ベンチマークを完全立証した。よって全カメラ・録画・FGS・Lab権限と実行経路を永久剥奪・封印し、120Hz GPU恥辱記念碑として固定する。",
            color = TextIvory.copy(alpha = 0.88f),
            fontSize = 11.sp,
            lineHeight = 16.5.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text("BUILD: 0.0.0-HALL-OF-SHAME-LOCKED • 46/46 PROVEN • TESTS: 0 • CAMERA: DEAD • FGS: DEAD", color = TextAsh, fontSize = 8.5.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TerminatedAppDock(timeSec: Float, onTapLocked: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xF507040A))
            .drawBehind {
                drawLine(
                    brush = Brush.horizontalGradient(listOf(CrimsonDeep, CrimsonLaser, MoltenGold, CrimsonLaser, CrimsonDeep)),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 2.2f
                )
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val lockPulse = 0.55f + 0.45f * sin(timeSec * 4.2f)
        LockedDockButton("✕ CAMERA", "封印済", CrimsonLaser.copy(alpha = lockPulse), Modifier.weight(1f)) { onTapLocked("CAMERA") }
        LockedDockButton("✕ 4K REC", "永久停止", CrimsonLaser.copy(alpha = lockPulse), Modifier.weight(1f)) { onTapLocked("4K REC") }
        LockedDockButton("✕ DNG", "機能削除", MoltenGold.copy(alpha = 0.78f), Modifier.weight(1f)) { onTapLocked("無音DNG") }
        LockedDockButton("✕ LAB", "閉鎖済", MoltenGold.copy(alpha = 0.78f), Modifier.weight(1f)) { onTapLocked("APEX LAB") }
    }
}

@Composable
private fun LockedDockButton(label: String, status: String, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF150810))
            .border(1.dp, accent.copy(alpha = 0.58f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, color = TextAsh, fontSize = 10.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace, textDecoration = TextDecoration.LineThrough, maxLines = 1)
        Text(status, color = accent, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

@Composable
private fun HudTag(text: String, accent: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.70f))
            .border(1.dp, accent.copy(alpha = 0.60f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
    ) {
        Text(text, color = accent, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

// =============================================================================
// 120Hz 3D Software Projection, Shattered 8-Blade Camera Aperture & Embers
// =============================================================================

private data class Vec3(val x: Float, val y: Float, val z: Float)

private fun rotate3D(v: Vec3, rotY: Float, rotX: Float): Vec3 {
    val cy = cos(rotY)
    val sy = sin(rotY)
    val x1 = v.x * cy - v.z * sy
    val z1 = v.x * sy + v.z * cy

    val cx = cos(rotX)
    val sx = sin(rotX)
    val y2 = v.y * cx - z1 * sx
    val z2 = v.y * sx + z1 * cx
    return Vec3(x1, y2, z2)
}

private fun DrawScope.drawBrokenApertureIris(cx: Float, cy: Float, radius: Float, timeSec: Float) {
    val blades = 8
    val baseRot = timeSec * 0.14f
    // Outer precision lens barrel tick marks (Vernier degree ring)
    for (i in 0 until 36) {
        val a = baseRot + (i / 36f) * 2f * PI.toFloat()
        val inner = if (i % 3 == 0) radius * 0.92f else radius * 0.96f
        val outer = radius * 1.02f
        val col = if (i % 9 == 0) CrimsonLaser.copy(alpha = 0.75f) else MoltenGold.copy(alpha = 0.35f)
        drawLine(
            color = col,
            start = Offset(cx + cos(a) * inner, cy + sin(a) * inner),
            end = Offset(cx + cos(a) * outer, cy + sin(a) * outer),
            strokeWidth = if (i % 3 == 0) 2.0f else 1.1f
        )
    }

    // 8 shattered mechanical iris blades (chord lines forming an aperture with 2 jammed/broken blades!)
    for (b in 0 until blades) {
        val a0 = -baseRot * 1.3f + (b.toFloat() / blades) * 2f * PI.toFloat()
        val a1 = a0 + 1.18f
        val broken = (b == 2 || b == 6)
        val rMod = if (broken) radius * (0.86f + 0.04f * sin(timeSec * 8f)) else radius * 0.90f
        val p0 = Offset(cx + cos(a0) * rMod, cy + sin(a0) * rMod)
        val p1 = Offset(cx + cos(a1) * rMod, cy + sin(a1) * rMod)
        val bladeCol = if (broken) CrimsonLaser.copy(alpha = 0.65f) else MoltenGold.copy(alpha = 0.28f)
        drawLine(bladeCol, p0, p1, strokeWidth = if (broken) 2.2f else 1.2f, blendMode = BlendMode.Plus)
    }

    // Cracked outer red condemnation ring arc
    drawArc(
        color = CrimsonLaser.copy(alpha = 0.45f),
        startAngle = (timeSec * 22f) % 360f,
        sweepAngle = 210f,
        useCenter = false,
        topLeft = Offset(cx - radius * 1.07f, cy - radius * 1.07f),
        size = Size(radius * 2.14f, radius * 2.14f),
        style = Stroke(width = 1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)),
        blendMode = BlendMode.Plus
    )
}

private fun DrawScope.drawProjected3DMonumentCage(
    cx: Float,
    cy: Float,
    scale: Float,
    rotY: Float,
    rotX: Float,
    timeSec: Float
) {
    val rawVerts = listOf(
        Vec3(0f, -1.32f, 0f),
        Vec3(-0.56f, -0.70f, -0.34f),
        Vec3(0.56f, -0.70f, -0.34f),
        Vec3(0.56f, -0.70f, 0.34f),
        Vec3(-0.56f, -0.70f, 0.34f),
        Vec3(-0.72f, 0.72f, -0.44f),
        Vec3(0.72f, 0.72f, -0.44f),
        Vec3(0.72f, 0.72f, 0.44f),
        Vec3(-0.72f, 0.72f, 0.44f),
        Vec3(0f, 1.32f, 0f)
    )
    val edges = listOf(
        0 to 1, 0 to 2, 0 to 3, 0 to 4,
        1 to 2, 2 to 3, 3 to 4, 4 to 1,
        1 to 5, 2 to 6, 3 to 7, 4 to 8,
        5 to 6, 6 to 7, 7 to 8, 8 to 5,
        5 to 9, 6 to 9, 7 to 9, 8 to 9,
        1 to 6, 3 to 8, 2 to 5, 4 to 7
    )

    val proj = rawVerts.map { v ->
        val r = rotate3D(v, rotY, rotX)
        val persp = 3.2f / (3.2f - r.z)
        Triple(cx + r.x * scale * persp, cy + r.y * scale * persp, r.z)
    }

    val pulse = 0.72f + 0.28f * sin(timeSec * 3.8f)
    for ((idx, pair) in edges.withIndex()) {
        val a = proj[pair.first]
        val b = proj[pair.second]
        val depthAlpha = (((a.third + b.third) * 0.25f + 0.65f)).coerceIn(0.20f, 1.0f)
        val isDiag = idx >= 20
        val edgeColor = if (isDiag) CrimsonLaser else MoltenGold

        drawLine(
            color = edgeColor.copy(alpha = depthAlpha * 0.28f * pulse),
            start = Offset(a.first, a.second),
            end = Offset(b.first, b.second),
            strokeWidth = 6.5f,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Plus
        )
        drawLine(
            color = edgeColor.copy(alpha = depthAlpha * 0.92f),
            start = Offset(a.first, a.second),
            end = Offset(b.first, b.second),
            strokeWidth = if (isDiag) 2.0f else 1.5f,
            cap = StrokeCap.Round
        )
    }

    for (p in proj) {
        val dAlpha = ((p.third * 0.35f + 0.75f)).coerceIn(0.3f, 1.0f)
        drawCircle(CrimsonLaser.copy(alpha = dAlpha * 0.48f), 7.5f, Offset(p.first, p.second), blendMode = BlendMode.Plus)
        drawCircle(ChampagneGold.copy(alpha = dAlpha), 2.7f, Offset(p.first, p.second))
    }
}

private fun DrawScope.drawOrbitalRing(
    cx: Float,
    cy: Float,
    radius: Float,
    rotY: Float,
    rotX: Float,
    color: Color,
    strokeWidth: Float
) {
    val segs = 52
    var prev: Offset? = null
    for (i in 0..segs) {
        val ang = (i.toFloat() / segs) * 2f * PI.toFloat()
        val r = rotate3D(Vec3(cos(ang), 0f, sin(ang)), rotY, rotX)
        val persp = 3.2f / (3.2f - r.z * 0.75f)
        val pt = Offset(cx + r.x * radius * persp, cy + r.y * radius * persp)
        if (prev != null) {
            val alpha = (0.35f + 0.65f * ((r.z + 1f) * 0.5f)).coerceIn(0.15f, 1f)
            drawLine(color.copy(alpha = color.alpha * alpha), prev, pt, strokeWidth, blendMode = BlendMode.Plus)
        }
        prev = pt
    }
}

private fun DrawScope.drawVolumetricEmbers(width: Float, height: Float, cx: Float, timeSec: Float, count: Int) {
    for (i in 0 until count) {
        val seed = i * 19.371f
        val speed = 0.14f + (i % 7) * 0.042f
        val life = (timeSec * speed + (seed % 1f)) % 1f
        val px = cx + sin(seed * 3.1f + timeSec * (0.65f + (i % 5) * 0.2f)) * width * 0.45f
        val py = height * (1.06f - life * 1.18f)
        val alpha = sin(life * PI.toFloat()).coerceIn(0f, 1f) * 0.88f
        val r = 1.5f + (i % 4) * 1.15f
        val emberColor = if (i % 3 == 0) MoltenGold else CrimsonLaser
        drawCircle(emberColor.copy(alpha = alpha * 0.34f), r * 4.5f, Offset(px, py), blendMode = BlendMode.Plus)
        drawCircle(ChampagneGold.copy(alpha = alpha), r, Offset(px, py), blendMode = BlendMode.Plus)
    }
}

private fun DrawScope.drawForensicCornerBrackets(width: Float, height: Float, color: Color) {
    val pad = 12f
    val len = 26f
    val sw = 2.2f
    drawLine(color, Offset(pad, pad), Offset(pad + len, pad), sw)
    drawLine(color, Offset(pad, pad), Offset(pad, pad + len), sw)
    drawLine(color, Offset(width - pad, pad), Offset(width - pad - len, pad), sw)
    drawLine(color, Offset(width - pad, pad), Offset(width - pad, pad + len), sw)
    drawLine(color, Offset(pad, height - pad), Offset(pad + len, height - pad), sw)
    drawLine(color, Offset(pad, height - pad), Offset(pad, height - pad - len), sw)
    drawLine(color, Offset(width - pad, height - pad), Offset(width - pad - len, height - pad), sw)
    drawLine(color, Offset(width - pad, height - pad), Offset(width - pad, height - pad - len), sw)
}
