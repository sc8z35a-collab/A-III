package com.bista.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.Surface
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val cinemaViewModel: BistaCinemaViewModel by viewModels()
    private val labViewModel: BistaLabViewModel by viewModels()
    private val permissionsGranted = mutableStateOf(false)
    private var showLabTab by mutableStateOf(false)
    private var lastCrashReport by mutableStateOf<String?>(null)

    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.POST_NOTIFICATIONS
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val granted = hasAllPermissions()
        permissionsGranted.value = granted
        if (granted && !showLabTab && lastCrashReport == null) {
            syncDisplayRotation()
            cinemaViewModel.startCamera()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        BistaCrashGuard.install(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.decorView.isSoundEffectsEnabled = false

        val savedCrash = BistaCrashGuard.readLastCrash(this)
        val prevStage = BistaCrashGuard.readNativeStage(this)
        val healthyStages = setOf("7:engine_ready", "18:frame_ok", "18:yuv_frame_ok", "99:clean_shutdown")
        if (!savedCrash.isNullOrBlank()) {
            lastCrashReport = savedCrash
        } else if (!prevStage.isNullOrBlank() && prevStage !in healthyStages) {
            lastCrashReport = "前回のネイティブ実行が途中ステージで終了しました。\nLast Native Stage: $prevStage\n\n(Vulkan / EGL / Camera2 初期化診断ログ)"
        }

        cinemaViewModel.setNativeDiagnosticPath(BistaCrashGuard.nativeStagePath(this))
        syncDisplayRotation()
        permissionsGranted.value = hasAllPermissions()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val crash = lastCrashReport
                if (crash != null) {
                    CrashDiagnosticRecoveryScreen(
                        report = crash,
                        onShareReport = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "BISTA Crash Diagnostic Report")
                                putExtra(Intent.EXTRA_TEXT, crash)
                            }
                            startActivity(Intent.createChooser(share, "Share BISTA Crash Report"))
                        },
                        onContinueCamera = {
                            BistaCrashGuard.clearLastCrash(this)
                            lastCrashReport = null
                            showLabTab = false
                            if (permissionsGranted.value) {
                                syncDisplayRotation()
                                cinemaViewModel.startCamera()
                            }
                        },
                        onOpenLab = {
                            BistaCrashGuard.clearLastCrash(this)
                            lastCrashReport = null
                            cinemaViewModel.forceStopCamera()
                            showLabTab = true
                        }
                    )
                } else if (!showLabTab) {
                    BistaCinemaScreen(
                        viewModel = cinemaViewModel,
                        hasRequiredPermissions = permissionsGranted.value,
                        onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                        onSwitchToLab = {
                            cinemaViewModel.forceStopCamera()
                            showLabTab = true
                        },
                        onOpenMediaUri = { uriStr -> openSavedMediaUri(uriStr) },
                        onSetWindowMaxBrightness = { setMaxBrightness(it) }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0E1117))
                                .statusBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF00F0FF))
                                    .clickable {
                                        showLabTab = false
                                        if (permissionsGranted.value) {
                                            syncDisplayRotation()
                                            cinemaViewModel.startCamera()
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "◀ CINEMA CAMERA",
                                    color = Color.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Text(
                                text = "  APEX Hardware Lab (Phase 0.5: Exp-10 Fixed + RAW10 60fps)",
                                color = Color(0xFF8C97AB),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            BistaLabScreen(
                                viewModel = labViewModel,
                                hasRequiredPermissions = permissionsGranted.value,
                                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                                onExportAndShare = {
                                    labViewModel.exportReport { uri, filename ->
                                        if (uri != null) {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/json"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                putExtra(Intent.EXTRA_SUBJECT, "BISTA APEX Lab Report: $filename")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            startActivity(Intent.createChooser(share, "Share BISTA Lab Report"))
                                        }
                                    }
                                },
                                onSetWindowMaxBrightness = { setMaxBrightness(it) }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncDisplayRotation()
    }

    override fun onResume() {
        super.onResume()
        syncDisplayRotation()
        permissionsGranted.value = hasAllPermissions()
        if (permissionsGranted.value && !showLabTab && lastCrashReport == null) {
            cinemaViewModel.startCamera()
        }
    }

    override fun onPause() {
        super.onPause()
        setMaxBrightness(false)
        if (!showLabTab) {
            cinemaViewModel.pauseCameraIfNotRecording()
        }
    }

    private fun syncDisplayRotation() {
        val rotDeg = when (display.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        cinemaViewModel.setDisplayRotation(rotDeg)
    }

    private fun openSavedMediaUri(uriStr: String) {
        try {
            val uri = Uri.parse(uriStr)
            val mime = contentResolver.getType(uri) ?: if (uriStr.contains("video")) "video/mp4" else "image/*"
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(viewIntent)
        } catch (t: Throwable) {
            Toast.makeText(this, "ギャラリーで開けませんでした: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setMaxBrightness(maxOn: Boolean) {
        val lp = window.attributes
        lp.screenBrightness = if (maxOn) 1.0f else -1.0f
        window.attributes = lp
    }

    private fun hasAllPermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}

@Composable
private fun CrashDiagnosticRecoveryScreen(
    report: String,
    onShareReport: () -> Unit,
    onContinueCamera: () -> Unit,
    onOpenLab: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        Text(
            text = "BISTA 診断・リカバリーログ",
            color = Color(0xFFFF2442),
            fontSize = 18.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "前回の異常終了ログを自動捕捉しました（Download/BISTA_Lab/ にも保存済）。下のボタンから共有または復旧できます。",
            color = Color(0xFFB8C4D8),
            fontSize = 12.sp
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onShareReport,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00F0FF), contentColor = Color.Black)
            ) {
                Text("ログ共有", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Button(
                onClick = onContinueCamera,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF88), contentColor = Color.Black)
            ) {
                Text("カメラ再開", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Button(
                onClick = onOpenLab,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2735), contentColor = Color.White)
            ) {
                Text("LABを開く", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0E1117))
                .border(1.dp, Color(0xFF283244), RoundedCornerShape(8.dp))
                .padding(10.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = report,
                color = Color(0xFFE6EEF8),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
