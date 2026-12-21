package com.example.util

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.batch.BatchCloneManager
import com.example.batch.InstallResultReceiver
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class InstallFailureEvent(
  val packageName: String?,
  val statusCode: Int,
  val statusLabel: String,
  val message: String,
  val otherPackageName: String?,
)

object ApkInstallHelper {
  const val EXTRA_SINGLE_INSTALL = "extra_single_install"
  private const val ACTION_SINGLE_INSTALL_RESULT = "com.example.util.ACTION_SINGLE_INSTALL_RESULT"

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val _lastFailure = MutableStateFlow<InstallFailureEvent?>(null)
  val lastFailure: StateFlow<InstallFailureEvent?> = _lastFailure.asStateFlow()

  fun reportInstallFailure(
    packageName: String?,
    statusCode: Int,
    statusLabel: String,
    message: String,
    otherPackageName: String?,
  ) {
    _lastFailure.value =
      InstallFailureEvent(
        packageName = packageName,
        statusCode = statusCode,
        statusLabel = statusLabel,
        message = message,
        otherPackageName = otherPackageName,
      )
  }

  fun clearLastFailure() {
    _lastFailure.value = null
  }

  fun installApk(context: Context, apkFile: File?, fallbackUri: Uri) {
    val appCtx = context.applicationContext
    val resolvedFile =
      if (apkFile != null && apkFile.exists()) {
        apkFile
      } else {
        stageUriToCacheFile(appCtx, fallbackUri)
      }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appCtx.packageManager.canRequestPackageInstalls()) {
      Toast.makeText(
        appCtx,
        "Please enable 'Install unknown apps' for APK Editor GM, then tap Install again.",
        Toast.LENGTH_LONG,
      ).show()
      val settingsIntent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
          data = Uri.parse("package:${appCtx.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      try {
        appCtx.startActivity(settingsIntent)
        return
      } catch (_: Exception) {
        // Proceed to install intent fallback
      }
    }

    if (resolvedFile != null && resolvedFile.exists()) {
      scope.launch {
        val committed = commitSingleInstallSession(appCtx, resolvedFile)
        if (!committed) {
          launchLegacyViewInstaller(appCtx, resolvedFile, fallbackUri)
        }
      }
    } else {
      launchLegacyViewInstaller(appCtx, null, fallbackUri)
    }
  }

  private fun commitSingleInstallSession(context: Context, apkFile: File): Boolean {
    return try {
      val pm = context.packageManager
      val targetPkg =
        runCatching {
          val info =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
              @Suppress("DEPRECATION")
              pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
          info?.packageName
        }.getOrNull()

      val packageInstaller = pm.packageInstaller
      val params =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
          if (!targetPkg.isNullOrBlank()) {
            setAppPackageName(targetPkg)
          }
          setSize(apkFile.length())
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
          }
        }
      val sessionId = packageInstaller.createSession(params)
      val session = packageInstaller.openSession(sessionId)
      try {
        session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
          FileInputStream(apkFile).use { input ->
            input.copyTo(out, 128 * 1024)
          }
          session.fsync(out)
        }
        val callbackIntent =
          Intent(context, InstallResultReceiver::class.java).apply {
            action = ACTION_SINGLE_INSTALL_RESULT
            putExtra(EXTRA_SINGLE_INSTALL, true)
            if (!targetPkg.isNullOrBlank()) {
              putExtra(BatchCloneManager.EXTRA_TARGET_PACKAGE, targetPkg)
            }
          }
        val flags =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
          } else {
            PendingIntent.FLAG_UPDATE_CURRENT
          }
        val reqCode = ((sessionId and 0x7FFF) + 9000)
        val pendingIntent = PendingIntent.getBroadcast(context, reqCode, callbackIntent, flags)
        session.commit(pendingIntent.intentSender)
        true
      } catch (e: Exception) {
        runCatching { session.abandon() }
        false
      } finally {
        runCatching { session.close() }
      }
    } catch (_: Exception) {
      false
    }
  }

  private fun launchLegacyViewInstaller(context: Context, resolvedFile: File?, fallbackUri: Uri) {
    val installUri =
      if (resolvedFile != null && resolvedFile.exists()) {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", resolvedFile)
      } else {
        fallbackUri
      }

    val intent =
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(installUri, "application/vnd.android.package-archive")
        clipData = ClipData.newRawUri("apk", installUri)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
      }
    try {
      context.startActivity(intent)
    } catch (e: Exception) {
      reportInstallFailure(
        packageName = null,
        statusCode = PackageInstaller.STATUS_FAILURE,
        statusLabel = "Unable to Launch Installer",
        message = e.message ?: "No package installer found on device.",
        otherPackageName = null,
      )
    }
  }

  fun shareApk(context: Context, apkFile: File?, fallbackUri: Uri, fileName: String) {
    val resolvedFile =
      if (apkFile != null && apkFile.exists()) {
        apkFile
      } else {
        stageUriToCacheFile(context, fallbackUri)
      }

    val shareUri =
      if (resolvedFile != null && resolvedFile.exists()) {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", resolvedFile)
      } else {
        fallbackUri
      }

    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = "application/vnd.android.package-archive"
        putExtra(Intent.EXTRA_STREAM, shareUri)
        putExtra(Intent.EXTRA_SUBJECT, fileName)
        clipData = ClipData.newRawUri(fileName, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    try {
      val chooser = Intent.createChooser(intent, "Share $fileName").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(chooser)
    } catch (e: Exception) {
      Toast.makeText(context, "Unable to share APK: ${e.message}", Toast.LENGTH_LONG).show()
    }
  }

  private fun stageUriToCacheFile(context: Context, uri: Uri): File? {
    return try {
      val dir = File(context.cacheDir, "install_staging").apply { mkdirs() }
      val out = File(dir, "staged_${System.currentTimeMillis()}.apk")
      context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(out).use { output -> input.copyTo(output, 64 * 1024) }
      } ?: return null
      out
    } catch (_: Exception) {
      null
    }
  }

  fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(java.util.Locale.US, "%.2f MB", mb)
  }
}
