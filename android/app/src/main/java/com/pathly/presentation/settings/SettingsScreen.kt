package com.pathly.presentation.settings

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.BuildConfig
import com.pathly.data.backup.BackupCounts
import com.pathly.data.backup.BackupException
import com.pathly.domain.settings.LocationAccuracy
import com.pathly.domain.settings.ThemeMode
import com.pathly.presentation.common.ConfirmDialog
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.util.Date

/**
 * 設定の 1 つだけ選ぶ行。行全体で押せる（48dp 以上）。丸の左端を見出しの左端にそろえ、丸自身は押す範囲を持たない
 * （行と二重に押せないように。以前は丸の 48dp の箱のぶん字下げされ、行も 72dp ほどに間延びしていた）。
 */
@Composable
private fun SettingsRadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.md),
  ) {
    RadioButton(selected = selected, onClick = null)
    Text(text = label, style = MaterialTheme.typography.bodyLarge)
  }
}

/** 1 つだけ選ぶ行のまとまり（読み上げで、まとまりの中の何番目かが分かるように）。行の間は画面の行の間と同じ。 */
@Composable
private fun SettingsRadioGroup(content: @Composable ColumnScope.() -> Unit) {
  Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm), content = content)
}

@Composable
fun SettingsScreen(
  modifier: Modifier = Modifier,
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val interval by viewModel.gpsIntervalSeconds.collectAsStateWithLifecycle()
  val accuracy by viewModel.locationAccuracy.collectAsStateWithLifecycle()

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(PathlySpacing.lg),
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
  ) {
    Text(
      text = "設定",
      style = MaterialTheme.typography.headlineMedium,
    )

    Text(
      text = "GPS記録間隔",
      style = MaterialTheme.typography.titleMedium,
      modifier = Modifier.padding(top = PathlySpacing.sm),
    )
    Text(
      text = "短いほど軌跡が滑らかですが電池を多く使います。長いほど省電力です。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SettingsRadioGroup {
      viewModel.gpsIntervalOptions.forEach { seconds ->
        SettingsRadioRow(
          label = gpsIntervalLabel(seconds),
          selected = interval == seconds,
          onClick = { viewModel.setGpsIntervalSeconds(seconds) },
        )
      }
    }

    Text(
      text = "位置の取り方",
      style = MaterialTheme.typography.titleMedium,
      modifier = Modifier.padding(top = PathlySpacing.lg),
    )
    Text(
      text = "高精度は衛星（GNSS）を積極的に使うので、電車や車で移動中の取りこぼしが減りますが電池を多く使います。" +
        "トンネルなど衛星が見えない場所は、どちらでも取れません。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SettingsRadioGroup {
      viewModel.locationAccuracyOptions.forEach { option ->
        SettingsRadioRow(
          label = locationAccuracyLabel(option),
          selected = accuracy == option,
          onClick = { viewModel.setLocationAccuracy(option) },
        )
      }
    }

    Text(
      text = "※ 変更は次に記録を開始したときから反映されます。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = PathlySpacing.sm),
    )

    BatteryOptimizationSection(viewModel)

    AppearanceSection(viewModel)

    OriginalStorageSection()

    BackupSection(viewModel)

    AboutSection()

    val crashReports by viewModel.crashReports.collectAsStateWithLifecycle()
    CrashReportSection(reports = crashReports, onClear = viewModel::clearCrashReports)
  }
}

/**
 * 電池の最適化。有効なままだと、アプリを閉じている間に OS が記録を止めやすい。記録画面の 1 行の帯から来る。
 * 状態はシステムの画面で変わるので、画面に戻るたびに読み直す。
 */
@Composable
private fun BatteryOptimizationSection(viewModel: SettingsViewModel) {
  val ignoring by viewModel.isIgnoringBatteryOptimizations.collectAsStateWithLifecycle()
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshBatteryOptimization() }
  Text(
    text = "電池の最適化",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = PathlySpacing.lg),
  )
  Text(
    text = if (ignoring) {
      "無効にしてあります。アプリを閉じても記録が止まりにくくなっています。"
    } else {
      "有効になっています。アプリを閉じている間に記録が止まることがあります。無効にすると止まりにくくなります。"
    },
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  if (!ignoring) {
    OutlinedButton(onClick = viewModel::requestDisableBatteryOptimization) {
      Text("電池の最適化を無効にする")
    }
  }
}

