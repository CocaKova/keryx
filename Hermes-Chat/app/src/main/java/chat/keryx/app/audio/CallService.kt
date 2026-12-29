package chat.keryx.app.audio

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import chat.keryx.app.KeryxText
import chat.keryx.app.MainActivity
import chat.keryx.app.R
import chat.keryx.app.notify.KeryxNotifications

/**
 * Keeps the microphone through a [CallController] call (3.2). Android cuts a background app off
 * from the mic: with the screen off (the power button, or the screen timing out mid-call) every
 * capture came back silent while the call screen still said "listening". A foreground service
 * of type microphone, alive exactly as long as the call, is what keeps the ears open.
 *
 * It holds no state of its own beyond "is a call on". Started from [CallController.start], which
 * runs on the call screen — the app is in the foreground, as Android 14+ requires for a
 * microphone service — and stopped by [CallController.end]. A start the system refuses leaves
 * the call running as before (the screen is kept on while it shows).
 */
class CallService : Service() {

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        starting = false
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        // startForeground is owed whatever happened since the start: a call already over still
        // gets its moment, and is then taken straight down.
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notice(this), type)
        }.onFailure {
            android.util.Log.w("KeryxCall", "call service refused: ${it.message}")
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (!wanted) stop()
        // Not sticky: the call lives in this process's memory; a cold restart has no call to keep.
        return START_NOT_STICKY
    }

    private fun stop() {
        running = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 0x43414C // "CAL"

        @Volatile private var wanted = false
        @Volatile private var running = false

        /** Asked to start, not yet in onStartCommand. */
        @Volatile private var starting = false

        /** The call began (on screen, app in the foreground). Safe to call twice. */
        fun start(context: Context) {
            val app = context.applicationContext
            wanted = true
            if (running || starting) return
            starting = true
            runCatching { ContextCompat.startForegroundService(app, Intent(app, CallService::class.java)) }
                .onFailure {
                    starting = false
                    android.util.Log.w("KeryxCall", "no call service from here: ${it.javaClass.simpleName}")
                }
        }

        /** The call ended. */
        fun stop(context: Context) {
            val app = context.applicationContext
            wanted = false
            // ⚠️ Never stopService between startForegroundService and startForeground: the
            // system kills the app for the broken promise. A start still in the air finds
            // `wanted` false when it lands and takes itself down.
            if (starting) return
            if (running) app.stopService(Intent(app, CallService::class.java))
            running = false
        }

        /** One quiet line on the runs channel: a call is on, and a tap goes back to it. */
        private fun notice(context: Context): android.app.Notification {
            KeryxNotifications.ensureRunChannel(context)
            val open = PendingIntent.getActivity(
                context, NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, KeryxNotifications.RUN_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_keryx)
                .setContentTitle(KeryxText.get(R.string.chat_call))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setContentIntent(open)
                .build()
        }
    }
}
