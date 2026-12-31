package com.pathly.presentation.history.photos

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pathly.R
import com.pathly.domain.track.OriginalState
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.io.File
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

/** 1 か所に並べるサムネイルの数（超えるときは、最後の枠を「+N」にする）。 */
private const val MAX_THUMBNAILS = 4

/** 読み上げ用の、写真 1 枚の名前。 */
internal fun photoDescription(takenAt: Instant?): String = if (takenAt == null) "撮影日時なしの写真" else "${DateFormatters.shortTime(Date.from(takenAt))} の写真"

/**
 * 撮影日時のない写真をまとめて選んでいる状態（→ docs/specs/photos.md の「撮影日時のない写真を移す」）。[onToggle] は
 * 写真を長押ししたとき（選び始める）と、選んでいる間に押したとき。
 */
internal data class PhotoSelection(
  val selectedIds: Set<Uuid> = emptySet(),
  val onToggle: (Uuid) -> Unit = {},
  // ドラッグできる画面だけが渡す。渡すと、長押しは一覧の外側（[photoDragSource]）が受ける。
  val drag: PhotoDragState? = null,
) {
  val selecting: Boolean get() = selectedIds.isNotEmpty()
}

/**
 * 立ち寄りの行の下・行の間に並べるサムネイル。押すと [onOpen]（「+N」は、隠れている先頭の写真）。
 * [wrapAll] か、写真を選んでいる間は、「+N」にまとめず折り返して全部並べる。[selection] が null なら選べない。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhotoStrip(
  photos: List<PhotoItem>,
  onOpen: (PhotoItem) -> Unit,
  modifier: Modifier = Modifier,
  selection: PhotoSelection? = null,
  wrapAll: Boolean = false,
) {
  val selecting = selection?.selecting == true
  // ドラッグしている間は、隠れている写真の間にも置けるように全部開く。
  val overflowing = !wrapAll && !selecting && selection?.drag?.open != true && photos.size > MAX_THUMBNAILS
  val shown = if (overflowing) photos.take(MAX_THUMBNAILS - 1) else photos
  FlowRow(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
  ) {
    // 並びが変わっても、部品は写真に付いて行く（何番目かで使い回すと、場所の登録が古いまま残る）。
    shown.forEach { photo -> key(photo.id) { Thumbnail(photo, onOpen, selection) } }
    if (overflowing) {
      val rest = photos.drop(MAX_THUMBNAILS - 1)
      // 撮影日時のない写真は後ろに並ぶので、「+N」に隠れる。長押しでその 1 枚目を選んで、全部開けるようにする。
      val hiddenUndated = rest.firstOrNull { it.takenAt == null }
      Box(
        modifier = Modifier
          .size(THUMBNAIL_SIZE)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.surfaceVariant)
          .combinedClickable(
            onClick = { onOpen(rest.first()) },
            onLongClick = if (selection != null && hiddenUndated != null) ({ selection.onToggle(hiddenUndated.id) }) else null,
          )
          .testTag("photoMore"),
        contentAlignment = Alignment.Center,
      ) {
        Text("+${rest.size}", style = MaterialTheme.typography.titleMedium)
      }
    }
  }
}

/** サムネイル 1 枚。選んでいる間は、撮影日時のない写真だけを押して選べる（撮影日時のある写真は薄くする）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(photo: PhotoItem, onOpen: (PhotoItem) -> Unit, selection: PhotoSelection?) {
  val selecting = selection?.selecting == true
  val selectable = selection != null && photo.takenAt == null
  val selected = selecting && photo.id in selection.selectedIds
  val description = photoDescription(photo.takenAt)
  val drag = selection?.drag
  // 浮かせた・置き先を選んでいる写真と、動かせない写真（選んでいる間・掴んでいる間・置き先を選ぶ間）は薄くする。
  val dimmed = (!selectable && (selecting || drag?.open == true)) || (drag != null && (photo.id in drag.liftedIds || photo.id in drag.placingIds))
  Box(
    modifier = Modifier
      // 線は写真の外のすき間に引くので、切り抜きの前に置く。
      .photoInsertionMark(selection?.drag, photo.id)
      .size(THUMBNAIL_SIZE)
      .clip(MaterialTheme.shapes.small)
      .alpha(if (dimmed) 0.4f else 1f)
      .photoDragItem(selection?.drag, photo.id, draggable = selectable)
      .combinedClickable(
        enabled = !selecting || selectable,
        onClick = { if (selecting) selection.onToggle(photo.id) else onOpen(photo) },
        onLongClick = if (selectable && selection.drag == null) ({ selection.onToggle(photo.id) }) else null,
      )
      .testTag("photoThumbnail")
      .semantics {
        contentDescription = description
        // 読み上げ（TalkBack）からも選べるようにする（指の長押しは一覧の外側で受けている）。
        if (selectable && selection.drag != null) {
          onLongClick {
            selection.onToggle(photo.id)
            true
          }
        }
        if (selecting && selectable) this.selected = selected
      },
  ) {
    PhotoImage(path = photo.path, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    if (selecting && selectable) {
      Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.align(Alignment.TopStart).padding(PathlySpacing.xxs))
    }
    // 動かせる写真の印（計画の並べ替えのつまみと同じ）。
    if (selectable) {
      Icon(
        painterResource(R.drawable.ic_drag_indicator),
        contentDescription = null,
        tint = Color.White,
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(PathlySpacing.xxs)
          .background(Color.Black.copy(alpha = 0.6f), CircleShape)
          .padding(2.dp)
          .size(14.dp)
          .testTag("photoMovable"),
      )
    }
    if (photo.original == OriginalState.PENDING) {
      Icon(
        painterResource(R.drawable.ic_cloud_upload),
        contentDescription = "原本は送信待ち",
        tint = Color.White,
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(PathlySpacing.xs)
          .background(Color.Black.copy(alpha = 0.6f), CircleShape)
          .padding(2.dp)
          .size(14.dp),
      )
    }
  }
}

/** 縮小版の画像。無ければ「画像がありません」の枠を出す（書き出しには画像が入らない）。 */
@Composable
internal fun PhotoImage(
  path: String?,
  contentScale: ContentScale,
  modifier: Modifier = Modifier,
  textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  if (path != null) {
    AsyncImage(model = File(path), contentDescription = null, contentScale = contentScale, modifier = modifier)
  } else {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
      Text("画像がありません", style = MaterialTheme.typography.labelSmall, color = textColor, textAlign = TextAlign.Center)
    }
  }
}

internal val THUMBNAIL_SIZE = 64.dp
