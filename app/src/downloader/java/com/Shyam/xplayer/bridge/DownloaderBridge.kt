package com.Shyam.xplayer.bridge

import android.content.Context
import android.content.Intent
import com.Shyam.xplayer.OnlineStreamActivity
import com.Shyam.xplayer.util.ExtractionEngine

object DownloaderBridge {
    fun initEngines(context: Context) {
        ExtractionEngine.ensureInitialized(context)
    }

    fun openDownloader(context: Context) {
        context.startActivity(Intent(context, OnlineStreamActivity::class.java))
    }
}
