package com.qualityhoarder

import android.app.Application
import android.util.Log
import com.qualityhoarder.notify.Notifications
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlin.concurrent.thread

class QualityHoarderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
        thread(name = "ytdlp-init") {
            try {
                YoutubeDL.getInstance().init(this)
                FFmpeg.getInstance().init(this)
            } catch (e: Throwable) {
                Log.e("QualityHoarderApp", "youtubedl/ffmpeg init failed", e)
            }
        }
    }
}
