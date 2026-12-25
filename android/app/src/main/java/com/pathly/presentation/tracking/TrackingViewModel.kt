package com.pathly.presentation.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.data.tracking.TrackingController
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.RecordingUseCase
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceCandidatesUseCase
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.presentation.common.failureMessage
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.stops.ManualStopActions
import com.pathly.presentation.stops.StopEditActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 記録画面の ViewModel。まとまりはホルダーに出してあり（docs/designs/architecture.md の「画面の中のまとまりはホルダーに分ける」）、
 * ここに残るのは記録中の経路の立ち寄りの購読・経路の名前・結果の一言とエラーと、ホルダーの組み立て。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TrackingViewModel @Inject constructor(
  trackingController: TrackingController,
  trackQueries: TrackQueries,
  private val placeQueries: PlaceQueries,
  private val planQueries: PlanQueries,
  private val stopQueries: StopQueries,
  private val recordingQueries: RecordingQueries,
  private val liveStopUseCase: LiveStopUseCase,
  private val stopPlaceCandidates: StopPlaceCandidatesUseCase,
  appSettings: AppSettings,
  private val placeEditUseCase: PlaceEditUseCase,
  private val resolvePlaceName: ResolvePlaceNameUseCase,
  private val addManualStopUseCase: AddManualStopUseCase,
  private val stopEditUseCase: StopEditUseCase,
  private val trackEditUseCase: TrackEditUseCase,
  recordingUseCase: RecordingUseCase,
  // 地図の上の検索窓と、「Googleで情報を取得」の名前検索フォールバック用（場所詳細と同じ編集機能を出すため）。
  private val placeSearch: PlaceSearch,
) : ViewModel() {

  private val _uiState = MutableStateFlow(TrackingState())
  val uiState: StateFlow<TrackingState> = _uiState.asStateFlow()

  /** 結果の一言は下のスナックバーに出す（ほかの画面と同じ）。 */
  private fun showMessage(message: String) {
    _uiState.update { it.copy(placeRegisteredMessage = message) }
  }

  private fun showError(message: String) {
    _uiState.update { it.copy(errorMessage = message) }
  }

  /** 記録の開始・停止・中断からの再開と、権限・位置情報・電池の最適化の確かめ直し。 */
  val recording = RecordingControl(
    scope = viewModelScope,
    trackingController = trackingController,
    trackQueries = trackQueries,
    recordingUseCase = recordingUseCase,
    setError = { message -> _uiState.update { it.copy(errorMessage = message) } },
  )

  /** 地図の「登録済みの場所」（記録画面の画面別トグル・絞り込み）。 */
  val mapPlaces = TrackingMapPlaces(viewModelScope, appSettings, placeQueries)

  /** 地図の上の検索窓（「場所｜地域」・候補・地域の範囲）。 */
  val mapSearch = TrackingMapSearchActions(placeSearch)

  /** 「地域へ移動」で出した地域の目印（複数・上限あり）。タブを行き来しても残る。 */
  val regionMarkers = RegionMarkerActions()

  // 近接確認で「見えている」とみなす場所。記録中の経路の立ち寄りの場所は番号のマーカーで見えている。
  private fun shownOnMap(): (RegisteredPlace) -> Boolean {
    val state = _uiState.value
    return mapPlaces.shownOnMap((state.stops.map { it.place.id } + listOfNotNull(state.currentStop?.place?.id)).toSet())
  }

  /** 場所の登録・編集・削除・まとめる（場所タブ・経路詳細と共有）。 */
  val placeEdit = PlaceEditActions(
    scope = viewModelScope,
    placeEditUseCase = placeEditUseCase,
    placeQueries = placeQueries,
    planQueries = planQueries,
    placeSearch = placeSearch,
    shownOnMap = { shownOnMap() },
    placeNameOf = mapPlaces::nameOf,
    onMessage = ::showMessage,
    onError = ::showError,
  )

  /** 記録中の経路に立ち寄りを手で足す・付け直す（経路詳細と共有）。 */
  val manualStop = ManualStopActions(
    scope = viewModelScope,
    addManualStopUseCase = addManualStopUseCase,
    stopEditUseCase = stopEditUseCase,
    liveStopUseCase = liveStopUseCase,
    stopPlaceCandidates = stopPlaceCandidates,
    trackId = { recording.state.value.currentTrackId },
    shownOnMap = ::shownOnMap,
    onMessage = ::showMessage,
    onError = ::showError,
  )

  /** 記録中の経路の立ち寄りを直す・場所を取得する・同じ施設の確認待ち（経路詳細と共有）。 */
  val stopEdit = StopEditActions(
    scope = viewModelScope,
    placeQueries = placeQueries,
    stopEditUseCase = stopEditUseCase,
    liveStopUseCase = liveStopUseCase,
    placeEditUseCase = placeEditUseCase,
    resolvePlaceName = resolvePlaceName,
    trackId = recording.state.map { it.currentTrackId },
    placeEdit = placeEdit,
    onError = ::showError,
  )

  init {
    observeCurrentStop()
    observeStops()
  }

  /** 記録中の経路の名前を付ける・直す（空なら未命名に戻す）。表示は記録中の経路の購読で変わる。 */
  fun renameTrack(name: String) {
    val trackId = recording.state.value.currentTrackId ?: return
    viewModelScope.launch {
      try {
        trackEditUseCase.rename(trackId, name)
      } catch (e: Exception) {
        showError(failureMessage("名前を変えられませんでした", e))
      }
    }
  }

  private fun observeCurrentStop() {
    viewModelScope.launch {
      // 記録中の経路の立ち寄り中だけを出す（中断したまま残った経路の立ち寄り中は、再開するまで出さない）。
      val recordingTrack = recording.state.map { state -> state.currentTrackId.takeIf { state.isTracking } }.distinctUntilChanged()
      combine(recordingQueries.observeCurrentStop(), recordingTrack) { stop, trackId -> stop?.takeIf { it.trackId == trackId } }
        .collect { stop -> _uiState.update { it.copy(currentStop = stop) } }
    }
  }

  /** 記録中トラックが変わるたびに、その経路の確定済み立ち寄りを購読して地図マーカーに反映する。 */
  private fun observeStops() {
    viewModelScope.launch {
      recording.state.map { it.currentTrackId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
          if (id == null) flowOf(emptyList()) else stopQueries.observeStopsOfTrack(id)
        }
        .collect { stops ->
          _uiState.update { it.copy(stops = stops) }
        }
    }
  }

  fun clearPlaceRegisteredMessage() {
    _uiState.update { it.copy(placeRegisteredMessage = null) }
  }

  fun clearError() {
    _uiState.update { it.copy(errorMessage = null) }
  }
}
