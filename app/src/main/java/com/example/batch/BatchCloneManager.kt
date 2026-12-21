package com.example.batch

import android.app.PendingIntent
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import com.example.MainActivity
import com.example.data.InstalledAppItem
import com.example.engine.CachedApkTemplate
import com.example.engine.FastBatchCloneEngine
import com.example.engine.SigningOptions
import com.example.util.ApkInstallHelper
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class BatchCloneUiState(
  val isRunning: Boolean = false,
  val isWaitingForInstall: Boolean = false,
  val targetAppName: String = "",
  val targetPackageName: String = "",
  val currentNumber: Int = 21,
  val currentCloneLabel: String = "",
  val currentClonePackage: String = "",
  val statusMessage: String = "Ready to batch clone",
  val completedCount: Int = 0,
  val targetCloneCount: Int? = null,
  val lastInstalledPackage: String = "",
  val autoCleanupEnabled: Boolean = true,
  val autoInstallAssistEnabled: Boolean = true,
  val isTemplateCached: Boolean = false,
  val lastErrorMessage: String = "",
  val logs: List<String> = emptyList(),
)

sealed interface InstallOutcome {
  data class Success(val message: String) : InstallOutcome
  data class Aborted(val message: String) : InstallOutcome
  data class Failed(val message: String) : InstallOutcome
}

object BatchCloneManager {
  const val EXTRA_TARGET_PACKAGE = "extra_batch_target_package"
  const val EXTRA_CLONE_LABEL = "extra_batch_clone_label"
  const val EXTRA_OPEN_AUTO_BATCH = "extra_open_auto_batch"

  private const val INSTALL_TIMEOUT_MS = 180_000L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var batchJob: Job? = null

  private val _uiState = MutableStateFlow(BatchCloneUiState())
  val uiState: StateFlow<BatchCloneUiState> = _uiState.asStateFlow()

  @Volatile
  private var cachedTemplate: CachedApkTemplate? = null

  @Volatile
  private var pendingInstallDeferred: CompletableDeferred<InstallOutcome>? = null

  @Volatile
  private var pendingInstallPackage: String? = null

  @Volatile
  private var lastReturnTimeMs: Long = 0L

  private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

  fun isAutoInstallActive(): Boolean {
    val state = _uiState.value
    return state.isRunning && state.autoInstallAssistEnabled
  }

  fun isWaitingForInstall(): Boolean {
    val state = _uiState.value
    return state.isRunning && state.isWaitingForInstall
  }

  fun isCurrentPackageInstalled(context: Context): Boolean {
    val pkg = pendingInstallPackage ?: return false
    return FastBatchCloneEngine.isPackageInstalled(context, pkg)
  }

  fun setAutoCleanupEnabled(enabled: Boolean) {
    _uiState.update { it.copy(autoCleanupEnabled = enabled) }
  }

  fun setAutoInstallAssistEnabled(enabled: Boolean) {
    _uiState.update { it.copy(autoInstallAssistEnabled = enabled) }
    AutoInstallAccessibilityService.onBatchStateChanged(isAutoInstallActive())
  }

  fun clearLogs() {
    _uiState.update { it.copy(logs = emptyList()) }
  }

  fun clearLastError() {
    _uiState.update { it.copy(lastErrorMessage = "") }
  }

  fun clearTemplateCache() {
    cachedTemplate?.templateFile?.delete()
    cachedTemplate = null
    _uiState.update { it.copy(isTemplateCached = false) }
    appendLog("Cleared cached template ZIP.")
  }

  fun canDrawOverlays(context: Context): Boolean {
    return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
  }

  fun openOverlayPermissionSettings(context: Context) {
    val intent =
      Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
      ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
  }

