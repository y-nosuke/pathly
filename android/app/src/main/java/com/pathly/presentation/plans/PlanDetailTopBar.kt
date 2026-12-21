package com.pathly.presentation.plans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanStatusRules
import com.pathly.domain.query.PlanView
import com.pathly.presentation.common.MapBackTitle
import com.pathly.presentation.common.MapNoticeBanner
import com.pathly.presentation.common.MapOverflowMenuButton
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.MapTopBar
import com.pathly.presentation.common.MapTopBarInset
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlySpacing

/** 計画の詳細の上のバーの操作（⋮ のメニューと帯のボタン）。ダイアログを開くものは画面の状態で開く。 */
internal data class PlanTopBarActions(
  val onBack: () -> Unit,
  val onSelectDay: (Int?) -> Unit,
  val onToggleTracks: () -> Unit,
  /** 手で完了・中止にする（保存を待たず、すぐ入る）。 */
  val onSetStatus: (PlanStatus) -> Unit,
  val onUndoStatus: () -> Unit,
  val onOpenHistory: () -> Unit,
  val onDelete: () -> Unit,
)

/**
 * 計画の詳細の上のバー: 戻る・題名、レイヤー、⋮ のメニュー、帯（下書き・地図で選ぶ・日付が過ぎた・完了の条件）、日のチップ、地域のチップ。
 * 帯が増えた分の地図の上の余白は [planTopInset] で合わせる。
 */
@Composable
internal fun PlanDetailTopBar(
  screen: PlanDetailScreenState,
  edit: PlanEditState,
  /** 選んでいる日（null は「すべて」）。 */
  day: Int?,
  /** 保存済みの計画の今の状態（一度も保存していなければ null）。 */
  savedPlan: PlanView?,
  overdue: Boolean,
  completionBanner: String?,
  registeredPlaces: MapRegisteredPlaces,
  linkedTrackCount: Int,
  showActualTracks: Boolean,
  /** 中止を取り消すと日付が重なるほかの計画（メニューを開いたときに見る）。 */
  cancelUndoOverlap: () -> PlanView?,
  actions: PlanTopBarActions,
  regionChips: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  val detail = edit.detail
  val plan = detail.plan
  val draftUpdatedAt = edit.draftUpdatedAt
  MapTopBar(
    modifier = modifier,
    leading = {
      MapBackTitle(
        title = plan.title,
        onBack = actions.onBack,
        onTitleClick = { screen.dialog = PlanDialog.Title },
        titleClickLabel = "名前を編集",
        modifier = Modifier.weight(1f),
      )
    },
    actions = {
      PlanLayersButton(
        registeredPlaces = registeredPlaces,
        linkedTrackCount = linkedTrackCount,
        showTracks = showActualTracks,
        onToggleTracks = actions.onToggleTracks,
      )
      // 名前は見出しのタップが入口（メモはシートの要約の下）なので ⋮ に重ねない。並びは 直す・切り替える → 見る → 区切り線 → 捨てる・削除
      // （→ docs/designs/ui-direction.md の「⋮ に入れるもの」）。
      MapOverflowMenuButton { close ->
        DropdownMenuItem(text = { Text("日付と日数") }, onClick = {
          close()
          screen.dialog = PlanDialog.Dates
        }, modifier = Modifier.testTag("planMenuDates"))
        // 結び付けも「保存」で入るので、一度も保存していない計画でも選べる（保存で計画と一緒に入る）。
        DropdownMenuItem(text = { Text("経路を結び付ける") }, onClick = {
          close()
          screen.dialog = PlanDialog.Tracks
        }, modifier = Modifier.testTag("planMenuLinkTracks"))
        // 完了・中止は保存を待たずにすぐ入る（確認もスナックバーも出さない）。完了・中止は取り消せる。
        savedPlan?.let { saved ->
          PlanStatusMenuItems(plan = saved, cancelUndoOverlap = cancelUndoOverlap(), onSetStatus = actions.onSetStatus, onUndo = actions.onUndoStatus, close = close)
        }
        // 一度も保存していない計画には版が無いので出さない。
        if (!edit.isNew) {
          DropdownMenuItem(text = { Text("変更の履歴") }, onClick = {
            close()
            actions.onOpenHistory()
          }, modifier = Modifier.testTag("planMenuHistory"))
        }
        if (edit.draftId != null || !edit.isNew) HorizontalDivider()
        if (edit.draftId != null) {
          DropdownMenuItem(text = { Text("下書きを捨てる") }, onClick = {
            close()
            screen.dialog = PlanDialog.DiscardDraft
          }, modifier = Modifier.testTag("planMenuDiscardDraft"))
        }
        if (!edit.isNew) {
          DropdownMenuItem(
            text = { Text("この計画を削除", color = MaterialTheme.colorScheme.error) },
            onClick = {
              close()
              actions.onDelete()
            },
            modifier = Modifier.testTag("planMenuDelete"),
          )
        }
      }
    },
    status = {
      if (draftUpdatedAt != null) {
        MapNoticeBanner(
          text = "下書きを編集中（${draftStamp(draftUpdatedAt)} に残した）",
          icon = R.drawable.ic_edit,
          onClick = { screen.dialog = PlanDialog.DiscardDraft },
        )
      }
      if (screen.showPickBanner) {
        MapNoticeBanner(text = "地図をタップして足す場所を選ぶ", icon = R.drawable.ic_add, onClick = null)
      }
      if (overdue) {
        MapNoticeBanner(
          text = "日付が過ぎました",
          icon = R.drawable.ic_event_note,
          onClick = null,
          modifier = Modifier.testTag("planOverdueBanner"),
          actions = {
            TextButton(onClick = { actions.onSetStatus(PlanStatus.DONE) }, modifier = Modifier.testTag("planOverdueDone")) { Text("完了にする") }
            TextButton(onClick = { actions.onSetStatus(PlanStatus.CANCELLED) }, modifier = Modifier.testTag("planOverdueCancel")) { Text("中止にする") }
          },
        )
      }
      completionBanner?.let { reason ->
        MapNoticeBanner(
          text = "$reason。\n完了にしますか？",
          icon = R.drawable.ic_check_circle,
          onClick = null,
          modifier = Modifier.testTag("planCompletionBanner"),
          maxLines = 2,
          actions = {
            TextButton(onClick = { actions.onSetStatus(PlanStatus.DONE) }, modifier = Modifier.testTag("planCompletionBannerDone")) { Text("完了にする") }
          },
        )
      }
      if (!plan.isDayTrip) DayChips(plan = detail, selectedDay = day, onSelect = actions.onSelectDay)
      regionChips()
    },
  )
}

