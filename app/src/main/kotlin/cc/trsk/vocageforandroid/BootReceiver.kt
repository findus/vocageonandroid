package cc.trsk.vocageforandroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cc.trsk.vocageforandroid.ui.RecentFile
import android.net.Uri

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
        val entries = prefs.getStringSet("recent_files_v2", emptySet()) ?: return
        val files = entries.mapNotNull { entry ->
            val parts = entry.split("|", limit = 5)
            if (parts.size < 2) return@mapNotNull null
            val uri = Uri.parse(parts[0])
            val name = parts[1]
            val stats = if (parts.size > 2) parts[2].split(",").mapNotNull { it.toIntOrNull() } else emptyList()
            val dueCount = if (parts.size > 3) parts[3].toIntOrNull() ?: 0 else 0
            val nextDue = if (parts.size > 4) parts[4].toLongOrNull() else null
            RecentFile(uri, name, stats, dueCount, nextDue)
        }
        NotificationScheduler.scheduleAll(context, files)
        // Alarms don't survive a reboot; re-rendering re-arms the widget's next-due alarm.
        cc.trsk.vocageforandroid.widget.DueWidget.refresh(context)
    }
}
