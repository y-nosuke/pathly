package com.pathly.presentation.tracking

import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.domain.settings.MapSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlin.uuid.Uuid

/**
 * 記録画面の地図の「登録済みの場所」: 出すか（記録画面の画面別トグル）・全部の場所・絞り込み（地図ごとに独立。場所一覧とも別）。
 */
class TrackingMapPlaces(
  scope: CoroutineScope,
  private val appSettings: AppSettings,
  placeQueries: PlaceQueries,
) {
  /** 「登録済みの場所」を地図に出すか。 */
  val show: StateFlow<Boolean> = appSettings.showRegisteredPlaces(MapSurface.RECORDING)

  /** 全部の登録済みの場所。 */
  val places: StateFlow<List<RegisteredPlace>> =
    placeQueries.observeRegisteredPlaces().stateIn(scope, SharingStarted.Eagerly, emptyList())

  /** この画面の地図の絞り込み。 */
  val filter: StateFlow<MapPlaceFilter> = appSettings.mapPlaceFilter(MapSurface.RECORDING)

  fun toggleShow() {
    appSettings.setShowRegisteredPlaces(MapSurface.RECORDING, !show.value)
  }

  fun setFilter(filter: MapPlaceFilter) {
    appSettings.setMapPlaceFilter(MapSurface.RECORDING, filter)
  }

  /**
   * 近接確認で「見えている」とみなす場所（表示 ON で、地図の絞り込みに合うか、記録中の経路の立ち寄りとして
   * マーカーが出ている [stopPlaceIds]）。立ち寄りの場所は登録済みのマーカーには出さないが、番号のマーカーで見えている。
   * 押した時点の条件で判断する。
   */
  fun shownOnMap(stopPlaceIds: Set<Uuid>): (RegisteredPlace) -> Boolean {
    val show = show.value
    val filter = filter.value
    return { place -> show && (place.placeId in stopPlaceIds || filter.matches(place)) }
  }

  /** 場所の名前（地図の場所から引く）。 */
  fun nameOf(placeId: Uuid): String? = places.value.firstOrNull { it.placeId == placeId }?.displayName
}
