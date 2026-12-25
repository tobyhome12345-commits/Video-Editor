package com.skygrade.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Tells Android an export is running, so it carries on with the screen off or while using another app. */
class ExportService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Exporting", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle(intent?.getStringExtra(TITLE) ?: "Exporting your video")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        // Android refuses if the app has already left the screen. The export still runs, just with less protection.
        runCatching { startForeground(1, notification, type) }
        if (wakeLock == null) wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SkyGrade:export").apply { acquire(6 * 60 * 60 * 1000L) }
        return START_NOT_STICKY
    }

    /** Android allows about six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        private const val CHANNEL = "export"
        private const val TITLE = "title"

        // The app is on screen when an export starts, so a plain start is allowed. If Android still says no,
        // the export simply runs without it.
        fun start(context: Context, title: String) {
            runCatching { context.startService(Intent(context, ExportService::class.java).putExtra(TITLE, title)) }
        }
        fun stop(context: Context) { context.stopService(Intent(context, ExportService::class.java)) }
    }
}
