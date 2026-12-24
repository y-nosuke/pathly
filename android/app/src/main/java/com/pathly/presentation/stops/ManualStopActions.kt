package com.pathly.presentation.stops

import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceCandidatesUseCase
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.domain.usecase.TrackEdit
import com.pathly.presentation.common.NearbyStopPrompt
import com.pathly.presentation.common.failureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 立ち寄りを手で足す・付け直す（記録画面と経路詳細で共有する）。
 *
 * 近くに既存の場所があるときの確認待ち（[nearbyStopPrompt]）はこの部品が持つ。画面ごとに違うところは
 * 持ち主の ViewModel から受ける:
 * - [trackId]: 立ち寄りを足す経路（記録中の経路・開いている経路）。無ければ何もしない。
 * - [shownOnMap]: 近接確認で「地図に見えている」とみなす場所（押した時点の条件で判断する）。
 * - [onMessage]・[onError]: 結果の一言と失敗を出す先。
 * - [draft]: 足す・選び直すを、すぐ入れずに渡す先（経路詳細の下書き → adr/0081）。null（記録画面）ならすぐ入れる。
 *   「今ここを立ち寄り」は記録中の集約への操作なので、どちらでもすぐ入れる。
 */
class ManualStopActions internal constructor(
  private val scope: CoroutineScope,
  private val addManualStopUseCase: AddManualStopUseCase,
  private val stopEditUseCase: StopEditUseCase,
  private val liveStopUseCase: LiveStopUseCase,
  private val stopPlaceCandidates: StopPlaceCandidatesUseCase,
  private val trackId: () -> Uuid?,
  private val shownOnMap: () -> (RegisteredPlace) -> Boolean,
  private val onMessage: (String) -> Unit,
  private val onError: (String) -> Unit,
  private val draft: ((TrackEdit) -> Unit)? = null,
) : ManualStopUi {
  private val _nearbyStopPrompt = MutableStateFlow<NearbyStopPrompt?>(null)

  /** 手動の立ち寄り追加で近くに既存の場所が見つかったときの確認待ち。 */
  override val nearbyStopPrompt: StateFlow<NearbyStopPrompt?> = _nearbyStopPrompt.asStateFlow()

  /** 立ち寄りを足して「立ち寄りを追加しました」を出す。失敗は [onError] に出す。 */
  private fun launchAdd(block: suspend (trackId: Uuid) -> Boolean) {
    val id = trackId() ?: return
    scope.launch {
      try {
        if (block(id)) onMessage("立ち寄りを足しました")
      } catch (e: Exception) {
        onError(failureMessage("立ち寄りを足せませんでした", e))
      }
    }
  }

  /**
   * 下書きに立ち寄りを 1 件足す（経路詳細）。足した立ち寄りは保存のときに経路に入る。到着が出発より後なら足さない。
   * 「足しました」は出さない（まだ入っていない。一覧に行が増えるので分かる）。
   */
  private fun addToDraft(draft: (TrackEdit) -> Unit, arrivalTime: Date, departureTime: Date, place: NewStopPlace) {
    val period = runCatching { StayPeriod.of(arrivalTime, departureTime) }.getOrElse {
      onError("到着が出発より後なので足せません")
      return
    }
    draft(TrackEdit.AddStops(listOf(NewStop(StopId.new(), period, place))))
  }

  /**
   * 手動で立ち寄りを追加する。近くに既存の場所があれば追加せず確認待ちにする。
   * 「登録済みの場所」を地図に表示中なら、ユーザーは既存を見たうえでの操作なので確認しない。
   */
  override fun addManualStopWithNearbyCheck(
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
    pointedOnMap: Boolean,
  ) {
    val isShownOnMap = shownOnMap()
    val draft = draft
    if (draft != null) {
      if (trackId() == null) return
      scope.launch {
        val nearby = try {
          addManualStopUseCase.findHiddenNearby(latitude, longitude, googlePlaceId, isShownOnMap)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          onError(failureMessage("立ち寄りを足せませんでした", e))
          return@launch
        }
        if (nearby != null) {
          _nearbyStopPrompt.value = NearbyStopPrompt(nearby, latitude, longitude, arrivalTime, departureTime, name)
        } else {
          addToDraft(draft, arrivalTime, departureTime, NewStopPlace.manual(latitude, longitude, name, googlePlaceId, googleName, pointedOnMap))
        }
      }
      return
    }
    launchAdd { trackId ->
      val result = addManualStopUseCase.addWithNearbyCheck(
        trackId,
        latitude,
        longitude,
        arrivalTime,
        departureTime,
        name,
        googlePlaceId,
        isShownOnMap = isShownOnMap,
        googleName = googleName,
        pointedOnMap = pointedOnMap,
      )
      when (result) {
        is AddManualStopUseCase.AddResult.NearbyFound -> {
          _nearbyStopPrompt.value = NearbyStopPrompt(result.nearby, latitude, longitude, arrivalTime, departureTime, name)
          false
        }

        is AddManualStopUseCase.AddResult.Added -> true
      }
    }
  }

  /** 近接確認で「この場所に紐付け」を選んだとき。 */
  override fun confirmNearbyStopLink() {
    val prompt = _nearbyStopPrompt.value ?: return
    _nearbyStopPrompt.value = null
    addManualStopForPlace(prompt.nearby.placeId, prompt.arrivalTime, prompt.departureTime)
  }

  /** 近接確認で「新規で追加」を選んだとき。座標同定せず必ず新しい場所を作る。 */
  override fun confirmNearbyStopNew() {
    val prompt = _nearbyStopPrompt.value ?: return
    _nearbyStopPrompt.value = null
    draft?.let { draft ->
      val place = NewStopPlace.Pointed(Coordinate(prompt.latitude, prompt.longitude), PlaceName.of(prompt.name), facility = null, newPlace = true)
      addToDraft(draft, prompt.arrivalTime, prompt.departureTime, place)
      return
    }
    launchAdd { trackId ->
      addManualStopUseCase.addAsNew(trackId, prompt.latitude, prompt.longitude, prompt.arrivalTime, prompt.departureTime, prompt.name)
      true
    }
  }

  override fun dismissNearbyStopPrompt() {
    _nearbyStopPrompt.value = null
  }

  /** 地図の登録済みマーカーを選んで、既存 place にこの訪問を紐付ける（新規 place を作らない）。 */
  override fun addManualStopForPlace(placeId: Uuid, arrivalTime: Date, departureTime: Date) {
    draft?.let { draft ->
      addToDraft(draft, arrivalTime, departureTime, NewStopPlace.Existing(PlaceId(placeId)))
      return
    }
    launchAdd { trackId ->
      addManualStopUseCase.addForExistingPlace(trackId, placeId, arrivalTime, departureTime)
      true
    }
  }

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中にする（すでに立ち寄り中なら場所だけ選び直す）。[anchorLatitude]・[anchorLongitude] は
   * 押したときの現在地（離れたかの判定に使う・新しい場所のアンカー）、[arrivalTime] は押した時刻、[place] はシートで選んだ場所。
   */
  override fun startStopHere(anchorLatitude: Double, anchorLongitude: Double, arrivalTime: Date, place: StopPlaceChoice) {
    val id = trackId() ?: return
    scope.launch {
      try {
        liveStopUseCase.start(
          trackId = id,
          anchorLatitude = anchorLatitude,
          anchorLongitude = anchorLongitude,
          arrivalTime = arrivalTime,
          place = place,
        )
      } catch (e: Exception) {
        onError("立ち寄り中にできませんでした: ${e.message}")
      }
    }
  }

  /**
   * 近くの登録済みの場所（寄せる順）。引けなければ知らせて空を返す（シートは施設の候補と新しい場所だけで選べる）。
   * 黙って空にすると、近くに場所があるのに「無い」ように見え、新しい場所が重なってできるので、失敗は必ず出す。
   */
  override suspend fun nearbyStopPlaces(origin: Coordinate): List<NearbyPlace> = readOrReport(emptyList()) { stopPlaceCandidates.nearby(origin) }

  /** 「このエリアで探す」。引けなければ知らせて空を返す。 */
  override suspend fun stopPlacesInArea(area: GeoBounds, center: Coordinate, origin: Coordinate): List<NearbyPlace> = readOrReport(emptyList()) { stopPlaceCandidates.inArea(area, center, origin) }

  /** 施設を紐付けている場所。引けなければ知らせて null（施設のまま選ぶ。確定すると施設の同一性で同じ場所に寄る）。 */
  override suspend fun stopPlaceHolding(googlePlaceId: String, origin: Coordinate): NearbyPlace? = readOrReport(null) { stopPlaceCandidates.holding(googlePlaceId, origin) }

  /** 空き地点の近くの、地図に見えていない場所。引けなければ知らせて null（聞かずに新しい場所のまま）。 */
  override suspend fun hiddenPlaceNear(point: Coordinate): RegisteredPlace? = readOrReport(null) { stopPlaceCandidates.hiddenNear(point, shownOnMap()) }

  private suspend fun <T> readOrReport(fallback: T, read: suspend () -> T): T = try {
    read()
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    onError(failureMessage("登録済みの場所を読めませんでした", e))
    fallback
  }

  /** 誤検知の訂正: この訪問だけを、場所を選ぶシートで選んだ場所へ付け替える。 */
  override fun reassignStop(stopId: Uuid, choice: StopPlaceChoice) {
    draft?.let { draft ->
      draft(TrackEdit.ReassignStop(StopId(stopId), choice))
      return
    }
    val id = trackId() ?: return
    scope.launch {
      try {
        stopEditUseCase.reassign(id, stopId, choice)
      } catch (e: Exception) {
        onError(failureMessage("場所を選び直せませんでした", e))
      }
    }
  }
}
