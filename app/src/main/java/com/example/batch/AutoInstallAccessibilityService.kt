package com.example.batch

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * Optional Hands-Free Auto-Install Accessibility Service tailored for Android 13–15 & Vivo Funtouch OS.
 *
 * STRICT SAFETY RULE:
 * Whenever Auto Batch Clone is stopped, idle, or its Hands-Free toggle is OFF, this service
 * returns immediately and performs ZERO actions anywhere on the device.
 */
class AutoInstallAccessibilityService : AccessibilityService() {

  private var lastActionTimeMs: Long = 0L
  private var lastActionKey: String = ""

  override fun onServiceConnected() {
    super.onServiceConnected()
    isConnected = true
  }

  override fun onUnbind(intent: Intent?): Boolean {
    isConnected = false
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    isConnected = false
    super.onDestroy()
  }

  override fun onInterrupt() = Unit

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // STRICT GUARD: Do absolutely nothing when batch cloning is not actively running
    if (!BatchCloneManager.isAutoInstallActive()) return
    if (event == null) return

    val pkg = event.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
    if (pkg.isBlank() || pkg == applicationContext.packageName.lowercase(Locale.ROOT)) return

    val root = rootInActiveWindow ?: return
    try {
      // 1. Detect Vivo V-Appstore / iManager post-install virus scan hijack
      if (isVivoSecurityOrStorePackage(pkg) || containsAnyPhrase(root, SCAN_SCREEN_PHRASES)) {
        if (BatchCloneManager.isCurrentPackageInstalled(this)) {
          if (canPerformAction("return_from_scan", 1200L)) {
            BatchCloneManager.notifyInstalledAndReturn(this)
          }
          return
        }
      }

      // 2. Handle "Open with" app chooser if the OS ever displays one
      if (isChooserPackage(pkg) || containsAnyPhrase(root, CHOOSER_PHRASES)) {
        val installerNode = findNodeMatchingExactOrContains(root, listOf("package installer"))
        if (installerNode != null && canPerformAction("chooser_pkg_installer", 750L)) {
          clickNodeOrParent(installerNode)
          return
        }
        val justOnceNode = findButtonByExactText(root, setOf("just once", "once"))
        if (justOnceNode != null && canPerformAction("chooser_just_once", 750L)) {
          clickNodeOrParent(justOnceNode)
          return
        }
      }

      // 3. Handle Android / Funtouch OS Package Installer dialogs
      if (isPackageInstallerPackage(pkg) || isVivoSecurityOrStorePackage(pkg)) {
        // 3a. Install completed screen ("App installed" + "Done" / "Open")
        val isDoneScreen =
          BatchCloneManager.isCurrentPackageInstalled(this) ||
            containsAnyPhrase(root, INSTALL_DONE_PHRASES)

        if (isDoneScreen) {
          val doneBtn = findButtonByExactText(root, setOf("done", "finish", "completed"))
          if (doneBtn != null && canPerformAction("click_done", 900L)) {
            clickNodeOrParent(doneBtn)
          }
          if (canPerformAction("return_after_done", 1200L)) {
            BatchCloneManager.notifyInstalledAndReturn(this)
          }
          return
        }

        // 3b. Confirmation screen ("Do you want to install this app?" -> "Install")
        if (BatchCloneManager.isWaitingForInstall()) {
          val primaryInstallBtn =
            findButtonByExactText(
              root,
              setOf("install", "install anyway", "continue installing", "continue"),
            )
          if (primaryInstallBtn != null && canPerformAction("click_install", 900L)) {
            clickNodeOrParent(primaryInstallBtn)
            return
          }

          val secondaryConfirmBtn =
            findButtonByExactText(
              root,
              setOf("allow", "confirm"),
            )
          if (secondaryConfirmBtn != null && canPerformAction("click_confirm", 1000L)) {
            clickNodeOrParent(secondaryConfirmBtn)
            return
          }
        }
      }
    } finally {
      @Suppress("DEPRECATION")
      runCatching { root.recycle() }
    }
  }

  private fun canPerformAction(actionKey: String, keyCooldownMs: Long): Boolean {
    val now = SystemClock.elapsedRealtime()
    if (now - lastActionTimeMs < 550L) return false
    if (actionKey == lastActionKey && now - lastActionTimeMs < keyCooldownMs) return false
    lastActionTimeMs = now
    lastActionKey = actionKey
    return true
  }

  private fun isPackageInstallerPackage(pkg: String): Boolean {
    return pkg.contains("packageinstaller") ||
      pkg == "com.android.packageinstaller" ||
      pkg == "com.google.android.packageinstaller" ||
      pkg == "com.vivo.permissionmanager"
  }

  private fun isVivoSecurityOrStorePackage(pkg: String): Boolean {
    return pkg == "com.bbk.appstore" ||
      pkg == "com.vivo.appstore" ||
      pkg == "com.iqoo.secure" ||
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

  private fun findButtonByExactText(
    root: AccessibilityNodeInfo,
    exactLowerTargets: Set<String>,
  ): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty()) {
      val node = queue.removeFirst()
      val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val candidate = text.ifBlank { desc }

      if (candidate in exactLowerTargets && candidate !in FORBIDDEN_BUTTON_TEXTS && node.isEnabled) {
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

  private fun findNodeMatchingExactOrContains(
    root: AccessibilityNodeInfo,
    phrasesLower: List<String>,
  ): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty()) {
      val node = queue.removeFirst()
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
    while (queue.isNotEmpty() && visited < 120) {
      val node = queue.removeFirst()
      visited++
      val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
      if (text.isNotBlank() && phrasesLower.any { text.contains(it) }) {
        return true
      }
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

  companion object {
    @Volatile
    var isConnected: Boolean = false

    private val FORBIDDEN_BUTTON_TEXTS =
      setOf("uninstall", "cancel", "open", "close", "decline", "deny", "don't install", "more details")

    private val CHOOSER_PHRASES = listOf("open with", "complete action using")

    private val INSTALL_DONE_PHRASES = listOf("app installed", "installation complete", "installed successfully")

    private val SCAN_SCREEN_PHRASES =
      listOf(
        "scanning for virus",
        "virus scan",
        "security scan",
        "security check",
        "safe to open",
        "no threats found",
        "risk-free",
      )
  }
}
