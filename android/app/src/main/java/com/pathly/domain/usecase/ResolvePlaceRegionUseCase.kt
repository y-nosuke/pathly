package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWork
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所の地域を Geocoder で引いて、場所の集約に書く（→ adr/0029・0074）。アウトボックスのワーカーから（後で処理するイベント [ResolvePlaceRegion]）。
 *
 * **Geocoder で引くのは Unit of Work の外**で、結果だけを Unit of Work で書く。引いている間に場所がまとめられた・消されたら、何も書かずに終える。
 */
@Singleton
class ResolvePlaceRegionUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val lookup: PlaceRegionLookup,
  private val clock: Clock,
) {

  /** 1 つの場所を引いた結果。 */
  enum class Outcome {
    /** 地域を書いた・引くまでもなかった（もう引いてある・場所が無い）。 */
    DONE,

    /** 引けなかった（通信の失敗など）。何も書いていない。後でまた引く。 */
    FAILED,

    /** この端末では引けない（Geocoder が無い）。何も書いていない。 */
    UNAVAILABLE,
  }

  /** アウトボックスの [ResolvePlaceRegion] を処理する。書いたら（[Outcome.DONE]）イベントを同じトランザクションで消す。 */
  suspend fun resolveDeferred(placeId: PlaceId): Outcome {
    val request = ResolvePlaceRegion(placeId)
    val anchor = unitOfWork.run {
      val place = load(places, placeId)?.takeIf { it.region == null }
      if (place == null) completeDeferred(request)
      place?.anchor
    } ?: return Outcome.DONE
    val region = when (val result = lookup.lookup(anchor)) {
      is PlaceRegionLookup.Result.Found -> result.region
      PlaceRegionLookup.Result.Failed -> return Outcome.FAILED
      PlaceRegionLookup.Result.Unavailable -> return Outcome.UNAVAILABLE
    }
    unitOfWork.run {
      completeDeferred(request)
      val place = load(places, placeId)?.takeIf { it.region == null } ?: return@run
      // 住所のまま入れる（揃えるのは読むとき → PlaceRegion.of）。
      place.resolveRegion(region, clock.instant())
      save(places, place)
    }
    return Outcome.DONE
  }
}
