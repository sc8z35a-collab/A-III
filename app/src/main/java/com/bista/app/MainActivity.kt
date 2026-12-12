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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val viewModel: BistaLabViewModel by viewModels()
    private val permissionsGranted = mutableStateOf(false)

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
                BistaLabScreen(
                    viewModel = viewModel,
                    hasRequiredPermissions = permissionsGranted.value,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                    onExportAndShare = {
                        viewModel.exportReport { uri, filename ->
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
                    onSetWindowMaxBrightness = { maxOn ->
                        val lp = window.attributes
                        lp.screenBrightness = if (maxOn) 1.0f else -1.0f
                        window.attributes = lp
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionsGranted.value = hasAllPermissions()
    }

    private fun hasAllPermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
