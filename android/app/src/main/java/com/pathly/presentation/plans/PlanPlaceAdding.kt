package com.pathly.presentation.plans

import com.pathly.domain.gateway.MapRegion
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanView
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.tracking.MapSearchMode
import com.pathly.presentation.tracking.RegionMarkerActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.uuid.Uuid

/**
 * 計画の詳細から場所を新しく登録して日に足す（地図のタップ・検索 → docs/specs/plans.md の「場所を足す」）と、地図の上の検索窓。
 * 登録の結果の場所（相乗り・近接確認での紐付けも）を、登録のシートで選んだ日の末尾に足す。
 *
 * 計画の中身は書き換えず、足すのは [addToDay]（ViewModel の 1 つの操作）を通す。
 */
internal class PlanPlaceAdding(
  private val scope: CoroutineScope,
  placeEditUseCase: PlaceEditUseCase,
  placeQueries: PlaceQueries,
  planQueries: PlanQueries,
  private val placeSearch: PlaceSearch,
  /** 場所の名前とアンカーの座標（DB の購読）。 */
  private val places: StateFlow<Map<Uuid, PlanPlace>>,
  /** 編集中の計画（読み込み中は null）。 */
  private val currentPlan: () -> PlanView?,
  /** [day] 日目の末尾に場所を足す（一つ戻すの 1 つ）。 */
  private val addToDay: (day: Int, place: PlanPlace) -> Unit,
  private val emit: (PlanDetailEvent) -> Unit,
) {
  // 新しく登録した場所を足す日（登録のボタンを押した順）。登録の結果が届いた順に先頭から使う。
  // 1 つの値にすると、続けて登録したときに後の日で上書きされ、先の場所が違う日に入る。
  private val registerDays = ArrayDeque<Int>()

  // 地図に見えている登録済みの場所（番号のマーカー・レイヤーで出した場所）。近接確認でこれらは確かめない。
  private var placeIdsShownOnMap: Set<Uuid> = emptySet()

  /** 場所の登録（近接確認・相乗り）。登録の一言は出さず、足したことを [onPlaceRegistered] で知らせる。 */
  val placeEdit = PlaceEditActions(
    scope = scope,
    placeEditUseCase = placeEditUseCase,
    placeQueries = placeQueries,
    planQueries = planQueries,
    placeSearch = placeSearch,
    shownOnMap = { { place -> place.placeId in placeIdsShownOnMap } },
    placeNameOf = { placeId -> places.value[placeId]?.name },
    onMessage = {},
    onError = {
      // 登録が失敗したら、待っている足す日を捨てる（後の登録が古い日に入らないように）。
      registerDays.clear()
      emit(PlanDetailEvent.Failed(it))
    },
    onRegistered = ::onPlaceRegistered,
    onRegisterCancelled = { registerDays.removeFirstOrNull() },
  )

  /** 検索窓で出した地域の目印（保存しない。計画の画面を閉じれば消える）。 */
  val regionMarkers = RegionMarkerActions()

  private val selectedMapSearchMode = MutableStateFlow(MapSearchMode.Place)

  /** 検索窓の「場所｜地域」で最後に選んだほう（この画面の間だけ）。 */
  val mapSearchMode: StateFlow<MapSearchMode> = selectedMapSearchMode.asStateFlow()

  fun setMapSearchMode(mode: MapSearchMode) {
    selectedMapSearchMode.value = mode
  }

  /** 地図に見えている登録済みの場所（近接確認で確かめない場所）を画面から受ける。 */
  fun setPlacesShownOnMap(placeIds: Set<Uuid>) {
    placeIdsShownOnMap = placeIds
  }

  /** 登録のシートで「登録して N日目に足す」を押した（登録が済んだら [day] に足す）。 */
  fun prepareRegister(day: Int) {
    registerDays.addLast(day)
  }

  /** 地図の上の検索窓を開いたとき: 検索のセッションを始める（候補〜確定を 1 セッションにまとめて課金を抑える）。 */
  fun startPlaceSearch() {
    placeSearch.startSession()
  }

  /** 検索窓: 施設の候補。開いたときに地図に映っていた範囲 [bias] の中を優先する。 */
  suspend fun predictPlacesNear(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearch.predict(query, bias)

  /** 検索窓: 地名の候補（地域だけに絞る）。 */
  suspend fun predictRegions(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearch.predict(query, bias, regionsOnly = true)

  /** 地域へ移動: 選んだ地名の範囲と中心。取れなければ null。 */
  suspend fun fetchRegion(placeId: String): MapRegion? = placeSearch.fetchRegion(placeId)

  /**
   * 登録した場所を計画に足す。場所の一覧（[places]）は DB の購読なので、登録した直後はまだ入っていないことがあり、
   * 入るのを待ってから足す。
   */
  private fun onPlaceRegistered(placeId: Uuid) {
    val day = registerDays.removeFirstOrNull() ?: return
    scope.launch {
      val place = withTimeoutOrNull(PLACE_WAIT_MILLIS) { places.first { placeId in it }[placeId] }
      val plan = currentPlan()
      if (place == null || plan == null) {
        emit(PlanDetailEvent.Failed("場所は登録しましたが、計画に足せませんでした"))
        return@launch
      }
      val target = day.coerceIn(1, plan.dayCount)
      // 行が増えたときにその日へ寄せるので、寄せる先を先に知らせる。
      emit(PlanDetailEvent.PlaceAdded(target))
      addToDay(target, place)
      val where = if (plan.isDayTrip) "計画" else "${target}日目"
      // 名前の無い地点は名前が座標になるので、名前は添えない（足した行はシートで見える）。
      emit(PlanDetailEvent.Message("${where}に足しました"))
    }
  }

  private companion object {
    /** 登録した場所が場所の一覧に入るのを待つ長さ。 */
    const val PLACE_WAIT_MILLIS = 5_000L
  }
}
