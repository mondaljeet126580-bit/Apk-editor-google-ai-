package com.example.batch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Persistent Foreground Service that keeps the Auto Batch Clone loop alive and uninterrupted
 * whenever the app temporarily loses focus to the system Install dialog or Vivo's virus scanner.
 * Also listens for ACTION_PACKAGE_ADDED for instant install completion detection.
 */
class BatchCloneForegroundService : Service() {

  private var packageAddedReceiverRegistered = false

  private val packageAddedReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_PACKAGE_ADDED) {
          val pkg = intent.data?.schemeSpecificPart
          if (!pkg.isNullOrBlank()) {
            BatchCloneManager.onPackageAddedDetected(context, pkg)
          }
        }
      }
    }

  override fun onCreate() {
    super.onCreate()
    registerPackageReceiver()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP_SERVICE) {
      stopSelf()
      return START_NOT_STICKY
    }

    val message = intent?.getStringExtra(EXTRA_MESSAGE) ?: "Auto Batch Clone running..."
    val completed = intent?.getIntExtra(EXTRA_COMPLETED, 0) ?: 0
    val targetLimit = intent?.getIntExtra(EXTRA_TARGET_LIMIT, -1) ?: -1

    val notification = buildNotification(message, completed, targetLimit.takeIf { it > 0 })
    try {
      val serviceType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
          0
        }
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    } catch (_: Exception) {
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      nm?.notify(NOTIFICATION_ID, notification)
    }

    return START_STICKY
  }

  override fun onDestroy() {
    unregisterPackageReceiver()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun registerPackageReceiver() {
    if (packageAddedReceiverRegistered) return
    val filter =
      IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
        addDataScheme("package")
      }
    ContextCompat.registerReceiver(
      this,
      packageAddedReceiver,
      filter,
      ContextCompat.RECEIVER_EXPORTED,
    )
    packageAddedReceiverRegistered = true
  }

  private fun unregisterPackageReceiver() {
    if (!packageAddedReceiverRegistered) return
    runCatching { unregisterReceiver(packageAddedReceiver) }
    packageAddedReceiverRegistered = false
  }

  private fun ensureNotificationChannel() {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val channel =
      NotificationChannel(
        NOTIFICATION_CHANNEL_ID,
        "Auto Batch Clone",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Keeps Auto Batch Clone active in background with a Stop button."
      }
    nm.createNotificationChannel(channel)
  }

  private fun buildNotification(
    message: String,
    completedCount: Int,
    targetLimit: Int?,
  ): Notification {
    ensureNotificationChannel()

    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        putExtra(BatchCloneManager.EXTRA_OPEN_AUTO_BATCH, true)
      }
    val openPendingIntent =
      PendingIntent.getActivity(
        this,
        101,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent =
      Intent(this, BatchStopReceiver::class.java).apply {
        action = BatchStopReceiver.ACTION_STOP_BATCH
      }
    val stopPendingIntent =
      PendingIntent.getBroadcast(
        this,
        102,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val progressText =
      if (targetLimit != null) {
        "Auto Batch Clone • Done: $completedCount / $targetLimit"
      } else {
        "Auto Batch Clone • Done: $completedCount"
      }

    return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(progressText)
      .setContentText(message)
      .setStyle(NotificationCompat.BigTextStyle().bigText(message))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setContentIntent(openPendingIntent)
      .addAction(0, "Stop Batch", stopPendingIntent)
      .build()
  }

  companion object {
    const val NOTIFICATION_CHANNEL_ID = "batch_clone_status_channel"
    const val NOTIFICATION_ID = 4201
    private const val ACTION_UPDATE_SERVICE = "com.example.batch.ACTION_UPDATE_FOREGROUND"
    private const val ACTION_STOP_SERVICE = "com.example.batch.ACTION_STOP_FOREGROUND"
    private const val EXTRA_MESSAGE = "extra_fg_message"
    private const val EXTRA_COMPLETED = "extra_fg_completed"
    private const val EXTRA_TARGET_LIMIT = "extra_fg_target_limit"

    fun startOrUpdate(
      context: Context,
      message: String,
      completedCount: Int,
      targetLimit: Int?,
    ) {
      val appCtx = context.applicationContext
      val intent =
        Intent(appCtx, BatchCloneForegroundService::class.java).apply {
          action = ACTION_UPDATE_SERVICE
          putExtra(EXTRA_MESSAGE, message)
          putExtra(EXTRA_COMPLETED, completedCount)
          putExtra(EXTRA_TARGET_LIMIT, targetLimit ?: -1)
        }
      runCatching { ContextCompat.startForegroundService(appCtx, intent) }
    }

    fun stop(context: Context) {
      val appCtx = context.applicationContext
      runCatching { appCtx.stopService(Intent(appCtx, BatchCloneForegroundService::class.java)) }
    }
  }
}
