package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 「行きたいで行った」の回ごとの一覧（→ docs/specs/places.md の「行きたいで行った回を辿る」・adr/0065）。
 * 場所の編集の「行きたいで N 回行った」を押すと開く。並びは [history] のまま（新しい順・日付の分からない回は行きたいに入れた日の位置）。
 * 立ち寄りで終わった回（選んで結び付けた立ち寄りも → adr/0081）は、押すとそのお出掛け（経路）の詳細へ移る。記録なしで行った回は押せない。
 * [undoableId] の回（手で終えた最後の回。いま行きたいでないときだけ）には「行きたいに戻す」を出す（間違えて保存した「行った」を直す → adr/0081）。
 */
@Composable
internal fun WishHistoryDialog(
  history: List<WishHistoryEntry>,
  onOpenTrack: (trackId: Uuid) -> Unit,
  onDismiss: () -> Unit,
  undoableId: Uuid? = null,
  onUndo: (fulfillmentId: Uuid) -> Unit = {},
  today: LocalDate = LocalDate.now(),
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("行きたいで行った") },
    text = {
      // 回数が多いときは、ダイアログの中で送る。
      LazyColumn(modifier = Modifier.heightIn(max = 360.dp).testTag("wishHistoryList")) {
        items(history, key = { it.id }) { fulfillment ->
          WishHistoryRow(
            fulfillment = fulfillment,
            today = today,
            onClick = fulfillment.trackId?.let { trackId -> { onOpenTrack(trackId) } },
          )
          if (fulfillment.id == undoableId) {
            // 押したらすぐ戻す（戻しても「行った…」でまたすぐ終えられるので、確かめない）。
            TextButton(onClick = { onUndo(fulfillment.id) }, modifier = Modifier.testTag("wishHistoryUndo")) {
              Text("行きたいに戻す")
            }
          }
          HorizontalDivider()
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
  )
}

@Composable
private fun WishHistoryRow(fulfillment: WishHistoryEntry, today: LocalDate, onClick: (() -> Unit)?) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(vertical = PathlySpacing.md)
      .testTag("wishHistoryRow"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
  ) {
    // 1 行に「行った日 経路の名前 ›」。名前が長ければ名前の方を省く。
    Text(text = wishHistoryDate(fulfillment, today), style = MaterialTheme.typography.bodyMedium)
    Text(
      text = wishHistoryLabel(fulfillment),
      style = MaterialTheme.typography.bodyMedium,
      color = if (onClick != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (onClick != null) {
      Icon(
        painter = painterResource(R.drawable.ic_chevron_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/** 行った日（分からなければ「日付は分からない」）。 */
internal fun wishHistoryDate(fulfillment: WishHistoryEntry, today: LocalDate = LocalDate.now()): String = fulfillment.fulfilledAt?.let { DateFormatters.shortDate(it, today) } ?: "日付は分からない"

/** どの経路で行ったか（名前の無い経路は開始の時刻）。記録なしで行った回は「記録なしで行った」。 */
internal fun wishHistoryLabel(fulfillment: WishHistoryEntry): String {
  if (fulfillment.source == WishFulfillmentSource.UNRECORDED) return "記録なしで行った"
  // 立ち寄りで終わった回の経路が見つからないのは、立ち寄りを消した直後（見直しで行きたいに戻る前）だけ。
  if (fulfillment.trackId == null) return "経路は消えた"
  val name = fulfillment.trackName?.trim()?.takeIf { it.isNotEmpty() }
  return name ?: fulfillment.trackStartTime?.let { "${DateFormatters.shortTime(it)}〜の経路" } ?: "経路"
}
