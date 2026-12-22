package com.pathly.presentation.plans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.pathly.domain.plan.PlanSlot
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.presentation.common.ConfirmDialog
import com.pathly.presentation.places.PlacePickerRoute
import com.pathly.presentation.places.PlacesViewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

/** 足す先の文言（「この計画に足す」「1日目 5/3に足す」）。 */
internal fun destinationLabel(detail: PlanDetail, day: Int): String = if (detail.plan.isDayTrip) "この計画に足す" else "${dayLabel(detail.plan, day)}に足す"

/**
 * 全画面で重ねる選び: 経路を結び付ける（押したら結び付ける・外す予定になり、「保存」で入る）と、
 * 登録済みの場所から選ぶ（場所タブの一覧・地図を選ぶモード）。
 */
@Composable
internal fun PlanDetailPickers(
  screen: PlanDetailScreenState,
  edit: PlanEditState,
  linkedTrackIds: Set<Uuid>,
  viewModel: PlanDetailViewModel,
  placesViewModel: PlacesViewModel,
) {
  when (val d = screen.dialog) {
    PlanDialog.Tracks -> PlanTrackPicker(
      tracks = viewModel.actuals.allTracks,
      linkedTrackIds = linkedTrackIds,
      trackPlans = viewModel.actuals.trackPlans,
      planId = edit.saved?.plan?.id ?: Uuid.NIL,
      onToggle = { track, linked -> viewModel.setTrackLinked(track.id, linked) },
      onClose = { screen.dialog = null },
    )

    is PlanDialog.Places -> PlacePickerRoute(
      viewModel = placesViewModel,
      destination = destinationLabel(edit.detail, d.day),
      onAdd = {
        screen.scrollToDay = d.day
        viewModel.addPlaces(d.day, it)
      },
      onClose = { screen.dialog = null },
    )

    else -> Unit
  }
}

/** 計画の詳細のダイアログ（名前・メモ・日付と日数・予定・戻るときに聞く・下書きを捨てる・地図の場所を足す・行の編集と日の移し替え）。 */
@Composable
internal fun PlanDetailDialogs(
  screen: PlanDetailScreenState,
  edit: PlanEditState,
  viewModel: PlanDetailViewModel,
) {
  val detail = edit.detail
  val plan = detail.plan
  val close = { screen.dialog = null }
  when (val d = screen.dialog) {
    null, is PlanDialog.Places, PlanDialog.Tracks -> Unit

    PlanDialog.Title -> PlanTitleDialog(plan = plan, onSave = viewModel::updateTitle, onDismiss = close)

    PlanDialog.Note -> PlanNoteDialog(plan = plan, onSave = viewModel::updateNote, onDismiss = close)

    PlanDialog.Dates -> PlanDatesDialog(
      plan = plan,
      slots = detail.items.map { PlanSlot(it.id, it.dayIndex, it.position) },
      onSave = viewModel::setDates,
      onDismiss = close,
      overlapOf = viewModel.status::overlappingPlan,
      outsideTracksOf = { start, days -> viewModel.tracksOutside(start, days).map { trackTitle(it, ZoneId.systemDefault(), LocalDate.now()) } },
    )

    is PlanDialog.NewMemo -> PlanItemDialog(
      item = null,
      onSave = { title, time, _, note ->
        screen.scrollToDay = d.day
        viewModel.addMemo(d.day, title.orEmpty(), time, note)
      },
      onDismiss = close,
    )

    PlanDialog.DiscardDraft -> ConfirmDialog(
      title = "下書きを捨てますか？",
      text = if (edit.isNew) "この計画はまだ保存していないので、計画ごと無くなります。" else "保存してある計画の中身に戻ります。",
      confirmLabel = "捨てる",
      onConfirm = {
        close()
        viewModel.discardDraft()
      },
      onDismiss = close,
      destructive = true,
    )

    is PlanDialog.AddFromMap -> ConfirmDialog(
      title = d.name,
      text = "この場所を${destinationLabel(detail, d.day)}。",
      confirmLabel = "足す",
      onConfirm = {
        close()
        screen.scrollToDay = d.day
        viewModel.addPlaces(d.day, listOf(d.placeId))
      },
      onDismiss = close,
      confirmTestTag = "planAddFromMap",
    )

    is PlanDialog.EditItem -> ItemOrClose(detail, d.itemId, onMissing = close) { item ->
      PlanItemDialog(
        item = item,
        onSave = { title, time, stay, note -> viewModel.updateItem(item.id, title, time, stay, note) },
        onDismiss = close,
      )
    }

    is PlanDialog.MoveDay -> ItemOrClose(detail, d.itemId, onMissing = close) { item ->
      PlanMoveDayDialog(
        plan = plan,
        current = item.dayIndex,
        onPick = { viewModel.moveItemToDay(item.id, it) },
        onDismiss = close,
      )
    }
  }
}

/** [itemId] の行があれば [content] を出し、無ければ（外した・消えた）ダイアログを閉じる。 */
@Composable
private fun ItemOrClose(detail: PlanDetail, itemId: Uuid, onMissing: () -> Unit, content: @Composable (PlanItemView) -> Unit) {
  val item = detail.items.firstOrNull { it.id == itemId }
  if (item == null) LaunchedEffect(itemId) { onMissing() } else content(item)
}
