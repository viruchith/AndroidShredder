package com.viruchith.shredder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.viruchith.shredder.storage.SafHelper
import com.viruchith.shredder.storage.StorageTarget
import com.viruchith.shredder.storage.StorageVolumeMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * ShredderService is a Foreground Service that executes file shredding operations
 * and Free Space Wipe sessions across internal storage, SD cards, and USB OTG drives.
 */
class ShredderService : Service() {

    private val CHANNEL_ID = "ShredderServiceChannel"
    private val NOTIFICATION_ID = 1
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var freeSpaceNotificationJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        ShredderEngine.init(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == FreeSpaceWipeContract.ACTION_CANCEL_FREE_SPACE_WIPE) {
            val sessionId = intent.getStringExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID)
            if (!sessionId.isNullOrBlank()) {
                ShredderEngine.requestCancelFreeSpaceWipe(sessionId)
                updateNotification(
                    createFreeSpaceNotification(
                        title = "Free Space Wipe cancellation requested",
                        text = null,
                        sessionId = sessionId,
                        includeCancelAction = false
                    )
                )
            }
            return START_NOT_STICKY
        }

        val parcelableTargets = intent?.let {
            IntentCompat.getParcelableArrayListExtra(it, EXTRA_TARGETS, StorageTarget::class.java)
        }
        @Suppress("DEPRECATION")
        val legacyFiles = if (parcelableTargets.isNullOrEmpty()) {
            (intent?.getSerializableExtra("files") as? ArrayList<*>)
                ?.filterIsInstance<File>()
                ?.map { StorageTarget.FileTarget(it) }
        } else {
            null
        }
        val targets = (parcelableTargets ?: legacyFiles).orEmpty().filter { target ->
            when (target) {
                is StorageTarget.FileTarget -> target.file.exists()
                is StorageTarget.SafTarget -> SafHelper.exists(this, target.uri)
            }
        }

        val fullWipe = intent?.getBooleanExtra("fullWipe", false) ?: false
        val deleteAfterShred = intent?.getBooleanExtra(
            EXTRA_DELETE_AFTER_SHRED,
            ShredderEngine.deleteAfterShred
        ) ?: ShredderEngine.deleteAfterShred
        val mode = intent?.getStringExtra(FreeSpaceWipeContract.EXTRA_MODE)
        val sessionId = intent?.getStringExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID)

        // Promoting the service to Foreground immediately to satisfy OS requirements.
        val notificationText = when {
            fullWipe -> "Executing full wipe..."
            targets.isNotEmpty() && !deleteAfterShred -> "Shredding files in place..."
            else -> "Starting shredding session..."
        }
        val notification = createNotification(notificationText)
        startForeground(NOTIFICATION_ID, notification)
        acquireWakeLock("active_operation")

        if (mode == FreeSpaceWipeContract.MODE_FREE_SPACE_WIPE_ONLY) {
            if (fullWipe) {
                updateNotification(createNotification("Rejected invalid request: Free Space Wipe cannot factory reset."))
                releaseWakeLock()
                stopSelf()
                return START_NOT_STICKY
            }

            val wipeSessionId = sessionId ?: ShredderEngine.newSessionId()
            val targetLabel = intent.getStringExtra(FreeSpaceWipeContract.EXTRA_TARGET_VOLUME_LABEL)
            val targetTreeUriStr = intent.getStringExtra(FreeSpaceWipeContract.EXTRA_TARGET_TREE_URI)
            val targetDirPath = intent.getStringExtra(FreeSpaceWipeContract.EXTRA_TARGET_DIR_PATH)

            startForeground(
                NOTIFICATION_ID,
                createFreeSpaceNotification(
                    title = targetLabel?.let { "Free Space Wipe ($it)" } ?: "Free Space Wipe in progress",
                    text = null,
                    sessionId = wipeSessionId,
                    includeCancelAction = true
                )
            )

            observeFreeSpaceProgress(wipeSessionId, targetLabel)

            val onWipeComplete: (FreeSpaceWipeResult) -> Unit = { result ->
                freeSpaceNotificationJob?.cancel()
                when (result) {
                    is FreeSpaceWipeResult.Completed -> {
                        updateNotification(
                            createFreeSpaceNotification(
                                "Free Space Wipe completed",
                                result,
                                wipeSessionId,
                                false
                            )
                        )
                    }

                    is FreeSpaceWipeResult.Cancelled -> {
                        updateNotification(
                            createFreeSpaceNotification(
                                "Free Space Wipe cancelled",
                                result,
                                wipeSessionId,
                                false
                            )
                        )
                    }

                    is FreeSpaceWipeResult.Failed -> {
                        updateNotification(
                            createFreeSpaceNotification(
                                "Free Space Wipe failed",
                                result,
                                wipeSessionId,
                                false
                            )
                        )
                    }
                }
                StorageVolumeMonitor.getInstance(applicationContext).refreshVolumes()
                releaseWakeLock()
                stopSelf()
            }

            if (!targetTreeUriStr.isNullOrBlank()) {
                val treeUri = Uri.parse(targetTreeUriStr)
                ShredderEngine.wipeFreeSpaceSafelySaf(
                    context = applicationContext,
                    treeUri = treeUri,
                    sessionId = wipeSessionId,
                    onComplete = onWipeComplete
                )
            } else {
                val wipeBaseDir = if (!targetDirPath.isNullOrBlank()) {
                    File(targetDirPath)
                } else {
                    externalCacheDir ?: File(
                        Environment.getExternalStorageDirectory(),
                        "Android/data/$packageName/cache"
                    )
                }
                ShredderEngine.wipeFreeSpaceSafely(wipeBaseDir, wipeSessionId, onWipeComplete)
            }
            return START_NOT_STICKY
        }

        if (fullWipe) {
            Thread {
                ShredderEngine.wipeFreeSpace(Environment.getExternalStorageDirectory())
                val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                try {
                    dpm.wipeData(0)
                } catch (_: SecurityException) {
                    updateNotification(createNotification("Failed: Device Admin not enabled."))
                }
                releaseWakeLock()
                stopSelf()
            }.start()
        } else if (targets.isNotEmpty()) {
            ShredderEngine.shredTargets(
                context = applicationContext,
                targets = targets,
                deleteAfterShred = deleteAfterShred
            ) {
                StorageVolumeMonitor.getInstance(applicationContext).refreshVolumes()
                releaseWakeLock()
                stopSelf()
            }
        } else {
            releaseWakeLock()
            stopSelf()
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseWakeLock()
        freeSpaceNotificationJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLock(tag: String) {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShredderService::$tag").also {
            it.acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {
            android.util.Log.w("ShredderService", "WakeLock release failed", e)
        } finally {
            wakeLock = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "Shredder Service Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
        }
    }

    private fun createNotification(content: String): Notification {
        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingContentIntent = PendingIntent.getActivity(
            this, 0, contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Secure Shredder")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setContentIntent(pendingContentIntent)
            .build()
    }

    private fun updateNotification(notification: Notification) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun observeFreeSpaceProgress(sessionId: String, targetLabel: String?) {
        freeSpaceNotificationJob?.cancel()
        freeSpaceNotificationJob = serviceScope.launch {
            ShredderEngine.freeSpaceWipeStateFlow.collect { state ->
                if (state.sessionId != sessionId) return@collect

                if (state.status == FreeSpaceWipeStatus.WRITING || state.status == FreeSpaceWipeStatus.CLEANING_UP) {
                    val writtenText = formatBytes(state.writtenBytes)
                    val percent = (state.progress * 100).toInt()
                    val suffix = targetLabel?.let { " ($it)" }.orEmpty()
                    val title = if (state.status == FreeSpaceWipeStatus.CLEANING_UP) {
                        "Free Space Wipe cleaning up$suffix"
                    } else {
                        "Free Space Wipe in progress$suffix"
                    }
                    updateNotification(
                        createFreeSpaceNotification(
                            title = title,
                            text = "$percent% • Written $writtenText",
                            sessionId = sessionId,
                            includeCancelAction = state.status == FreeSpaceWipeStatus.WRITING
                        )
                    )
                }
            }
        }
    }

    private fun createFreeSpaceNotification(
        title: String,
        result: FreeSpaceWipeResult?,
        sessionId: String,
        includeCancelAction: Boolean
    ): Notification {
        val text = when (result) {
            is FreeSpaceWipeResult.Completed -> "100% • Written ${formatBytes(result.writtenBytes)}"
            is FreeSpaceWipeResult.Cancelled -> "Written ${formatBytes(result.writtenBytes)}"
            is FreeSpaceWipeResult.Failed -> result.errorMessage
            null -> "0% • Written 0 B"
        }
        return createFreeSpaceNotification(title, text, sessionId, includeCancelAction)
    }

    private fun createFreeSpaceNotification(
        title: String,
        text: String?,
        sessionId: String,
        includeCancelAction: Boolean
    ): Notification {
        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingContentIntent = PendingIntent.getActivity(
            this, 0, contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text ?: "")
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingContentIntent)

        if (includeCancelAction) {
            val cancelIntent = Intent(this, ShredderService::class.java).apply {
                action = FreeSpaceWipeContract.ACTION_CANCEL_FREE_SPACE_WIPE
                putExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID, sessionId)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val cancelPendingIntent =
                PendingIntent.getService(this, 701, cancelIntent, pendingFlags)
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent
            )
        }

        return builder.build()
    }

    private fun formatBytes(size: Long): String {
        if (size <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = size.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.getDefault(), "%.2f %s", value, units[unitIndex])
    }

    companion object {
        const val EXTRA_TARGETS = "targets"
        const val EXTRA_DELETE_AFTER_SHRED = "delete_after_shred"
    }
}
