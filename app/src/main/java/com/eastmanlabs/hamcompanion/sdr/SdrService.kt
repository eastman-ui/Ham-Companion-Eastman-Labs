package com.eastmanlabs.hamcompanion.sdr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.eastmanlabs.hamcompanion.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the notification says: a title and a line under it. */
internal fun listeningText(r: SdrRadio): Pair<String, String> {
    val title = if (r.scanning && !r.hearing) "Scanning" else "Listening · ${mhzText(r.hz)} MHz"
    val under = when {
        r.muted -> "Muted while another app uses the sound"
        r.picture != null -> "Picture coming in"
        com.eastmanlabs.hamcompanion.js8.isJs8(r.hz, r.mode) -> "JS8 · ${r.js8?.messages?.size ?: 0} messages"
        isFt8(r.hz, r.mode) -> "FT8 · ${r.ft8.size} heard"
        r.following != null -> r.following?.title.orEmpty()
        else -> r.saved.firstOrNull { it.hz == r.hz }?.name ?: r.mode.label
    }
    return title to under
}

/**
 * Keeps the Receiver page's sound going when the phone locks or another app is open, with a notification to stop it.
 * It ends by itself when the receiver stops for any reason.
 */
class SdrService : Service() {
    companion object {
        private const val CHANNEL = "receiver"
        private const val NOTE = 5
        private const val STOP = "com.eastmanlabs.hamcompanion.sdr.STOP"
        @Volatile private var playing: Pair<SdrRadio, () -> Unit>? = null

        /** Whether [radio] goes on when the app isn't on screen. */
        fun keeps(radio: SdrRadio) = playing?.first === radio && radio.link == SdrLink.On

        /** Call while the app is on screen: Android doesn't let this start later. [stop] is what the notification's button does. */
        fun start(ctx: Context, radio: SdrRadio, stop: () -> Unit) {
            playing = radio to stop
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, SdrService::class.java)) }
            catch (_: IllegalStateException) { playing = null } // Left the app just now: the page stops the receiver as before.
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null
    private lateinit var awake: PowerManager.WakeLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "SDR receiver", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HamCompanion:receiver").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val now = playing
        startForeground(NOTE, note(now?.let { listeningText(it.first) } ?: ("Receiver" to "Stopping")), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (intent?.action == STOP) now?.second?.invoke()
        watch?.cancel()
        watch = scope.launch {
            var shown: Any? = null
            while (now != null && now.first.link == SdrLink.On) {
                // Renewed each time, so it can't outlive a crash by more than a minute.
                awake.acquire(60_000L)
                val nm = getSystemService(NotificationManager::class.java)
                // Allowing notifications part way through has to bring it up too.
                val text = listeningText(now.first); val key = text to nm.areNotificationsEnabled()
                if (key != shown) { shown = key; nm.notify(NOTE, note(text)) }
                delay(1_000)
            }
            if (playing === now) playing = null
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    private fun note(text: Pair<String, String>): Notification {
        // The page is still open in the app, so bring that back instead of opening a second copy.
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val stop = PendingIntent.getService(this, 1, Intent(this, SdrService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(text.first).setContentText(text.second)
            .setContentIntent(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }
}
