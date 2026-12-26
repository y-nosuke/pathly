package com.pathly.presentation.stops

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.usecase.StopPlaceChoice

/**
 * 立ち寄りの場所を選ぶシート（「今ここを立ち寄り」・「場所を選び直す」）の状態（→ docs/specs/stops.md の「場所を選ぶシート」）。
 * シートの一覧からも、地図のタップからも選ぶので、画面が持ち（[ManualStopOrigin.picksPlace] の間だけ）、シートと地図の両方から読み書きする。
 *
 * 選べるのは「登録済みの場所・施設・新しい場所」のどれか 1 つ（[PlaceChoice]）。距離はいつも [origin]（立ち寄りの地点）から測る。
 * 問い合わせが要る操作（地図の施設が登録済みの場所に付いているか・空き地点の近くに隠れた場所があるか・このエリアで探す）は、
 * 選んだ時点ですぐ選びを変え、問い合わせは pending に置いてシート（[StopPlacePickerSheet]）が引く。
 *
 * @param origin 立ち寄りの地点（今ここなら押した地点、選び直しなら今の場所）。距離の基準で、新しい場所を作る既定の地点。
 */
@Stable
class StopPlacePickerState(val origin: Coordinate) {
  /** いまの場所（選び直しのとき。先頭に「いまの場所」として出し、既定で選ぶ）。 */
  var current by mutableStateOf<NearbyPlace?>(null)
    private set

  /** 一覧の登録済みの場所（いまの場所が先頭）。 */
  var places by mutableStateOf<List<NearbyPlace>>(emptyList())
    private set

  /** 引いた施設の候補（null = 読込中）。登録済みの場所と同じ施設は [facilities] で外して見せる。 */
  private var fetchedFacilities by mutableStateOf<List<FacilityOption>?>(null)

  /** 選んでいるもの。 */
  var choice by mutableStateOf<PlaceChoice?>(null)
    private set

  /** 新しい場所の名前（任意）。 */
  var newPlaceName by mutableStateOf("")

  /** 地図の空き地点を指したときの地点（新しい場所をそこに作る）。null なら [origin]。 */
  var newPlaceAt by mutableStateOf<Coordinate?>(null)
    private set

  /** 開いたときの登録済みの場所を引き終えたか（引き終える前に確定して、黙って新しい場所にしないため）。 */
  var placesLoaded by mutableStateOf(false)
    private set

  /** 「このエリアで探す」の頼み（シートが引く）。 */
  var areaRequest by mutableStateOf<AreaRequest?>(null)
    private set

  /** 「このエリアで探した」あと。開いたときの読み込みが遅れて届いても、エリアの一覧を上書きしない。 */
  private var areaSearched = false

  /** 地図の施設・名前の検索で選んだ施設が、一覧に無い登録済みの場所に付いていないかの問い合わせ（シートが引く）。 */
  var facilityLookup by mutableStateOf<PickedFacility?>(null)
    private set

  /** 地図の空き地点の近くに、地図に見えていない場所が無いかの問い合わせ（シートが引く）。 */
  var pointCheck by mutableStateOf<Coordinate?>(null)
    private set

  /** 空き地点の近くの隠れた場所。紐付けるか新しい場所にするかを聞く（近接確認）。 */
  var nearbyPrompt by mutableStateOf<RegisteredPlace?>(null)
    private set

  /** 一覧に出す施設の候補。登録済みの場所（一覧にあるもの）と同じ施設は外す（同じ場所が 2 つの行に並ばないように）。 */
  val facilities: List<FacilityOption>?
    get() {
      val held = places.mapNotNullTo(mutableSetOf()) { it.googlePlaceId }
      return fetchedFacilities?.filterNot { (it.facility as? PickedFacility.Confirmed)?.googlePlaceId in held }
    }

  /** 選んだ場所の地点（地図に印を出す）。何も選んでいなければ null。 */
  val pickedCoordinate: Coordinate?
    get() = when (val c = choice) {
      is PlaceChoice.Existing -> Coordinate(c.place.latitude, c.place.longitude)
      is PlaceChoice.Facility -> Coordinate(c.option.latitude, c.option.longitude)
      PlaceChoice.New -> newPlaceAt ?: origin
      null -> null
    }

