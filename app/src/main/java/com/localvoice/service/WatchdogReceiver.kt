package com.localvoice.service

import android.app.*
import android.content.*
import androidx.core.app.NotificationCompat
import com.localvoice.ui.MainActivity

/**
 * Android 14+ forbids starting a microphone foreground service from the background,
 * so if the recorder died we cannot silently restart; we alert with a tap-to-resume notification.
 */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val want = c.getSharedPreferences("rec", Context.MODE_PRIVATE).getBoolean("want", false)
        if (want && !RecordingService.running) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("alert", "Alerts", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).putExtra("resume", true), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(2, NotificationCompat.Builder(c, "alert").setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Recording stopped").setContentText("Tap to resume").setContentIntent(pi).setAutoCancel(true).build())
        }
        if (want) schedule(c)
    }

    companion object {
        fun cancel(c: Context) {
            val pi = PendingIntent.getBroadcast(c, 0, Intent(c, WatchdogReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: return
            c.getSystemService(AlarmManager::class.java).cancel(pi); pi.cancel()
        }

        fun schedule(c: Context) {
            val am = c.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(c, 0, Intent(c, WatchdogReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 5 * 60_000, pi)
        }
    }
}
