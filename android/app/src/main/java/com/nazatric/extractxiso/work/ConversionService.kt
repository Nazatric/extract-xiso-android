package com.nazatric.extractxiso.work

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nazatric.extractxiso.MainActivity
import com.nazatric.extractxiso.R
import com.nazatric.extractxiso.core.JobController
import com.nazatric.extractxiso.core.QueueOps
import com.nazatric.extractxiso.core.QueueStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Runs the queue in the foreground so leaving the app (or turning the screen
 * off) never kills a conversion.
 *
 * The service is a dataSync foreground service: the notification always shows
 * the current file, a real progress bar (from the engine, not simulated), the
 * transfer speed and an ETA, and it carries a working Cancel action.
 */
class ConversionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        JobController.initialise(this)
        JobController.onChange = { publish() }
        // Coming back from a process death: anything the engine had in flight is
        // gone with the process, so make sure the flag is not left set.
        JobController.clearCancellation()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                JobController.requestCancel()
                publish()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startInForeground()
                if (job?.isActive != true) {
                    job = scope.launch { drainQueue() }
                }
            }
            else -> startInForeground()
        }
        return START_STICKY
    }

    private suspend fun drainQueue() {
        acquireWakeLock()
        try {
            JobController.drain()
        } finally {
            releaseWakeLock()
            publish(final = true)
            // Detach instead of removing: the "Queue finished" summary stays in
            // the shade (dismissible) instead of vanishing with the service.
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun startInForeground() {
        val notification = buildNotification()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        publish()
    }

    private fun publish(final: Boolean = false) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(final))
    }

    private fun buildNotification(final: Boolean = false): Notification {
        val items = JobController.queueSnapshot()
        val current = items.firstOrNull { it.status == QueueStatus.Running || it.status == QueueStatus.Verifying }
        val done = items.count { it.status == QueueStatus.Done }
        val failed = items.count { it.status == QueueStatus.Failed }

        val title = when {
            current != null -> current.source.displayName
            failed > 0 && done == 0 -> "Conversion failed"
            items.isNotEmpty() && items.all { it.isTerminal } -> "Queue finished"
            else -> "extract-xiso"
        }
        val text = when {
            current != null -> buildString {
                append(current.target.label)
                append(" · ")
                append(current.phase.ifBlank { "Working" })
                if (current.bytesPerSecond > 0) {
                    append(" · ")
                    append(formatSpeed(current.bytesPerSecond))
                }
                if (current.secondsRemaining > 0) {
                    append(" · ")
                    append(formatEta(current.secondsRemaining))
                }
            }
            items.isNotEmpty() -> QueueOps.summary(items)
            else -> "Waiting for a conversion"
        }

        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this,
            1,
            Intent(this, ConversionService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(current != null)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (current != null) {
            builder
                .setProgress(1000, (current.progress * 1000).toInt(), false)
                .addAction(0, "Cancel", cancel)
        } else if (final || items.any { it.isTerminal }) {
            builder.setProgress(0, 0, false)
            if (items.any { it.status == QueueStatus.Waiting }) {
                builder.addAction(0, "Cancel", cancel)
            }
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Conversions",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Progress of running image conversions"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "extractxiso:conversion").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        JobController.onChange = null
        // Stop the native engine before the process goes away, and wait for it,
        // so a running write does not leave a half written artefact behind.
        JobController.requestCancel()
        val running = job
        if (running != null) {
            runBlocking { withTimeoutOrNull(10_000) { running.join() } }
        }
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "conversion"
        const val NOTIFICATION_ID = 42
        const val ACTION_START = "com.nazatric.extractxiso.action.START"
        const val ACTION_CANCEL = "com.nazatric.extractxiso.action.CANCEL"

        fun start(context: Context) {
            val intent = Intent(context, ConversionService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, ConversionService::class.java).setAction(ACTION_CANCEL)
            context.startService(intent)
        }

        fun formatSpeed(bytesPerSecond: Long): String {
            val value = bytesPerSecond.coerceAtLeast(0)
            return when {
                value >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB/s", value / (1024.0 * 1024.0 * 1024.0))
                value >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", value / (1024.0 * 1024.0))
                value >= 1024L -> String.format(Locale.US, "%.0f KB/s", value / 1024.0)
                else -> "$value B/s"
            }
        }

        fun formatEta(seconds: Long): String {
            if (seconds < 0) return ""
            if (seconds < 60) return "${seconds}s left"
            val minutes = seconds / 60
            if (minutes < 60) return "${minutes}m left"
            val hours = minutes / 60
            return "${hours}h ${minutes % 60}m left"
        }
    }
}
