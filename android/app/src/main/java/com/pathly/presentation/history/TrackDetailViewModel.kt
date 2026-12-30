package com.pathly.presentation.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.data.tracking.TrackingController
import com.pathly.di.ComputeDispatcher
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.gateway.WeatherHistory
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPending
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.domain.settings.MapSurface
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.track.Photo
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.DetectMissingStopsUseCase
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.StopCandidate
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceCandidatesUseCase
import com.pathly.domain.usecase.StopPlaceTarget
import com.pathly.domain.usecase.TrackEdit
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.domain.usecase.overlaps
import com.pathly.domain.weather.StopWeatherStore
import com.pathly.presentation.common.NearbyRegisterPrompt
import com.pathly.presentation.common.NearbyStopPrompt
import com.pathly.presentation.common.failureMessage
import com.pathly.presentation.history.photos.PhotoItem
import com.pathly.presentation.places.PlaceDeleteUndo
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.stops.ManualStopActions
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.StopEditActions
import com.pathly.presentation.stops.isLive
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.util.Date
import javax.inject.Inject
import kotlin.uuid.Uuid

/**
 * 詳細画面の立ち寄り表示・編集と、補正後軌跡の表示。
 * 開いても自動検出はしない。検出は記録中（自動）と「再解析」（追加提案・非破壊）、
 * 命名は加えて「場所を取得」ボタンで行う。
 *
 * 経路への編集（名前・お気に入り・立ち寄りのメモ・期間・消す・まとめる・選び直す・足す）と、立ち寄りの行の場所の名前・行きたいは
 * 下書き（[draft]）に溜め、［保存］で 1 回の書き込みで入れる（→ adr/0081）。画面に出すのは下書きを当てた姿（[preview]）。
 * 場所を取得・同じ施設の確認・場所シートと、記録中の集約への操作（今ここ・立ち寄り中の行）はすぐ入る。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class TrackDetailViewModel @Inject constructor(
  private val placeQueries: PlaceQueries,
  private val planQueries: PlanQueries,
  private val stopQueries: StopQueries,
  private val recordingQueries: RecordingQueries,
  private val liveStopUseCase: LiveStopUseCase,
  private val stopPlaceCandidates: StopPlaceCandidatesUseCase,
  private val trackQueries: TrackQueries,
  private val appSettings: AppSettings,
  private val placeEditUseCase: PlaceEditUseCase,
  private val resolvePlaceName: ResolvePlaceNameUseCase,
  private val addManualStopUseCase: AddManualStopUseCase,
  private val stopEditUseCase: StopEditUseCase,
  private val trackEditUseCase: TrackEditUseCase,
  private val detectMissingStops: DetectMissingStopsUseCase,
  // 「Googleで情報を取得」の名前検索フォールバック用（場所詳細と同じ編集機能を出すため）。
  private val placeSearch: PlaceSearch,
  private val trackDeletionQueue: TrackDeletionQueue,
  // 記録中の経路の「今ここを立ち寄り」に使う現在地（記録サービスが受けている最新の位置）。
  private val trackingController: TrackingController,
  weatherHistory: WeatherHistory,
  stopWeatherStore: StopWeatherStore,
  private val photoStore: PhotoStore,
  @ComputeDispatcher photoDispatcher: CoroutineDispatcher,
) : ViewModel() {

  /** 保存済みの立ち寄り（画面に出すのは下書きを当てた [preview]）。 */
  private val savedStops = MutableStateFlow<List<StopView>>(emptyList())

  /** 「登録済みの場所」を地図に出すか（履歴詳細の画面別トグル）。 */
  val showRegisteredPlaces: StateFlow<Boolean> =
    appSettings.showRegisteredPlaces(MapSurface.HISTORY)

  /** 保存した直後に読み直した登録済みの場所（DB の変化が流れてくるのを待たずに、行の旗を保存した姿にする）。 */
  private val reloadedPlaces = MutableSharedFlow<List<RegisteredPlace>>(extraBufferCapacity = 1)

  /** 地図に出す登録済みの場所（全 place）。トグルON時に描画する。 */
  val registeredPlaces: StateFlow<List<RegisteredPlace>> = merge(placeQueries.observeRegisteredPlaces(), reloadedPlaces)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  fun toggleShowRegisteredPlaces() {
    appSettings.setShowRegisteredPlaces(MapSurface.HISTORY, !showRegisteredPlaces.value)
  }

  /** この画面の地図の「登録済みの場所」の絞り込み（地図ごとに独立。場所一覧とも別）。 */
  val mapPlaceFilter: StateFlow<MapPlaceFilter> = appSettings.mapPlaceFilter(MapSurface.HISTORY)

  fun setMapPlaceFilter(filter: MapPlaceFilter) {
    appSettings.setMapPlaceFilter(MapSurface.HISTORY, filter)
  }

  // 近接確認で「見えている」とみなす場所（表示 ON で、地図の絞り込みに合うか、この経路の立ち寄りとして
  // マーカーが出ている）。立ち寄りの場所は登録済みのマーカーには出さないが、番号のマーカーで見えている。
  // 押した時点の条件で判断する。
  private fun shownOnMap(): (RegisteredPlace) -> Boolean {
    val show = showRegisteredPlaces.value
    val filter = mapPlaceFilter.value
    val stopPlaceIds = ((preview.value?.stops ?: savedStops.value).map { it.place.id } + listOfNotNull(currentStop.value?.place?.id)).toSet()
    return { place -> show && (place.placeId in stopPlaceIds || filter.matches(place)) }
  }

  // 保存済みの補正後点列を反映したトラック。読み込み時に一度だけ設定する。
  private val _displayTrack = MutableStateFlow<TrackView?>(null)
  val displayTrack: StateFlow<TrackView?> = _displayTrack.asStateFlow()

  // 削除失敗などの一時メッセージ（表示したらクリアする）。
  private val _message = MutableStateFlow<String?>(null)
  val message: StateFlow<String?> = _message.asStateFlow()

  // 再解析の候補（一覧に無い立ち寄り＋表示名）。null=非表示、空リスト=「候補なし」を表示。
  private val _reanalyzeCandidates = MutableStateFlow<List<StopCandidate>?>(null)
  val reanalyzeCandidates: StateFlow<List<StopCandidate>?> = _reanalyzeCandidates.asStateFlow()

  private val loadedTrackId = MutableStateFlow<Uuid?>(null)

  /**
   * 記録中に開いたときの「立ち寄り中（ライブ）」。表示中のトラックが記録中の当該トラックのときだけ流す
   * （他トラックを開いていれば null）。地図にだけ出す（一覧・保存には出さない）。
   */
  val currentStop: StateFlow<StopView?> = combine(recordingQueries.observeCurrentStop(), loadedTrackId) { stop, id ->
    stop?.takeIf { it.trackId == id }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

  /**
   * 記録中の経路を開いているときの「今ここを立ち寄り」の対象（現在地）。記録が終わった経路・現在地がまだ取れていない
   * ときは null。記録画面の「今ここを立ち寄り」と同じく、地点を指していないので近くの施設候補から選ばせる。
   */
  val addStopHereTarget: StateFlow<ManualStopTarget?> = combine(trackingController.currentLocation, _displayTrack) { location, track ->
    if (location == null || track?.isActive != true) {
      null
    } else {
      ManualStopTarget(location.latitude, location.longitude, ManualStopOrigin.CurrentLocation)
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

  /** 場所の登録・編集・削除・まとめる（場所タブ・記録画面と共有）。結果も失敗も一時メッセージに出す。 */
  val placeEdit = PlaceEditActions(
    scope = viewModelScope,
    placeEditUseCase = placeEditUseCase,
    placeQueries = placeQueries,
    planQueries = planQueries,
    placeSearch = placeSearch,
    shownOnMap = { shownOnMap() },
    placeNameOf = { placeId -> registeredPlaces.value.firstOrNull { it.placeId == placeId }?.displayName },
    onMessage = { _message.value = it },
    onError = { _message.value = it },
  )

  private val _draft = MutableStateFlow(TrackEditDraft())

  /** 溜めている編集と、一つ戻す・進める・保存中の状態。 */
  val draft: StateFlow<TrackEditDraft> = _draft.asStateFlow()

  private val photoList: TrackDetailPhotoList =
    TrackDetailPhotoList(flow { emitAll(preview.map { it?.photos }) }, photoStore, viewModelScope, photoDispatcher)

  /** 画面に出す写真。読むまでは null。 */
  val photos: StateFlow<List<PhotoItem>?> get() = photoList.items

  /** 保存済みの経路と立ち寄りに下書きを当てた姿（画面に出すもの）。経路と写真を読み込むまでは null。 */
  val preview: StateFlow<TrackEditPreview?> = combine(
    _displayTrack,
    savedStops,
    _draft.map { it.edits }.distinctUntilChanged(),
    registeredPlaces,
    photoList.saved,
  ) { track, stops, edits, places, photos ->
    if (track == null || photos == null) null else previewTrackEdits(track, stops, edits, places, photos)
  }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

  /** 下書きを当てた写真。写真を足すときに、追加済みかを見る。 */
  val draftPhotos: List<Photo> get() = preview.value?.photos.orEmpty()

  /** 一時置き場に作った写真を下書きに足す。[movedIds] は立ち寄りの行から選んだ追加済みの写真。 */
  fun addPhotos(added: List<Photo>, movedIds: List<Uuid>, stopId: Uuid?) {
    if (added.isEmpty() && movedIds.isEmpty()) return
    edit(TrackEdit.AddPhotos(added, movedIds.toSet(), stopId))
  }

  fun removePhoto(photoId: Uuid) = edit(TrackEdit.RemovePhoto(photoId))

  fun setPhotoStop(photoId: Uuid, stopId: Uuid?) = edit(TrackEdit.SetPhotoStop(photoId, stopId))

  /** 立ち寄りの行に添える天気（→ adr/0086）。 */
  internal val stopWeather = TrackStopWeather(loadedTrackId, preview.map { it?.stops.orEmpty() }, savedStops, weatherHistory, stopWeatherStore, viewModelScope)

  /** この経路に立ち寄りを手で足す・付け直す（記録画面と共有。足す・選び直すは下書きに溜める）。 */
  val manualStop = ManualStopActions(
    scope = viewModelScope,
    addManualStopUseCase = addManualStopUseCase,
    stopEditUseCase = stopEditUseCase,
    liveStopUseCase = liveStopUseCase,
    stopPlaceCandidates = stopPlaceCandidates,
    trackId = { loadedTrackId.value },
    shownOnMap = ::shownOnMap,
    onMessage = { _message.value = it },
    onError = { _message.value = it },
    draft = { edit(it) },
  )

  /** この経路の立ち寄りを直す・場所を取得する・同じ施設の確認待ち（記録画面と共有）。 */
  val stopEdit = StopEditActions(
    scope = viewModelScope,
    placeQueries = placeQueries,
    stopEditUseCase = stopEditUseCase,
    liveStopUseCase = liveStopUseCase,
    placeEditUseCase = placeEditUseCase,
    resolvePlaceName = resolvePlaceName,
    trackId = loadedTrackId,
    placeEdit = placeEdit,
    onError = { _message.value = it },
  )

  /**
   * 立ち寄りの行・まとめて選んだときの操作。行の操作（場所の名前・行きたい・メモ・期間・消す・まとめる）は下書きに溜め、
   * 場所を取得と、立ち寄り中の行の操作は記録画面と同じくすぐ入れる。消す・まとめるの取り消しは一つ戻す（↶）で行う。
   */
  val stopActions: TrackStopActions = stopEdit.actions.copy(
    onEditPlaceName = { stop, name -> if (stop.isLive) stopEdit.updatePlaceName(stop.place.id, name) else targetOf(stop)?.let { edit(TrackEdit.RenamePlace(it, PlaceName.of(name))) } },
    onToggleWishlist = { stop -> if (stop.isLive) stopEdit.toggleWishlist(stop.place.id) else toggleWish(stop) },
    onEditNote = { stopId, note -> edit(TrackEdit.EditStopNote(StopId(stopId), Note.of(note))) },
    onUpdateDuration = ::changeStopPeriod,
    onDelete = { ids -> if (ids.isNotEmpty()) edit(TrackEdit.RemoveStops(ids.mapTo(HashSet(), ::StopId))) },
    onMerge = ::mergeStops,
    onUndo = {},
    onResolveNames = { if (savedBeforeResolving()) stopEdit.resolveNames() },
  )

  private var collectJob: Job? = null
  private var trackJob: Job? = null

  fun load(trackId: Uuid) {
    if (loadedTrackId.value == trackId) return
    loadedTrackId.value = trackId

    // 開いても検出はしない。保存済みの立ち寄りと補正後軌跡を表示するだけ。
    trackJob?.cancel()
    trackJob = viewModelScope.launch {
      val track = trackQueries.loadTrack(trackId)
      _displayTrack.value = track
      if (track?.isActive != true) return@launch
      // 記録中の経路は、記録の更新（点が増える・名前が変わる）に合わせて読み直す。開いた時点のままだと、記録を始めて
      // すぐ開いたときに点が 2 つ未満のまま残り、「地図で指して追加」が押せない・線や距離が伸びない。
      // 記録が終わったら、保存済みの補正後の形で読み直す。
      trackQueries.observeActiveTrack()
        .takeWhile { it?.id == trackId }
        .collect { _displayTrack.value = it }
      _displayTrack.value = trackQueries.loadTrack(trackId)
    }

    photoList.observe(trackId)

    collectJob?.cancel()
    collectJob = viewModelScope.launch {
      stopQueries.observeStopsOfTrack(trackId).collect { savedStops.value = it }
    }
  }

  /** 経路の名前を決める（空なら未命名に戻す）。下書きに溜め、［保存］で入る。 */
  fun renameTrack(name: String) {
    edit(TrackEdit.Rename(name))
  }

  /**
   * この経路を消す予定にする（上のバーの ⋮）。消すのはスナックバーの「取り消す」を待ってから（[TrackDeletionQueue]）。
   * 呼んだ側は画面を戻る。
   */
  fun requestDeleteTrack() {
    val track = _displayTrack.value ?: return
    trackDeletionQueue.request(track)
  }

  /** 経路のお気に入りを付け外しする（上のバーのハート）。下書きに溜め、［保存］で入る（一覧のハートはすぐ入る）。 */
  fun toggleFavorite() {
    val current = preview.value ?: return
    edit(TrackEdit.ChangeFavorite(!current.favorite))
  }

  /**
   * 経路への編集を 1 つ下書きに足す。保存中は受け付けない。当てても姿が変わらない操作（同じ名前・同じ場所への選び直し・
   * まとめられない立ち寄り・もう消えた立ち寄りへの操作など）は数えず（一つ戻すで空振りしないように）、[onUnchanged] を呼ぶ。
   */
  private fun edit(edit: TrackEdit, onUnchanged: () -> Unit = {}) {
    val track = _displayTrack.value ?: return
    viewModelScope.launch {
      val current = _draft.value
      if (current.isSaving) return@launch photoStore.discardDrafts(edit.stagedPhotoIds)
      val next = current.with(edit)
      val places = registeredPlaces.value
      val before = previewTrackEdits(track, savedStops.value, current.edits, places, photoList.saved.value.orEmpty())
      val after = previewTrackEdits(track, savedStops.value, next.edits, places, photoList.saved.value.orEmpty())
      if (after.copy(hasChanges = false) == before.copy(hasChanges = false)) {
        onUnchanged()
      } else if (_draft.value == current) {
        _draft.value = next
      }
      photoStore.discardDrafts(current.stagedPhotoIds + edit.stagedPhotoIds - _draft.value.stagedPhotoIds.toSet())
    }
  }

  /** 行の旗。いま見えている旗（下書きがあればその値、無ければ保存済み）の逆にする。 */
  private fun toggleWish(stop: StopView) {
    val target = targetOf(stop) ?: return
    val placeId = stop.place.id
    val wished = preview.value?.wishlistFlags?.get(placeId)?.let { it == WishlistFlag.ACTIVE }
      ?: registeredPlaces.value.any { it.placeId == placeId && it.isWishlisted }
    edit(TrackEdit.ChangeWish(target, !wished))
  }

  /**
   * 行の場所の指し方。足した・選び直した立ち寄りの場所は、保存のときに決まる。ダイアログを開いている間に保存が終わると仮の場所が本物に
   * 変わるので、[stop] ではなく今の行から引く。行がもう無ければ null。
   */
  private fun targetOf(stop: StopView): StopPlaceTarget? {
    val shown = preview.value ?: return null
    val row = shown.stops.firstOrNull { it.id == stop.id } ?: return null
    return if (row.id in shown.pendingPlaceStopIds) StopPlaceTarget.OfStop(StopId(row.id)) else StopPlaceTarget.Registered(PlaceId(row.place.id))
  }

  /**
   * 場所を取得・同じ施設の確認を始めてよいか。どちらも場所をまとめて消すことがあり、溜めている名前・旗・選び直しの相手が無くなると
   * 保存で飛ばされるので、変更を溜めている間は先に保存してもらう。
   */
  private fun savedBeforeResolving(): Boolean {
    val saved = preview.value?.hasChanges != true
    if (!saved) _message.value = "先に変更を保存してください"
    return saved
  }

  /** 同じ施設の確認待ちを聞くダイアログを開く（「確認待ち」の帯）。 */
  fun openSameFacility() {
    if (savedBeforeResolving()) stopEdit.openSameFacilityDialog()
  }

  private fun changeStopPeriod(stopId: Uuid, arrivalTime: Date, departureTime: Date) {
    // 到着が出発より後の期間は作れない（書かずに捨てる → StopEditUseCase.changePeriod と同じ）。
    val period = runCatching { StayPeriod.of(arrivalTime, departureTime) }.getOrNull() ?: return
    edit(TrackEdit.ChangeStopPeriod(StopId(stopId), period))
  }

  private fun mergeStops(stopIds: List<Uuid>) {
    if (stopIds.size < 2) return
    edit(TrackEdit.MergeStops(stopIds.mapTo(HashSet(), ::StopId))) { _message.value = "同じ場所への立ち寄りだけまとめられます" }
  }

  /** 一つ戻す（↶）。 */
  fun undo() {
    _draft.value = _draft.value.undone()
  }

  /** 一つ進める（↷）。 */
  fun redo() {
    _draft.value = _draft.value.redone()
  }

  /** 下書きを捨てる（戻るときに聞いて［捨てる］を選んだ）。 */
  fun discardEdits() {
    if (!_draft.value.isSaving) clearDraft()
  }

  /** 下書きを空にして、一時置き場の画像を消す。 */
  private fun clearDraft() {
    photoStore.discardDrafts(_draft.value.stagedPhotoIds)
    _draft.value = TrackEditDraft()
  }

  override fun onCleared() {
    photoStore.discardDrafts(_draft.value.stagedPhotoIds)
  }

  /**
   * 下書きを 1 回の書き込みで保存する（→ adr/0081・adr/0066）。書いている間は「保存中…」で、編集を受け付けない。
   * 書けたら、保存した姿を読み直してから下書きを捨てる（DB の値が流れてくるのを待つ間に、保存前の姿が一瞬見えないように）。
   * 書けなかったら「保存できませんでした」を出し、下書きは残す（もう一度保存できる）。[onDone] には書けたかを渡す
   * （保存して画面を離れるときは、書き終えてから離れる。先に離れると ViewModel ごと止まって書けない）。
   */
  fun saveEdits(onDone: (saved: Boolean) -> Unit = {}) {
    val trackId = loadedTrackId.value ?: return
    val draft = _draft.value
    if (draft.isSaving) return
    val shown = preview.value
    if (draft.edits.isEmpty() || shown?.hasChanges != true) {
      // 変わっていない（戻して保存済みと同じになった）なら書かずに下書きを捨てる。
      clearDraft()
      onDone(true)
      return
    }
    _draft.value = draft.copy(isSaving = true)
    viewModelScope.launch {
      try {
        trackEditUseCase.saveEdits(trackId, draft.edits)
        reloadedPlaces.emit(placeQueries.observeRegisteredPlaces().first())
        savedStops.value = stopQueries.observeStopsOfTrack(trackId).first()
        photoList.reload(trackId)
        _displayTrack.value = _displayTrack.value?.copy(name = shown.name, isFavorite = shown.favorite)
        clearDraft()
        onDone(true)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _draft.value = _draft.value.copy(isSaving = false)
        _message.value = failureMessage("保存できませんでした", e)
        onDone(false)
      }
    }
  }

  fun clearMessage() {
    _message.value = null
  }

  /**
   * 再解析: その経路を検出し直し、**既存の立ち寄りに無い候補**を地図のピンと候補オーバーレイに出す（非破壊）。
   * 実際の追加は [addStops] でユーザーが選んだ分だけ行う。下書きで足した立ち寄りと重なる候補も外す（保存の前に 2 回足さないため）。
   */
  fun reanalyze() {
    val trackId = loadedTrackId.value ?: return
    viewModelScope.launch {
      val candidates = detectMissingStops(trackId)
      val shown = preview.value?.stops.orEmpty()
      _reanalyzeCandidates.value = candidates.filter { c -> shown.none { c.detected.overlaps(it.arrivalTime.toInstant(), it.departureTime.toInstant()) } }
    }
  }

  /** 再解析の候補から選んだ立ち寄りだけを下書きに足す（［保存］で入る）。既存の立ち寄りには触れない。 */
  fun addStops(candidates: List<StopCandidate>) {
    _reanalyzeCandidates.value = null
    if (candidates.isEmpty()) return
    val stops = candidates.mapNotNull { candidate ->
      val d = candidate.detected
      runCatching { StayPeriod.of(d.arrivalTime, d.departureTime) }.getOrNull()?.let { NewStop(StopId.new(), it, NewStopPlace.Detected(candidate)) }
    }
    if (stops.isNotEmpty()) edit(TrackEdit.AddStops(stops))
  }

  /** 再解析の候補表示を閉じる（追加しない）。 */
  fun dismissReanalyze() {
    _reanalyzeCandidates.value = null
  }
}
