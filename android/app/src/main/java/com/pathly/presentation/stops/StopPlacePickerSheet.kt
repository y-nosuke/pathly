package com.pathly.presentation.stops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.NearbyConfirmPurpose
import com.pathly.presentation.common.NearbyPlaceConfirmDialog
import com.pathly.presentation.common.PlaceNameSearchField
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetFormLayout
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.formatKm
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** 場所を選ぶシートを何のために開いたか。見出し・説明・確定のボタンが変わる。 */
sealed interface StopPlacePickPurpose {
  /** 「今ここを立ち寄り」で立ち寄り中を始める。 */
  data object StartHere : StopPlacePickPurpose

  /** 立ち寄り中の場所を選び直す（到着 [arrival] はそのまま）。 */
  data class ReassignLive(val arrival: Date) : StopPlacePickPurpose

  /** 確定した立ち寄りの場所を選び直す（この訪問だけ）。 */
  data object ReassignStop : StopPlacePickPurpose
}

/**
 * 立ち寄りの場所を選ぶシート（→ docs/specs/stops.md の「場所を選ぶシート」）。「今ここを立ち寄り」・立ち寄り中の「場所を選び直す」・
 * 確定した立ち寄りの「場所を選び直す」で共用する。地図を見ながら選べるよう [FloatingSheet]（非モーダル）で出し、地図のタップ・
 * 「このエリアで探す」は画面が [state] に渡す（[StopPlacePickerState.pickOnMap]・[StopPlacePickerState.searchArea]）。
 *
 * 選べるのは「登録済みの場所・施設・新しい場所」のどれか 1 つ。開くと [current]（いまの場所）か、30m 以内のいちばん先に登録した場所を選んでおく。
 *
 * @param current いまの場所（選び直し）。先頭に「いまの場所」として出し、既定で選ぶ。
 * @param onConfirm 確定（選んだ場所）。今ここなら [StopPlacePickPurpose.StartHere] の到着はシートを開いた時刻（[onConfirm] の 2 つ目）。
 */