  fun startBatch(
    context: Context,
    targetApp: InstalledAppItem,
    namePrefix: String,
    startNumber: Int,
    maxCloneCount: Int? = null,
    autoCleanup: Boolean,
    autoInstallAssist: Boolean,
    signingOptions: SigningOptions,
  ) {
    val appCtx = context.applicationContext
    if (_uiState.value.isRunning) return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appCtx.packageManager.canRequestPackageInstalls()) {
      Toast.makeText(
        appCtx,
        "Please allow 'Install unknown apps' for APK Editor GM first, then tap Start again.",
        Toast.LENGTH_LONG,
      ).show()
      val settingsIntent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
          data = Uri.parse("package:${appCtx.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      runCatching { appCtx.startActivity(settingsIntent) }
      appendLog("Permission required: enable 'Install unknown apps' for APK Editor GM.")
      return
    }

    val cleanPrefix = namePrefix.trim().ifBlank { targetApp.appName.ifBlank { "Clone" } }
    val safeStart = startNumber.coerceAtLeast(1)
    val safeLimit = maxCloneCount?.takeIf { it > 0 }

    _uiState.update {
      it.copy(
        isRunning = true,
        isWaitingForInstall = false,
        targetAppName = targetApp.appName,
        targetPackageName = targetApp.packageName,
        currentNumber = safeStart,
        currentCloneLabel = "$cleanPrefix$safeStart",
        currentClonePackage = "",
        statusMessage = "Preparing reusable APK template...",
        completedCount = 0,
        targetCloneCount = safeLimit,
        lastInstalledPackage = "",
        autoCleanupEnabled = autoCleanup,
        autoInstallAssistEnabled = autoInstallAssist,
        lastErrorMessage = "",
      )
    }

    val limitSummary =
      if (safeLimit != null) {
        val endNum = safeStart + safeLimit - 1
        "target: $safeLimit clones ($cleanPrefix$safeStart → $cleanPrefix$endNum)"
      } else {
        "unlimited starting at #$safeStart"
      }
    appendLog("Started Auto Batch Clone for ${targetApp.appName} ($limitSummary).")

    // Start persistent Foreground Service so loop never stalls in background
    BatchCloneForegroundService.startOrUpdate(
      context = appCtx,
      message = "Preparing template for ${targetApp.appName}...",
      completedCount = 0,
      targetLimit = safeLimit,
    )
    AutoInstallAccessibilityService.onBatchStateChanged(isAutoInstallActive())

    batchJob?.cancel()
    batchJob =
      scope.launch {
        val reservedPackages = HashSet<String>()
        try {
          val sourceApkFile = File(targetApp.sourceApkPath)
          if (!sourceApkFile.exists() || !sourceApkFile.canRead()) {
            throw IllegalStateException("Cannot read base APK at ${targetApp.sourceApkPath}")
          }
          val splitFiles = targetApp.splitApkPaths.map { File(it) }.filter { it.exists() && it.canRead() }

          val templateStartMs = SystemClock.elapsedRealtime()
          val hadCacheBefore = cachedTemplate != null
          val template =
            FastBatchCloneEngine.buildOrReuseTemplate(
              cacheDir = appCtx.cacheDir,
              sourceApkFile = sourceApkFile,
              splitApkFiles = splitFiles,
              existingTemplate = cachedTemplate,
              onProgress = { progress ->
                _uiState.update { it.copy(statusMessage = progress) }
                BatchCloneForegroundService.startOrUpdate(
                  context = appCtx,
                  message = progress,
                  completedCount = _uiState.value.completedCount,
                  targetLimit = safeLimit,
                )
              },
            )
          val reused = hadCacheBefore && template === cachedTemplate
          cachedTemplate = template
          _uiState.update { it.copy(isTemplateCached = true) }

          val templateSec = (SystemClock.elapsedRealtime() - templateStartMs) / 1000.0
          val templateSizeText = ApkInstallHelper.formatFileSize(template.templateFile.length())
          if (reused) {
            appendLog("Reused cached merged template ($templateSizeText) — instant stamping ready!")
          } else {
            appendLog(
              String.format(
                Locale.US,
                "Built reusable template (%d entries, %s) in %.1fs.",
                template.templateEntryCount,
                templateSizeText,
                templateSec,
              )
            )
          }

          val batchApksDir = File(appCtx.cacheDir, "batch_apks").apply { mkdirs() }
          var cloneNum = safeStart

          while (currentCoroutineContext().isActive && _uiState.value.isRunning) {
            if (safeLimit != null && _uiState.value.completedCount >= safeLimit) {
              break
            }

            val cloneLabel = "$cleanPrefix$cloneNum"
            val clonePkg =
              FastBatchCloneEngine.generateUniquePackageName(
                context = appCtx,
                basePackageName = targetApp.packageName,
                cloneNumber = cloneNum,
                reservedPackages = reservedPackages,
              )
            reservedPackages.add(clonePkg)

            _uiState.update {
              it.copy(
                currentNumber = cloneNum,
                currentCloneLabel = cloneLabel,
                currentClonePackage = clonePkg,
                isWaitingForInstall = false,
                statusMessage = "Cloning $cloneLabel ($clonePkg)...",
              )
            }
            BatchCloneForegroundService.startOrUpdate(
              context = appCtx,
              message = "Building $cloneLabel ($clonePkg)...",
              completedCount = _uiState.value.completedCount,
              targetLimit = safeLimit,
            )

            val buildStartMs = SystemClock.elapsedRealtime()
            val signedApk = File(batchApksDir, "${clonePkg}.apk")
            if (signedApk.exists()) signedApk.delete()

            FastBatchCloneEngine.buildFastCloneFromTemplate(
              context = appCtx,
              template = template,
              cloneAppLabel = cloneLabel,
              clonePackageName = clonePkg,
              outputSignedApk = signedApk,
              signingOptions = signingOptions,
              onProgress = { step ->
                _uiState.update { it.copy(statusMessage = step) }
              },
            )

            val buildSec = (SystemClock.elapsedRealtime() - buildStartMs) / 1000.0
            val apkSize = ApkInstallHelper.formatFileSize(signedApk.length())
            appendLog(
              String.format(
                Locale.US,
                "Built %s (%s) in %.1fs • %s",
                cloneLabel,
                clonePkg,
                buildSec,
                apkSize,
              )
            )

            if (!_uiState.value.autoCleanupEnabled) {
              val safeFileName = "${cloneLabel.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk"
              exportBatchApkToDownloads(appCtx, signedApk, safeFileName)
            }

            if (!currentCoroutineContext().isActive || !_uiState.value.isRunning) {
              if (_uiState.value.autoCleanupEnabled) signedApk.delete()
              break
            }

            // Prepare install session callback deferred + PackageManager safety watcher
            val deferred = CompletableDeferred<InstallOutcome>()
            pendingInstallDeferred = deferred
            pendingInstallPackage = clonePkg
            _uiState.update {
              it.copy(
                isWaitingForInstall = true,
                statusMessage = "Installing $cloneLabel ($clonePkg)...",
              )
            }
            BatchCloneForegroundService.startOrUpdate(
              context = appCtx,
              message = "Installing $cloneLabel...",
              completedCount = _uiState.value.completedCount,
              targetLimit = safeLimit,
            )

            // Safety watcher: detects install completion even if Vivo Funtouch OS / V-Appstore delays callback
            val watcherJob =
              launch {
                delay(1500L)
                while (isActive && !deferred.isCompleted) {
                  if (FastBatchCloneEngine.isPackageInstalled(appCtx, clonePkg)) {
                    delay(450L)
                    if (!deferred.isCompleted) {
                      deferred.complete(InstallOutcome.Success("Installed (verified via PackageManager)"))
                    }
                    break
                  }
                  delay(750L)
                }
              }

            try {
              commitInstallSession(
                context = appCtx,
                apkFile = signedApk,
                targetPackageName = clonePkg,
                cloneLabel = cloneLabel,
                requestCode = (cloneNum and 0x7FFF) + 5000,
              )

              val outcome =
                withTimeoutOrNull(INSTALL_TIMEOUT_MS) {
                  deferred.await()
                } ?: InstallOutcome.Failed("Timed out waiting for installer confirmation.")

              watcherJob.cancel()
              pendingInstallDeferred = null
              pendingInstallPackage = null
              _uiState.update { it.copy(isWaitingForInstall = false) }

              if (_uiState.value.autoCleanupEnabled) {
                signedApk.delete()
              }

              when (outcome) {
                is InstallOutcome.Success -> {
                  val nextCount = _uiState.value.completedCount + 1
                  val reachedLimit = safeLimit != null && nextCount >= safeLimit

                  if (reachedLimit) {
                    val doneMsg = "Completed $nextCount/$safeLimit clones!"
                    _uiState.update {
                      it.copy(
                        completedCount = nextCount,
                        lastInstalledPackage = clonePkg,
                        statusMessage = doneMsg,
                      )
                    }
                    appendLog("Installed $cloneLabel ($clonePkg) — $doneMsg")
                    bringAppToForeground(appCtx, force = true)
                    break
                  } else {
                    val progressNote =
                      if (safeLimit != null) "$nextCount/$safeLimit" else "$nextCount"
                    _uiState.update {
                      it.copy(
                        completedCount = nextCount,
                        lastInstalledPackage = clonePkg,
                        statusMessage = "Installed $cloneLabel ($progressNote)! Returning for #${cloneNum + 1}...",
                      )
                    }
                    appendLog("Installed $cloneLabel ($clonePkg) — done: $progressNote.")
                    BatchCloneForegroundService.startOrUpdate(
                      context = appCtx,
                      message = "Installed $cloneLabel! Preparing #${cloneNum + 1}...",
                      completedCount = nextCount,
                      targetLimit = safeLimit,
                    )

                    // Bring APK Editor GM back to foreground (bypasses Vivo V-Appstore / iManager scan)
                    bringAppToForeground(appCtx, force = true)
                    delay(850L)
                    cloneNum++
                  }
                }
                is InstallOutcome.Aborted -> {
                  appendLog("Stopped: installation canceled for $cloneLabel.")
                  _uiState.update {
                    it.copy(statusMessage = "Stopped: user canceled installation of $cloneLabel.")
                  }
                  bringAppToForeground(appCtx, force = true)
                  break
                }
                is InstallOutcome.Failed -> {
                  appendLog("Error installing $cloneLabel: ${outcome.message}")
                  _uiState.update {
                    it.copy(
                      statusMessage = "Stopped on error: ${outcome.message}",
                      lastErrorMessage = outcome.message,
                    )
                  }
                  bringAppToForeground(appCtx, force = true)
                  break
                }
              }
            } finally {
              watcherJob.cancel()
              pendingInstallDeferred = null
              pendingInstallPackage = null
              if (_uiState.value.autoCleanupEnabled && signedApk.exists()) {
                signedApk.delete()
              }
            }
          }
        } catch (e: kotlinx.coroutines.CancellationException) {
          _uiState.update { it.copy(statusMessage = "Batch cloning stopped.") }
        } catch (e: Exception) {
          val msg = e.message ?: "Unexpected error during batch cloning."
          appendLog("Batch error: $msg")
          _uiState.update {
            it.copy(
              statusMessage = "Stopped: $msg",
              lastErrorMessage = msg,
            )
          }
        } finally {
          pendingInstallDeferred = null
          pendingInstallPackage = null
          _uiState.update {
            it.copy(
              isRunning = false,
              isWaitingForInstall = false,
            )
          }
          AutoInstallAccessibilityService.onBatchStateChanged(false)
          BatchCloneForegroundService.stop(appCtx)
        }
      }
  }