/** 見た目。画面の明暗と、画面の色に壁紙の色（ダイナミックカラー）を使うか（→ adr/0040）。 */
@Composable
private fun AppearanceSection(viewModel: SettingsViewModel) {
  val useDynamicColor by viewModel.useDynamicColor.collectAsStateWithLifecycle()
  val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
  Text(
    text = "見た目",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = PathlySpacing.xl),
  )
  SettingsRadioGroup {
    viewModel.themeModeOptions.forEach { mode ->
      SettingsRadioRow(
        label = themeModeLabel(mode),
        selected = themeMode == mode,
        onClick = { viewModel.setThemeMode(mode) },
      )
    }
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .toggleable(
        value = useDynamicColor,
        role = Role.Switch,
        onValueChange = viewModel::setUseDynamicColor,
      )
      .padding(vertical = PathlySpacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "壁紙の色を使う",
        style = MaterialTheme.typography.bodyLarge,
      )
      Text(
        text = "画面の色を端末の壁紙に合わせます。地図の経路やマーカーの色は変わりません。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    // 行全体で切り替えるので、スイッチ自体は押せなくする（二重に反応させない）。
    Switch(checked = useDynamicColor, onCheckedChange = null)
  }
}

/**
 * このアプリの版。versionName は git のタグから、ビルド番号（versionCode）はコミット数から決まる
 * （→ docs/designs/release.md）。不具合の報告に貼れるよう、選択してコピーできるようにする。
 */
