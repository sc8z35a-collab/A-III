package com.bista.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bista.lab.ExperimentCategory
import com.bista.lab.ExperimentId
import com.bista.lab.ExperimentResult
import com.bista.lab.ExperimentStatus
import com.bista.lab.PerformanceProfile
import com.bista.lab.SilentAuditMark

private val BgBlack = Color(0xFF05070A)
private val CardBg = Color(0xFF0E131B)
private val CardBorder = Color(0xFF1F2A3A)
private val AccentCyan = Color(0xFF00E5FF)
private val AccentAmber = Color(0xFFFFB300)
private val AccentGreen = Color(0xFF00E676)
private val AccentRed = Color(0xFFFF5252)
private val TextPrimary = Color(0xFFEDF2F7)
private val TextMuted = Color(0xFF8B9AB0)

@Composable
fun BistaLabScreen(
    viewModel: BistaLabViewModel,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onExportAndShare: () -> Unit,
    onSetWindowMaxBrightness: (Boolean) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val fgs by viewModel.fgsTelemetry.collectAsStateWithLifecycle()
    val mediaProc by viewModel.mediaProcStatus.collectAsStateWithLifecycle()

    if (state.softboxActive) {
        onSetWindowMaxBrightness(true)
        FrontStudioSoftboxOverlay(
            kelvin = state.softboxKelvin,
            onSelectKelvin = viewModel::setSoftboxKelvin,
            onClose = {
                onSetWindowMaxBrightness(false)
                viewModel.toggleSoftbox(false)
            }
        )
        return
    }

    val filteredIds = remember(state.selectedCategory) {
        val cat = state.selectedCategory
        if (cat == null) ExperimentId.entries else ExperimentId.entries.filter { it.category == cat }
    }
    val completedCount = state.results.values.count {
        it.status == ExperimentStatus.PASS || it.status == ExperimentStatus.LIMITED || it.status == ExperimentStatus.FAIL
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBlack)
            .safeDrawingPadding(),
        color = BgBlack
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                HeaderBanner(
                    deviceHeader = state.deviceHeader,
                    thermalStatus = state.thermalStatus,
                    completedCount = completedCount,
                    totalCount = ExperimentId.entries.size,
                    isRunning = state.isSuiteRunning,
                    activeExp = state.activeExperiment
                )
            }

            if (!hasRequiredPermissions) {
                item {
                    PermissionBanner(onRequestPermissions = onRequestPermissions)
                }
            }

            item {
                MasterControlCard(
                    state = state,
                    hasPermissions = hasRequiredPermissions,
                    onSelectProfile = viewModel::setProfile,
                    onRunFullSuite = viewModel::runFullSuite,
                    onExportAndShare = onExportAndShare,
                    onOpenSoftbox = { viewModel.toggleSoftbox(true) }
                )
            }

            item {
                SilentAuditCard(
                    summary = state.lastSilentShotSummary,
                    currentMark = state.silentAudit,
                    enabled = hasRequiredPermissions && !state.isSuiteRunning,
                    onShootRear = { viewModel.fireSilentTestShot(false) },
                    onShootFront = { viewModel.fireSilentTestShot(true) },
                    onMark = viewModel::setSilentAudit
                )
            }

            item {
                ForegroundServiceLabCard(
                    isRunning = fgs.isRunning,
                    elapsedSec = fgs.elapsedSec,
                    totalFrames = fgs.totalFrames,
                    screenOffFrames = fgs.screenOffFrames,
                    snaps = fgs.silentSnapshotsTaken,
                    fps = fgs.measuredFps,
                    error = fgs.lastError,
                    mediaProcSummary = mediaProc.lastTaskSummary,
                    enabled = hasRequiredPermissions,
                    onStart = { viewModel.startBackgroundCaptureFgs("0") },
                    onSnap = viewModel::triggerFgsSilentSnapshot,
                    onStop = viewModel::stopBackgroundCaptureFgs,
                    onVerifyMediaProc = viewModel::verifyMediaProcessingFgs
                )
            }

            item {
                CategoryFilterRow(
                    selected = state.selectedCategory,
                    onSelect = viewModel::setCategory
                )
            }

            items(filteredIds, key = { it.name }) { expId ->
                val result = state.results[expId] ?: ExperimentResult(expId)
                ExperimentCard(
                    result = result,
                    canRun = hasRequiredPermissions && !state.isSuiteRunning,
                    onRun = { viewModel.runSingle(expId) }
                )
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun HeaderBanner(
    deviceHeader: String,
    thermalStatus: Int,
    completedCount: Int,
    totalCount: Int,
    isRunning: Boolean,
    activeExp: ExperimentId?
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BISTA APEX LAB",
                    color = AccentCyan,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.4.sp
                )
                Text(
                    text = "PHASE 0 | API 37.2",
                    color = AccentAmber,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = deviceHeader,
                color = TextPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "進捗: $completedCount / $totalCount 完了" +
                        (if (activeExp != null) " (${activeExp.code} 実行中)" else ""),
                    color = TextMuted,
                    fontSize = 12.sp
                )
                Text(
                    text = "Thermal: Lv.$thermalStatus",
                    color = if (thermalStatus >= 3) AccentRed else AccentGreen,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (isRunning) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = AccentCyan,
                    trackColor = CardBorder
                )
            }
        }
    }
}

