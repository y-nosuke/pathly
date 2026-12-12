package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.AllocatedPlace
import com.pathly.domain.usecase.StopPlaces
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [StopPlaces] の実装（つなぎ）。今の場所の確保・施設の焼き込みの処理（[PlaceOperations]）を、立ち寄りのアプリケーションサービスから使う。
 * 呼び出しは Unit of Work の中（ロックを持ったまま）。場所の集約に移すのは #395。
 */
@Singleton
class RoomStopPlaces @Inject constructor(
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val places: PlaceOperations,
) : StopPlaces {

  override suspend fun placeForCandidate(candidate: StopCandidate): PlaceId {
    val d = candidate.detected
    // 候補は検出時に施設まで引けていることがある。**分かっているなら施設の同一性で同定する**（→ adr/0025）。
    // 座標だけで同定すると、同じ施設の別の位置で作った place が 30m を外れて 2 つ目になる。
    // 新規作成になるときのアンカーは**検出した重心**（＝実際にいた場所）。施設の代表点は表示用として google_places に入れる（→ adr/0023）。
    val googlePlaceId = candidate.googlePlaceId
    val placeId = if (googlePlaceId != null) {
      places.findOrCreateByGooglePlaceId(googlePlaceId, d.latitude, d.longitude, PlaceSource.DETECTED).first
    } else {
      places.findOrCreatePlace(d.latitude, d.longitude)
    }
    // 検出時に引いた Google データを、まだ解決記録の無い place にだけ焼き込む（Places を二度叩かない）。
    // 名前は Google 由来なので google_places に入れる（places.name はユーザー名専用）。
    if (googlePlaceId != null && placeResolutionDao.getByPlace(placeId) == null) {
      // 施設を既に他の place が持っていたら焼き込まない（同じ施設を 2 つ持たせない → adr/0025）。
      val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId)
      if (googlePlaceDao.getByPlace(placeId) == null && (holder == null || holder == placeId)) {
        googlePlaceDao.upsert(
          GooglePlaceEntity(
            placeId,
            googlePlaceId,
            candidate.name,
            candidate.address,
            places.categoryIdOf(candidate.category),
            candidate.googleLatitude,
            candidate.googleLongitude,
          ),
        )
      }
      placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date()))
    }
    return PlaceId(placeId)
  }

  override suspend fun placeForManualStop(
    latitude: Double,
    longitude: Double,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
    forceNewPlace: Boolean,
  ): PlaceId = PlaceId(places.prepareManualPlace(latitude, longitude, name, googlePlaceId, googleName, forceNewPlace))

  override suspend fun placeForChoice(chosen: PlaceSearchResult): PlaceId {
    // POI 候補を選んだ: 施設の同一性で同定した place へ付け替える（隣接店を分離）。
    val placeId = places.findOrCreateByGooglePlaceId(chosen.googlePlaceId, chosen.latitude, chosen.longitude, PlaceSource.USER).first
    if (googlePlaceDao.getByPlace(placeId) == null) {
      googlePlaceDao.upsert(
        GooglePlaceEntity(
          placeId,
          chosen.googlePlaceId,
          chosen.name,
          chosen.address,
          places.categoryIdOf(chosen.category),
          chosen.latitude,
          chosen.longitude,
        ),
      )
    }
    if (placeResolutionDao.getByPlace(placeId) == null) placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date()))
    return PlaceId(placeId)
  }

  override suspend fun newNamedPlaceAt(near: PlaceId, name: String): PlaceId {
    // 名前だけ手入力: 元の場所の座標で、新しい USER 場所を作る（座標同定せず隣接と分離）。
    val old = placeDao.getById(near.value)
    val placeId = placeDao.insert(
      PlaceEntity(
        name = name,
        latitude = old?.latitude ?: 0.0,
        longitude = old?.longitude ?: 0.0,
        source = PlaceSource.USER.name,
      ),
    )
    placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date()))
    return PlaceId(placeId)
  }

  override suspend fun placeForDetectedStay(center: Coordinate): PlaceId = PlaceId(places.findOrCreatePlace(center.latitude, center.longitude))

  override suspend fun placeForLiveStop(
    latitude: Double,
    longitude: Double,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
  ): AllocatedPlace {
    val startedAt = System.currentTimeMillis()
    // GPS の誤差があるので、名前だけのときは 30m 以内の既存の場所に寄せる（自動検出と同じ）。
    // 名前も施設も選ばなかったときは、検出の立ち寄りと同じく、あとで自動で名前を引けるようにしておく。
    val placeId = places.prepareManualPlace(
      latitude,
      longitude,
      name,
      googlePlaceId,
      googleName,
      forceNewPlace = false,
      markResolved = googlePlaceId != null || !name.isNullOrBlank(),
    )
    val created = (placeDao.getById(placeId)?.createdAt?.time ?: 0L) >= startedAt
    return AllocatedPlace(PlaceId(placeId), created)
  }

  override suspend fun resolvePlaceIfUnresolved(placeId: PlaceId) {
    if (placeResolutionDao.getByPlace(placeId.value) != null) return
    placeDao.getById(placeId.value)?.let { places.resolvePlace(it) }
  }

  override suspend fun resolveUnresolvedPlaces(trackId: TrackId) {
    // 名前が付かなかった place（オフライン等）はオンライン時にキャッチアップする。
    for (place in placeDao.getUnresolvedPlacesForTrack(trackId.value)) {
      places.resolvePlace(place)
    }
  }
}
