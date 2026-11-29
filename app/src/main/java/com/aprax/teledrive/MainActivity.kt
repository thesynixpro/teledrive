package com.aprax.teledrive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.aprax.teledrive.ui.TeleDriveApp
import com.aprax.teledrive.ui.theme.TeleDriveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch theme paints a white window background that matches the Compose
        // splash exactly, so the very first frame is not a grey/blue flash. From here
        // on the normal theme applies.
        setTheme(R.style.Theme_TeleDrive)
        // Force light system bars (dark icons) regardless of the OS dark-mode setting.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)
        setContent {
            TeleDriveTheme {
                TeleDriveApp()
            }
        }
    }
}
