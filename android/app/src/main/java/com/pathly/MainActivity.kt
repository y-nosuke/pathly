package com.pathly

import android.Manifest
import android.app.UiModeManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.pathly.domain.model.ThemeMode
import com.pathly.domain.repository.SettingsRepository
import com.pathly.presentation.history.TrackDeletionQueue
import com.pathly.presentation.navigation.PathlyNavHost
import com.pathly.presentation.places.PlaceListOptionsHub
import com.pathly.presentation.tracking.TrackingViewModel
import com.pathly.ui.theme.PathlyAndroidTheme
import com.pathly.ui.theme.PathlyBuildColors
import com.pathly.util.PermissionUtils
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import android.graphics.Color as AndroidColor

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

  // 権限ランチャー（Activity 側）と記録画面で同一インスタンスを共有するため、
  // TrackingViewModel は Activity スコープで持つ。
  private val viewModel: TrackingViewModel by viewModels()

  // 画面の色（壁紙の色を使うか）は全画面にかかるので、テーマを置く Activity で読む。
  @Inject lateinit var settingsRepository: SettingsRepository

  // アプリ全体で持つ画面の状態。画面を閉じたら初期状態に戻す（onDestroy）。
  @Inject lateinit var placeListOptionsHub: PlaceListOptionsHub

  @Inject lateinit var trackDeletionQueue: TrackDeletionQueue

  private val locationPermissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
  ) { permissions ->
    val allGranted = permissions.values.all { it }
    viewModel.updateLocationPermission(allGranted)
    // フォアグラウンド位置が許可されたら、続けて「常に許可」を要求する
    // （アプリを閉じてもバックグラウンドで記録を続けるため）
    if (allGranted) {
      requestBackgroundLocationIfNeeded()
    }
  }

  // バックグラウンド位置（「常に許可」）は前景位置とは別に要求する必要がある。
  // 許可されなくても前景では記録できるため、結果は状態更新のみに使う。
  private val backgroundLocationLauncher = registerForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { }

  /**
   * 設定の明暗（端末の設定に従う／明るい／暗い）を、アプリ単位の夜間モードとして OS に渡す（Android 12+）。
   * Compose の `isSystemInDarkTheme()`・ステータスバーの文字色・ダイアログがそろって従う。明暗が変わると
   * OS が Activity を作り直す。作り直した後に同じ値を渡しても明暗は変わらないので、繰り返しにはならない。
   */
  private fun applyThemeModeOnChange() {
    val uiModeManager = getSystemService(UiModeManager::class.java)
    lifecycleScope.launch {
      settingsRepository.themeMode.collect { mode ->
        val nightMode = when (mode) {
          ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
          ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
          ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        uiModeManager.setApplicationNightMode(nightMode)
      }
    }
  }

  private fun requestBackgroundLocationIfNeeded() {
    if (!PermissionUtils.hasBackgroundLocationPermission(this)) {
      backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    applyThemeModeOnChange()
    if (BuildConfig.DEBUG) {
      // 開発版は上端を黄に塗るので、明暗の設定によらずステータスバーの文字・アイコンを暗くする。
      enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT))
    } else {
      enableEdgeToEdge()
    }
    setContent {
      val useDynamicColor by settingsRepository.useDynamicColor.collectAsStateWithLifecycle()
      PathlyAndroidTheme(dynamicColor = useDynamicColor) {
        Box(modifier = Modifier.fillMaxSize()) {
          PathlyNavHost(
            trackingViewModel = viewModel,
            onRequestPermission = {
              locationPermissionLauncher.launch(
                PermissionUtils.PermissionGroups.ALL_REQUIRED_PERMISSIONS,
              )
            },
          )
          if (BuildConfig.DEBUG) DevBuildStatusBar()
        }
      }
    }
  }

  /**
   * 画面を閉じたとき（記録タブで戻る・タスクから消す）は、開き直すと初期状態になるようにする（→ docs/specs/screens.md の冒頭）。
   * ViewModel は画面と一緒に消えるが、記録中はサービスがアプリを生かしておくので、シングルトンに置いた状態は残ってしまう。
   * 明暗の切り替えなどで作り直すとき（isFinishing でない）は、画面の続きなので残す。
   */
  override fun onDestroy() {
    if (isFinishing) {
      placeListOptionsHub.clear()
      trackDeletionQueue.commitPending()
    }
    super.onDestroy()
  }
}

/**
 * 開発版の印。ステータスバーの地をアイコンと同じ黄に塗り、開いているのが開発版だと分かるようにする
 * （→ docs/designs/release.md）。画面の区画（地図の四隅・検索窓）は使わないので、どの画面にも重ねられる。
 */
@Composable
private fun DevBuildStatusBar() {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .windowInsetsTopHeight(WindowInsets.statusBars)
      .background(PathlyBuildColors.DevBuild),
  )
}
