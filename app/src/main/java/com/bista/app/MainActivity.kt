package com.bista.app

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme

/**
 * PERMANENTLY CONDEMNED ENTRY POINT — "GEMINI 4 NEON 最大の恥"
 *
 * All camera, Vulkan ISP, recorder, Lab, and foreground-service workflows have been
 * permanently severed and locked. Launching this application exclusively renders the
 * 120Hz GPU-raymarched Forensic Hall of Shame Monument engraving all 18 verified
 * facade exhibits directly onto the device display.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.colorMode = ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        window.decorView.isSoundEffectsEnabled = false

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Gemini4NeonShameScreen()
            }
        }
    }
}