@Composable
private fun PermissionBanner(onRequestPermissions: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF241212)),
        border = BorderStroke(1.dp, AccentRed),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("権限が必要です", color = AccentRed, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "Camera2 NDK・マイク・通知（FGS）権限を許可すると全14実験が動作します。",
                    color = TextPrimary,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.Black)
            ) {
                Text("許可", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MasterControlCard(
    state: LabUiState,
    hasPermissions: Boolean,
    onSelectProfile: (PerformanceProfile) -> Unit,
    onRunFullSuite: () -> Unit,
    onExportAndShare: () -> Unit,
    onOpenSoftbox: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, CardBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ADPF パフォーマンス・プロファイル", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PerformanceProfile.entries.forEach { p ->
                    val selected = state.performanceProfile == p
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectProfile(p) },
                        label = { Text(p.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AccentCyan.copy(alpha = 0.2f),
                            selectedLabelColor = AccentCyan,
                            labelColor = TextMuted
                        )
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRunFullSuite,
                    enabled = hasPermissions && !state.isSuiteRunning,
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
                ) {
                    Text(
                        text = if (state.isSuiteRunning) "計測実行中..." else "全14実験を一括実行",
                        fontWeight = FontWeight.Black,
                        fontSize = 13.sp
                    )
                }
                OutlinedButton(
                    onClick = onExportAndShare,
                    enabled = !state.isSuiteRunning,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, AccentAmber)
                ) {
                    Text("JSON保存/共有", color = AccentAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(
                onClick = onOpenSoftbox,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Text(
                    "Exp-14: 3200 nits AMOLED フロント・ソフトボックス発光テスト",
                    color = TextPrimary,
                    fontSize = 12.sp
                )
            }

            if (state.exportStatus != null) {
                Text(
                    text = state.exportStatus,
                    color = AccentGreen,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun SilentAuditCard(
    summary: String,
    currentMark: SilentAuditMark,
    enabled: Boolean,
    onShootRear: () -> Unit,
    onShootFront: () -> Unit,
    onMark: (SilentAuditMark) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, CardBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Exp-01 無音シャッター聴覚実機チェック（Camera2 NDK直結）", color = AccentCyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(summary, color = TextPrimary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onShootRear, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("リア無音テスト", color = TextPrimary, fontSize = 12.sp)
                }
                OutlinedButton(onClick = onShootFront, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("イン無音テスト", color = TextPrimary, fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SilentAuditMark.entries.forEach { mark ->
                    FilterChip(
                        selected = currentMark == mark,
                        onClick = { onMark(mark) },
                        label = { Text(mark.label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (mark) {
                                SilentAuditMark.CONFIRMED_SILENT -> AccentGreen.copy(alpha = 0.22f)
                                SilentAuditMark.SOUND_HEARD -> AccentRed.copy(alpha = 0.22f)
                                SilentAuditMark.UNVERIFIED -> CardBorder
                            },
                            selectedLabelColor = TextPrimary,
                            labelColor = TextMuted
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ForegroundServiceLabCard(
    isRunning: Boolean,
    elapsedSec: Long,
    totalFrames: Int,
    screenOffFrames: Int,
    snaps: Int,
    fps: Double,
    error: String?,
    mediaProcSummary: String,
    enabled: Boolean,
    onStart: () -> Unit,
    onSnap: () -> Unit,
    onStop: () -> Unit,
    onVerifyMediaProc: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, if (isRunning) AccentGreen else CardBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Exp-13 画面オフ＆マルチタスク継続撮影 FGS検証", color = AccentAmber, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    if (isRunning) "LIVE" else "STOPPED",
                    color = if (isRunning) AccentGreen else TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "開始後に画面を消灯／別アプリへ切替し、ScreenOffフレーム数が増え続けることを検証（通知バーから無音Snap可能）",
                color = TextMuted,
                fontSize = 11.sp
            )
            Text(
                text = "経過: ${elapsedSec}s | %.1f fps | 総Frame: $totalFrames | 画面OFF Frame: $screenOffFrames | 無音Snap: $snaps".format(fps),
                color = TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            if (error != null) {
                Text("Error: $error", color = AccentRed, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isRunning) {
                    Button(
                        onClick = onStart,
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black)
                    ) {
                        Text("FGS撮影開始", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                } else {
                    OutlinedButton(onClick = onSnap, modifier = Modifier.weight(1f)) {
                        Text("無音Snap", color = AccentCyan, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onStop,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.Black)
                    ) {
                        Text("FGS停止", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                OutlinedButton(onClick = onVerifyMediaProc, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("裏現像FGS検証", color = TextPrimary, fontSize = 11.sp)
                }
            }
            Text(
                text = "mediaProcessing FGS: ${mediaProcSummary.take(120)}",
                color = TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun CategoryFilterRow(
    selected: ExperimentCategory?,
    onSelect: (ExperimentCategory?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text("ALL (14)", fontSize = 11.sp) }
        )
        ExperimentCategory.entries.forEach { cat ->
            FilterChip(
                selected = selected == cat,
                onClick = { onSelect(cat) },
                label = { Text(cat.label, fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun ExperimentCard(
    result: ExperimentResult,
    canRun: Boolean,
    onRun: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val statusColor = when (result.status) {
        ExperimentStatus.PENDING -> TextMuted
        ExperimentStatus.RUNNING -> AccentCyan
        ExperimentStatus.PASS -> AccentGreen
        ExperimentStatus.LIMITED -> AccentAmber
        ExperimentStatus.FAIL -> AccentRed
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "${result.id.code}  ${result.id.title}",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = result.id.subtitle,
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(
                    onClick = onRun,
                    enabled = canRun,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    border = BorderStroke(1.dp, statusColor)
                ) {
                    Text(
                        text = if (result.status == ExperimentStatus.RUNNING) "..." else "実行",
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = result.headline,
                    color = statusColor,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                if (result.durationMs > 0) {
                    Text(
                        text = "${result.durationMs}ms",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = CardBorder)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = result.rawJson,
                        color = Color(0xFFBFD6EA),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun FrontStudioSoftboxOverlay(
    kelvin: Int,
    onSelectKelvin: (Int) -> Unit,
    onClose: () -> Unit
) {
    // Approximate blackbody Kelvin tint for POCO F7 3200 nits AMOLED softbox
    val bgColor = when (kelvin) {
        2700 -> Color(0xFFFFB46B)
        3800 -> Color(0xFFFFD6AA)
        5200 -> Color(0xFFFFF4E8)
        else -> Color(0xFFFFFFFF)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .safeDrawingPadding()
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.78f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "3200 nits AMOLED Studio Softbox (${kelvin}K)",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2700, 3800, 5200, 6500).forEach { k ->
                    OutlinedButton(
                        onClick = { onSelectKelvin(k) },
                        border = BorderStroke(1.dp, if (kelvin == k) AccentCyan else Color.Gray)
                    ) {
                        Text("${k}K", color = if (kelvin == k) AccentCyan else Color.White, fontSize = 11.sp)
                    }
                }
            }
            Button(
                onClick = onClose,
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
            ) {
                Text("ソフトボックス終了", fontWeight = FontWeight.Bold)
            }
        }
    }
}