@Composable
private fun AboutSection() {
  Text(
    text = "このアプリについて",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = PathlySpacing.xl),
  )
  SelectionContainer {
    Column {
      Text(
        text = "バージョン ${BuildConfig.VERSION_NAME}" + if (BuildConfig.DEBUG) "（開発版）" else "",
        style = MaterialTheme.typography.bodyLarge,
      )
      Text(
        text = "ビルド ${BuildConfig.VERSION_CODE}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * 記録・場所・設定の書き出しと読み込み（→ docs/specs/backup.md）。
 * 読み込みは全部の入れ替えで、確定するとアプリを再起動して差し替える。
 */
@Composable
private fun BackupSection(viewModel: SettingsViewModel) {
  val context = LocalContext.current
  val state by viewModel.backup.collectAsStateWithLifecycle()
  val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()

  val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_ZIP)) { uri ->
    if (uri != null) viewModel.export(uri)
  }
  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) viewModel.prepareImport(uri)
  }

  Text(
    text = "データ",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = PathlySpacing.xl),
  )
  Text(
    text = "記録・場所・設定をまとめて1つのファイルに書き出し、あとで読み込めます。" +
      "端末の故障や機種変更に備えて、ときどき書き出しておいてください。",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  Row(horizontalArrangement = Arrangement.spacedBy(PathlySpacing.sm)) {
    OutlinedButton(
      onClick = { exportLauncher.launch(exportFileName()) },
      enabled = !state.busy,
    ) { Text("書き出す") }
    OutlinedButton(
      onClick = { importLauncher.launch(arrayOf(MIME_ZIP, "application/octet-stream")) },
      enabled = !state.busy && !isRecording,
    ) { Text("読み込む") }
  }
  state.beforeImportSavedAtMillis?.let { savedAt ->
    TextButton(
      onClick = viewModel::prepareUndoImport,
      enabled = !state.busy && !isRecording,
    ) { Text("読み込む前の状態に戻す（${formatDateTime(savedAt)}に退避）") }
  }
  if (isRecording) {
    Text(
      text = "記録中は読み込めません。記録を止めてから行ってください。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
  if (state.busy) {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
  }

  state.confirm?.let { confirm ->
    val s = confirm.summary
    ConfirmDialog(
      title = if (confirm.isUndo) "読み込む前の状態に戻しますか？" else "このファイルで置き換えますか？",
      text = "今のデータ（記録・場所・設定）をすべて、このファイルの内容に置き換えます。\n\n" +
        "・${if (confirm.isUndo) "退避" else "書き出し"}日時: ${formatDateTime(s.exportedAtMillis)}\n" +
        countLines(s.counts) + "\n\n" +
        "今のデータはアプリ内に退避され、「読み込む前の状態に戻す」で戻せます。" +
        "置き換えるとアプリが再起動します。",
      confirmLabel = "置き換える",
      onConfirm = viewModel::confirmImport,
      onDismiss = viewModel::cancelImport,
      destructive = true,
    )
  }

  state.message?.let { message ->
    AlertDialog(
      onDismissRequest = viewModel::dismissMessage,
      text = { Text(backupMessageText(message)) },
      confirmButton = { TextButton(onClick = viewModel::dismissMessage) { Text("閉じる") } },
    )
  }

  if (state.restartRequired) {
    // 閉じさせない。差し替えは次の起動で行われるので、ここで必ず再起動する。
    AlertDialog(
      onDismissRequest = {},
      title = { Text("再起動します") },
      text = { Text("読み込みの準備ができました。アプリを再起動してデータを入れ替えます。") },
      confirmButton = { TextButton(onClick = { restartApp(context) }) { Text("再起動") } },
    )
  }
}

private const val MIME_ZIP = "application/zip"

/** 書き出しファイルの既定の名前。開発版はファイル名でも見分けられるようにする。 */
private fun exportFileName(): String {
  val prefix = if (BuildConfig.DEBUG) "pathly-dev-backup" else "pathly-backup"
  return "$prefix-${DateFormatters.fileStamp(Date())}.zip"
}

private fun formatDateTime(millis: Long): String = Date(millis).let { "${DateFormatters.shortDate(it)} ${DateFormatters.shortTime(it)}" }

/**
 * 書き出しファイルに入っている件数を、確認画面と書き出し完了で同じ形に並べる。
 * 古い版で書き出したファイルに無い表（null）は行ごと省く。
 */
internal fun countLines(c: BackupCounts): String = buildList {
  add("・経路 ${number(c.tracks)}件" + (c.points?.let { "（位置 ${number(it)}点）" } ?: ""))
  c.stops?.let { add("・立ち寄り ${number(it)}件") }
  val placeDetail = listOfNotNull(
    c.wishlist?.let { "行きたい ${number(it)}件" },
    c.visited?.let { "訪問済み ${number(it)}件" },
    c.fulfilledWishes?.let { "行きたいで行った ${number(it)}回" },
  ).joinToString("・")
  add("・場所 ${number(c.places)}件" + if (placeDetail.isNotEmpty()) "（$placeDetail）" else "")
  c.plans?.let { add("・計画 ${number(it)}件") }
  // 画像は書き出しに入らないので、写真があるときはそのことを添える（→ docs/specs/photos.md）。
  c.photos?.takeIf { it > 0 }?.let { add("・写真 ${number(it)}件（写真の画像は含まれません）") }
}.joinToString("\n")

private fun number(n: Int): String = "%,d".format(n)

private fun backupMessageText(message: BackupMessage): String = when (message) {
  is BackupMessage.Exported -> "書き出しました。\n\n" + countLines(message.counts)

  is BackupMessage.Failed -> when (message.reason) {
    BackupException.Reason.NOT_A_BACKUP -> "Pathly の書き出しファイルではないため、読み込めません。"
    BackupException.Reason.UNSUPPORTED_FORMAT -> "このアプリでは読めない形式のファイルです。アプリを最新にしてください。"
    BackupException.Reason.NEWER_VERSION -> "新しい版のアプリで書き出されたファイルです。アプリを最新にしてから読み込んでください。"
    BackupException.Reason.BROKEN -> "ファイルが壊れているため、読み込めません。"
    BackupException.Reason.RECORDING -> "記録中は読み込めません。記録を止めてから行ってください。"
    null -> "うまくいきませんでした。もう一度お試しください。"
  }
}

/**
 * アプリを起動し直す。読み込みは次の起動の最初に差し替えるので、プロセスごと終わらせる
 * （アクティビティを作り直すだけでは、古い DB を開いたシングルトンが残る）。
 */
private fun restartApp(context: Context) {
  val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
  intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
  context.startActivity(intent)
  Runtime.getRuntime().exit(0)
}

private fun themeModeLabel(mode: ThemeMode): String = when (mode) {
  ThemeMode.SYSTEM -> "端末の設定に従う"
  ThemeMode.LIGHT -> "明るい"
  ThemeMode.DARK -> "暗い"
}

private fun locationAccuracyLabel(accuracy: LocationAccuracy): String = when (accuracy) {
  LocationAccuracy.BALANCED -> "省電力（標準）"
  LocationAccuracy.HIGH -> "高精度（電池大）"
}

private fun gpsIntervalLabel(seconds: Int): String = when (seconds) {
  5 -> "5秒（高精度・電池大）"
  10 -> "10秒（標準）"
  30 -> "30秒（省電力）"
  60 -> "60秒（最省電力）"
  else -> "${seconds}秒"
}
