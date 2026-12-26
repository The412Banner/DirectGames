package com.directgames.play

import com.directgames.core.Words
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.directgames.R

/** Keeps Android from closing a running game while another app is in front. */
class PlayService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("play", Words.of("Running game"), NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notice(this, intent?.getStringExtra("name") ?: "DirectGames", false, if (intent?.getBooleanExtra("stream", false) == true) StreamActivity::class.java else GameActivity::class.java))
        return START_NOT_STICKY
    }

    companion object {
        private fun notice(context: Context, name: String, paused: Boolean, screen: Class<*> = GameActivity::class.java): Notification {
            val open = PendingIntent.getActivity(context, 0, Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Builder(context, "play").setSmallIcon(R.drawable.icon_small).setContentTitle(name).setContentText(if (paused) Words.of("Paused") else null).setContentIntent(open).setOngoing(true).build()
        }

        fun paused(context: Context, name: String, paused: Boolean) = context.getSystemService(NotificationManager::class.java).notify(1, notice(context, name, paused))
    }
}
