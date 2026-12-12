package com.ontu.app

import android.app.Application

/**
 * Permanently disabled Application class — neither native DSP nor Shizuku is initialized.
 */
class OntuApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Intentionally empty: ONTU engine permanently sealed as "GEMINI 4 NEON 最大の恥"
    }
}
