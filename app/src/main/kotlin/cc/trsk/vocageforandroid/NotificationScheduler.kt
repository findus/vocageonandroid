package cc.trsk.vocageforandroid

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import cc.trsk.vocageforandroid.ui.RecentFile
import kotlin.math.abs

object NotificationScheduler {

    fun scheduleAll(context: Context, files: List<RecentFile>) {
        val nowSeconds = System.currentTimeMillis() / 1000
        for (file in files) {
            cancel(context, file)
            val nextDue = file.nextDueEpochSeconds ?: continue
            if (nextDue <= nowSeconds) continue
            schedule(context, file, nextDue)
        }
    }

    fun cancel(context: Context, file: RecentFile) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(pendingIntent(context, file))
    }

    private fun schedule(context: Context, file: RecentFile, epochSeconds: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context, file)
        if (Build.VERSION.SDK_INT >= 31 && alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, epochSeconds * 1000L, pi)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, epochSeconds * 1000L, pi)
        }
    }

    private fun pendingIntent(context: Context, file: RecentFile): PendingIntent {
        val id = abs(file.uri.toString().hashCode())
        val intent = Intent(context, NotificationReceiver::class.java).apply {
            putExtra("notification_id", id)
            putExtra("file_name", file.name)
            putExtra("uri", file.uri.toString())
        }
        return PendingIntent.getBroadcast(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
