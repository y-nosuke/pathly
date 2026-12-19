package com.pathly.domain.place

import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.UnitOfWorkScope
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所の確保（ドメインサービス → docs/designs/domain-model.md の「場所」・docs/specs/places.md）。立ち寄り・登録の行き先の場所を、
 * 既存の場所に寄せるか、無ければ作る。**場所を作る道はここだけ**（作ると [PlaceCreated] が出る）。
 *
 * 寄せ方（どれか 1 つ）:
 * - 施設が分かっている → その施設を持つ場所（施設の同一性。座標では寄せない＝隣の店に相乗りしない → adr/0025）
 * - 必ず新しく作る（地図の空き地点を指した・近接確認で「新規」を選んだ）
 * - それ以外 → [SAME_PLACE_RADIUS_METERS] 以内の場所（GPS の誤差を吸う → adr/0023）
 *
 * 複数の場所を探して決めるので集約の外に置く。Unit of Work の中から呼び、寄せた・作った場所を保存する（何も変えなければ保存しない）。
 */
@Singleton
class PlaceAllocation @Inject constructor(
  private val places: PlaceRepository,
  private val queries: PlaceAllocationQueries,
  private val clock: Clock,
) {

  /** 記録中に検出した滞在の場所（座標で寄せ、無ければ検出の場所を作る。名前は後で自動で引く）。 */
  suspend fun forDetectedStay(scope: UnitOfWorkScope, center: Coordinate): AllocatedPlace = scope.allocate(center, googlePlaceId = null, newPlace = false, PlaceSource.DETECTED) { _, _ -> false }

  /**
   * 再解析の候補の場所。施設が分かっていれば（[facility]）施設の同一性で、無ければ座標で寄せ、無ければ検出の場所を作る（アンカーは検出した重心 → adr/0023）。
   * まだ解決の記録が無い場所には、検出のときに引いた施設を焼き込む（Places を二度引かない）。施設をほかの場所がもう持っていれば焼き込まず、
   * 解決の記録だけ付ける。
   */
  suspend fun forCandidate(scope: UnitOfWorkScope, center: Coordinate, facility: FacilityLink?): AllocatedPlace = scope.allocate(center, facility?.googlePlaceId, newPlace = false, PlaceSource.DETECTED) { place, now ->
    when {
      facility == null || place.resolution != null -> false

      place.facility == null && queries.loadPlaceHolding(facility.googlePlaceId).let { it == null || it == place.id } -> {
        place.linkFacility(facility, now)
        true
      }

      else -> place.markFacilityResolved(now)
    }
  }

  /**
   * 自分で選んだ場所（手で足す立ち寄り・今ここを立ち寄り・選び直し・場所の登録）。寄せた場所は自動の回収から守る（DETECTED → USER）。
   *
   * @param anchor 新しく作るときのアンカー（押した地点・現在地・施設の座標）。
   * @param facility 選んだ施設。施設の同一性で寄せ、施設名がまだ分かっていない場所に紐付ける。
   * @param name 自分で付けた名前。未命名の場所にだけ付ける（ほかの場面で付けた名前を上書きしない）。
   * @param newPlace 寄せずに必ず新しく作る（施設を選んだときは施設で寄せるので見ない）。
   * @param markResolved 解決の記録を付けて、以後の自動の名前の解決から外す（自分で名前・施設を決めた印）。
   */
  suspend fun forUser(
    scope: UnitOfWorkScope,
    anchor: Coordinate,
    facility: FacilityLink?,
    name: PlaceName?,
    newPlace: Boolean,
    markResolved: Boolean,
  ): AllocatedPlace = scope.allocate(anchor, facility?.googlePlaceId, newPlace, PlaceSource.USER) { place, now ->
    // 全部を呼ぶ（|| で途中を飛ばさない）。
    listOf(
      place.claimByUser(),
      place.nameIfUnnamed(name, now),
      facility?.let { place.linkFacilityIfUnnamed(it, now) } ?: false,
      markResolved && place.markFacilityResolved(now),
    ).any { it }
  }

  /**
   * 自分で選んだ既存の場所（「今ここを立ち寄り」で登録済みの場所を選んだ）。作らず、名前も施設も変えず、自動の回収からだけ守る（DETECTED → USER）。
   * 場所が無ければ（選んでいる間に消された）例外。
   */
  suspend fun forExisting(scope: UnitOfWorkScope, placeId: PlaceId): AllocatedPlace = with(scope) {
    val place = checkNotNull(load(places, placeId)) { "place not found: ${placeId.value}" }
    if (place.claimByUser()) save(places, place)
    AllocatedPlace(place.id, created = false)
  }

  /**
   * 寄せ先を探し、無ければ作り、[apply] で直して保存する。[apply] は何か変えたら true を返す。
   * 寄せた場所を何も変えなければ保存しない（取り消しの控えを、変えていない場所で捨てないため）。
   */
  private suspend fun UnitOfWorkScope.allocate(
    anchor: Coordinate,
    googlePlaceId: String?,
    newPlace: Boolean,
    source: PlaceSource,
    apply: suspend (Place, Instant) -> Boolean,
  ): AllocatedPlace {
    val now = clock.instant()
    val existing = when {
      googlePlaceId != null -> queries.loadPlaceHolding(googlePlaceId)
      newPlace -> null
      else -> queries.loadFirstPlaceWithin(anchor, SAME_PLACE_RADIUS_METERS)
    }?.let { load(places, it) }
    val place = existing ?: Place.create(anchor, source, now)
    val changed = apply(place, now)
    if (existing == null || changed) save(places, place)
    return AllocatedPlace(place.id, created = existing == null)
  }

  companion object {
    /** 同じ場所とみなす距離（座標で寄せるとき → adr/0023）。 */
    const val SAME_PLACE_RADIUS_METERS = 30.0
  }
}

/** 確保した場所。[created] はこの確保で新しく作ったか（今ここを立ち寄りで、やめたときに片付けるかを決める）。 */
data class AllocatedPlace(val placeId: PlaceId, val created: Boolean)
