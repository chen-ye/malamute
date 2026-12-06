package com.malamute.ski

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity

class DebugMapTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onCreate(savedInstanceState)
    }
}
