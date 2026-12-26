package com.pathly.presentation.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.MarkerState
import com.pathly.R
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapMarker
import com.pathly.presentation.common.MapPinMarker
import com.pathly.presentation.common.MarkerIconCache
import com.pathly.presentation.common.RegisteredPlaceSingleMarker
import com.pathly.presentation.common.rememberMarkerIconCache
import com.pathly.ui.theme.PathlyMapColors
import kotlin.uuid.Uuid

/**
 * 検索で選んだ施設が登録済みかを引いた結果。[checked] になるまでは印を出さない（青いピンから入れ替わってちらつかないように）。
 * [place] は登録済みならその場所（地図の印に使う。登録済みの場所の一覧にまだ入っていなければ null）。
 */
internal data class SearchPickState(val checked: Boolean, val place: RegisteredPlace?)

/**
 * 検索で選んだ施設 [result] を持つ登録済みの場所を引く。[places] は画面が持つ全部の登録済みの場所
 * （レイヤーの表示や絞り込みに関わらない）。[onFindRegistered] は場所のシートと同じもの。
 */
@Composable
internal fun rememberSearchPick(
  result: PlaceSearchResult?,
  places: List<RegisteredPlace>,
  onFindRegistered: suspend (PickedFacility) -> SameFacilityPlace?,
): SearchPickState {
  val facility = result?.toPickedFacility()
  // produceState は対象が替わっても前の値が残るので、施設ごとに作り直す（前の施設の答えで印を出さない）。
  val holder by key(facility) {
    produceState<Pair<Boolean, Uuid?>>((facility == null) to null) {
      if (facility != null) {
        // 引けなかったら未登録の扱い（場所のシートも登録のシートを出す）。
        value = true to runCatching { onFindRegistered(facility) }.getOrNull()?.placeId
      }
    }
  }
  val (checked, placeId) = holder
  return SearchPickState(checked, placeId?.let { id -> places.firstOrNull { it.placeId == id } })
}

/**
 * 検索で選んだ施設の地図の印（地図に施設のアイコンが無いこともあるので示す）。
 * 未登録なら青い「＋」のピン（これから登録するもの）、登録済みならその場所の丸い印（レイヤーの「登録済みの場所」と同じ見た目・
 * その場所の位置。ほかの印に紛れないよう手前に出し、名前の吹き出しも出す）。登録済みかを引き終わるまでは出さない。
 */
@Composable
@GoogleMapComposable
internal fun SearchPickMarker(
  result: PlaceSearchResult,
  pick: SearchPickState,
  infoWindow: MapInfoWindowState,
  icons: MarkerIconCache = rememberMarkerIconCache(),
) {
  if (!pick.checked) return
  val registered = pick.place
  if (registered != null) {
    RegisteredPlaceSingleMarker(registered, icons, infoWindow, highlighted = true)
    return
  }
  val position = remember(result.latitude, result.longitude) { LatLng(result.latitude, result.longitude) }
  val markerState = remember(position) { MarkerState(position = position) }
  MapMarker(
    "search-pick",
    position.latitude,
    position.longitude,
    infoWindow = infoWindow,
    state = markerState,
    title = result.name,
    bubbleColor = PathlyMapColors.Picked,
  ) {
    MapPinMarker(bg = PathlyMapColors.Picked, glyph = R.drawable.ic_add)
  }
}
