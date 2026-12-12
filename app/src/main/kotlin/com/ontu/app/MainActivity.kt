package com.ontu.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ontu.app.ui.ShameMonumentScreen
import com.ontu.app.ui.theme.OntuTheme

/**
 * ONTU has been permanently sealed as the "GEMINI 4 NEON 最大の恥" Hall of Shame Monument.
 * All audio processing, system capture, Pure Direct playback, and Shizuku hooks are disabled.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OntuTheme {
                ShameMonumentScreen()
            }
        }
    }
}