@Composable
internal fun StopPlacePickerSheet(
  state: StopPlacePickerState,
  purpose: StopPlacePickPurpose,
  current: NearbyPlace?,
  manualStop: ManualStopUi,
  onFetchFacilities: suspend (Double, Double) -> List<PlaceSearchResult>,
  onConfirm: (choice: StopPlaceChoice, openedAt: Date) -> Unit,
  onCancel: () -> Unit,
  onSearchArea: () -> Unit,
  sheetState: FloatingSheetState,
  modifier: Modifier = Modifier,
  onSearchPredictions: (suspend (String) -> List<PlacePrediction>)? = null,
  onFetchPrediction: (suspend (String) -> PlaceSearchResult?)? = null,
) {
  val openedAt = remember(state) { Date() }
  StopPlacePickerLoads(state, current, manualStop, onFetchFacilities)

  val confirmLabel = when (purpose) {
    StopPlacePickPurpose.StartHere -> "立ち寄り中にする"
    is StopPlacePickPurpose.ReassignLive -> "この場所にする"
    StopPlacePickPurpose.ReassignStop -> "この場所に直す"
  }
  val actions: @Composable () -> Unit = {
    TextButton(onClick = onCancel) { Text("やめる") }
    // 近くの場所を引き終えるまでは確定できない（既定が決まる前に押して、黙って新しい場所にしないため）。
    Button(enabled = state.placesLoaded, onClick = { onConfirm(state.toStopPlaceChoice(), openedAt) }) { Text(confirmLabel) }
  }

  FloatingSheet(
    state = sheetState,
    modifier = modifier,
    restoreLabel = MANUAL_STOP_RESTORE_LABEL,
    // 畳んで地図を広く使ったまま、地図のタップで選んでそのまま確定できるよう、選んでいる場所と確定のボタンだけの帯にする。
    folded = { StopPlacePickerFoldedBar(state, onRestore = { sheetState.settleTo(SheetDetent.PEEK) }, actions = actions) },
  ) {
    SheetHeader(title = if (purpose == StopPlacePickPurpose.StartHere) ADD_HERE_NAME else "場所を選び直す")
    SheetFormLayout(actions = { actions() }) {
      Column(verticalArrangement = Arrangement.spacedBy(PathlySpacing.md)) {
        // 何が起きるかは、選ぶ前に読めるよう先頭に置く（選択肢と名前欄が並ぶので、下だとハーフで見えない）。
        Text(
          text = when (purpose) {
            StopPlacePickPurpose.StartHere -> "今から立ち寄り中にします。離れると立ち寄りとして残ります。"
            is StopPlacePickPurpose.ReassignLive -> "いまの立ち寄り中の場所を選び直します（到着 ${DateFormatters.shortTime(purpose.arrival)} のまま）。"
            StopPlacePickPurpose.ReassignStop -> "この訪問だけを、正しい場所に付け替えます（他の経路・訪問は変わりません）。"
          } + "地図の施設・場所をタップしても選べます。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StopPlaceChoices(state, onSearchArea)
        if (onSearchPredictions != null && onFetchPrediction != null) {
          PlaceNameSearchField(
            onSearchPredictions = onSearchPredictions,
            onFetchPrediction = onFetchPrediction,
            // 検索で選んだ施設は候補の先頭に足して選んだ状態にする（そのまま確定できる）。
            onPicked = { state.chooseFacility(it.toFacilityOption()) },
            heading = "地図に出ていない場所は名前で検索",
          )
        }
      }
    }
  }

  // 地図の空き地点の近くに、地図に見えていない場所があったとき（「地図で指して足す」の近接確認と同じ）。
  state.nearbyPrompt?.let { hidden ->
    NearbyPlaceConfirmDialog(
      place = hidden,
      purpose = NearbyConfirmPurpose.PICK_STOP_PLACE,
      onLink = state::linkNearby,
      onCreateNew = state::keepNew,
      onDismiss = state::keepNew,
    )
  }
}

/** シートが引くもの: 開いたときの近くの場所・施設、地図の施設の持ち主、空き地点の近くの隠れた場所、このエリアで探す。 */
@Composable
private fun StopPlacePickerLoads(
  state: StopPlacePickerState,
  current: NearbyPlace?,
  manualStop: ManualStopUi,
  onFetchFacilities: suspend (Double, Double) -> List<PlaceSearchResult>,
) {
  LaunchedEffect(state) {
    state.open(current)
    // 近くの登録済みの場所（端末の DB）と施設の候補（ネット）は別々に引き、待ち合わせない。
    launch { state.onNearbyPlacesLoaded(manualStop.nearbyStopPlaces(state.origin)) }
    launch { state.onFacilitiesLoaded(fetchFacilitiesOrEmpty(onFetchFacilities, state.origin)) }
  }
  val lookup = state.facilityLookup
  LaunchedEffect(state, lookup) {
    lookup ?: return@LaunchedEffect
    state.onFacilityHolder(lookup, manualStop.stopPlaceHolding(lookup, state.origin))
  }
  val point = state.pointCheck
  LaunchedEffect(state, point) {
    point ?: return@LaunchedEffect
    state.onPointChecked(point, manualStop.hiddenPlaceNear(point))
  }
  val area = state.areaRequest
  LaunchedEffect(state, area) {
    area ?: return@LaunchedEffect
    val places = manualStop.stopPlacesInArea(area.area, area.center, state.origin)
    val facilities = fetchFacilitiesOrEmpty(onFetchFacilities, area.center)
    state.onAreaLoaded(area, places, facilities)
  }
}

/**
 * 畳んだときの帯: 選んでいる場所・シートを戻す・確定（→ docs/specs/stops.md の「場所を選ぶシート」）。
 * 地図を広く使ったまま、地図のタップで選び直して、そのまま確定できる。
 */
@Composable
private fun StopPlacePickerFoldedBar(state: StopPlacePickerState, onRestore: () -> Unit, actions: @Composable () -> Unit) {
  Surface(
    modifier = Modifier.fillMaxWidth().testTag(STOP_PLACE_FOLDED_BAR_TAG),
    shape = PathlyShapes.sheetTop,
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = PathlyElevation.sheet,
  ) {
    Column(
      modifier = Modifier
        .navigationBarsPadding()
        .padding(horizontal = PathlySpacing.lg, vertical = PathlySpacing.sm),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text("選んでいる場所", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(state.choiceLabel(), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onRestore) { Text(STOP_PLACE_RESTORE_LABEL) }
      }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
    }
  }
}

/** 選んでいる場所の名前（畳んだときの帯）。何も選んでいなければ新しい場所（確定するとそうなる → [StopPlacePickerState.toStopPlaceChoice]）。 */
private fun StopPlacePickerState.choiceLabel(): String = when (val c = choice) {
  is PlaceChoice.Existing -> c.place.name ?: "名前の無い場所"
  is PlaceChoice.Facility -> c.option.facility.name ?: "（名称不明）"
  PlaceChoice.New, null -> newPlaceName.trim().ifEmpty { "新しい場所" } + if (newPlaceAt != null) "（地図で指した地点）" else ""
}

internal const val STOP_PLACE_FOLDED_BAR_TAG = "stopPlaceFoldedBar"
internal const val STOP_PLACE_RESTORE_LABEL = "▲ 一覧を出す"

/** 施設の候補（ネット）。引けなければ空にする（読み込み中のまま止まらないように。新しい場所・登録済みの場所は選べる）。 */
private suspend fun fetchFacilitiesOrEmpty(
  onFetchFacilities: suspend (Double, Double) -> List<PlaceSearchResult>,
  at: Coordinate,
): List<PlaceSearchResult> = try {
  onFetchFacilities(at.latitude, at.longitude)
} catch (e: CancellationException) {
  throw e
} catch (_: Exception) {
  emptyList()
}

/**
 * 場所を選ぶ: 登録済みの場所（先頭）・施設の候補・新しい場所（名前は任意）から 1 つ。
 * 名前欄は新しい場所の行だけにあり、フォーカスした時点で新しい場所が選ばれる（施設・登録済みの場所に名前を足して黙って捨てられる道を作らない）。
 */
@Composable
private fun StopPlaceChoices(state: StopPlacePickerState, onSearchArea: () -> Unit) {
  val choice = state.choice
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text("場所", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
    // 地図を動かして、映っている範囲で候補を引き直す（説明と一覧のそばに置く。地図の上には出さない）。
    SearchThisAreaButton(onClick = onSearchArea, enabled = state.areaRequest == null)
  }
  Column(modifier = Modifier.selectableGroup()) {
    state.places.forEach { place ->
      ChoiceRow(
        selected = (choice as? PlaceChoice.Existing)?.place?.placeId == place.placeId,
        title = place.name ?: "名前の無い場所",
        subtitle = if (place.placeId == state.current?.placeId) "いまの場所" else "登録済み・${formatDistance(place.distanceMeters)}",
        onClick = { state.choose(PlaceChoice.Existing(place)) },
      )
    }
    if (state.places.isNotEmpty()) {
      Text(
        "近くの施設",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = PathlySpacing.sm),
      )
    }
    when (val facilities = state.facilities) {
      null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = PathlySpacing.xs)) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(PathlySpacing.sm))
        Text("近くの候補を検索中…", style = MaterialTheme.typography.bodySmall)
      }

      else -> {
        if (facilities.isEmpty()) {
          Text(
            text = "近くの施設は見つかりませんでした。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        facilities.forEach { poi ->
          ChoiceRow(
            selected = (choice as? PlaceChoice.Facility)?.option?.facility == poi.facility,
            title = poi.facility.name ?: "（名称不明）",
            subtitle = poi.category?.label,
            onClick = { state.chooseFacility(poi) },
          )
        }
      }
    }
    ChoiceRow(
      selected = choice == PlaceChoice.New,
      title = "新しい場所",
      subtitle = if (state.newPlaceAt != null) "地図で指した地点" else null,
      onClick = state::chooseNew,
    )
    OutlinedTextField(
      value = state.newPlaceName,
      onValueChange = { state.newPlaceName = it },
      label = { Text("新しい場所の名前（任意）") },
      singleLine = true,
      // 字下げは行の名前の始まり（ラジオの幅＋間）にそろえ、新しい場所の行の名前欄だと分かるようにする。
      // 名前を付けようとした時点で新しい場所を作るつもりだと分かるので、打つ前のフォーカスで選ぶ。
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = CHOICE_RADIO_SIZE + PathlySpacing.xs)
        .onFocusChanged { if (it.isFocused) state.chooseNew() },
    )
  }
}

/** 登録済みの場所までの距離（1km 未満は m、それより遠いと km）。 */
private fun formatDistance(meters: Double): String = if (meters < 1000) "${meters.roundToInt()}m" else formatKm(meters).replace(" ", "")

/** 選ぶ行の押せる高さ（Material の最小のタッチ領域）。ラジオ自体は押さず行で選ぶので、行にこの高さを持たせる。 */
private val CHOICE_ROW_MIN_HEIGHT = 48.dp

/** ラジオの大きさ（`RadioButton` に onClick を渡さないときの大きさ）。名前欄の字下げに使う。 */
private val CHOICE_RADIO_SIZE = 20.dp

/** ラジオで 1 つ選ぶ行（名前と、その下に薄字の補足）。 */
@Composable
private fun ChoiceRow(selected: Boolean, title: String, subtitle: String?, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = CHOICE_ROW_MIN_HEIGHT)
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(vertical = PathlySpacing.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null)
    Column(modifier = Modifier.padding(start = PathlySpacing.xs)) {
      Text(title, style = MaterialTheme.typography.bodyMedium)
      subtitle?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}
