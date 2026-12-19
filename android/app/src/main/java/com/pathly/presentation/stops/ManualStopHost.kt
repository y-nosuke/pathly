package com.pathly.presentation.stops

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.presentation.common.CloseInfoWindowWithSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.NearbyConfirmPurpose
import com.pathly.presentation.common.NearbyPlaceConfirmDialog
import com.pathly.presentation.common.NearbyStopPrompt
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.places.PlaceEditUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 立ち寄りを手で足す・付け直す UI が使う操作と状態。実体は [ManualStopActions]（各画面の ViewModel が持つ）。
 *
 * 画面のテストは [None] から必要なものだけを差し替える（`object : ManualStopUi by ManualStopUi.None { ... }`）。
 */
interface ManualStopUi {
  /** 手動の立ち寄り追加で近くに既存の場所が見つかったときの確認待ち。 */
  val nearbyStopPrompt: StateFlow<NearbyStopPrompt?>

  /**
   * 手動で立ち寄りを追加する。近くに既存の場所があれば追加せず確認待ちにする。
   * [pointedOnMap] は地図の空き地点を指したとき（別の場所として足す → AddManualStopUseCase.addWithNearbyCheck）。
   */
  fun addManualStopWithNearbyCheck(
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
    googlePlaceId: String?,
    googleName: String? = null,
    pointedOnMap: Boolean = false,
  )

  fun confirmNearbyStopLink()
  fun confirmNearbyStopNew()
  fun dismissNearbyStopPrompt()

  /** 既存の場所にこの訪問を紐付ける（新規の場所を作らない）。 */
  fun addManualStopForPlace(placeId: Uuid, arrivalTime: Date, departureTime: Date)

  /** 誤検知の訂正: この訪問だけを、場所を選ぶシートで選んだ場所へ付け替える。 */
  fun reassignStop(stopId: Uuid, choice: StopPlaceChoice)

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中にする（すでに立ち寄り中なら場所だけ選び直す → ManualStopActions.startStopHere）。
   * [place] はシートで選んだ 1 つ（登録済みの場所・施設・新しい場所）。
   */
  fun startStopHere(anchorLatitude: Double, anchorLongitude: Double, arrivalTime: Date, place: StopPlaceChoice)

  // ---- 場所を選ぶシート（[StopPlacePickerSheet]）に並べる登録済みの場所。距離は [origin]（立ち寄りの地点）から。 ----

  /** 開いたとき: 30m 以内（寄せる順。「今ここ」は先頭を既定で選んでおく）。 */
  suspend fun nearbyStopPlaces(origin: Coordinate): List<NearbyPlace>

  /** 「このエリアで探す」: 地図に映っている範囲 [area] の、中心 [center] に近いもの。 */
  suspend fun stopPlacesInArea(area: GeoBounds, center: Coordinate, origin: Coordinate): List<NearbyPlace>

  /** 地図の施設・検索で選んだ施設 [googlePlaceId] を紐付けている場所。 */
  suspend fun stopPlaceHolding(googlePlaceId: String, origin: Coordinate): NearbyPlace?

  /** 地図の空き地点 [point] の近くの、地図に見えていない場所（近接確認）。 */
  suspend fun hiddenPlaceNear(point: Coordinate): RegisteredPlace?

  /** 何もしない（画面のテストの既定）。 */
  object None : ManualStopUi {
    override val nearbyStopPrompt: StateFlow<NearbyStopPrompt?> = MutableStateFlow(null)

    override fun addManualStopWithNearbyCheck(
      latitude: Double,
      longitude: Double,
      arrivalTime: Date,
      departureTime: Date,
      name: String?,
      googlePlaceId: String?,
      googleName: String?,
      pointedOnMap: Boolean,
    ) = Unit

    override fun confirmNearbyStopLink() = Unit
    override fun confirmNearbyStopNew() = Unit
    override fun dismissNearbyStopPrompt() = Unit
    override fun addManualStopForPlace(placeId: Uuid, arrivalTime: Date, departureTime: Date) = Unit
    override fun reassignStop(stopId: Uuid, choice: StopPlaceChoice) = Unit
    override fun startStopHere(anchorLatitude: Double, anchorLongitude: Double, arrivalTime: Date, place: StopPlaceChoice) = Unit
    override suspend fun nearbyStopPlaces(origin: Coordinate): List<NearbyPlace> = emptyList()
    override suspend fun stopPlacesInArea(area: GeoBounds, center: Coordinate, origin: Coordinate): List<NearbyPlace> = emptyList()
    override suspend fun stopPlaceHolding(googlePlaceId: String, origin: Coordinate): NearbyPlace? = null
    override suspend fun hiddenPlaceNear(point: Coordinate): RegisteredPlace? = null
  }
}