  fun stopBatch(context: Context) {
    val appCtx = context.applicationContext
    val wasRunning = _uiState.value.isRunning
    _uiState.update {
      it.copy(
        isRunning = false,
        isWaitingForInstall = false,
        statusMessage = if (wasRunning) "Stopped by user." else it.statusMessage,
      )
    }
    AutoInstallAccessibilityService.onBatchStateChanged(false)
    pendingInstallDeferred?.complete(InstallOutcome.Aborted("Stopped by user"))
    pendingInstallDeferred = null
    pendingInstallPackage = null
    batchJob?.cancel()
    batchJob = null
    BatchCloneForegroundService.stop(appCtx)
    if (wasRunning) {
      appendLog("Batch clone stopped by user.")
    }
  }

  fun onInstallCallback(
    context: Context,
    packageName: String?,
    success: Boolean,
    aborted: Boolean,
    message: String,
  ) {
    val deferred = pendingInstallDeferred
    val expectedPkg = pendingInstallPackage
    if (deferred == null || deferred.isCompleted) return
    if (expectedPkg != null && !packageName.isNullOrBlank() && packageName != expectedPkg) {
      return
    }
    val outcome =
      when {
        success -> InstallOutcome.Success(message)
        aborted -> InstallOutcome.Aborted(message)
        else -> InstallOutcome.Failed(message)
      }
    deferred.complete(outcome)
    if (success) {
      bringAppToForeground(context, force = true)
    }
  }

