package com.mccray.heyingtv

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.mccray.heyingtv.ui.TvApp

class MainActivity : ComponentActivity() {
    private lateinit var model: EmbyViewModel
    internal val pip by lazy { PlaybackPip(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        model = ViewModelProvider(this)[EmbyViewModel::class.java]
        setContent { TvApp(model, onExit = ::finish) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        pip.onLeave()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        pip.onModeChanged(isInPictureInPictureMode, resumed = lifecycle.currentState == Lifecycle.State.RESUMED)
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
    }

    override fun onStart() {
        super.onStart()
        pip.onStart()
    }

    override fun onResume() {
        super.onResume()
        pip.onModeChanged(isInPictureInPictureMode, resumed = true)
    }

    override fun onStop() {
        pip.onStop()
        model.phoneSetup.close()
        super.onStop()
    }
}

