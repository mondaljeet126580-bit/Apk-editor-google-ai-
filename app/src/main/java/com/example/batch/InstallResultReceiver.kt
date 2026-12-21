package com.example.batch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.example.util.ApkInstallHelper

/**
 * Receives callbacks from Android's PackageInstaller.Session API during Auto Batch Clone
 * and single-APK installs from Common Edit / Full Edit / Projects.
 * Handles STATUS_PENDING_USER_ACTION (launching the direct PackageInstaller confirmation dialog
 * without triggering the "Open with" chooser), STATUS_SUCCESS, and failure/cancellation states
 * with exact PackageInstaller.EXTRA_STATUS_MESSAGE reporting.
 */
class InstallResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().trim()
    val otherPackage = intent.getStringExtra(PackageInstaller.EXTRA_OTHER_PACKAGE_NAME)?.trim()
    val isSingleInstall = intent.getBooleanExtra(ApkInstallHelper.EXTRA_SINGLE_INSTALL, false)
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
            val errMsg = "Unable to launch confirmation dialog: ${e.message}"
            if (isSingleInstall) {
              ApkInstallHelper.reportInstallFailure(
                packageName = targetPackage,
                statusCode = status,
                statusLabel = "Installer Launch Error",
                message = errMsg,
                otherPackageName = otherPackage,
              )
            } else {
              BatchCloneManager.onInstallCallback(
                context = context,
                packageName = targetPackage,
                success = false,
                aborted = false,
                message = errMsg,
              )
            }
          }
        }
      }
      PackageInstaller.STATUS_SUCCESS -> {
        if (isSingleInstall) {
          ApkInstallHelper.clearLastFailure()
        } else {
          BatchCloneManager.onInstallCallback(
            context = context,
            packageName = targetPackage,
            success = true,
            aborted = false,
            message = "Installed successfully",
          )
        }
      }
      PackageInstaller.STATUS_FAILURE_ABORTED -> {
        if (!isSingleInstall) {
          BatchCloneManager.onInstallCallback(
            context = context,
            packageName = targetPackage,
            success = false,
            aborted = true,
            message = rawMessage.ifBlank { "Installation canceled" },
          )
        }
      }
      else -> {
        val statusLabel =
          when (status) {
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Package conflict"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Incompatible APK"
            PackageInstaller.STATUS_FAILURE_INVALID -> "Invalid APK"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Insufficient storage"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Install blocked"
            else -> "Install failed (status $status)"
          }
        val exactMessage =
          buildString {
            append(if (rawMessage.isNotBlank()) rawMessage else statusLabel)
            if (!otherPackage.isNullOrBlank() && !rawMessage.contains(otherPackage)) {
              append("\nConflicting package: $otherPackage")
            }
          }
        val fullDetail =
          if (rawMessage.isNotBlank()) "$statusLabel: $exactMessage" else exactMessage

        if (isSingleInstall) {
          ApkInstallHelper.reportInstallFailure(
            packageName = targetPackage,
            statusCode = status,
            statusLabel = statusLabel,
            message = exactMessage,
            otherPackageName = otherPackage,
          )
        } else {
          BatchCloneManager.onInstallCallback(
            context = context,
            packageName = targetPackage,
            success = false,
            aborted = false,
            message = fullDetail,
          )
        }
      }
    }
  }
}
