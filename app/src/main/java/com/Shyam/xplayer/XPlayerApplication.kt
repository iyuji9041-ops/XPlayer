package com.Shyam.xplayer

import android.app.Application
import android.util.Log
import com.Shyam.xplayer.bridge.DownloaderBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class XPlayerApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.HAS_DOWNLOADER) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    DownloaderBridge.initEngines(this@XPlayerApplication)
                    Log.i("XPlayerApp", "Downloader native engines initialized")
                } catch (e: Throwable) {
                    Log.w("XPlayerApp", "Engine initialization warning: ${e.message}")
                }
            }
        }
    }
}
