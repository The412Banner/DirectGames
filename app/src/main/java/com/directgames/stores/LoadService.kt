package com.directgames.stores

import com.directgames.core.Updates
import com.directgames.core.Words
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.directgames.MainActivity
import com.directgames.R

/** Keeps the phone awake for a download and shows how far it is. */
class LoadService : Service() {
    private val ui = Handler(Looper.getMainLooper())
    private var awake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val tick = object : Runnable { override fun run() { getSystemService(NotificationManager::class.java).notify(2, note()); ui.postDelayed(this, 1000) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("load", Words.of("Downloads"), NotificationManager.IMPORTANCE_LOW))
        startForeground(2, note())
        if (awake == null) {
            awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "directgames:load").apply { acquire(12 * 3600_000L) }
            @Suppress("DEPRECATION") val fast = WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(fast, "directgames:load").apply { acquire() }
            ui.post(tick)
        }
        return START_NOT_STICKY
    }

    private fun note(): Notification {
        val i = Downloads.current
        val u = Updates.found?.takeIf { i == null && Updates.loading }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "load").setSmallIcon(R.drawable.icon_small).setContentTitle(i?.game?.title ?: u?.let { "DirectGames ${it.version}" } ?: Words.of("Downloads")).setContentText(i?.says?.let { Words.of(it) } ?: i?.let { "${(it.part * 100).toInt()} %" } ?: u?.let { "${(Updates.part * 100).toInt()} %" })
            .setProgress(1000, ((i?.part ?: u?.let { Updates.part } ?: 0f) * 1000).toInt(), i == null && u == null || i?.total == 0L).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    override fun onDestroy() { ui.removeCallbacks(tick); awake?.let { if (it.isHeld) it.release() }; wifi?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
