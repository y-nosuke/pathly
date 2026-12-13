package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceCategoryDao
import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.dao.idOf
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.NamedPlaceRow
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.data.local.entity.StopWithPlace
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.Geo
import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.Stop
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.usecase.MergePlacesUseCase
import com.pathly.util.Logger
import java.util.Date
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * 場所と立ち寄りの窓口が共有する、名前解決・同じ施設の自動まとめの処理（→ adr/0049）。場所を作るのは場所の確保
 * （`com.pathly.domain.place.PlaceAllocation`）だけ。
 *
 * どれもロックを取らない。呼び出しは書き込みのロック（[SessionWriteLock]）の下で行う。
 */
@Singleton
class PlaceOperations @Inject constructor(
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val googlePlaceCategoryDao: GooglePlaceCategoryDao,
  private val placesNameResolver: PlacesNameResolver,
  // 名前の解決で同じ施設の場所へまとめるときだけ使う。Unit of Work のポリシー（記録中の滞在の場所を確保する）が
  // この部品を使うので、遅らせて取らないと組み立てが循環する（名前の解決をロックの外に出すとき（#369）に見直す）。
  private val unitOfWork: Provider<UnitOfWork>,
  private val mergePlaces: Provider<MergePlacesUseCase>,
) {

  private val logger = Logger("PlaceOperations")

  /**
   * 施設の解決の結果。[placeId] は以後その place として扱う id（統合されたら寄せ先の id）。
   * [skippedByConflict] は「同じ施設を既に他の place が持っていたので施設情報を付けなかった」。
   */
  data class ResolveResult(val placeId: Long, val skippedByConflict: Boolean = false)

  /**
   * place を Google で名前解決し、結果を google_places に記録する（place_resolutions は問い合わせlog）。
   * Google 由来の名前・住所は google_places に入れる。places.name（ユーザー名）は触らない。
   */
  suspend fun resolvePlace(place: PlaceEntity): ResolveResult {
    when (val outcome = placesNameResolver.resolve(place.latitude, place.longitude)) {
      is PlacesNameResolver.Outcome.Found -> {
        // 同じ施設の place が既にあれば、そちらへ寄せる（座標で見つけられなくても
        // 施設の同一性でまとまる）。**upsert より先に**引くこと。後だと自分自身が当たる。
        val existing = googlePlaceDao.getPlaceIdByGoogleId(outcome.googlePlaceId)
        if (existing != null && existing != place.id) {
          // 中身の無い場所なら聞かずに寄せる（→ adr/0037）。立ち寄り・計画の行の付け替えと行きたいの見直しはポリシーが行い、
          // 記録中の滞在が覚えている場所の差し替えはコミットの後に行う（→ MergePlacesUseCase）。
          @Suppress("DEPRECATION")
          val merged = unitOfWork.get().whileHoldingLock.run { mergePlaces.get().mergeWithoutAsking(this, place.id, existing) }
          if (merged) return ResolveResult(existing)
          // 名前・メモなどを入れた place は勝手に寄せられない（混ざると分け直せない）。同じ施設を 2 つ持たせるわけにもいかないので、
          // **施設情報を付けずに残す**（→ adr/0025）。相手の施設を記録し、まとめるか別のまま残すかを
          // ユーザーに選んでもらう（場所詳細・経路詳細の「確認待ち」 → adr/0037）。解決記録があるので、
          // 同じ問い合わせは繰り返さない。
          logger.i("Skipped linking place ${place.id}: the same Google place is already held by place $existing")
          placeResolutionDao.upsert(
            PlaceResolutionEntity(place.id, Date(), sameFacilityGooglePlaceId = outcome.googlePlaceId),
          )
          return ResolveResult(place.id, skippedByConflict = true)
        }
        // 施設の座標は google_places に入れる（表示用）。places の座標＝同定のアンカーは
        // 触らない。ここで動かすと自分で作った place を次の確保で見失う（→ adr/0023）。
        googlePlaceDao.upsert(
          GooglePlaceEntity(
            place.id,
            outcome.googlePlaceId,
            outcome.name,
            outcome.address,
            categoryIdOf(outcome.category),
            outcome.latitude,
            outcome.longitude,
          ),
        )
        placeResolutionDao.upsert(PlaceResolutionEntity(place.id, Date()))
      }

      PlacesNameResolver.Outcome.NoMatch ->
        placeResolutionDao.upsert(PlaceResolutionEntity(place.id, Date()))

      PlacesNameResolver.Outcome.NotAttempted -> Unit // 行を作らず後でキャッチアップ
    }
    return ResolveResult(place.id)
  }

  /** 表示用の [Place]（Google 情報つき）。場所が無ければ null。 */
  suspend fun placeOf(placeId: Long): Place? = placeDao.getById(placeId)?.toPlace(googlePlaceDao.getWithCategoryByPlace(placeId))

  suspend fun categoryIdOf(category: PlaceCategory?): Long? = googlePlaceCategoryDao.idOf(category)

  /** 同じ場所とみなす距離の矩形に入る場所の、Google 情報つきの行（表示名の解決用。正確な距離は呼び出し側で測る）。 */
  suspend fun namedPlacesNear(latitude: Double, longitude: Double): List<NamedPlaceRow> {
    val bounds = Geo.boundsAround(latitude, longitude, PlaceAllocation.SAME_PLACE_RADIUS_METERS)
    return placeDao.getNamedPlacesInBounds(bounds.minLatitude, bounds.maxLatitude, bounds.minLongitude, bounds.maxLongitude)
  }
}

internal fun StopWithPlace.toStop(): Stop = Stop(
  id = stop.id,
  place = place.toPlace(google),
  trackId = stop.trackId,
  arrivalTime = stop.arrivalTime,
  departureTime = stop.departureTime,
  note = stop.note,
)

internal fun PlaceEntity.toPlace(google: GooglePlaceWithCategory?): Place = Place(
  id = id,
  name = name,
  // ドメインの Place が持つのは**表示座標**（Google の代表点 → 無ければアンカー）。
  // 同定に使うアンカーは PlaceEntity 側にだけ置く（→ adr/0023）。
  latitude = google?.google?.latitude ?: latitude,
  longitude = google?.google?.longitude ?: longitude,
  note = note,
  googleName = google?.google?.name,
  googleAddress = google?.google?.address,
  category = google?.category?.let { PlaceCategory(it.code, it.displayName) },
  googlePlaceId = google?.google?.googlePlaceId,
  createdAt = createdAt,
  updatedAt = updatedAt,
)

internal fun SmoothedPointEntity.toGpsPoint(): GpsPoint = GpsPoint(
  id = sourcePointId ?: 0L,
  trackId = trackId,
  latitude = latitude,
  longitude = longitude,
  altitude = null,
  accuracy = 0f,
  speed = null,
  bearing = null,
  timestamp = timestamp,
  createdAt = createdAt,
)
