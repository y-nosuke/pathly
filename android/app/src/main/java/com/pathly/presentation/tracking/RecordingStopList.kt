package com.pathly.presentation.tracking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.pathly.domain.query.StopView
import com.pathly.domain.query.WishlistFlag
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.history.LiveStopRow
import com.pathly.presentation.history.StopRow
import com.pathly.presentation.stops.CurrentStopListBadge
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import kotlin.uuid.Uuid

/**
 * 記録中のお出掛けの立ち寄りの一覧（記録のシートの下の段）。記録しながら取りこぼしに気付けるよう、新しい順に並べる
 * （ハーフで見えるのは新しい 2〜3 件ほど）。立ち寄り中（滞在している最中で、まだ番号が無い）があれば先頭に出す。
 * 番号は訪問順で、地図の立ち寄りのピンの番号と同じ。確定した立ち寄りの行は経路詳細と同じ（行きたいの旗と ⋮ の操作。
 * 押すと地図がその立ち寄りへ寄る → [rowActions]）。立ち寄り中の行にも旗と ⋮ を出す（⋮ は保存前でもできることだけ
 * → [LiveStopRow]）。
 * 長押しのまとめて削除は経路詳細だけ。
 */
@Composable
internal fun RecordingStopList(
  stops: List<StopView>,
  currentStop: StopView?,
  rowActions: RecordingStopRowActions,
  modifier: Modifier = Modifier,
  selection: RecordingStopSelection = RecordingStopSelection(),
  wishlistFlags: Map<Uuid, WishlistFlag> = emptyMap(),
) {
  val count = stops.size + if (currentStop != null) 1 else 0
  val listState = rememberLazyListState()
  // 先頭（いちばん新しい行）が変わったら先頭へ戻す。行に key を付けているので、放っておくと一覧は前に見ていた行に
  // 留まり、増えた新しい行が上に隠れる（記録しながら見るのは新しい行なので、そちらを見せる）。
  val newestKey: Any? = if (currentStop != null) "current" else stops.lastOrNull()?.id
  LaunchedEffect(newestKey) {
    if (newestKey != null) listState.animateScrollToItem(0)
  }
  // 地図のピンで選ばれた立ち寄りを、見える位置へ送る。上の「先頭へ戻す」より後に置く（一覧が出たときに両方走ると、後のほうが勝つ）。
  LaunchedEffect(selection.scrollToId) {
    val id = selection.scrollToId ?: return@LaunchedEffect
    val index = stops.asReversed().indexOfFirst { it.id == id }
    try {
      if (index >= 0) listState.animateScrollToItem(index + if (currentStop != null) 1 else 0)
    } finally {
      selection.onScrolled(id)
    }
  }
  Column(modifier = modifier.fillMaxWidth().testTag("recordingStopList")) {
    Text(
      text = if (count == 0) "まだ立ち寄りはありません" else "立ち寄り${count}件（新しい順）",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding),
    )
    if (count > 0) {
      // 番号は訪問順（古い順に 1, 2, …）のまま、並びだけ新しい順にする。
      val numbered = stops.mapIndexed { index, stop -> index + 1 to stop }.asReversed()
      LazyColumn(
        state = listState,
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(horizontal = SheetContentHorizontalPadding),
        contentPadding = PaddingValues(top = PathlySpacing.xxs, bottom = PathlySpacing.lg),
      ) {
        currentStop?.let { stop ->
          item(key = "current") {
            LiveStopRow(
              stop = stop,
              actions = rowActions.live,
              onFocus = { rowActions.onFocus(stop) },
              canEditArrival = rowActions.canEditDuration,
              wishlistFlag = wishlistFlags[stop.place.id] ?: WishlistFlag.NONE,
              onToggleWishlist = { rowActions.onToggleWishlist(stop) },
            )
          }
        }
        items(numbered, key = { (_, stop) -> stop.id }) { (number, stop) ->
          StopRow(
            stop = stop,
            number = number,
            highlighted = stop.id == selection.highlightedId,
            selectionMode = false,
            selected = false,
            onFocus = { rowActions.onFocus(stop) },
            onEdit = { rowActions.onEditName(stop) },
            onEditNote = { rowActions.onEditNote(stop) },
            onEditDuration = { rowActions.onEditDuration(stop) },
            canEditDuration = rowActions.canEditDuration,
            onReassign = { rowActions.onReassign(stop) },
            onDelete = { rowActions.onDelete(stop) },
            onToggleSelect = {},
            onEnterSelection = {},
            wishlistFlag = wishlistFlags[stop.place.id] ?: WishlistFlag.NONE,
            onToggleWishlist = { rowActions.onToggleWishlist(stop) },
          )
        }
      }
    }
  }
}

/** 一覧で強調する立ち寄り [highlightedId] と、見える位置へ送る立ち寄り [scrollToId]（送り終えたら [onScrolled]）。 */
internal data class RecordingStopSelection(
  val highlightedId: Uuid? = null,
  val scrollToId: Uuid? = null,
  val onScrolled: (Uuid) -> Unit = {},
)

/**
 * 記録のシートの立ち寄りの行の操作（経路詳細の行と同じ → [StopRow]）。[canEditDuration] は軌跡の点が 2 つ以上あるときだけ。
 */
internal data class RecordingStopRowActions(
  val onFocus: (StopView) -> Unit = {},
  val onToggleWishlist: (StopView) -> Unit = {},
  val onEditName: (StopView) -> Unit = {},
  val onEditNote: (StopView) -> Unit = {},
  val onEditDuration: (StopView) -> Unit = {},
  val canEditDuration: Boolean = false,
  val onReassign: (StopView) -> Unit = {},
  val onDelete: (StopView) -> Unit = {},
  /** 立ち寄り中の行の ⋮（保存前でもできることだけ）。 */
  val live: LiveStopActions = LiveStopActions(),
)
