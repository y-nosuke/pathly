package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceRegion
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWork
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 引いた地域を場所に書く（→ adr/0029）。Geocoder で引くのは呼び出し側（`PlaceRegionResolver`）がロックの外で行い、
 * 書くところだけを Unit of Work に通す（場所の集約を丸ごと保存する書き込みと、地域の列の書き込みをぶつけない）。
 *
 * 後で処理するイベント（アウトボックス）に移すとき（#369）に、この入口も置き換える。
 */
@Singleton
class SavePlaceRegionUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val clock: Clock,
) {

  /** [placeId] の場所に [region] を書く（住所のまま。揃えるのは読むとき → [PlaceRegion.of]）。引いている間に場所が消されていたら何もしない。 */
  suspend fun save(placeId: Long, region: PlaceRegion) {
    unitOfWork.run {
      val place = load(places, PlaceId(placeId)) ?: return@run
      place.resolveRegion(region, clock.instant())
      save(places, place)
    }
  }
}
