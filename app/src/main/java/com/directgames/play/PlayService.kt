package com.directgames.play

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.directgames.R

/** Keeps Android from closing a running game while another app is in front. */
class PlayService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("play", "Running game", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "play").setSmallIcon(R.drawable.icon_front).setContentTitle(intent?.getStringExtra("name") ?: "DirectGames").setContentIntent(open).setOngoing(true).build())
        return START_NOT_STICKY
    }
}
