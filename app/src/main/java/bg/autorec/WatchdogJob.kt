package bg.autorec

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Рядка (на ~30 мин) проверка дали услугата за достъпност още е включена.
 * Някои телефони я изключват тихо (след обновяване, "пестене на батерия"). Ако е изключена -> известие.
 * Не държи нищо в паметта и не харчи батерия между проверките.
 */
class WatchdogJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        try {
            val on = (Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "").contains(packageName)
            val p = Cfg.prefs(this)
            val now = System.currentTimeMillis()
            if (!on && now - p.getLong("last_wd", 0L) > 6 * 3600_000L) {
                p.edit().putLong("last_wd", now).apply()
                val nm = getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel("alert", "Тревоги", NotificationManager.IMPORTANCE_HIGH))
                val pi = PendingIntent.getActivity(this, 0, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), PendingIntent.FLAG_IMMUTABLE)
                nm.notify(3, Notification.Builder(this, "alert")
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle("AutoRecord е изключен")
                    .setContentText("Натисни, за да го включиш отново – разговорите не се записват.")
                    .setContentIntent(pi).setAutoCancel(true).build())
            }
        } catch (_: Throwable) {}
        return false
    }

    override fun onStopJob(params: JobParameters?) = false

    companion object {
        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(JobScheduler::class.java)
                if (js.getPendingJob(77) != null) return
                js.schedule(JobInfo.Builder(77, ComponentName(c, WatchdogJob::class.java))
                    .setPeriodic(30 * 60_000L).setPersisted(true).build())
            } catch (_: Throwable) {}
        }
    }
}
