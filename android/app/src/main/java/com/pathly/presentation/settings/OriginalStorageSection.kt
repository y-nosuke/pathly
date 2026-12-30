package com.pathly.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.R
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.presentation.common.ConfirmDialog
import com.pathly.ui.theme.PathlySpacing

@Composable
internal fun OriginalStorageSection(viewModel: OriginalStorageViewModel = hiltViewModel()) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  OriginalStorageSummary(
    state = state,
    onEdit = viewModel::edit,
    onCheck = viewModel::check,
    onDelete = viewModel::askDelete,
    onSendOnMobileChange = viewModel::setSendOnMobile,
  )

  state.form?.let { form ->
    Dialog(onDismissRequest = viewModel::closeForm, properties = DialogProperties(usePlatformDefaultWidth = false)) {
      OriginalStorageForm(
        form = form,
        busy = state.busy,
        message = state.message,
        onChange = viewModel::changeForm,
        onSave = viewModel::save,
        onClose = viewModel::closeForm,
      )
    }
  }

  if (state.confirmingDelete) {
    ConfirmDialog(
      title = "保存先の設定を削除しますか？",
      text = "この端末から鍵を消します。Cloudflare R2 に送ったファイルは残ります。",
      confirmLabel = "削除",
      onConfirm = viewModel::delete,
      onDismiss = viewModel::cancelDelete,
      destructive = true,
    )
  }
}

/** 設定タブに出す部分。 */
@Composable
internal fun OriginalStorageSummary(
  state: OriginalStorageUiState,
  onEdit: () -> Unit,
  onCheck: () -> Unit,
  onDelete: () -> Unit,
  onSendOnMobileChange: (Boolean) -> Unit,
) {
  Text(
    text = "写真の原本の保存先",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = PathlySpacing.xl),
  )
  val bucket = state.savedBucket
  if (bucket == null) {
    Text(
      text = "未設定です。写真の原本を、本人の Cloudflare R2 に保存する設定です。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = onEdit) { Text("設定する") }
    PendingCountText(state.pendingCount)
  } else {
    Text(text = "バケット: $bucket", style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(PathlySpacing.sm)) {
      OutlinedButton(onClick = onCheck, enabled = !state.busy) { Text("接続を確かめる") }
      TextButton(onClick = onEdit) { Text("変更") }
      TextButton(onClick = onDelete) { Text("削除") }
    }
    // 入力の画面を開いている間の結果は、そちらに出す。
    if (state.form == null) {
      if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      state.message?.let { StorageMessageText(it) }
    }
    PendingCountText(state.pendingCount)
    // 行全体で切り替えるので、スイッチ自体は押せなくする。
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().toggleable(value = state.sendOnMobile, role = Role.Switch, onValueChange = onSendOnMobileChange),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("モバイル通信でも送る", style = MaterialTheme.typography.bodyLarge)
        Text(
          "切っていると、原本は Wi-Fi のときに送ります。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(checked = state.sendOnMobile, onCheckedChange = null)
    }
  }
}

@Composable
private fun PendingCountText(count: Int) {
  if (count > 0) {
    Text(text = "原本の送信待ち: $count 枚", style = MaterialTheme.typography.bodyMedium)
  }
}

/** 保存先の入力（全画面）。 */
@Composable
internal fun OriginalStorageForm(
  form: StorageForm,
  busy: Boolean,
  message: StorageMessage?,
  onChange: (StorageForm) -> Unit,
  onSave: () -> Unit,
  onClose: () -> Unit,
) {
  Surface(modifier = Modifier.fillMaxSize().testTag("originalStorageForm")) {
    Column(modifier = Modifier.imePadding()) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = PathlySpacing.xs)) {
        IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "閉じる") }
        Text("保存先の設定", style = MaterialTheme.typography.titleLarge)
      }
      Column(
        verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(PathlySpacing.lg),
      ) {
        StorageField("エンドポイント", form.endpoint, KeyboardType.Uri) { onChange(form.copy(endpoint = it)) }
        StorageField("バケット名", form.bucket) { onChange(form.copy(bucket = it)) }
        StorageField("アクセスキー ID", form.accessKeyId) { onChange(form.copy(accessKeyId = it)) }
        StorageField(
          label = "シークレットアクセスキー",
          value = form.secret,
          keyboard = KeyboardType.Password,
          supporting = if (form.hasSavedSecret) "変えないときは空のままにします。" else null,
        ) { onChange(form.copy(secret = it)) }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        message?.let { StorageMessageText(it) }
        Button(onClick = onSave, enabled = !busy && form.isComplete, modifier = Modifier.align(Alignment.End)) {
          Text("確かめて保存")
        }
      }
    }
  }
}

@Composable
private fun StorageField(
  label: String,
  value: String,
  keyboard: KeyboardType = KeyboardType.Ascii,
  supporting: String? = null,
  onChange: (String) -> Unit,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    singleLine = true,
    supportingText = supporting?.let { { Text(it) } },
    keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
    visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun StorageMessageText(message: StorageMessage) {
  val ok = message == StorageMessage.Saved || message == StorageMessage.Checked(StorageCheckResult.OK)
  Text(
    text = storageMessageText(message),
    style = MaterialTheme.typography.bodyMedium,
    color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
  )
}

private fun storageMessageText(message: StorageMessage): String = when (message) {
  StorageMessage.Saved -> "接続を確かめて保存しました。"

  StorageMessage.NotStored -> "接続できましたが、端末に保存できませんでした。"

  StorageMessage.InvalidEndpoint -> "エンドポイントは https:// で始まる URL を入れてください。"

  StorageMessage.InvalidBucket -> "バケット名は、小文字の英数字とハイフンの 3〜63 文字です。"

  is StorageMessage.Checked -> when (message.result) {
    StorageCheckResult.OK -> "接続できました。"
    StorageCheckResult.BAD_CREDENTIALS -> "アクセスキー ID かシークレットが違います。"
    StorageCheckResult.FORBIDDEN -> "この鍵には、このバケットを読み書きする権限がありません。"
    StorageCheckResult.NO_BUCKET -> "バケットが見つかりません。バケット名を確かめてください。"
    StorageCheckResult.UNREACHABLE -> "通信できませんでした。通信の状態とエンドポイントを確かめてください。"
    StorageCheckResult.FAILED -> "接続を確かめられませんでした。入力と端末の時刻を確かめてください。"
  }
}