/** 日のチップの行・帯の分だけ、地図の上の余白を足す（マーカーが隠れないように）。 */
internal fun planTopInset(plan: PlanView, hasDraft: Boolean, showPickBanner: Boolean, overdue: Boolean): Dp = MapTopBarInset +
  (if (plan.isDayTrip) 0.dp else DayChipRowHeight) +
  (if (hasDraft) DraftBannerHeight else 0.dp) +
  (if (showPickBanner) DraftBannerHeight else 0.dp) +
  (if (overdue) DraftBannerHeight else 0.dp)

/** 日のチップ（すべて／N日目）。横にスクロールし、選んだチップが見える所まで寄せる。点はその日の色。 */
@Composable
internal fun DayChips(plan: PlanDetail, selectedDay: Int?, onSelect: (Int?) -> Unit) {
  val listState = rememberLazyListState()
  LaunchedEffect(selectedDay) {
    listState.animateScrollToItem(((selectedDay ?: 0) - 1).coerceAtLeast(0))
  }
  val chips = listOf<Int?>(null) + (1..plan.plan.dayCount).toList()
  LazyRow(
    state = listState,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("planDayChips"),
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
  ) {
    itemsIndexed(chips) { _, chipDay ->
      val selected = chipDay == selectedDay
      FilterChip(
        selected = selected,
        onClick = { onSelect(chipDay) },
        label = {
          Text(
            text = chipDay?.let { dayLabel(plan.plan, it) } ?: "すべて",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        leadingIcon = chipDay?.let { d -> { DayDot(planDayColor(d)) } },
        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = FilterChipDefaults.filterChipElevation(elevation = PathlyElevation.floating),
        modifier = Modifier.testTag("planDayChip:${chipDay ?: 0}"),
      )
    }
  }
}

@Composable
internal fun DayDot(color: Color) {
  Box(
    modifier = Modifier
      .size(10.dp)
      .clip(CircleShape)
      .background(color),
  )
}

/** 日のチップの行が上の区画で占める高さ（チップと間）。 */
internal val DayChipRowHeight = 40.dp

/** 下書きの帯が上の区画で占める高さ。 */
internal val DraftBannerHeight = 48.dp

/**
 * ⋮ の「完了にする」「中止にする」（準備中・旅行中のとき）と「完了を取り消す」「中止を取り消す」（手で付けたときだけ）。
 * 中止を取り消すとほかの計画と日付が重なるときは、重なりを添えて押せなくする（日付を直してから取り消す）。
 */
@Composable
private fun PlanStatusMenuItems(plan: PlanView, cancelUndoOverlap: PlanView?, onSetStatus: (PlanStatus) -> Unit, onUndo: () -> Unit, close: () -> Unit) {
  if (PlanStatusRules.canFinishManually(plan)) {
    DropdownMenuItem(text = { Text("完了にする") }, onClick = {
      close()
      onSetStatus(PlanStatus.DONE)
    }, modifier = Modifier.testTag("planMenuDone"))
    DropdownMenuItem(text = { Text("中止にする") }, onClick = {
      close()
      onSetStatus(PlanStatus.CANCELLED)
    }, modifier = Modifier.testTag("planMenuCancel"))
  }
  if (PlanStatusRules.canUndoManually(plan)) {
    val label = if (plan.status == PlanStatus.CANCELLED) "中止を取り消す" else "完了を取り消す"
    val blockedBy = cancelUndoOverlap?.takeIf { plan.status == PlanStatus.CANCELLED }
    DropdownMenuItem(
      text = {
        Column {
          Text(label)
          if (blockedBy != null) {
            Text(
              text = "${overlapRange(plan)} は『${blockedBy.title}』と重なります",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      },
      onClick = {
        close()
        onUndo()
      },
      enabled = blockedBy == null,
      modifier = Modifier.testTag("planMenuUndoStatus"),
    )
  }
}

/** 重なりの文言の日付（「11/30〜12/1」）。 */
private fun overlapRange(plan: PlanView): String {
  val format = java.time.format.DateTimeFormatter.ofPattern("M/d")
  val start = plan.startDate ?: return ""
  return "${format.format(start)}〜${format.format(plan.endDate!!)}"
}

/** 下書きを残した日時（「11/27 0:23」）。 */
private fun draftStamp(date: java.util.Date): String = java.time.format.DateTimeFormatter.ofPattern("M/d H:mm")
  .format(date.toInstant().atZone(java.time.ZoneId.systemDefault()))
