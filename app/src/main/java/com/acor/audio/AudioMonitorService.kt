package com.acor.audio

import android.app.Service
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Binder
import android.os.IBinder

class AudioMonitorService : Service() {
    private lateinit var audioManager: AudioManager
    private val binder = LocalBinder()
    @Volatile private var listener: ((List<AudioDeviceInfo>) -> Unit)? = null

    inner class LocalBinder : Binder() {
        fun service(): AudioMonitorService = this@AudioMonitorService
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = publish()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = publish()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        try { audioManager.registerAudioDeviceCallback(deviceCallback, null) } catch (e: Exception) { AcorLog.e("AudioMonitorService", "diabaikan", e) }
    }

    fun observe(callback: ((List<AudioDeviceInfo>) -> Unit)?) {
        listener = callback
        publish()
    }

    fun devices(): List<AudioDeviceInfo> = try {
        audioManager.getDevices(AudioManager.GET_DEVICES_ALL).toList()
    } catch (e: Exception) {
        AcorLog.e("AudioMonitorService", "getDevices gagal", e)
        emptyList()
    }

    private fun publish() {
        try { listener?.invoke(devices()) } catch (e: Exception) { AcorLog.e("AudioMonitorService", "diabaikan", e) }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        listener = null
        try { audioManager.unregisterAudioDeviceCallback(deviceCallback) } catch (e: Exception) { AcorLog.e("AudioMonitorService", "diabaikan", e) }
        super.onDestroy()
    }
}
