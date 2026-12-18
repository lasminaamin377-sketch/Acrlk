package com.acor.audio

import android.app.Application

class AcorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AcorLog.init(this)
        DiagStore.init(this)
    }
}
