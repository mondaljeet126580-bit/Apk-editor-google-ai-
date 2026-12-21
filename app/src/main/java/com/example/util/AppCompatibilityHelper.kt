package com.example.util

import java.util.Locale

/**
 * Identifies Google first-party apps whose runtime integration depends on Google Play Services
 * signature binding, so the UI can show a brief non-blocking informational notice before cloning.
 */
object AppCompatibilityHelper {
  private val GOOGLE_SIGNATURE_BOUND_PACKAGES =
    setOf(
      "com.google.android.gm", // Gmail
      "com.android.vending", // Google Play Store
      "com.google.android.gms", // Google Play Services
      "com.google.android.gsf", // Google Services Framework
      "com.google.android.apps.docs", // Google Drive
      "com.google.android.apps.docs.editors.docs", // Google Docs
      "com.google.android.apps.docs.editors.sheets", // Google Sheets
      "com.google.android.apps.docs.editors.slides", // Google Slides
      "com.google.android.apps.photos", // Google Photos
      "com.google.android.youtube", // YouTube
      "com.google.android.apps.maps", // Google Maps
      "com.google.android.apps.messaging", // Google Messages
      "com.google.android.calendar", // Google Calendar
      "com.google.android.contacts", // Google Contacts
      "com.google.android.googlequicksearchbox", // Google App
      "com.google.android.apps.subscriptions.red", // Google One
      "com.google.android.apps.tachyon", // Google Meet
      "com.google.android.keep", // Google Keep
      "com.google.android.apps.translate", // Google Translate
    )

  fun isGooglePlayServicesBoundApp(packageName: String): Boolean {
    return packageName.trim().lowercase(Locale.ROOT) in GOOGLE_SIGNATURE_BOUND_PACKAGES
  }

  fun googleAppWarningMessage(appName: String, packageName: String): String {
    val label = appName.trim().ifBlank { packageName }
    return "$label verifies its official signature against Google Play Services and may not connect or sign in after re-signing."
  }
}
