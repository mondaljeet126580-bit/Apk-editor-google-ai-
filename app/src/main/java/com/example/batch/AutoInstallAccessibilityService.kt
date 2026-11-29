package com.example.batch

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * 100% Hands-Free Auto-Install & Vivo Auto-Back Accessibility Service for Android 13–15 / Funtouch OS.
 *
 * STRICT SAFETY RULE:
 * Whenever Auto Batch Clone is stopped, idle, or its Hands-Free toggle is OFF, this service
 * immediately stops its watchdog and performs ZERO actions anywhere on the device.
 */
class AutoInstallAccessibilityService : AccessibilityService() {

  private val mainHandler = Handler(Looper.getMainLooper())

  private var lastTapTimeMs: Long = 0L
  private var lastTapKey: String = ""
  private var lastBackTimeMs: Long = 0L
  private var backRetryCount: Int = 0
  private var watchdogRunning: Boolean = false

  private val watchdogRunnable =
    object : Runnable {
      override fun run() {
        if (!BatchCloneManager.isAutoInstallActive()) {
          stopWatchdog()
          return
        }
        runCatching { inspectAllWindowsAndAct() }
        if (BatchCloneManager.isAutoInstallActive()) {
          mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        } else {
          stopWatchdog()
        }
      }
    }

  override fun onServiceConnected() {
    super.onServiceConnected()
    isConnected = true
    activeInstance = this
    if (BatchCloneManager.isAutoInstallActive()) {
      startWatchdog()
    }
  }

  override fun onUnbind(intent: Intent?): Boolean {
    stopWatchdog()
    isConnected = false
    if (activeInstance === this) activeInstance = null
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    stopWatchdog()
    isConnected = false
    if (activeInstance === this) activeInstance = null
    super.onDestroy()
  }

  override fun onInterrupt() = Unit

  fun startWatchdog() {
    mainHandler.post {
      if (!BatchCloneManager.isAutoInstallActive()) {
        stopWatchdog()
        return@post
      }
      if (!watchdogRunning) {
        watchdogRunning = true
        backRetryCount = 0
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.postDelayed(watchdogRunnable, 350L)
      }
    }
  }

  fun stopWatchdog() {
    mainHandler.post {
      watchdogRunning = false
      backRetryCount = 0
      mainHandler.removeCallbacksAndMessages(null)
    }
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // STRICT GUARD: Do absolutely nothing when batch cloning is not actively running
    if (!BatchCloneManager.isAutoInstallActive()) {
      if (watchdogRunning) stopWatchdog()
      return
    }
    if (!watchdogRunning) {
      startWatchdog()
    }
    if (event == null) return
    runCatching { inspectAllWindowsAndAct() }
  }

