package com.takesticker

import android.app.Application
import com.takesticker.data.StickerRepository

class TakeStickerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StickerRepository.init(this)
    }
}
