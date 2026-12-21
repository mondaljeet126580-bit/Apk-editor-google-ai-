package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SettingsAccessibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.batch.BatchCloneManager
import com.example.data.InstalledAppItem
import com.example.engine.FastBatchCloneEngine
import com.example.ui.components.AppIconView
import com.example.ui.components.GoogleAppInfoBanner
import com.example.ui.components.PeachEditorCard
import com.example.ui.components.UnderlinedEditorField
import com.example.ui.theme.DividerWarm
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.InputUnderlineColor
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftPeachBorder
import com.example.ui.theme.SoftPeachSurface
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.TerracottaContainer
import com.example.ui.theme.TerracottaPrimary
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryGray
import com.example.ui.theme.TextSecondaryWarm
import com.example.util.AppCompatibilityHelper
import com.example.viewmodel.MainViewModel
import java.util.Locale

private const val OFFICIAL_BING_PACKAGE = "com.microsoft.bing"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoBatchCloneScreen(
  viewModel: MainViewModel,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val focusManager = LocalFocusManager.current
  val currentView = LocalView.current

  val allApps by viewModel.allInstalledApps.collectAsStateWithLifecycle()
  val isLoadingApps by viewModel.isLoadingApps.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val batchState by BatchCloneManager.uiState.collectAsStateWithLifecycle()

  var selectedPackageName by rememberSaveable { mutableStateOf("") }
  var hasAutoSelectedInitial by rememberSaveable { mutableStateOf(false) }
  var namePrefix by rememberSaveable { mutableStateOf("Bing") }
  var startNumberText by rememberSaveable { mutableStateOf("21") }
  var cloneCountText by rememberSaveable { mutableStateOf("") }
  var showAppPickerDialog by remember { mutableStateOf(false) }

  var accessibilityEnabled by remember {
    mutableStateOf(BatchCloneManager.isAccessibilityServiceEnabled(context))
  }
  var overlayPermissionGranted by remember {
    mutableStateOf(BatchCloneManager.canDrawOverlays(context))
  }

  // Refresh Accessibility & Display Over Other Apps statuses whenever returning from Android Settings
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        accessibilityEnabled = BatchCloneManager.isAccessibilityServiceEnabled(context)
        overlayPermissionGranted = BatchCloneManager.canDrawOverlays(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(Unit) {
    viewModel.loadInstalledAppsIfNeeded()
  }

  // Auto-preselect official Bing (com.microsoft.bing) if installed
  LaunchedEffect(allApps, batchState.targetPackageName) {
    if (allApps.isEmpty()) return@LaunchedEffect
    if (batchState.isRunning && batchState.targetPackageName.isNotBlank()) {
      selectedPackageName = batchState.targetPackageName
      return@LaunchedEffect
    }
    if (!hasAutoSelectedInitial) {
      val bing = allApps.firstOrNull { it.packageName == OFFICIAL_BING_PACKAGE }
      if (bing != null) {
        selectedPackageName = bing.packageName
        if (namePrefix.isBlank()) namePrefix = "Bing"
      }
      hasAutoSelectedInitial = true
    }
  }

  val selectedApp =
    remember(allApps, selectedPackageName) {
      allApps.firstOrNull { it.packageName == selectedPackageName }
    }

  val selectedIcon by
    produceState<Bitmap?>(initialValue = null, selectedApp?.packageName) {
      val pkg = selectedApp?.packageName
      value = if (pkg != null) viewModel.getAppIcon(pkg) else null
    }

  val parsedStartNumber = startNumberText.trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
  val parsedCloneLimit = cloneCountText.trim().toIntOrNull()?.takeIf { it > 0 }
  val cleanPrefix = namePrefix.trim().ifBlank { selectedApp?.appName ?: "Bing" }

  val previewPackageName =
    remember(selectedApp?.packageName, parsedStartNumber, batchState.completedCount) {
      val basePkg = selectedApp?.packageName ?: OFFICIAL_BING_PACKAGE
      FastBatchCloneEngine.generateUniquePackageName(
        context = context,
        basePackageName = basePkg,
        cloneNumber = parsedStartNumber,
      )
    }

  fun hideKeyboardNow() {
    focusManager.clearFocus(force = true)
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    val token = currentView.windowToken
    if (token != null) {
      imm?.hideSoftInputFromWindow(token, 0)
    }
  }

  fun launchBatchNow() {
    val app = selectedApp ?: return
    hideKeyboardNow()
    BatchCloneManager.startBatch(
      context = context,
      targetApp = app,
      namePrefix = cleanPrefix,
      startNumber = parsedStartNumber,
      maxCloneCount = parsedCloneLimit,
      autoCleanup = batchState.autoCleanupEnabled,
      autoInstallAssist = batchState.autoInstallAssistEnabled,
      signingOptions = settings.toSigningOptions(),
    )
  }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      launchBatchNow()
    }

  fun onStartClicked() {
    if (selectedApp == null) return
    hideKeyboardNow()
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      launchBatchNow()
    }
  }

  Scaffold(
    containerColor = PureWhite,
    topBar = {
      TopAppBar(
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = PureWhite,
            titleContentColor = TextPrimaryDark,
            navigationIconContentColor = TextPrimaryDark,
            actionIconContentColor = TextPrimaryDark,
          ),
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("batch_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
        },
        title = {
          Text(
            text = stringResource(R.string.title_auto_batch_clone),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium),
          )
        },
        actions = {
          if (batchState.isTemplateCached && !batchState.isRunning) {
            IconButton(
              onClick = { BatchCloneManager.clearTemplateCache() },
              modifier = Modifier.testTag("batch_clear_cache_button"),
            ) {
              Icon(
                imageVector = Icons.Outlined.CleaningServices,
                contentDescription = "Clear cached template",
                tint = TerracottaPrimary,
              )
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding).imePadding(),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier =
          Modifier
            .widthIn(max = 600.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // 1. Live Status / Progress Card when running, after completing clones, or on error
        AnimatedVisibility(
          visible = batchState.isRunning || batchState.completedCount > 0 || batchState.lastErrorMessage.isNotBlank()
        ) {
          LiveBatchStatusCard(
            isRunning = batchState.isRunning,
            hasError = !batchState.isRunning && batchState.lastErrorMessage.isNotBlank(),
            currentNumber = batchState.currentNumber,
            currentCloneLabel = batchState.currentCloneLabel,
            currentClonePackage = batchState.currentClonePackage,
            statusMessage = batchState.statusMessage,
            completedCount = batchState.completedCount,
            targetCloneCount = batchState.targetCloneCount,
            onStop = { BatchCloneManager.stopBatch(context) },
          )
        }

        // 2. Target App Selector Card
        PeachEditorCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Outlined.Apps,
                contentDescription = null,
                tint = TerracottaPrimary,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Target Application",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimaryDark,
              )
            }
            if (batchState.isTemplateCached) {
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerracottaContainer,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = Icons.Outlined.Bolt,
                    contentDescription = null,
                    tint = TerracottaPrimary,
                    modifier = Modifier.size(14.dp),
                  )
                  Spacer(modifier = Modifier.width(3.dp))
                  Text(
                    text = "Template Cached",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = TerracottaPrimary,
                  )
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(12.dp))

          if (isLoadingApps && selectedApp == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(
                color = TerracottaPrimary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(22.dp),
              )
              Spacer(modifier = Modifier.width(12.dp))
              Text(
                text = "Scanning installed apps for Microsoft Bing...",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondaryWarm,
              )
            }
          } else if (selectedApp != null) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              AppIconView(
                bitmap = selectedIcon,
                size = 48.dp,
                contentDescription = selectedApp.appName,
              )
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = selectedApp.appName,
                  style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                  color = TextPrimaryDark,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = selectedApp.packageName,
                  style = MaterialTheme.typography.bodySmall,
                  color = TextSecondaryWarm,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val splitInfo =
                  if (selectedApp.splitApkPaths.isNotEmpty()) {
                    "Split APK (${selectedApp.splitApkPaths.size} splits • arm64-v8a merged once)"
                  } else {
                    "Standalone APK • v${selectedApp.versionName}"
                  }
                Text(
                  text = splitInfo,
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondaryGray,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            if (AppCompatibilityHelper.isGooglePlayServicesBoundApp(selectedApp.packageName)) {
              Spacer(modifier = Modifier.height(10.dp))
              GoogleAppInfoBanner(
                appName = selectedApp.appName,
                packageName = selectedApp.packageName,
              )
            }
          } else {
            Text(
              text = "Official Bing (com.microsoft.bing) was not found on this device. Pick any installed app to batch clone.",
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondaryWarm,
            )
          }

          Spacer(modifier = Modifier.height(12.dp))
          OutlinedButton(
            onClick = { showAppPickerDialog = true },
            enabled = !batchState.isRunning,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SoftPeachBorder),
            colors =
              ButtonDefaults.outlinedButtonColors(
                containerColor = PureWhite,
                contentColor = TerracottaPrimary,
              ),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("batch_pick_app_button"),
          ) {
            Text(
              text = if (selectedApp != null) "Change Target App" else "Select Installed App",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            )
          }
        }

        // 3. Clone Naming, Start Number & Optional Clone Count Limit Card
        PeachEditorCard {
          Text(
            text = "Batch Clone Settings",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimaryDark,
          )
          Spacer(modifier = Modifier.height(12.dp))

          UnderlinedEditorField(
            label = "App Name Prefix (e.g. Bing -> Bing21, Bing22...)",
            value = namePrefix,
            onValueChange = { if (!batchState.isRunning) namePrefix = it },
            testTag = "batch_prefix_input",
          )

          Spacer(modifier = Modifier.height(14.dp))

          UnderlinedEditorField(
            label = "Start Number",
            value = startNumberText,
            onValueChange = { input ->
              if (!batchState.isRunning) {
                startNumberText = input.filter { it.isDigit() }.take(5)
              }
            },
            keyboardType = KeyboardType.Number,
            testTag = "batch_start_number_input",
          )

          Spacer(modifier = Modifier.height(14.dp))

          OptionalNumericUnderlinedField(
            label = "Number of Clones to Create (Optional)",
            hint = "Leave empty for unlimited",
            value = cloneCountText,
            onValueChange = { input ->
              if (!batchState.isRunning) {
                cloneCountText = input.filter { it.isDigit() }.take(4)
              }
            },
            testTag = "batch_clone_count_input",
          )

          Spacer(modifier = Modifier.height(14.dp))

          // Live plan & next-clone preview box
          val planPreviewText =
            if (parsedCloneLimit != null) {
              val endNum = parsedStartNumber + parsedCloneLimit - 1
              val plural = if (parsedCloneLimit == 1) "clone" else "clones"
              "Will create $parsedCloneLimit $plural: $cleanPrefix$parsedStartNumber → $cleanPrefix$endNum"
            } else {
              "Unlimited: starts from $cleanPrefix$parsedStartNumber until stopped"
            }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = PureWhite,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              Text(
                text = planPreviewText,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimaryDark,
                modifier = Modifier.testTag("batch_plan_preview_text"),
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "Next Auto-Unique Package:",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondaryWarm,
              )
              Text(
                text = "$cleanPrefix$parsedStartNumber  →  $previewPackageName",
                style =
                  MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                  ),
                color = TerracottaPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }

          Spacer(modifier = Modifier.height(14.dp))
          HorizontalDivider(color = DividerWarm)
          Spacer(modifier = Modifier.height(10.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Auto-cleanup temporary APK",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = TextPrimaryDark,
              )
              Text(
                text = "Delete each clone's temp .apk immediately after it installs to save storage.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondaryWarm,
              )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
              checked = batchState.autoCleanupEnabled,
              onCheckedChange = { BatchCloneManager.setAutoCleanupEnabled(it) },
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = PureWhite,
                  checkedTrackColor = TerracottaPrimary,
                ),
              modifier = Modifier.testTag("batch_auto_cleanup_switch"),
            )
          }
        }

        // 4. Hands-Free Auto-Install (Accessibility Assist + Display Over Other Apps for Vivo Funtouch OS)
        PeachEditorCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Outlined.AccessibilityNew,
                contentDescription = null,
                tint = TerracottaPrimary,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Hands-Free Auto-Install",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimaryDark,
              )
            }
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = if (accessibilityEnabled) SuccessGreen.copy(alpha = 0.14f) else PureWhite,
            ) {
              Text(
                text = if (accessibilityEnabled) "Service Active" else "Service Off",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (accessibilityEnabled) SuccessGreen else TextSecondaryGray,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }

          Spacer(modifier = Modifier.height(10.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Auto-tap Install & auto-back from Vivo scan",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = TextPrimaryDark,
              )
              Text(
                text =
                  "Automatically taps Install (with gesture fallback), backs out of Vivo iManager/V-Appstore scanning pages, and resumes the next clone hands-free ONLY while running.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondaryWarm,
              )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
              checked = batchState.autoInstallAssistEnabled,
              onCheckedChange = { BatchCloneManager.setAutoInstallAssistEnabled(it) },
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = PureWhite,
                  checkedTrackColor = TerracottaPrimary,
                ),
              modifier = Modifier.testTag("batch_auto_install_switch"),
            )
          }

          Spacer(modifier = Modifier.height(12.dp))

          OutlinedButton(
            onClick = { BatchCloneManager.openAccessibilitySettings(context) },
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SoftPeachBorder),
            colors =
              ButtonDefaults.outlinedButtonColors(
                containerColor = PureWhite,
                contentColor = TerracottaPrimary,
              ),
            modifier =
              Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("batch_open_accessibility_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.SettingsAccessibility,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text =
                if (accessibilityEnabled) {
                  "Accessibility Service Enabled (Manage)"
                } else {
                  "Enable Auto-Install in Accessibility Settings"
                },
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          Spacer(modifier = Modifier.height(8.dp))

          // Optional Display Over Other Apps (SYSTEM_ALERT_WINDOW) shortcut for instant background-to-foreground return
          OutlinedButton(
            onClick = { BatchCloneManager.openOverlayPermissionSettings(context) },
            shape = RoundedCornerShape(10.dp),
            border =
              BorderStroke(
                1.dp,
                if (overlayPermissionGranted) SuccessGreen.copy(alpha = 0.45f) else SoftPeachBorder,
              ),
            colors =
              ButtonDefaults.outlinedButtonColors(
                containerColor = PureWhite,
                contentColor = if (overlayPermissionGranted) SuccessGreen else TerracottaPrimary,
              ),
            modifier =
              Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("batch_open_overlay_permission_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Layers,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text =
                if (overlayPermissionGranted) {
                  "Display Over Other Apps Allowed"
                } else {
                  "Allow 'Display Over Other Apps' (Fast Auto-Return)"
                },
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        // 5. Primary Start / Stop Action Button
        if (batchState.isRunning) {
          Button(
            onClick = { BatchCloneManager.stopBatch(context) },
            shape = RoundedCornerShape(14.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = ErrorRed,
                contentColor = PureWhite,
              ),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("batch_stop_button"),
          ) {
            Icon(imageVector = Icons.Default.Stop, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "STOP AUTO BATCH CLONE",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            )
          }
        } else {
          val startLabel =
            if (parsedCloneLimit != null) {
              val endNum = parsedStartNumber + parsedCloneLimit - 1
              "Start Batch ($parsedCloneLimit clones: #$parsedStartNumber → #$endNum)"
            } else {
              "Start Auto Batch Clone (#$parsedStartNumber, #${parsedStartNumber + 1}...)"
            }
          Button(
            onClick = { onStartClicked() },
            enabled = selectedApp != null,
            shape = RoundedCornerShape(14.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = TerracottaPrimary,
                contentColor = PureWhite,
              ),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("batch_start_button"),
          ) {
            Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = startLabel,
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        // 6. Live Batch Activity Log
        if (batchState.logs.isNotEmpty()) {
          PeachEditorCard {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Batch Activity Log",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimaryDark,
              )
              TextButton(
                onClick = { BatchCloneManager.clearLogs() },
                enabled = !batchState.isRunning,
              ) {
                Text("Clear", color = TerracottaPrimary)
              }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = PureWhite,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                batchState.logs.take(16).forEach { line ->
                  Text(
                    text = line,
                    style =
                      MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                      ),
                    color = TextPrimaryDark,
                  )
                }
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))
      }
    }
  }

  if (showAppPickerDialog) {
    TargetAppPickerDialog(
      apps = allApps,
      viewModel = viewModel,
      onDismiss = { showAppPickerDialog = false },
      onSelectApp = { app ->
        selectedPackageName = app.packageName
        namePrefix = if (app.packageName == OFFICIAL_BING_PACKAGE) "Bing" else app.appName
        showAppPickerDialog = false
      },
    )
  }

  if (batchState.lastErrorMessage.isNotBlank() && !batchState.isRunning) {
    Dialog(onDismissRequest = { BatchCloneManager.clearLastError() }) {
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = SoftPeachSurface,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().testTag("batch_install_error_dialog"),
      ) {
        Column(modifier = Modifier.padding(24.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Outlined.ErrorOutline,
              contentDescription = "Install error",
              tint = ErrorRed,
              modifier = Modifier.size(26.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "Install Error Details",
              style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
              color = TextPrimaryDark,
            )
          }
          Spacer(modifier = Modifier.height(12.dp))
          if (batchState.currentClonePackage.isNotBlank()) {
            Text(
              text = batchState.currentClonePackage,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = TerracottaPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
          }
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = PureWhite,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = batchState.lastErrorMessage,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = TextPrimaryDark,
              modifier = Modifier.padding(12.dp),
            )
          }
          Spacer(modifier = Modifier.height(18.dp))
          Button(
            onClick = { BatchCloneManager.clearLastError() },
            shape = RoundedCornerShape(10.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = TerracottaPrimary,
                contentColor = PureWhite,
              ),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("batch_error_close_button"),
          ) {
            Text(stringResource(R.string.action_close))
          }
        }
      }
    }
  }
}

