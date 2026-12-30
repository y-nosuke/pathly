package com.pathly.presentation.history.photos

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import coil3.compose.AsyncImage
import com.pathly.R
import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.time.Instant
import java.util.Date

/**
 * 写真の追加の一覧（全画面）。候補はどれも選んでいない状態で並べる。候補に無い写真は「ほかの写真を選ぶ」
 * （Android の写真選択ツール。権限が要らない）で選ぶと、チェックが付いた状態で下に並ぶ。
 *
 * @param addedTimes 追加済みの写真の撮影日時（同じ日時の候補に「追加済み」の印を付ける）。
 * @param picked 写真選択ツールから並べた写真。
 * @param onPick 写真選択ツールで選んだ写真の URI を渡す（[picked] に返る）。
 * @param onAdd チェックした写真を追加する。
 * @param onPermissionChanged 権限を聞いた後に、候補を読み直す。
 */
@Composable
internal fun PhotoAddScreen(
  candidates: PhotoCandidates,
  addedTimes: Set<Instant>,
  // このお出掛けの時間（「12:14〜17:36」）。
  timeRange: String,
  picked: PickedPhotos,
  onPick: (uris: List<String>) -> Unit,
  onPickedChecked: () -> Unit,
  onAdd: (selected: List<GalleryPhoto>) -> Unit,
  onPermissionChanged: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  // 画面に戻らないまま写真や許可が変わることもあるので、開いたときにも読み直す。
  val refresh by rememberUpdatedState(onPermissionChanged)
  LaunchedEffect(Unit) { refresh() }
  BackHandler(onBack = onClose)
  var selectedUris by rememberSaveable { mutableStateOf(emptyList<String>()) }
  // 許可を聞いても OS が出さなくなった（2 回断った）ときは、端末の設定を開く案内にする。
  var blocked by rememberSaveable { mutableStateOf(false) }
  val context = LocalContext.current
  val listed = candidates.photos.filterNot { it.uri in picked.duplicates }
  val shown = listed + picked.photos
  val selected = shown.filter { it.uri in selectedUris }
  LaunchedEffect(picked.toCheck) {
    if (picked.toCheck.isEmpty()) return@LaunchedEffect
    selectedUris = (selectedUris + picked.toCheck).distinct()
    onPickedChecked()
  }

  val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
    if (uris.isNotEmpty()) onPick(uris.map { it.toString() })
  }
  val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
    val activity = context.findActivity()
    blocked = results.isNotEmpty() && results.values.none { it } && activity != null &&
      !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_MEDIA_IMAGES)
    onPermissionChanged()
  }
  val requestPermission = {
    permissions.launch(
      arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        Manifest.permission.ACCESS_MEDIA_LOCATION,
      ),
    )
  }
  // 写真を読む許可だけがある端末には、原本の位置情報を読む許可を足して聞く（断っても写真は足せる）。
  val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  LaunchedEffect(candidates.access) {
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val canRead = granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    if (canRead && !granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
      locationPermission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }
  }

  Surface(modifier = modifier.fillMaxSize().testTag("photoAddScreen")) {
    Column(modifier = Modifier.statusBarsPadding().navigationBarsPadding()) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = PathlySpacing.xs)) {
        IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "閉じる") }
        Text("写真を追加", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (shown.isNotEmpty()) {
          val all = selected.size == shown.size
          TextButton(onClick = { selectedUris = if (all) emptyList() else shown.map { it.uri } }) {
            Text(if (all) "すべて外す" else "すべて選ぶ")
          }
        }
      }

      Column(modifier = Modifier.padding(horizontal = PathlySpacing.md)) {
        Text("このお出掛けの時間に撮った写真", style = MaterialTheme.typography.titleSmall)
        when {
          candidates.access == PhotoAccess.NONE -> {
            TextButton(onClick = requestPermission) { Text("候補を出すには写真の許可が必要") }
            // ダイアログを閉じただけでもここに来うるので、上の「もう一度聞く」は残す。
            if (blocked) {
              Text("確認が出ないときは、端末の設定の「権限」で許可してください。", style = MaterialTheme.typography.bodyMedium)
              TextButton(onClick = { context.openAppSettings() }) { Text("端末の設定を開く") }
            }
          }

          else -> {
            val limited = candidates.access == PhotoAccess.SELECTED
            // 選んだ写真しか見えていないのに「撮っていない」と読めないように、先に理由を出す。
            if (limited) {
              Text("いまは、許可した写真だけを表示しています。", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = PathlySpacing.sm))
              Text("$timeRange に撮った写真を許可すると、候補に出ます。", style = MaterialTheme.typography.bodyMedium)
              TextButton(onClick = requestPermission) { Text("写真を追加で許可") }
              // 一部だけ許可した後は、OS の確認が写真の選択になり、すべて許可は設定でしか選べない。
              TextButton(onClick = { context.openAppSettings() }) { Text("すべての写真を許可するには端末の設定を開く") }
            }
            if (candidates.photos.isEmpty()) {
              Text(
                text = if (limited) "許可した写真の中に、この時間に撮ったものはありません" else "この時間に撮った写真は見つかりませんでした",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = PathlySpacing.sm),
              )
            }
          }
        }
      }

      LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.weight(1f).fillMaxWidth().padding(top = PathlySpacing.sm),
      ) {
        val cell: @Composable (GalleryPhoto) -> Unit = { photo ->
          CandidateCell(
            photo = photo,
            selected = photo.uri in selectedUris,
            added = photo.takenAt in addedTimes,
            onToggle = { selectedUris = if (photo.uri in selectedUris) selectedUris - photo.uri else selectedUris + photo.uri },
          )
        }
        items(listed, key = { it.uri }) { cell(it) }
        if (picked.photos.isNotEmpty()) {
          item(span = { GridItemSpan(maxLineSpan) }) {
            Text("ほかから選んだ写真", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = PathlySpacing.md, vertical = PathlySpacing.sm))
          }
          items(picked.photos, key = { it.uri }) { cell(it) }
        }
      }

      if (picked.unknownTime > 0) {
        Text(
          "撮影日時の分からない写真 ${picked.unknownTime}件は追加できません",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = PathlySpacing.md),
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth().padding(horizontal = PathlySpacing.md, vertical = PathlySpacing.sm),
      ) {
        TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
          Text("ほかの写真を選ぶ")
        }
        Button(onClick = { onAdd(selected) }, enabled = selected.isNotEmpty(), modifier = Modifier.testTag("photoAddButton")) {
          Text("${selected.size}件を追加")
        }
      }
    }
  }
}

@Composable
private fun CandidateCell(photo: GalleryPhoto, selected: Boolean, added: Boolean, onToggle: () -> Unit) {
  val label = "${DateFormatters.shortTime(Date.from(photo.takenAt))} の写真" + if (added) "（追加済み）" else ""
  Box(
    modifier = Modifier
      .aspectRatio(1f)
      .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
      .testTag("photoCandidate")
      .semantics { contentDescription = label },
  ) {
    AsyncImage(model = photo.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.align(Alignment.TopStart).padding(PathlySpacing.xs))
    if (added) {
      Surface(shape = MaterialTheme.shapes.small, modifier = Modifier.align(Alignment.BottomEnd).padding(PathlySpacing.xs)) {
        Text("追加済み", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = PathlySpacing.xs))
      }
    }
  }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

private fun Context.openAppSettings() {
  startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