  /**
   * Instant OS-level ACTION_PACKAGE_ADDED callback from BatchCloneForegroundService.
   */
  fun onPackageAddedDetected(context: Context, addedPackage: String) {
    if (!_uiState.value.isRunning) return
    val expectedPkg = pendingInstallPackage ?: return
    if (addedPackage != expectedPkg) return
    val deferred = pendingInstallDeferred
    if (deferred != null && !deferred.isCompleted) {
      deferred.complete(InstallOutcome.Success("Installed (ACTION_PACKAGE_ADDED)"))
    }
    bringAppToForeground(context, force = true)
  }

  /**
   * Called by AutoInstallAccessibilityService when it detects install completion or Vivo's
   * V-Appstore / iManager virus-scan screen right after the clone finishes installing.
   */
  fun notifyInstalledAndReturn(context: Context) {
    if (!_uiState.value.isRunning) return
    val deferred = pendingInstallDeferred
    if (deferred != null && !deferred.isCompleted && isCurrentPackageInstalled(context)) {
      deferred.complete(InstallOutcome.Success("Installed (detected by auto-return)"))
    }
    bringAppToForeground(context, force = false)
  }

  fun bringAppToForeground(context: Context, force: Boolean = false) {
    val now = SystemClock.elapsedRealtime()
    if (!force && now - lastReturnTimeMs < 750L) return
    lastReturnTimeMs = now
    val intent =
      Intent(context.applicationContext, MainActivity::class.java).apply {
        addFlags(
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        putExtra(EXTRA_OPEN_AUTO_BATCH, true)
      }
    runCatching { context.applicationContext.startActivity(intent) }
  }

  fun isAccessibilityServiceEnabled(context: Context): Boolean {
    if (AutoInstallAccessibilityService.isConnected) return true
    return try {
      val enabledServices =
        Settings.Secure.getString(
          context.contentResolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
      val expectedComponent = ComponentName(context, AutoInstallAccessibilityService::class.java)
      val fullName = expectedComponent.flattenToString()
      val shortName = expectedComponent.flattenToShortString()
      enabledServices.split(':').any { entry ->
        entry.equals(fullName, ignoreCase = true) || entry.equals(shortName, ignoreCase = true)
      }
    } catch (_: Exception) {
      false
    }
  }

  fun openAccessibilitySettings(context: Context) {
    val intent =
      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
  }

  private suspend fun commitInstallSession(
    context: Context,
    apkFile: File,
    targetPackageName: String,
    cloneLabel: String,
    requestCode: Int,
  ) =
    withContext(Dispatchers.IO) {
      val packageInstaller = context.packageManager.packageInstaller
      val params =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
          setAppPackageName(targetPackageName)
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
            action = "com.example.batch.ACTION_INSTALL_RESULT"
            putExtra(EXTRA_TARGET_PACKAGE, targetPackageName)
            putExtra(EXTRA_CLONE_LABEL, cloneLabel)
          }
        val flags =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
          } else {
            PendingIntent.FLAG_UPDATE_CURRENT
          }
        val pendingIntent = PendingIntent.getBroadcast(context, requestCode, callbackIntent, flags)
        session.commit(pendingIntent.intentSender)
      } catch (e: Exception) {
        runCatching { session.abandon() }
        throw e
      } finally {
        runCatching { session.close() }
      }
    }

  private fun exportBatchApkToDownloads(context: Context, signedApk: File, fileName: String) {
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/ApkEditor/"
        val values =
          ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
          }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
          FileInputStream(signedApk).use { input -> input.copyTo(out, 64 * 1024) }
        }
        val doneValues = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, doneValues, null, null)
      } else {
        @Suppress("DEPRECATION")
        val dir =
          File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "ApkEditor",
          ).apply { mkdirs() }
        val target = File(dir, fileName)
        FileInputStream(signedApk).use { input ->
          FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
        }
      }
    }
  }

  private fun appendLog(entry: String) {
    val line = "[${timeFormat.format(Date())}] $entry"
    _uiState.update { state ->
      val updated = (listOf(line) + state.logs).take(60)
      state.copy(logs = updated)
    }
  }
}