  private fun inspectAllWindowsAndAct() {
    if (!BatchCloneManager.isAutoInstallActive()) return

    val myPkg = applicationContext.packageName.lowercase(Locale.ROOT)
    val roots = collectInteractiveRoots()
    if (roots.isEmpty()) return

    // If our own app is the active foreground window (and no external install overlay is open), reset back retries
    val activePkg = rootInActiveWindow?.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
    val hasExternalOverlay =
      roots.any { root ->
        val p = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        p.isNotBlank() && p != myPkg && !isSystemChromePackage(p)
      }
    if (activePkg == myPkg && !hasExternalOverlay) {
      backRetryCount = 0
      return
    }

    val externalRoots =
      roots.filter { root ->
        val p = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        p.isNotBlank() && p != myPkg && !isSystemChromePackage(p)
      }
    if (externalRoots.isEmpty()) return

    val currentInstalled = BatchCloneManager.isCurrentPackageInstalled(this)

    // 1. PRIORITY: System "Install" / "Update" Dialog (check overlay dialogs BEFORE Vivo back-out so we never back out of a legitimate Install prompt)
    if (BatchCloneManager.isWaitingForInstall() && !currentInstalled) {
      for (root in externalRoots) {
        val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        val isScannerScreen = containsAnyPhrase(root, VIVO_SCANNER_EXPLICIT_PHRASES)
        if (isScannerScreen) continue

        val isInstallWindow =
          isPackageInstallerPackage(pkg) ||
            containsAnyPhrase(root, INSTALL_PROMPT_PHRASES) ||
            (findPositiveInstallButton(root) != null && findButtonByExactText(root, setOf("cancel")) != null)

        if (isInstallWindow) {
          val installBtn = findPositiveInstallButton(root)
          if (installBtn != null) {
            triggerInstallButtonWithGestureFallback(installBtn)
            return
          }
        }
      }
    }

    // 2. PRIORITY: Vivo Scanner / V-Appstore / iManager Auto-Back & Return to APK Editor GM
    for (root in externalRoots) {
      val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
      val matchesVivoPackage = isVivoSecurityOrStorePackage(pkg)
      val matchesVivoText = containsAnyPhrase(root, VIVO_SCANNER_ALL_PHRASES)

      if (matchesVivoPackage || matchesVivoText) {
        performAutoBackAndReturn(currentInstalled)
        return
      }
    }

    // 3. PRIORITY: System "App installed" Confirmation Screen ("Done" / "Open")
    for (root in externalRoots) {
      val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
      if (isPackageInstallerPackage(pkg) || containsAnyPhrase(root, INSTALL_DONE_PHRASES)) {
        val isDoneScreen = currentInstalled || containsAnyPhrase(root, INSTALL_DONE_PHRASES)
        if (isDoneScreen) {
          val doneBtn = findButtonByExactText(root, setOf("done", "finish", "completed"))
          if (doneBtn != null && canPerformTap("click_done", TAP_DEBOUNCE_MS)) {
            val bounds = Rect().also { doneBtn.getBoundsInScreen(it) }
            val clicked = clickNodeOrParent(doneBtn)
            if (!clicked && bounds.width() > 0 && bounds.height() > 0) {
              dispatchTapAt(bounds.exactCenterX(), bounds.exactCenterY())
            }
          } else if (canPerformBack(500L)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
          }
          BatchCloneManager.notifyInstalledAndReturn(this)
          return
        }
      }
    }

    // 4. PRIORITY: "Open with" App Chooser (if OS ever shows one)
    for (root in externalRoots) {
      val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
      if (isChooserPackage(pkg) || containsAnyPhrase(root, CHOOSER_PHRASES)) {
        val installerNode = findNodeMatchingContains(root, listOf("package installer"))
        if (installerNode != null && canPerformTap("chooser_pkg_installer", TAP_DEBOUNCE_MS)) {
          clickNodeOrParent(installerNode)
          return
        }
        val justOnceNode = findButtonByExactText(root, setOf("just once", "once"))
        if (justOnceNode != null && canPerformTap("chooser_just_once", TAP_DEBOUNCE_MS)) {
          clickNodeOrParent(justOnceNode)
          return
        }
      }
    }

    // 5. SAFETY: If the current clone is already verified installed and we are still stuck on any external screen, back out & return!
    if (currentInstalled) {
      performAutoBackAndReturn(true)
    }
  }

  private fun triggerInstallButtonWithGestureFallback(installBtn: AccessibilityNodeInfo) {
    if (!canPerformTap("click_install_positive", TAP_DEBOUNCE_MS)) return

    val bounds = Rect()
    installBtn.getBoundsInScreen(bounds)
    val clicked = clickNodeOrParent(installBtn)

    if (bounds.width() > 0 && bounds.height() > 0) {
      val cx = bounds.exactCenterX()
      val cy = bounds.exactCenterY()
      val delayMs = if (clicked) GESTURE_FALLBACK_DELAY_MS else 120L

      mainHandler.postDelayed(
        {
          if (!BatchCloneManager.isAutoInstallActive()) return@postDelayed
          if (!BatchCloneManager.isWaitingForInstall()) return@postDelayed
          if (BatchCloneManager.isCurrentPackageInstalled(this)) return@postDelayed
          if (isInstallDialogStillVisible()) {
            dispatchTapAt(cx, cy)
          }
        },
        delayMs,
      )
    }
  }

  private fun isInstallDialogStillVisible(): Boolean {
    val myPkg = applicationContext.packageName.lowercase(Locale.ROOT)
    val roots = collectInteractiveRoots()
    for (root in roots) {
      val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
      if (pkg.isBlank() || pkg == myPkg || isSystemChromePackage(pkg)) continue
      if (
        isPackageInstallerPackage(pkg) ||
          containsAnyPhrase(root, INSTALL_PROMPT_PHRASES)
      ) {
        if (findPositiveInstallButton(root) != null) return true
      }
    }
    return false
  }

