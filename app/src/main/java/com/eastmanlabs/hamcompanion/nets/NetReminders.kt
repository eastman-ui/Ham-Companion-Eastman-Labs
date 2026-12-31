package com.eastmanlabs.hamcompanion.nets

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.MainActivity
import java.time.Instant

/** The user's nets and the check-in list being taken, on this phone. */
class NetPrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("nets", Context.MODE_PRIVATE)
    var nets: List<Net> get() = netsFrom(p.getString("list", null)); set(v) = p.edit { putString("list", netsJson(v)) }
    var session: NetSession? get() = sessionFrom(p.getString("session", null)); set(v) = p.edit { putString("session", v?.let(::sessionJson)) }
}

/**
 * Notifies before a net. One alarm is set, for whichever comes first. Android may hold it back several minutes to save
 * battery: an exact alarm needs a permission meant for alarm clocks. Nothing is sent, and no radio is touched.
 */
class NetReminders : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION) {
            val due = Instant.ofEpochMilli(intent.getLongExtra("at", 0)); val now = Instant.now()
            // Not worth telling about once the net is well under way.
            NetPrefs(ctx).nets.filter { it.nextReminder(due.minusSeconds(1)) == due && now.isBefore(due.plusSeconds((it.remind ?: 0) * 60L + LATE_S)) }.forEach { show(ctx, it) }
        }
        schedule(ctx)
    }

    companion object {
        private const val ACTION = "com.eastmanlabs.hamcompanion.NET"
        private const val CHANNEL = "nets"
        private const val LATE_S = 10 * 60L

        /** Sets the next alarm. Called at start, after a change, and when the phone restarts or its clock changes. */
        fun schedule(ctx: Context) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val at = NetPrefs(ctx).nets.mapNotNull { it.nextReminder(Instant.now()) }.minOrNull()?.toEpochMilli()
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, NetReminders::class.java).setAction(ACTION).putExtra("at", at ?: 0), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (at == null) am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }

        private fun show(ctx: Context, n: Net) {
            if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Net reminders", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify("net", n.id.hashCode(), Notification.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle("${n.name} at ${clockText(n.time)}").setContentText(listOfNotNull(n.mhz?.let(::mhzText), n.note.ifBlank { null }).joinToString(" · ").ifEmpty { "Net reminder" })
                .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build())
        }
    }
}
