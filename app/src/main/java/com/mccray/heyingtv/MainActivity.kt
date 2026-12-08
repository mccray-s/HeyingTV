package com.mccray.heyingtv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import com.mccray.heyingtv.ui.TvApp

class MainActivity : ComponentActivity() {
    private lateinit var model: EmbyViewModel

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

    override fun onStop() {
        model.phoneSetup.close()
        super.onStop()
    }
}

