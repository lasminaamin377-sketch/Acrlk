package com.acor.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlin.concurrent.thread

/** Layanan latar depan ACORLINK: server Patchbay (:8899) dan Router (:8898) + pemasangan biner native. */
class LinkService : Service() {
    private var servers: List<MiniServer> = emptyList()
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("acorlink", "ACORLINK", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "acorlink")
            .setContentTitle("ACORLINK aktif")
            .setContentText("Patchbay :${LinkPorts.PATCHBAY}  |  Router :${LinkPorts.ROUTER}")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) {
            started = true
            val pb = PatchbayServer(LinkPorts.PATCHBAY, readAsset("patchbay.html"))
            val rt = RouterServer(LinkPorts.ROUTER, readAsset("router.html"))
            servers = listOf(pb, rt)
            servers.forEach { it.start() }
            LinkStatus.serversUp = true
            thread(isDaemon = true, name = "acorlink-install") {
                NativeInstaller.run(this)
                pb.init()
            }
        }
        return START_STICKY
    }

    private fun readAsset(name: String): String =
        assets.open(name).bufferedReader().use { it.readText() }

    override fun onDestroy() {
        servers.forEach { it.stop() }
        LinkStatus.serversUp = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 6002
        const val PREF = "acorlink"
        const val KEY_ENABLED = "link_enabled"

        fun enabled(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        fun setEnabled(c: Context, on: Boolean) {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
            if (on) c.startForegroundService(Intent(c, LinkService::class.java))
            else c.stopService(Intent(c, LinkService::class.java))
        }
    }
}

/** Menyalakan ACORLINK saat HP boot, hanya jika pengguna mengaktifkannya. */
class LinkBootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED && LinkService.enabled(c)) {
            try {
                c.startForegroundService(Intent(c, LinkService::class.java))
            } catch (e: Exception) {
                AcorLog.e("LinkBoot", "gagal menyalakan saat boot", e)
            }
        }
    }
}