  /** 開いたとき: いまの場所があれば先頭に出して選んでおく（選び直し）。 */
  fun open(current: NearbyPlace?) {
    this.current = current
    places = listOfNotNull(current)
    choice = current?.let(PlaceChoice::Existing)
  }

  /** 開いたときの登録済みの場所が引けた。何も選んでいなければ、先頭（いちばん先に登録した場所）を選ぶ。 */
  fun onNearbyPlacesLoaded(loaded: List<NearbyPlace>) {
    if (!areaSearched) places = merge(places, loaded)
    if (choice == null) choice = places.firstOrNull()?.let(PlaceChoice::Existing)
    placesLoaded = true
  }

  /** 施設の候補が引けた。引いている間に選んだ施設は、消さずに先頭に残す（選んだものが見えなくならないように）。 */
  fun onFacilitiesLoaded(loaded: List<PlaceSearchResult>) {
    if (!areaSearched) showFacilities(loaded)
  }

  private fun showFacilities(loaded: List<PlaceSearchResult>) {
    val picked = (choice as? PlaceChoice.Facility)?.option
    fetchedFacilities = listOfNotNull(picked) + loaded.map { it.toFacilityOption() }.filterNot { it.facility.lookupId == picked?.facility?.lookupId }
  }

  /** 一覧で選ぶ。 */
  fun choose(choice: PlaceChoice) {
    this.choice = choice
  }

  /** 新しい場所を選ぶ（一覧の行・名前欄）。地図で指した地点はそのまま。 */
  fun chooseNew() {
    choice = PlaceChoice.New
  }

  /**
   * 施設を選ぶ（一覧・名前の検索・地図の施設）。一覧の登録済みの場所に同じ施設が付いていれば、その場所を選ぶ。
   * そうでなければ施設を選び、一覧に無い場所に付いていないかを問い合わせる（付いていれば [onFacilityHolder] で場所に替える）。
   * 地図のアイコンの ID は一覧の場所と比べられないので、いつも問い合わせる（→ adr/0083）。
   */
  fun chooseFacility(option: FacilityOption) {
    val facility = option.facility
    places.firstOrNull { facility is PickedFacility.Confirmed && it.googlePlaceId == facility.googlePlaceId }?.let {
      choice = PlaceChoice.Existing(it)
      return
    }
    fetchedFacilities = listOf(option) + (fetchedFacilities?.filterNot { it.facility.lookupId == facility.lookupId } ?: emptyList())
    choice = PlaceChoice.Facility(option)
    facilityLookup = facility
  }

  /** [facilityLookup] の答え。その施設を持つ登録済みの場所があれば一覧に足して選ぶ（施設を選んだままのときだけ）。 */
  fun onFacilityHolder(facility: PickedFacility, holder: NearbyPlace?) {
    if (facilityLookup == facility) facilityLookup = null
    holder ?: return
    // 登録済みの場所の行に替わるので、施設の行は外す（アイコンの ID では [facilities] が同じ施設と分からない）。
    fetchedFacilities = fetchedFacilities?.filterNot { it.facility == facility }
    places = merge(places, listOf(holder))
    if ((choice as? PlaceChoice.Facility)?.option?.facility == facility) choice = PlaceChoice.Existing(places.first { it.placeId == holder.placeId })
  }

  /**
   * 地図をタップした（シートが出ている間は、場所シートを開かずにこれを選ぶ → docs/specs/map.md の「場所を選んでいる間」）。
   * - 施設 → その施設（登録済みの場所に付いていればその場所）
   * - 登録済みの場所のマーカー・立ち寄りのピン → その場所（一覧に無ければ先頭に足す）
   * - 空き地点 → その地点の新しい場所（近くに隠れた場所が無いかを問い合わせる）
   */
  fun pickOnMap(target: ManualStopTarget) {
    when (val o = target.origin) {
      is ManualStopOrigin.Poi -> chooseFacility(FacilityOption(o.facility, category = null, latitude = target.latitude, longitude = target.longitude))

      is ManualStopOrigin.ExistingPlace -> {
        val listed = places.firstOrNull { it.placeId == o.placeId }
        val place = listed ?: NearbyPlace(
          placeId = o.placeId,
          name = o.name,
          latitude = target.latitude,
          longitude = target.longitude,
          distanceMeters = distanceFromOrigin(target.latitude, target.longitude),
        )
        if (listed == null) places = merge(places, listOf(place))
        choice = PlaceChoice.Existing(place)
      }

      else -> pickPoint(target)
    }
  }