@Composable
private fun OptionalNumericUnderlinedField(
  label: String,
  hint: String,
  value: String,
  onValueChange: (String) -> Unit,
  testTag: String,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = if (isFocused) TerracottaPrimary else TextSecondaryWarm,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
      if (value.isEmpty()) {
        Text(
          text = hint,
          style = MaterialTheme.typography.bodyLarge,
          color = TextSecondaryGray.copy(alpha = 0.7f),
        )
      }
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimaryDark),
        cursorBrush = SolidColor(TerracottaPrimary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        interactionSource = interactionSource,
        modifier = Modifier.fillMaxWidth().testTag(testTag),
      )
    }
    HorizontalDivider(
      thickness = if (isFocused) 1.5.dp else 1.dp,
      color = if (isFocused) TerracottaPrimary else InputUnderlineColor,
    )
  }
}

@Composable
private fun LiveBatchStatusCard(
  isRunning: Boolean,
  hasError: Boolean,
  currentNumber: Int,
  currentCloneLabel: String,
  currentClonePackage: String,
  statusMessage: String,
  completedCount: Int,
  targetCloneCount: Int?,
  onStop: () -> Unit,
) {
  val progressBadgeText =
    if (targetCloneCount != null) {
      "Done: $completedCount / $targetCloneCount"
    } else {
      "Done: $completedCount"
    }

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = if (isRunning) TerracottaContainer else SoftPeachSurface,
    border =
      BorderStroke(
        1.dp,
        when {
          hasError -> ErrorRed
          isRunning -> TerracottaPrimary
          else -> SoftPeachBorder
        },
      ),
    modifier = Modifier.fillMaxWidth().testTag("batch_live_status_card"),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        when {
          isRunning -> {
            CircularProgressIndicator(
              color = TerracottaPrimary,
              strokeWidth = 3.dp,
              modifier = Modifier.size(26.dp),
            )
          }
          hasError -> {
            Icon(
              imageVector = Icons.Outlined.ErrorOutline,
              contentDescription = "Error",
              tint = ErrorRed,
              modifier = Modifier.size(26.dp),
            )
          }
          else -> {
            Icon(
              imageVector = Icons.Outlined.CheckCircle,
              contentDescription = null,
              tint = SuccessGreen,
              modifier = Modifier.size(26.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              when {
                isRunning -> "Cloning #$currentNumber • $currentCloneLabel"
                hasError -> "Batch Stopped on Error"
                else -> "Batch Session Summary"
              },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = if (hasError) ErrorRed else TextPrimaryDark,
          )
          if (currentClonePackage.isNotBlank()) {
            Text(
              text = currentClonePackage,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = TerracottaPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Surface(
          shape = CircleShape,
          color = PureWhite,
        ) {
          Text(
            text = progressBadgeText,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = SuccessGreen,
            modifier =
              Modifier
                .padding(horizontal = 10.dp, vertical = 5.dp)
                .testTag("batch_progress_badge"),
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))
      Text(
        text = statusMessage,
        style = MaterialTheme.typography.bodyMedium,
        color = TextPrimaryDark,
      )

      if (isRunning) {
        Spacer(modifier = Modifier.height(12.dp))
        Button(
          onClick = onStop,
          shape = RoundedCornerShape(10.dp),
          colors = ButtonDefaults.buttonColors(containerColor = ErrorRed, contentColor = PureWhite),
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("batch_status_stop_button"),
        ) {
          Icon(imageVector = Icons.Default.Stop, contentDescription = null)
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "Stop Batch Now",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }
    }
  }
}

@Composable
private fun TargetAppPickerDialog(
  apps: List<InstalledAppItem>,
  viewModel: MainViewModel,
  onDismiss: () -> Unit,
  onSelectApp: (InstalledAppItem) -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val filtered =
    remember(apps, query) {
      val trimmed = query.trim().lowercase(Locale.ROOT)
      if (trimmed.isEmpty()) {
        apps.sortedWith(
          compareByDescending<InstalledAppItem> { it.packageName == OFFICIAL_BING_PACKAGE }
            .thenBy { it.isSystemApp }
            .thenBy { it.appName.lowercase(Locale.ROOT) }
        )
      } else {
        apps.filter {
          it.appName.lowercase(Locale.ROOT).contains(trimmed) ||
            it.packageName.lowercase(Locale.ROOT).contains(trimmed)
        }
      }
    }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = PureWhite,
      shadowElevation = 8.dp,
      modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
    ) {
      Column(modifier = Modifier.padding(16.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Pick Target App",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimaryDark,
          )
          IconButton(onClick = onDismiss) {
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = stringResource(R.string.action_close),
              tint = TextPrimaryDark,
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          singleLine = true,
          placeholder = { Text("Search app name or package...") },
          leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
          shape = RoundedCornerShape(12.dp),
          colors =
            OutlinedTextFieldDefaults.colors(
              focusedBorderColor = TerracottaPrimary,
              unfocusedBorderColor = SoftPeachBorder,
              focusedContainerColor = SoftPeachSurface.copy(alpha = 0.4f),
              unfocusedContainerColor = SoftPeachSurface.copy(alpha = 0.4f),
            ),
          modifier = Modifier.fillMaxWidth().testTag("batch_app_picker_search"),
        )
        Spacer(modifier = Modifier.height(10.dp))
        LazyColumn(
          modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(filtered, key = { it.packageName }) { item ->
            PickerAppRow(
              item = item,
              viewModel = viewModel,
              onClick = { onSelectApp(item) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PickerAppRow(
  item: InstalledAppItem,
  viewModel: MainViewModel,
  onClick: () -> Unit,
) {
  val icon by
    produceState<Bitmap?>(initialValue = null, item.packageName) {
      value = viewModel.getAppIcon(item.packageName)
    }

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(
          if (item.packageName == OFFICIAL_BING_PACKAGE) SoftPeachSurface else PureWhite
        )
        .clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AppIconView(bitmap = icon, size = 40.dp, contentDescription = item.appName)
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = item.appName,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        color = TextPrimaryDark,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = item.packageName,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondaryWarm,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
