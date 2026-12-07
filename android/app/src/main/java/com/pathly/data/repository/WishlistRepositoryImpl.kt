package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceCategoryDao
import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.VisitedPlaceDao
import com.pathly.data.local.dao.WishlistDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.dao.idOf
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.PlaceWithWishlist
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceRegion
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.WishFulfillment
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.PlaceSearchRepository
import com.pathly.domain.repository.WishlistRepository
import com.pathly.util.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WishlistRepositoryImpl @Inject constructor(
  private val wishlistDao: WishlistDao,
  private val visitedPlaceDao: VisitedPlaceDao,
  private val wishlistFulfillmentDao: WishlistFulfillmentDao,
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val googlePlaceCategoryDao: GooglePlaceCategoryDao,
  private val stopDao: StopDao,
  private val planDao: PlanDao,
  private val placeRepository: PlaceRepository,
  private val placeSearchRepository: PlaceSearchRepository,
  // 場所を消して計画の中身が変わったら、理由付きの版を残す（→ adr/0054）。
  private val planHistory: PlanHistory,
) : WishlistRepository {

  private val logger = Logger("WishlistRepositoryImpl")

  override fun getPlaces(): Flow<List<PlaceListItem>> = placeDao.getPlacesWithWishlist().map { list -> list.map { it.toPlaceListItem() } }

  override suspend fun getPlace(placeId: Long): PlaceListItem? = placeDao.getPlaceWithWishlist(placeId)?.toPlaceListItem()

  // 一覧の Flow から絞る。場所は数百件の規模なので専用クエリを増やさず、
  // 一覧と同じ1本の購読に相乗りさせる（更新の取りこぼしも起きない）。
  override fun observePlace(placeId: Long): Flow<PlaceListItem?> = getPlaces().map { list -> list.firstOrNull { it.place.id == placeId } }

  override fun getVisits(placeId: Long): Flow<List<PlaceVisit>> = stopDao.getVisitsForPlace(placeId).map { list ->
    list.map {
      PlaceVisit(
        trackId = it.trackId,
        outingDate = it.trackStartTime,
        arrivalTime = it.arrivalTime,
        departureTime = it.departureTime,
        note = it.note,
      )
    }
  }

  override fun getWishHistory(placeId: Long): Flow<List<WishFulfillment>> = wishlistFulfillmentDao.observeHistory(placeId).map { list ->
    list.map {
      WishFulfillment(
        id = it.id,
        source = WishFulfillmentSource.valueOf(it.source),
        fulfilledAt = it.fulfilledAt,
        trackId = it.trackId,
        trackName = it.trackName,
        trackStartTime = it.trackStartTime,
      )
    }
  }

  override suspend fun fetchPlaceDetails(googlePlaceId: String): PlaceSearchResult? = placeSearchRepository.fetch(googlePlaceId)

  override suspend fun registerPlace(
    latitude: Double,
    longitude: Double,
    name: String?,
    note: String?,
    googlePlaceId: String?,
    forceNewPlace: Boolean,
    knownDetails: PlaceSearchResult?,
    googleName: String?,
  ): PlaceRegistration {
    // POI 由来（googlePlaceId あり）は施設の同一性で同定（隣接店を分離・同一POIはまとめる）。
    // forceNewPlace（近接確認で「新規」/ 表示ONでそのまま登録）なら座標同定せず必ず新規。無ければ座標同定にフォールバック。
    val (placeId, alreadyExisted) = when {
      googlePlaceId != null -> placeRepository.findOrCreateByGooglePlaceId(googlePlaceId, latitude, longitude, PlaceSource.USER)
      forceNewPlace -> placeDao.insert(PlaceEntity(latitude = latitude, longitude = longitude, source = PlaceSource.USER.name)) to false
      else -> placeRepository.findOrCreatePlace(latitude, longitude, PlaceSource.USER) to false
    }
    // 名前が指定され、かつ場所が未命名のときだけ命名する（既存の命名は上書きしない）。
    val trimmedName = name?.trim()?.ifBlank { null }
    if (trimmedName != null && placeDao.getById(placeId)?.name == null) {
      placeDao.updateName(placeId, trimmedName, Date())
    }
    val trimmedNote = note?.trim()?.ifBlank { null }
    if (trimmedNote != null) {
      placeDao.updateNote(placeId, trimmedNote, Date())
    }
    // POI 由来なら Google データ（カテゴリ・住所）を取得して保存する（名前が未取得の place にだけ）。
    // これで詳細にカテゴリが出て、Google マップで施設ページを開ける。
    if (googlePlaceId != null && googlePlaceDao.getByPlace(placeId)?.name == null) {
      // 検索結果のように取得済みならそれを使う（同じ施設のときだけ）。オフラインでも欠落しない。
      val result = knownDetails?.takeIf { it.googlePlaceId == googlePlaceId } ?: placeSearchRepository.fetch(googlePlaceId)
      googlePlaceDao.upsert(
        if (result != null) {
          GooglePlaceEntity(
            placeId,
            result.googlePlaceId,
            result.name,
            result.address,
            googlePlaceCategoryDao.idOf(result.category),
            result.latitude,
            result.longitude,
          )
        } else {
          // オフライン等で取れなくても、id とタップ時に分かっている施設名は控える
          // （住所・カテゴリは欠けるが、少なくとも未命名にはならない）。
          GooglePlaceEntity(placeId, googlePlaceId, googleName)
        },
      )
      placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date()))
    }
    return PlaceRegistration(placeId, alreadyExisted)
  }

  override suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace? {
    val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId)?.takeIf { it != exceptPlaceId } ?: return null
    return SameFacilityPlace(holder, getPlace(holder)?.displayName)
  }

  override suspend fun linkPlaceToGoogle(placeId: Long, result: PlaceSearchResult): Boolean {
    // 同じ施設を他の place が持っていたら紐付けない。ここで通すと「この施設の place はどれか」の
    // 答えがブレる（→ adr/0025）。まとめるかどうかはユーザーの判断なので、勝手には寄せない。
    val holder = googlePlaceDao.getPlaceIdByGoogleId(result.googlePlaceId)
    if (holder != null && holder != placeId) {
      // どちらの施設か分かったことは記録し、まとめる・選び直す・別のまま残すをユーザーに選んでもらう
      // （場所詳細に「確認待ち」として出る → adr/0037）。Google には問い合わせ直さない。
      placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date(), sameFacilityGooglePlaceId = result.googlePlaceId))
      logger.i("Refused to link place $placeId: the same Google place is already held by place $holder")
      return false
    }
    // 施設情報を上書き保存（名前・住所・カテゴリ・place ID・施設の座標）。places は触らない
    // （名前も座標も）。座標を places に書くと同定の鍵が動く（→ adr/0023）。
    googlePlaceDao.upsert(
      GooglePlaceEntity(
        placeId,
        result.googlePlaceId,
        result.name,
        result.address,
        googlePlaceCategoryDao.idOf(result.category),
        result.latitude,
        result.longitude,
      ),
    )
    // 解決記録を残す（以後は自動命名で Nearby を叩かない）。
    placeResolutionDao.upsert(PlaceResolutionEntity(placeId, Date()))
    logger.i("Linked place $placeId to a Google place")
    return true
  }

  override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = placeRepository.nearbyPois(latitude, longitude)

  override suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace> = placeRepository.findNearbyPlaces(latitude, longitude)

  override suspend fun renamePlace(placeId: Long, name: String) {
    placeDao.updateName(placeId, name.trim().ifBlank { null }, Date())
  }

  override suspend fun updatePlaceNote(placeId: Long, note: String?) {
    placeDao.updateNote(placeId, note?.trim()?.ifBlank { null }, Date())
  }

  override suspend fun addToWishlist(placeId: Long, priority: Priority): Long {
    // 同じ場所を二重登録しない（placeId は UNIQUE）。既にあれば既存を返す。
    wishlistDao.getByPlaceId(placeId)?.let { return it.id }
    val now = Date()
    val id = wishlistDao.insert(
      WishlistEntity(
        placeId = placeId,
        priority = priority.value,
        createdAt = now,
        updatedAt = now,
      ),
    )
    logger.i("Added wishlist item $id for place $placeId")
    return id
  }

  override suspend fun updateWishlist(id: Long, priority: Priority) {
    wishlistDao.updateFields(id, priority.value, Date())
  }

  override suspend fun setVisited(placeId: Long, visited: Boolean) {
    // 行の存在＝訪問済み。既にあれば日時は上書きしない（最初に付けた日時を残す）。
    if (visited) {
      visitedPlaceDao.insert(VisitedPlaceEntity(placeId = placeId, markedAt = Date()))
    } else {
      visitedPlaceDao.deleteByPlaceId(placeId)
    }
  }

  override suspend fun fulfillWishWithoutStop(wishlistId: Long, priority: Priority, fulfilledAt: Date?): Boolean {
    val fulfilled = wishlistFulfillmentDao.fulfillWithoutStop(wishlistId, priority.value, fulfilledAt, Date())
    if (fulfilled) logger.i("Fulfilled wishlist item $wishlistId without a stop")
    return fulfilled
  }

  override suspend fun removeFromWishlist(id: Long) {
    wishlistDao.deleteById(id)
  }

  // 直近の削除の取り消し用スナップショット（1件だけ保持。次の削除で置き換わる）。
  // 画面のスナックバーは常に最新の1件しか出さないため、単一スロットで十分。
  private var lastDeletedPlace: DeletedPlaceSnapshot? = null

  override suspend fun deletePlace(placeId: Long) {
    // 立ち寄り記録（stops）は残す方針。呼び出し側で stops のある場所は削除させない（UIで非活性）。
    // place を消すと wishlist / visited_places / wishlist_fulfillments / place_resolutions / plan_items は CASCADE で消える。
    // 取り消し（Undo）で元IDのまま戻せるよう、削除前に実体を控える。
    val place = placeDao.getById(placeId) ?: return
    lastDeletedPlace = DeletedPlaceSnapshot(
      place = place,
      wishlist = wishlistDao.getByPlaceId(placeId),
      visited = visitedPlaceDao.getByPlaceId(placeId),
      fulfillments = wishlistFulfillmentDao.getByPlaceId(placeId),
      resolution = placeResolutionDao.getByPlace(placeId),
      google = googlePlaceDao.getByPlace(placeId),
      planItems = planDao.getItemsByPlace(placeId),
    )
    placeDao.deleteById(placeId)
    logger.i("Deleted place $placeId")
    val planIds = lastDeletedPlace?.planItems.orEmpty().map { it.planId }
    if (planIds.isNotEmpty()) {
      lastDeletedPlace?.planVersionIds = planHistory.recordAutoVersions(planIds, PlanVersionReason.PLACE_DELETED)
    }
  }

  override suspend fun undoLastPlaceDeletion(): Boolean {
    val snap = lastDeletedPlace ?: return false
    // FK 順に復元する: 先に place（子が参照）→ 子（明示IDのまま再挿入）。
    placeDao.insert(snap.place)
    snap.google?.let { googlePlaceDao.upsert(it) }
    snap.resolution?.let { placeResolutionDao.upsert(it) }
    snap.wishlist?.let { wishlistDao.insert(it) }
    snap.visited?.let { visitedPlaceDao.insert(it) }
    if (snap.fulfillments.isNotEmpty()) wishlistFulfillmentDao.insertAll(snap.fulfillments)
    // 計画の行は、その計画が残っていれば戻す（消した後に計画ごと消していたら戻さない）。
    for (item in snap.planItems) {
      if (planDao.getPlan(item.planId) != null) planDao.insertItem(item)
    }
    planHistory.deleteVersions(snap.planVersionIds)
    lastDeletedPlace = null
    logger.i("Undid place deletion: restored ${snap.place.id}")
    return true
  }

  /** 場所削除の取り消しに必要な実体一式（元IDのまま再挿入して復元する）。 */
  private class DeletedPlaceSnapshot(
    val place: PlaceEntity,
    val wishlist: WishlistEntity?,
    val visited: VisitedPlaceEntity?,
    val fulfillments: List<WishlistFulfillmentEntity>,
    val resolution: PlaceResolutionEntity?,
    val google: GooglePlaceEntity?,
    val planItems: List<PlanItemEntity>,
  ) {
    /** 消したことで計画に残した版（取り消すと消す → 取り消し＝無かったことにする）。 */
    var planVersionIds: List<Long> = emptyList()
  }

  private fun PlaceWithWishlist.toPlaceListItem(): PlaceListItem = PlaceListItem(
    place = Place(
      id = id,
      name = name,
      latitude = latitude,
      longitude = longitude,
      note = note,
      googleName = googleName,
      googleAddress = googleAddress,
      category = category,
      googlePlaceId = googlePlaceId,
      createdAt = createdAt,
      updatedAt = updatedAt,
    ),
    wishlistId = wishlistId,
    priority = priority?.let { Priority.fromValue(it) },
    markedVisitedAt = markedVisitedAt,
    visitCount = visitCount,
    lastStopAt = lastStopAt,
    fulfilledWishCount = fulfilledWishCount,
    lastFulfilledAt = lastFulfilledAt,
    region = PlaceRegion.of(regionCountryCode, regionPrefecture, regionCity),
    sameFacility = sameFacilityPlaceId?.let { SameFacilityPlace(it, sameFacilityName) },
    planCount = planCount,
  )
}
