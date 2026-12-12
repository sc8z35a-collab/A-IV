package com.ontu.app

import android.app.Application
import android.os.Build
import com.ontu.dsp.OntuNativeEngine
import com.ontu.shizuku.ShizukuBridge
import org.lsposed.hiddenapibypass.HiddenApiBypass

class OntuApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }
        // Pre-initialize native C++20 FP64 engine at WH-H800 LDAC 96kHz reference target
        OntuNativeEngine.initialize(inputRate = 48000, outputRate = 96000)
        ShizukuBridge.init(this)
    }
}
