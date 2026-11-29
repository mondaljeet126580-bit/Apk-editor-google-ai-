package com.example.batch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives callbacks from Android's PackageInstaller.Session API during Auto Batch Clone.
 * Handles STATUS_PENDING_USER_ACTION (launching the direct PackageInstaller confirmation dialog
 * without triggering the "Open with" chooser), STATUS_SUCCESS, and failure/cancellation states.
 */
class InstallResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
    val targetPackage =
      intent.getStringExtra(BatchCloneManager.EXTRA_TARGET_PACKAGE)
        ?: intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)

    when (status) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val confirmIntent =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
          } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
          }
        if (confirmIntent != null) {
          confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          try {
            context.startActivity(confirmIntent)
          } catch (e: Exception) {
            BatchCloneManager.onInstallCallback(
              context = context,
              packageName = targetPackage,
              success = false,
              aborted = false,
              message = "Unable to launch confirmation dialog: ${e.message}",
            )
          }
        }
      }
      PackageInstaller.STATUS_SUCCESS -> {
        BatchCloneManager.onInstallCallback(
          context = context,
          packageName = targetPackage,
          success = true,
          aborted = false,
          message = "Installed successfully",
        )
      }
      PackageInstaller.STATUS_FAILURE_ABORTED -> {
        BatchCloneManager.onInstallCallback(
          context = context,
          packageName = targetPackage,
          success = false,
          aborted = true,
          message = message.ifBlank { "Installation canceled" },
        )
      }
      else -> {
        val detail =
          when (status) {
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Package conflict: $message"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Incompatible APK: $message"
            PackageInstaller.STATUS_FAILURE_INVALID -> "Invalid APK: $message"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Insufficient storage: $message"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Install blocked: $message"
            else -> message.ifBlank { "Install failed (status $status)" }
          }
        BatchCloneManager.onInstallCallback(
          context = context,
          packageName = targetPackage,
          success = false,
          aborted = false,
          message = detail,
        )
      }
    }
  }
}