/**
 * 立ち寄りを手で足す・場所を選ぶ UI のつなぎ込み。記録画面・経路詳細で使う。
 *
 * - [target] があれば、その起点のシートを出す。シートは**この関数を置いた位置**に重なるので、画面の Box の中で、
 *   重ね順を保ちたい位置に置く。
 *   - 「今ここ」・場所の選び直し（[picksPlace]）: 場所を選ぶシート（[StopPlacePickerSheet]）。地図のタップは画面が [picker] に渡す。
 *   - それ以外（地図で指して足す）: 到着・出発を決めるシート（[ManualStopSheet]）。
 *   確定したら足して（付け替えて）[onAdded] を呼ぶ。
 * - 近くに既存の場所があるときの確認ダイアログを出す（地図で指して足す）。
 *
 * 施設の候補・名前での検索は [placeEdit] から引く（場所の登録と同じ）。
 *
 * @param picker 場所を選ぶシートの状態（[picksPlace] な起点の間だけ画面が持つ）。
 * @param points 到着・出発を選ぶ軌跡の点。
 * @param onRangeChange 選んでいる滞在区間（点のインデックス）。地図のハイライトに使う。
 * @param sheetState 地図の下パディングをシートに合わせたい画面は、自分で作った state を渡す。
 * @param liveStop いまの立ち寄り中（あれば）。「今ここを立ち寄り」は、これの場所の選び直しになる。
 */
@Composable
internal fun ManualStopHost(
  manualStop: ManualStopUi,
  placeEdit: PlaceEditUi,
  target: ManualStopTarget?,
  picker: StopPlacePickerState?,
  points: List<GpsPoint>,
  onAdded: () -> Unit,
  onCancel: () -> Unit,
  onRangeChange: (start: Int, end: Int) -> Unit,
  modifier: Modifier = Modifier,
  infoWindow: MapInfoWindowState? = null,
  sheetState: FloatingSheetState? = null,
  liveStop: StopView? = null,
  // 場所を選ぶシートの「このエリアで探す」（地図に映っている範囲で引き直す。カメラは画面が持つ）。
  onSearchPickerArea: () -> Unit = {},
) {
  target?.let { t ->
    infoWindow?.let { CloseInfoWindowWithSheet(it) }
    val sheet = sheetState ?: rememberFloatingSheetState(peekFraction = 0.5f)
    val origin = t.origin
    if (origin.picksPlace && picker != null) {
      StopPlacePickerSheet(
        state = picker,
        purpose = when {
          origin is ManualStopOrigin.ReassignStop -> StopPlacePickPurpose.ReassignStop
          liveStop != null -> StopPlacePickPurpose.ReassignLive(liveStop.arrivalTime)
          else -> StopPlacePickPurpose.StartHere
        },
        current = (origin as? ManualStopOrigin.ReassignStop)?.current ?: liveStop?.place?.toNearbyPlace(),
        manualStop = manualStop,
        onFetchFacilities = placeEdit::nearbyPois,
        onSearchPredictions = placeEdit::predictPlaces,
        onFetchPrediction = placeEdit::fetchPlaceResult,
        onConfirm = { choice, openedAt ->
          if (origin is ManualStopOrigin.ReassignStop) {
            manualStop.reassignStop(origin.stopId, choice)
          } else {
            // 「今ここを立ち寄り」は、終わった立ち寄りを足すのではなく、その場で立ち寄り中にする（立ち寄り中なら場所だけ選び直す）。
            manualStop.startStopHere(t.latitude, t.longitude, openedAt, choice)
          }
          onAdded()
        },
        onCancel = onCancel,
        onSearchArea = onSearchPickerArea,
        modifier = modifier,
        sheetState = sheet,
      )
      return@let
    }
    ManualStopSheet(
      origin = origin,
      latitude = t.latitude,
      longitude = t.longitude,
      points = points,
      onFetchCandidates = placeEdit::nearbyPois,
      onSearchPredictions = placeEdit::predictPlaces,
      onFetchPrediction = placeEdit::fetchPlaceResult,
      onConfirm = { input ->
        if (origin is ManualStopOrigin.ExistingPlace) {
          manualStop.addManualStopForPlace(origin.placeId, input.arrivalTime, input.departureTime)
        } else {
          manualStop.addManualStopWithNearbyCheck(
            input.latitude,
            input.longitude,
            input.arrivalTime,
            input.departureTime,
            input.name,
            input.googlePlaceId,
            input.googleName,
            pointedOnMap = origin is ManualStopOrigin.MapPoint,
          )
        }
        onAdded()
      },
      onCancel = onCancel,
      onRangeChange = onRangeChange,
      modifier = modifier,
      sheetState = sheet,
    )
  }

  // 近接確認: 近くに既存があれば紐付け／新規を選ぶ。
  val nearbyStopPrompt by manualStop.nearbyStopPrompt.collectAsStateWithLifecycle()
  nearbyStopPrompt?.let { prompt ->
    NearbyPlaceConfirmDialog(
      place = prompt.nearby,
      purpose = NearbyConfirmPurpose.ADD_STOP,
      onLink = manualStop::confirmNearbyStopLink,
      onCreateNew = manualStop::confirmNearbyStopNew,
      onDismiss = manualStop::dismissNearbyStopPrompt,
    )
  }
}

/** シートの「いまの場所」の行にする（距離は 0）。 */
internal fun PlaceView.toNearbyPlace() = NearbyPlace(
  placeId = id,
  name = name ?: googleName,
  latitude = latitude,
  longitude = longitude,
  distanceMeters = 0.0,
  googlePlaceId = googlePlaceId,
)

/** 確定した立ち寄り [this] の「場所を選び直す」を開く対象（場所を選ぶシート）。 */
internal fun StopView.reassignTarget() = ManualStopTarget(place.latitude, place.longitude, ManualStopOrigin.ReassignStop(id, place.toNearbyPlace()))
