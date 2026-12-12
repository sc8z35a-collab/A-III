package com.bista.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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

    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.POST_NOTIFICATIONS
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionsGranted.value = hasAllPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Enforce silent UI: disable view sound effects on the root decor view
        window.decorView.isSoundEffectsEnabled = false
        permissionsGranted.value = hasAllPermissions()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                if (!showLabTab) {
                    BistaCinemaScreen(
                        viewModel = cinemaViewModel,
                        hasRequiredPermissions = permissionsGranted.value,
                        onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                        onSwitchToLab = {
                            cinemaViewModel.forceStopCamera()
                            showLabTab = true
                        },
                        onSetWindowMaxBrightness = { setMaxBrightness(it) }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    ) {
                        // Compact return bar from Phase 0 Lab back to Live Cinema Camera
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

    override fun onResume() {
        super.onResume()
        permissionsGranted.value = hasAllPermissions()
        if (permissionsGranted.value && !showLabTab) {
            cinemaViewModel.startCamera()
        }
    }

    override fun onPause() {
        super.onPause()
        // If recording via Screen-Off FGS, pauseCameraIfNotRecording() detaches ONLY the preview surface
        // so 4K60 BISTA-Log HyperGimbal recording continues seamlessly while the screen is OFF!
        if (!showLabTab) {
            cinemaViewModel.pauseCameraIfNotRecording()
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
