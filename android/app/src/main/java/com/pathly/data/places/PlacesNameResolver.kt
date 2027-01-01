package com.pathly.data.places

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.android.libraries.places.api.net.PlacesStatusCodes
import com.google.android.libraries.places.api.net.SearchNearbyRequest
import com.pathly.domain.place.NearbyFacilityChoice
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 座標から近くの施設名を取得する（Places SDK for Android / New）。
 * 詳細は docs/designs/places-and-stops.md を参照。
 *
 * 結果は [Outcome] で 3 通りを区別する:
 *  - [Outcome.Found]        … POI が見つかった（places 更新＋解決ログに googlePlaceId）
 *  - [Outcome.NoMatch]      … オンラインで叩いたが決められる POI 無し（無い・競っている → [NearbyFacilityChoice]。
 *    解決ログに null 行＝自動では二度と叩かない）
 *  - [Outcome.NotAttempted] … 未実施（オフライン・未初期化・例外）。解決ログを残さず、アウトボックスが後で引き直す
 */
@Singleton
class PlacesNameResolver @Inject constructor(
  @param:ApplicationContext private val context: Context,
) {
  private val logger = Logger("PlacesNameResolver")

  sealed interface Outcome {
    data class Found(
      val name: String?,
      val address: String?,
      val category: PlaceCategory?,
      val googlePlaceId: String,
      // 施設の正確な座標（LOCATION）。暫定 GPS 座標を置き換えるために使う。取れなければ null。
      val latitude: Double?,
      val longitude: Double?,
    ) : Outcome

    data object NoMatch : Outcome

    data object NotAttempted : Outcome
  }

  private val client: PlacesClient? by lazy {
    try {
      if (Places.isInitialized()) Places.createClient(context) else null
    } catch (e: Exception) {
      logger.w("Failed to create PlacesClient", e)
      null
    }
  }

  suspend fun resolve(latitude: Double, longitude: Double): Outcome = withContext(Dispatchers.IO) {
    if (!isOnline()) return@withContext Outcome.NotAttempted
    val placesClient = client ?: return@withContext Outcome.NotAttempted
    try {
      val circle = CircularBounds.newInstance(LatLng(latitude, longitude), SEARCH_RADIUS_METERS)
      val request = SearchNearbyRequest.builder(circle, PLACE_DETAIL_FIELDS)
        .setMaxResultCount(AUTO_CANDIDATE_COUNT)
        .setRankPreference(SearchNearbyRequest.RankPreference.DISTANCE)
        .build()

      val response = Tasks.await(placesClient.searchNearby(request))
      val here = Coordinate(latitude, longitude)
      val chosen = NearbyFacilityChoice.choose(
        response.places,
        categoryCode = { it.primaryType },
        distanceMeters = { place -> place.location?.let { Geo.distanceMeters(here.latitude, here.longitude, it.latitude, it.longitude) } },
      )
      chosen?.toOutcome() ?: Outcome.NoMatch
    } catch (e: Exception) {
      logger.w("searchNearby failed", e)
      Outcome.NotAttempted
    }
  }

  /**
   * ID（地図のアイコンの ID でもよい）の施設を引く。返る ID は Places API のもので、渡した ID と違うことがある（→ adr/0083）。
   * その ID の施設がもう無ければ [Outcome.NoMatch]（引き直しても見つからない）、それ以外の失敗は [Outcome.NotAttempted]（後で引き直す）。
   */
  suspend fun resolveById(placeId: String): Outcome = withContext(Dispatchers.IO) {
    if (!isOnline()) return@withContext Outcome.NotAttempted
    val placesClient = client ?: return@withContext Outcome.NotAttempted
    try {
      Tasks.await(placesClient.fetchPlace(FetchPlaceRequest.newInstance(placeId, PLACE_DETAIL_FIELDS)), FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS).place.toOutcome()
    } catch (e: Exception) {
      logger.w("fetchPlace by id failed", e)
      if ((e.cause as? ApiException)?.statusCode in GONE_STATUS_CODES) Outcome.NoMatch else Outcome.NotAttempted
    }
  }

  private fun Place.toOutcome(): Outcome {
    val googlePlaceId = id?.takeIf { it.isNotBlank() } ?: return Outcome.NoMatch
    return Outcome.Found(
      name = displayName?.takeIf { it.isNotBlank() },
      address = formattedAddress?.takeIf { it.isNotBlank() },
      category = toPlaceCategory(),
      googlePlaceId = googlePlaceId,
      latitude = location?.latitude,
      longitude = location?.longitude,
    )
  }

  /**
   * 座標の近くの POI 候補を**複数**返す（距離が近い順）。手動追加で「候補から選ぶ」ために使う。
   * 最寄り1件だけの [resolve] と違い、隣接する別の店（例: 富士そば/日高屋）を取り違えないよう
   * ユーザーに選ばせる。オフライン・失敗時は空リスト。
   */
  suspend fun searchNearbyCandidates(
    latitude: Double,
    longitude: Double,
    maxResults: Int = 6,
  ): List<PlaceSearchResult> = withContext(Dispatchers.IO) {
    if (!isOnline()) return@withContext emptyList()
    val placesClient = client ?: return@withContext emptyList()
    try {
      val circle = CircularBounds.newInstance(LatLng(latitude, longitude), CANDIDATE_RADIUS_METERS)
      val request = SearchNearbyRequest.builder(circle, PLACE_DETAIL_FIELDS)
        .setMaxResultCount(maxResults.coerceIn(1, 20))
        .setRankPreference(SearchNearbyRequest.RankPreference.DISTANCE)
        .build()

      val response = Tasks.await(placesClient.searchNearby(request))
      response.places.mapNotNull { place ->
        val id = place.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val loc = place.location
        PlaceSearchResult(
          googlePlaceId = id,
          name = place.displayName?.takeIf { it.isNotBlank() },
          address = place.formattedAddress?.takeIf { it.isNotBlank() },
          category = place.toPlaceCategory(),
          latitude = loc?.latitude ?: latitude,
          longitude = loc?.longitude ?: longitude,
        )
      }
    } catch (e: Exception) {
      logger.w("searchNearby candidates failed", e)
      emptyList()
    }
  }

  /** インターネット接続が有効か。オフラインなら Places を叩かず [Outcome.NotAttempted] にする。 */
  private fun isOnline(): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  companion object {
    private const val SEARCH_RADIUS_METERS = 50.0

    // 除く業種と、競っているかを見るために、最寄りの 1 件でなく複数引く（1 回の呼び出しなので料金は変わらない）。
    private const val AUTO_CANDIDATE_COUNT = 10

    /** その ID の施設が無い（閉店・ID が変わった・壊れた ID）。引き直しても変わらない。 */
    private val GONE_STATUS_CODES = setOf(PlacesStatusCodes.NOT_FOUND, PlacesStatusCodes.INVALID_REQUEST)

    // 候補検索は取り違えを避けるため少し広めに取り、複数件から選ばせる。
    private const val CANDIDATE_RADIUS_METERS = 80.0
  }
}
