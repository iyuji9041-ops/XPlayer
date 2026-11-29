package com.Shyam.xplayer

import android.app.Application
import android.util.Log
import com.Shyam.xplayer.util.ExtractionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class XPlayerApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ExtractionEngine.ensureInitialized(this@XPlayerApplication)
                Log.i("XPlayerApp", "YoutubeDL and FFmpeg native engines initialized")
            } catch (e: Throwable) {
                Log.w("XPlayerApp", "Engine initialization warning: ${e.message}")
            }
        }
    }
}