  private fun pickPoint(target: ManualStopTarget) {
    val point = Coordinate(target.latitude, target.longitude)
    newPlaceAt = point
    choice = PlaceChoice.New
    pointCheck = point
  }

  /** [pointCheck] の答え。地図に見えていない場所が近くにあれば、紐付けるか聞く。 */
  fun onPointChecked(point: Coordinate, hidden: RegisteredPlace?) {
    if (pointCheck == point) pointCheck = null
    // 答えが来る前に別のものを選んでいたら聞かない。
    if (hidden != null && choice == PlaceChoice.New && newPlaceAt == point) nearbyPrompt = hidden
  }

  /** 近接確認で「紐付け」: その場所を選ぶ。 */
  fun linkNearby() {
    val hidden = nearbyPrompt ?: return
    nearbyPrompt = null
    pickOnMap(ManualStopTarget(hidden.latitude, hidden.longitude, ManualStopOrigin.ExistingPlace(hidden.placeId, hidden.name)))
  }

  /** 近接確認で「新しい場所」: 指した地点の新しい場所のまま。 */
  fun keepNew() {
    nearbyPrompt = null
  }

  /** 「このエリアで探す」を押した（[area] は地図に映っている範囲、[center] は地図の中心）。 */
  fun searchArea(area: GeoBounds, center: Coordinate) {
    areaSearched = true
    areaRequest = AreaRequest(area, center)
    fetchedFacilities = null
  }

  /**
   * [request] の答え。一覧をその範囲の場所・施設に入れ替える。いまの場所と選んでいるものは消さずに残す
   * （選んだものが見えなくならないように）。
   */
  fun onAreaLoaded(request: AreaRequest, loadedPlaces: List<NearbyPlace>, loadedFacilities: List<PlaceSearchResult>) {
    if (areaRequest != request) return
    areaRequest = null
    val chosenPlace = (choice as? PlaceChoice.Existing)?.place
    places = merge(emptyList(), listOfNotNull(current, chosenPlace) + loadedPlaces)
    fetchedFacilities = null
    showFacilities(loadedFacilities)
  }

  /** 確定する場所。何も選んでいなければ新しい場所（名前は後で自動で付く）。 */
  fun toStopPlaceChoice(): StopPlaceChoice = when (val c = choice) {
    is PlaceChoice.Existing -> StopPlaceChoice.Existing(c.place.placeId)
    is PlaceChoice.Facility -> StopPlaceChoice.Facility(c.option.facility, c.option.latitude, c.option.longitude)
    PlaceChoice.New, null -> StopPlaceChoice.New(newPlaceName.trim().ifBlank { null }, at = newPlaceAt)
  }

  private fun distanceFromOrigin(latitude: Double, longitude: Double) = Geo.distanceMeters(latitude, longitude, origin.latitude, origin.longitude)

  /** [base] の後ろに、まだ無い [added] を足す（同じ場所は 1 行）。 */
  private fun merge(base: List<NearbyPlace>, added: List<NearbyPlace>): List<NearbyPlace> {
    val seen = base.mapTo(mutableSetOf()) { it.placeId }
    return base + added.filter { seen.add(it.placeId) }
  }

  /** 「このエリアで探す」の頼み。 */
  data class AreaRequest(val area: GeoBounds, val center: Coordinate)
}

/** 場所を選ぶシートの施設の行（近くの施設・名前の検索・地図のアイコン）。座標は施設のもの。 */
data class FacilityOption(val facility: PickedFacility, val category: PlaceCategory?, val latitude: Double, val longitude: Double)

fun PlaceSearchResult.toFacilityOption() = FacilityOption(toPickedFacility(), category, latitude, longitude)

/** 場所を選ぶシートで選んでいるもの（どれか 1 つ。混ぜない）。 */
sealed interface PlaceChoice {
  data class Existing(val place: NearbyPlace) : PlaceChoice
  data class Facility(val option: FacilityOption) : PlaceChoice
  data object New : PlaceChoice
}