  private fun performAutoBackAndReturn(currentInstalled: Boolean) {
    if (!canPerformBack(BACK_RETRY_COOLDOWN_MS)) return

    backRetryCount++

    // Immediately press Back FIRST while Vivo's scanning/appstore screen is in foreground
    performGlobalAction(GLOBAL_ACTION_BACK)

    if (currentInstalled) {
      BatchCloneManager.notifyInstalledAndReturn(this)
    }

    // If still not back in APK Editor GM after retries, explicitly launch APK Editor GM to foreground
    if (backRetryCount >= 2) {
      BatchCloneManager.bringAppToForeground(this, force = true)
    }

    val retryAttempt = backRetryCount
    if (retryAttempt <= MAX_BACK_RETRIES) {
      mainHandler.postDelayed(
        {
          if (!BatchCloneManager.isAutoInstallActive()) return@postDelayed
          val myPkg = applicationContext.packageName.lowercase(Locale.ROOT)
          val activePkg = rootInActiveWindow?.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
          if (activePkg != myPkg) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            BatchCloneManager.bringAppToForeground(this, force = true)
          }
        },
        500L,
      )
    } else {
      // After 4 back retries, keep bringing our activity directly to foreground
      BatchCloneManager.bringAppToForeground(this, force = true)
      backRetryCount = 0
    }
  }

  private fun dispatchTapAt(x: Float, y: Float): Boolean {
    if (x <= 0f || y <= 0f) return false
    val path = Path().apply { moveTo(x, y) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
  }

  private fun collectInteractiveRoots(): List<AccessibilityNodeInfo> {
    val result = ArrayList<AccessibilityNodeInfo>()
    val seenKeys = HashSet<Int>()

    // 1. Inspect all interactive windows (captures overlay dialogs like PackageInstaller!)
    runCatching {
      windows?.forEach { window ->
        val r = window.root
        if (r != null && seenKeys.add(System.identityHashCode(r))) {
          result.add(r)
        }
      }
    }

    // 2. Also include rootInActiveWindow
    runCatching {
      val active = rootInActiveWindow
      if (active != null && seenKeys.add(System.identityHashCode(active))) {
        result.add(active)
      }
    }

    return result
  }

  private fun findPositiveInstallButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    // Pass 1: Match by well-known Android / PackageInstaller resource IDs (android:id/button1, positive_button, etc.)
    val byId = findButtonByResourceId(root)
    if (byId != null) return byId

    // Pass 2: Match by exact case-insensitive positive text ("Install", "Update", "Install anyway", "Continue installing")
    return findButtonByExactText(
      root,
      setOf("install", "update", "install anyway", "continue installing", "continue"),
    )
  }

  private fun findButtonByResourceId(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < 220) {
      val node = queue.removeFirst()
      visited++
      val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
      if (viewId.isNotBlank() && isPositiveInstallResourceId(viewId) && node.isEnabled) {
        val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val label = text.ifBlank { desc }
        val isSafePositiveLabel =
          label.isBlank() ||
            (label !in FORBIDDEN_BUTTON_TEXTS && label in POSITIVE_INSTALL_LABELS)
        if (isSafePositiveLabel) {
          return node
        }
      }
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun isPositiveInstallResourceId(viewIdLower: String): Boolean {
    return viewIdLower == "android:id/button1" ||
      viewIdLower.endsWith(":id/button1") ||
      viewIdLower.contains("positive_button") ||
      viewIdLower.endsWith(":id/ok_button") ||
      viewIdLower.endsWith(":id/install_button") ||
      viewIdLower.endsWith(":id/confirm_button")
  }

  private fun findButtonByExactText(
    root: AccessibilityNodeInfo,
    exactLowerTargets: Set<String>,
  ): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < 220) {
      val node = queue.removeFirst()
      visited++
      val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val candidate = text.ifBlank { desc }

      if (candidate in exactLowerTargets && candidate !in FORBIDDEN_BUTTON_TEXTS && node.isEnabled) {
        // Accept clickable node, clickable parent, OR visible bounds (so gesture fallback can still tap it)
        val rect = Rect().also { node.getBoundsInScreen(it) }
        if (findClickableAncestor(node) != null || (rect.width() > 0 && rect.height() > 0)) {
          return node
        }
      }
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun findNodeMatchingContains(
    root: AccessibilityNodeInfo,
    phrasesLower: List<String>,
  ): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < 200) {
      val node = queue.removeFirst()
      visited++
      val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      if (text.isNotBlank() && phrasesLower.any { text.contains(it) }) {
        if (findClickableAncestor(node) != null) {
          return node
        }
      }
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun containsAnyPhrase(
    root: AccessibilityNodeInfo,
    phrasesLower: List<String>,
  ): Boolean {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < 220) {
      val node = queue.removeFirst()
      visited++
      val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      if (text.isNotBlank() && phrasesLower.any { text.contains(it) }) return true
      if (desc.isNotBlank() && phrasesLower.any { desc.contains(it) }) return true
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return false
  }

  private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    var current: AccessibilityNodeInfo? = node
    var depth = 0
    while (current != null && depth < 6) {
      if (current.isClickable && current.isEnabled) return current
      current = current.parent
      depth++
    }
    return null
  }

  private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
    val target = findClickableAncestor(node) ?: return false
    return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
  }

  private fun canPerformTap(actionKey: String, debounceMs: Long): Boolean {
    val now = SystemClock.elapsedRealtime()
    if (actionKey == lastTapKey && now - lastTapTimeMs < debounceMs) return false
    if (now - lastTapTimeMs < 350L) return false
    lastTapTimeMs = now
    lastTapKey = actionKey
    return true
  }

  private fun canPerformBack(cooldownMs: Long): Boolean {
    val now = SystemClock.elapsedRealtime()
    if (now - lastBackTimeMs < cooldownMs) return false
    lastBackTimeMs = now
    return true
  }

  private fun isSystemChromePackage(pkg: String): Boolean {
    return pkg == "com.android.systemui" ||
      pkg.contains("inputmethod") ||
      pkg.contains("keyboard") ||
      pkg.contains("gboard")
  }

  private fun isPackageInstallerPackage(pkg: String): Boolean {
    return pkg.contains("packageinstaller") ||
      pkg == "com.android.packageinstaller" ||
      pkg == "com.google.android.packageinstaller" ||
      pkg == "com.vivo.permissionmanager"
  }

  private fun isVivoSecurityOrStorePackage(pkg: String): Boolean {
    return pkg == "com.iqoo.secure" ||
      pkg == "com.vivo.appstore" ||
      pkg == "com.bbk.appstore" ||
      pkg == "com.vivo.imanager" ||
      pkg == "com.vivo.abe" ||
      pkg == "com.vivo.safecenter"
  }

  private fun isChooserPackage(pkg: String): Boolean {
    return pkg == "android" ||
      pkg == "com.android.intentresolver" ||
      pkg == "com.vivo.resolver" ||
      pkg == "com.bbk.resolver"
  }

  companion object {
    private const val WATCHDOG_INTERVAL_MS = 700L
    private const val TAP_DEBOUNCE_MS = 600L
    private const val GESTURE_FALLBACK_DELAY_MS = 420L
    private const val BACK_RETRY_COOLDOWN_MS = 500L
    private const val MAX_BACK_RETRIES = 4

    @Volatile
    var isConnected: Boolean = false

    @Volatile
    private var activeInstance: AutoInstallAccessibilityService? = null

    fun onBatchStateChanged(active: Boolean) {
      val svc = activeInstance ?: return
      if (active) {
        svc.startWatchdog()
      } else {
        svc.stopWatchdog()
      }
    }

    private val FORBIDDEN_BUTTON_TEXTS =
      setOf(
        "uninstall",
        "cancel",
        "open",
        "close",
        "decline",
        "deny",
        "don't install",
        "more details",
      )

    private val POSITIVE_INSTALL_LABELS =
      setOf(
        "install",
        "update",
        "install anyway",
        "continue installing",
        "continue",
        "allow",
        "confirm",
        "ok",
      )

    private val INSTALL_PROMPT_PHRASES =
      listOf(
        "do you want to install this app",
        "do you want to install",
        "install this app",
        "do you want to update this app",
        "update this app",
      )

    private val CHOOSER_PHRASES = listOf("open with", "complete action using")

    private val INSTALL_DONE_PHRASES =
      listOf("app installed", "installation complete", "installed successfully")

    private val VIVO_SCANNER_EXPLICIT_PHRASES =
      listOf(
        "scanning for virus",
        "anti-virus powered by imanager",
        "powered by imanager",
        "security scan",
        "virus scan",
        "safe to open",
        "no threats found",
        "risk-free",
        "security check",
      )

    private val VIVO_SCANNER_ALL_PHRASES =
      VIVO_SCANNER_EXPLICIT_PHRASES +
        listOf(
          "from \"apk editor gm\"",
          "from 'apk editor gm'",
          "trending",
        )
  }
}
