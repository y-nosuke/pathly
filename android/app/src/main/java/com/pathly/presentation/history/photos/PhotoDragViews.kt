package com.pathly.presentation.history.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.pathly.domain.track.PhotoPlace
import com.pathly.ui.theme.PathlySpacing
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

private const val GHOST_ALPHA = 0.7f
private val GHOST_SIZE = 64.dp

/** 置き先の 1 区画。ドラッグしている間は、写真の無い所にも「ここに置く」の枠を出し、指の下の区画を塗る。 */
@Composable
internal fun PhotoDropArea(
  drag: PhotoDragState,
  key: String,
  place: PhotoPlace?,
  label: String,
  empty: Boolean,
  content: @Composable () -> Unit,
) {
  if (!drag.dragging && empty) return
  // 指の下かどうかが変わったときだけ組み直す。
  val hovered by remember(drag, place) { derivedStateOf { drag.hovered.let { it != null && it.place == place } } }
  val colors = MaterialTheme.colorScheme
  // 掴んでも離しても入れ物は変えない（中の写真を作り直さない）。
  Column(
    modifier = if (drag.dragging) {
      Modifier
        .fillMaxWidth()
        .photoDropTarget(drag, key, place)
        .border(if (hovered) 2.dp else 1.dp, if (hovered) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
        .background(if (hovered) colors.primaryContainer else colors.surface)
        .testTag("photoDrop:$key")
    } else {
      Modifier.fillMaxWidth()
    },
  ) {
    if (empty) {
      Text(
        text = "$label：ここに置く",
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(PathlySpacing.sm),
      )
    } else {
      content()
    }
  }
}

/** 指に付いて動く写真（1 枚目）と枚数。 */
@Composable
internal fun PhotoDragGhost(drag: PhotoDragState, arrangement: PhotoArrangement) {
  val first = drag.liftedIds.firstOrNull()?.let(arrangement::find) ?: return
  Box(
    modifier = Modifier
      .offset {
        val size = GHOST_SIZE.toPx()
        // 指が一覧の上下にはみ出しても、写真は一覧の中に残す。
        val y = (drag.pointer.y - drag.listBounds.top - size).coerceIn(0f, maxOf(0f, drag.listBounds.height - size))
        IntOffset((drag.pointer.x - drag.listBounds.left - size / 2).roundToInt(), y.roundToInt())
      }
      .size(GHOST_SIZE)
      // 下の差し込む位置の線が透けて見えるように。
      .alpha(GHOST_ALPHA)
      .testTag("photoDragGhost"),
  ) {
    PhotoImage(path = first.path, contentScale = ContentScale.Crop, modifier = Modifier.size(GHOST_SIZE).clip(MaterialTheme.shapes.small))
    if (drag.liftedIds.size > 1) Badge(modifier = Modifier.align(Alignment.TopEnd)) { Text("${drag.liftedIds.size}枚") }
  }
}

/** 差し込む位置の線を、写真の左のすき間（末尾なら右）に引く。 */
internal fun Modifier.photoInsertionMark(drag: PhotoDragState?, id: Uuid): Modifier = if (drag == null) {
  this
} else {
  composed {
    val color = MaterialTheme.colorScheme.primary
    drawWithContent {
      drawContent()
      val mark = drag.mark
      if (mark?.photoId == id) {
        val width = 4.dp.toPx()
        // 指の上の写真に隠れないように、上下に少しはみ出させる。
        val overhang = 8.dp.toPx()
        drawRect(color, topLeft = Offset(if (mark.after) size.width else -width, -overhang), size = Size(width, size.height + overhang * 2))
      }
    }
  }
}
