package com.pathly.data.places

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompleteSessionToken
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.model.PlaceTypes
import com.google.android.libraries.places.api.model.RectangularBounds
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import com.pathly.domain.gateway.MapRegion
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.shared.GeoBounds
import com.pathly.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * キーワードから場所を検索する（[PlaceSearch] の Places SDK for Android / New による実装）。
 * Autocomplete（候補）→ fetchPlace（確定）をセッショントークンでまとめて課金を最小化する。
 * 詳細は docs/designs/wishlist.md を参照。
 *
 * 課金最小化: 1回の検索セッション（[startSession]〜[fetch]）で1トークンを共有し、
 * 候補入力は何度打っても、確定した1件だけ [fetch] する。オフライン時は叩かない。
 */
@Singleton
class PlacesTextSearcher @Inject constructor(
  @param:ApplicationContext private val context: Context,
  private val nameResolver: PlacesNameResolver,
) : PlaceSearch {
  private val logger = Logger("PlacesTextSearcher")

  private val client: PlacesClient? by lazy {
    try {
      if (Places.isInitialized()) Places.createClient(context) else null
    } catch (e: Exception) {
      logger.w("Failed to create PlacesClient", e)
      null
    }
  }

  @Volatile
  private var sessionToken: AutocompleteSessionToken? = null

  // 直近の fetch 結果を1件だけ控える。同じ placeId を続けて引くとき（場所シートのプレビュー表示 →
  // 同じ場所の登録）に Places を二度叩かないための最小キャッシュ。
  @Volatile
  private var lastFetch: Pair<String, PlaceSearchResult>? = null

  /** 検索画面を開いたときに呼ぶ。新しいセッショントークンを用意する。 */
  override fun startSession() {
    sessionToken = AutocompleteSessionToken.newInstance()
  }

  /**
   * キーワードの候補（Autocomplete）を返す。オフライン・未初期化・失敗時は空リスト。
   * [locationBias] を渡すと、その範囲の中の候補を優先する（範囲の外も出る。料金は変わらない）。
   * 種類では絞らず、施設と地域を 1 回で取る（候補ごとの [PlacePrediction.isRegion] で見分ける）。
   * [regionsOnly] なら地域（国・都道府県・市区町村・郵便番号など）だけに絞る（立ち寄りの追加中の記録画面の検索窓）。
   */
  override suspend fun predict(
    query: String,
    locationBias: GeoBounds?,
    regionsOnly: Boolean,
  ): List<PlacePrediction> = withContext(Dispatchers.IO) {
    if (query.isBlank() || !isOnline()) return@withContext emptyList()
    val placesClient = client ?: return@withContext emptyList()
    val token = sessionToken ?: AutocompleteSessionToken.newInstance().also { sessionToken = it }
    try {
      val builder = FindAutocompletePredictionsRequest.builder()
        .setQuery(query)
        .setSessionToken(token)
      // 東経 180 度をまたぐ範囲は南西・北東の 2 点で表せないので、寄せずに探す。
      locationBias?.takeUnless { it.crossesAntimeridian }?.let {
        builder.setLocationBias(RectangularBounds.newInstance(LatLng(it.south, it.west), LatLng(it.north, it.east)))
      }
      if (regionsOnly) builder.setTypesFilter(listOf(PlaceTypes.REGIONS))
      val request = builder.build()
      val response = Tasks.await(placesClient.findAutocompletePredictions(request))
      response.autocompletePredictions.map {
        PlacePrediction(
          placeId = it.placeId,
          primaryText = it.getPrimaryText(null).toString(),
          secondaryText = it.getSecondaryText(null).toString(),
          isRegion = regionsOnly || isRegionPlaceTypes(it.types),
        )
      }
    } catch (e: Exception) {
      // 検索語は施設名そのものになりやすいので出さない（→ designs/logging.md）。
      logger.w("findAutocompletePredictions failed (query length=${query.length})", e)
      emptyList()
    }
  }

  /** 候補を確定して座標つきの結果を得る。セッションはここで終了する（トークンを破棄）。 */
  override suspend fun fetch(placeId: String): PlaceSearchResult? = withContext(Dispatchers.IO) {
    // 直近と同じ placeId なら控えを返す（Places を二度叩かない）。
    lastFetch?.let { if (it.first == placeId) return@withContext it.second }
    if (!isOnline()) return@withContext null
    val placesClient = client ?: return@withContext null
    val token = sessionToken
    try {
      val builder = FetchPlaceRequest.builder(placeId, PLACE_DETAIL_FIELDS)
      if (token != null) builder.setSessionToken(token)
      // 呼び出し側が待つのをやめたら、ここの待ちも抜ける（runInterruptible）。
      val response = runInterruptible { Tasks.await(placesClient.fetchPlace(builder.build()), FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
      val place = response.place
      val latLng = place.location ?: return@withContext null
      PlaceSearchResult(
        googlePlaceId = place.id?.takeIf { it.isNotBlank() } ?: placeId,
        name = place.displayName?.takeIf { it.isNotBlank() },
        address = place.formattedAddress?.takeIf { it.isNotBlank() },
        category = place.toPlaceCategory(),
        latitude = latLng.latitude,
        longitude = latLng.longitude,
      ).also { lastFetch = placeId to it }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logger.w("fetchPlace failed", e)
      null
    } finally {
      // セッション終了（次回は新しいトークン）。
      sessionToken = null
    }
  }

  /**
   * 地域の候補を確定して、その地域の範囲（viewport）と中心を得る。地図を移すだけなので、引くのは範囲と位置だけ
   * （施設の名前・種類は引かない＝Place Details の安い区分に収まる。名前は候補の文字を使う）。セッションはここで終了する。
   * 範囲が返らないときは、位置のまわりの決まった広さにする。位置が返らないときは範囲の中心。オフライン・失敗時は null。
   */
  override suspend fun fetchRegion(placeId: String): MapRegion? = withContext(Dispatchers.IO) {
    if (!isOnline()) return@withContext null
    val placesClient = client ?: return@withContext null
    try {
      fetchRegionOf(placesClient, placeId, sessionToken)
    } catch (e: Exception) {
      logger.w("fetchPlace (region) failed", e)
      null
    } finally {
      sessionToken = null
    }
  }

  /**
   * 地名（[RegionKey.searchQuery][com.pathly.domain.place.RegionKey.searchQuery]）から地域の範囲を引く（場所一覧の地域の見出しから地図で見るとき）。
   * 地域に絞った Autocomplete の候補のうち、[topLevel]（都道府県・国）なら都道府県・国の、そうでなければ（市区町村・都市）
   * 国でない先頭の候補を、同じセッションのまま [fetchRegion] と同じ項目で確定する（ソウルのように都市が州の段の所もあるので、
   * 都市では州の段も受ける）
   * （候補のぶんはセッションにまとまり、料金は Place Details の安い区分 1 回）。[near] の中の候補を優先する
   * （同じ名前の市を取り違えないように）。引けた地域はアプリを使っている間は覚えて、同じ地名では引き直さない。
   * 段で選ぶのは、「東京都」で探しても寄せた範囲の中の府中市が先に出ることがあるため。
   * 検索画面のセッションとは別のトークンを使う。オフライン・段の合う候補が無い・失敗時は null。
   */
  override suspend fun findRegion(query: String, topLevel: Boolean, near: GeoBounds?): MapRegion? = withContext(Dispatchers.IO) {
    regionCache[query]?.let { return@withContext it }
    if (query.isBlank() || !isOnline()) return@withContext null
    val placesClient = client ?: return@withContext null
    val token = AutocompleteSessionToken.newInstance()
    try {
      val builder = FindAutocompletePredictionsRequest.builder()
        .setQuery(query)
        .setSessionToken(token)
        .setTypesFilter(listOf(PlaceTypes.REGIONS))
      near?.takeUnless { it.crossesAntimeridian }?.let {
        builder.setLocationBias(RectangularBounds.newInstance(LatLng(it.south, it.west), LatLng(it.north, it.east)))
      }
      val prediction = Tasks.await(placesClient.findAutocompletePredictions(builder.build()))
        .autocompletePredictions.firstOrNull { matchesRegionLevel(it.types, topLevel) } ?: return@withContext null
      fetchRegionOf(placesClient, prediction.placeId, token)?.also { regionCache[query] = it }
    } catch (e: Exception) {
      // 地名は場所の住所の一部なので出さない（→ designs/logging.md）。
      logger.w("findRegion failed (query length=${query.length})", e)
      null
    }
  }

  // 地名 → 引けた地域（アプリを使っている間だけ。地域の数は高々数百）。
  private val regionCache = java.util.concurrent.ConcurrentHashMap<String, MapRegion>()

  /** 地域の範囲（viewport）と中心を引く。範囲が返らなければ位置のまわりの決まった広さ。位置も無ければ null。 */
  private fun fetchRegionOf(placesClient: PlacesClient, placeId: String, token: AutocompleteSessionToken?): MapRegion? {
    val builder = FetchPlaceRequest.builder(placeId, REGION_FIELDS)
    if (token != null) builder.setSessionToken(token)
    val place = Tasks.await(placesClient.fetchPlace(builder.build())).place
    val viewport = place.viewport
    val location = place.location ?: viewport?.center ?: return null
    val bounds = viewport?.let { v ->
      GeoBounds(v.southwest.latitude, v.southwest.longitude, v.northeast.latitude, v.northeast.longitude)
    } ?: GeoBounds(
      location.latitude - REGION_FALLBACK_HALF_SPAN_DEG,
      location.longitude - REGION_FALLBACK_HALF_SPAN_DEG,
      location.latitude + REGION_FALLBACK_HALF_SPAN_DEG,
      location.longitude + REGION_FALLBACK_HALF_SPAN_DEG,
    )
    return MapRegion(placeId = place.id?.takeIf { it.isNotBlank() } ?: placeId, bounds = bounds, latitude = location.latitude, longitude = location.longitude)
  }

  private fun isOnline(): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = nameResolver.searchNearbyCandidates(latitude, longitude)
}

/**
 * Autocomplete の候補の種類（`types`）が地域か。`establishment` が付いていれば施設、
 * 地域の種類（`(regions)` で絞ったときに出るもの）が付いていれば地域、どちらでもなければ施設とみなす。
 */
internal fun isRegionPlaceTypes(types: Collection<String>): Boolean = PlaceTypes.ESTABLISHMENT !in types && types.any { it in REGION_PLACE_TYPES }

/**
 * 地域の候補の種類（`types`）が、探している段に合うか。[topLevel]（都道府県・国）なら国か都道府県（州）の段、
 * そうでなければ（市区町村・都市）国でないもの。
 */
internal fun matchesRegionLevel(types: Collection<String>, topLevel: Boolean): Boolean = if (topLevel) {
  PlaceTypes.COUNTRY in types || PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_1 in types
} else {
  PlaceTypes.COUNTRY !in types
}

private val REGION_PLACE_TYPES = setOf(
  PlaceTypes.COUNTRY,
  PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_1,
  PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_2,
  PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_3,
  PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_4,
  PlaceTypes.ADMINISTRATIVE_AREA_LEVEL_5,
  PlaceTypes.LOCALITY,
  PlaceTypes.SUBLOCALITY,
  PlaceTypes.SUBLOCALITY_LEVEL_1,
  PlaceTypes.SUBLOCALITY_LEVEL_2,
  PlaceTypes.SUBLOCALITY_LEVEL_3,
  PlaceTypes.SUBLOCALITY_LEVEL_4,
  PlaceTypes.SUBLOCALITY_LEVEL_5,
  PlaceTypes.POSTAL_CODE,
  PlaceTypes.POSTAL_TOWN,
  PlaceTypes.COLLOQUIAL_AREA,
)

private val REGION_FIELDS = listOf(Place.Field.ID, Place.Field.LOCATION, Place.Field.VIEWPORT)

/** 施設の詳細を待つ上限。地図のアイコンを押したとき、これを待ってから登録のシートを出す（弱い電波で待たせ続けない → adr/0083）。 */
internal const val FETCH_TIMEOUT_SECONDS = 10L

// 範囲が返らない地域で、位置のまわりに取る広さ（緯度・経度の半幅。約 2km 四方）。
private const val REGION_FALLBACK_HALF_SPAN_DEG = 0.01
