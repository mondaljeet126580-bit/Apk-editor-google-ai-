package com.example

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.batch.BatchCloneManager
import com.example.ui.components.BuildOperationDialogs
import com.example.ui.components.EditModeDialog
import com.example.ui.components.TargetLoadOverlay
import com.example.ui.screens.AutoBatchCloneScreen
import com.example.ui.screens.CommonEditScreen
import com.example.ui.screens.CurrentActivityScreen
import com.example.ui.screens.FullEditScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SelectAppScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SimpleEditScreen
import com.example.ui.screens.WebViewScreen
import com.example.ui.screens.XmlEditScreen
import com.example.ui.theme.ApkEditorTheme
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftPeachSurface
import com.example.ui.theme.TerracottaPrimary
import com.example.ui.theme.TextPrimaryDark
import com.example.util.ApkInstallHelper
import com.example.viewmodel.MainViewModel

object AppRoutes {
  const val ROUTE_HOME = "home"
  const val ROUTE_SELECT_APP = "select_app"
  const val ROUTE_AUTO_BATCH_CLONE = "auto_batch_clone"
  const val ROUTE_COMMON_EDIT = "common_edit"
  const val ROUTE_FULL_EDIT = "full_edit"
  const val ROUTE_SIMPLE_EDIT = "simple_edit"
  const val ROUTE_XML_EDIT = "xml_edit"
  const val ROUTE_PROJECTS = "projects"
  const val ROUTE_SETTINGS = "settings"
  const val ROUTE_WEBVIEW = "webview"
  const val ROUTE_CURRENT_ACTIVITY = "current_activity"
}

class MainActivity : ComponentActivity() {
  private val openAutoBatchSignal = mutableIntStateOf(0)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (intent?.getBooleanExtra(BatchCloneManager.EXTRA_OPEN_AUTO_BATCH, false) == true) {
      openAutoBatchSignal.intValue += 1
    }
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE),
      navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE),
    )
    setContent {
      ApkEditorTheme {
        ApkEditorApp(openAutoBatchSignal = openAutoBatchSignal.intValue)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (intent.getBooleanExtra(BatchCloneManager.EXTRA_OPEN_AUTO_BATCH, false)) {
      openAutoBatchSignal.intValue += 1
    }
  }
}

@Composable
fun ApkEditorApp(
  viewModel: MainViewModel = viewModel(),
  openAutoBatchSignal: Int = 0,
) {
  val context = LocalContext.current
  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route

  val activeTarget by viewModel.activeTarget.collectAsStateWithLifecycle()
  val showEditModeDialog by viewModel.showEditModeDialog.collectAsStateWithLifecycle()
  val targetLoadState by viewModel.targetLoadState.collectAsStateWithLifecycle()
  val buildState by viewModel.buildState.collectAsStateWithLifecycle()
  val batchState by BatchCloneManager.uiState.collectAsStateWithLifecycle()
  val installFailure by ApkInstallHelper.lastFailure.collectAsStateWithLifecycle()

  LaunchedEffect(openAutoBatchSignal) {
    if (openAutoBatchSignal > 0 && currentRoute != AppRoutes.ROUTE_AUTO_BATCH_CLONE) {
      navController.navigate(AppRoutes.ROUTE_AUTO_BATCH_CLONE) {
        launchSingleTop = true
      }
    }
  }

  val apkFilePickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.selectExternalApkUri(uri)
      }
    }

  Box(modifier = Modifier.fillMaxSize()) {
    NavHost(
      navController = navController,
      startDestination = AppRoutes.ROUTE_HOME,
    ) {
      composable(AppRoutes.ROUTE_HOME) {
        HomeScreen(
          onPickApkFile = {
            apkFilePickerLauncher.launch(
              arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")
            )
          },
          onSelectInstalledApp = { navController.navigate(AppRoutes.ROUTE_SELECT_APP) },
          onOpenAutoBatchClone = { navController.navigate(AppRoutes.ROUTE_AUTO_BATCH_CLONE) },
          onOpenProjects = { navController.navigate(AppRoutes.ROUTE_PROJECTS) },
          onOpenSettings = { navController.navigate(AppRoutes.ROUTE_SETTINGS) },
          onOpenWebView = { navController.navigate(AppRoutes.ROUTE_WEBVIEW) },
          onOpenCurrentActivity = { navController.navigate(AppRoutes.ROUTE_CURRENT_ACTIVITY) },
          onExitApp = {
            (context as? Activity)?.finishAndRemoveTask()
          },
        )
      }

      composable(AppRoutes.ROUTE_SELECT_APP) {
        SelectAppScreen(
          viewModel = viewModel,
          onBack = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_AUTO_BATCH_CLONE) {
        AutoBatchCloneScreen(
          viewModel = viewModel,
          onBack = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_COMMON_EDIT) {
        CommonEditScreen(
          viewModel = viewModel,
          onClose = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_FULL_EDIT) {
        FullEditScreen(
          viewModel = viewModel,
          onClose = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_SIMPLE_EDIT) {
        SimpleEditScreen(
          viewModel = viewModel,
          onClose = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_XML_EDIT) {
        XmlEditScreen(
          viewModel = viewModel,
          onClose = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_PROJECTS) {
        ProjectsScreen(
          viewModel = viewModel,
          onBack = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_SETTINGS) {
        SettingsScreen(
          viewModel = viewModel,
          onBack = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_WEBVIEW) {
        WebViewScreen(
          onBack = { navController.popBackStack() },
        )
      }

      composable(AppRoutes.ROUTE_CURRENT_ACTIVITY) {
        CurrentActivityScreen(
          viewModel = viewModel,
          onBack = { navController.popBackStack() },
        )
      }
    }

    // Floating Stop Batch Pill when user navigates away from Auto Batch Clone while running
    AnimatedVisibility(
      visible = batchState.isRunning && currentRoute != AppRoutes.ROUTE_AUTO_BATCH_CLONE,
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding()
          .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(28.dp),
        color = TerracottaPrimary,
        shadowElevation = 6.dp,
        modifier =
          Modifier
            .clickable {
              navController.navigate(AppRoutes.ROUTE_AUTO_BATCH_CLONE) {
                launchSingleTop = true
              }
            }
            .testTag("floating_batch_pill"),
      ) {
        Row(
          modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(
            color = PureWhite,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = "Batch #${batchState.currentNumber} (${batchState.completedCount} done)",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = PureWhite,
          )
          Spacer(modifier = Modifier.width(10.dp))
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = ErrorRed,
            modifier =
              Modifier
                .clickable { BatchCloneManager.stopBatch(context) }
                .testTag("floating_batch_stop_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = "Stop batch",
                tint = PureWhite,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "STOP",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = PureWhite,
              )
            }
          }
        }
      }
    }
  }

  // Screen 3: Edit Mode Popup Dialog (accessible from Home APK file picker, Select App, and Projects)
  if (showEditModeDialog && activeTarget != null) {
    EditModeDialog(
      appName = activeTarget?.displayName.orEmpty(),
      packageName = activeTarget?.packageName.orEmpty(),
      onDismiss = { viewModel.dismissEditModeDialog() },
      onFullEdit = {
        viewModel.dismissEditModeDialog()
        navController.navigate(AppRoutes.ROUTE_FULL_EDIT)
      },
      onSimpleEdit = {
        viewModel.dismissEditModeDialog()
        navController.navigate(AppRoutes.ROUTE_SIMPLE_EDIT)
      },
      onCommonEdit = {
        viewModel.dismissEditModeDialog()
        navController.navigate(AppRoutes.ROUTE_COMMON_EDIT)
      },
      onXmlEdit = {
        viewModel.dismissEditModeDialog()
        navController.navigate(AppRoutes.ROUTE_XML_EDIT)
      },
    )
  }

  TargetLoadOverlay(
    state = targetLoadState,
    onDismissError = { viewModel.clearTargetLoadError() },
  )

  BuildOperationDialogs(
    buildState = buildState,
    onDismiss = { viewModel.dismissBuildState() },
    onInstall = { result ->
      ApkInstallHelper.installApk(context, result.installableFile, result.installUri)
    },
    onShare = { result ->
      ApkInstallHelper.shareApk(context, result.installableFile, result.installUri, result.fileName)
    },
  )

  val failure = installFailure
  if (failure != null) {
    Dialog(onDismissRequest = { ApkInstallHelper.clearLastFailure() }) {
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = SoftPeachSurface,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().testTag("single_install_error_dialog"),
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
              text = failure.statusLabel,
              style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
              color = TextPrimaryDark,
            )
          }
          Spacer(modifier = Modifier.height(10.dp))
          if (!failure.packageName.isNullOrBlank()) {
            Text(
              text = failure.packageName,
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
              text = failure.message,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = TextPrimaryDark,
              modifier = Modifier.padding(12.dp),
            )
          }
          Spacer(modifier = Modifier.height(18.dp))
          Button(
            onClick = { ApkInstallHelper.clearLastFailure() },
            shape = RoundedCornerShape(10.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = TerracottaPrimary,
                contentColor = PureWhite,
              ),
            modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            Text("Close")
          }
        }
      }
    }
  }
}
