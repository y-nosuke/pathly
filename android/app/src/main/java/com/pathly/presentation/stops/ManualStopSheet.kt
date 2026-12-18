package com.pathly.presentation.stops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.usecase.LiveStopPlace
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.PlaceNameSearchField
import com.pathly.presentation.common.SheetFormLayout
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 手動で立ち寄りを追加するときの「起点」。**どこから始めたか**で出す内容が変わる。
 *
 * 以前は記録画面が地点の座標（LatLng）しか持たず、POI をタップしても名前と placeId を
 * 捨てていた。そのため下流で起点を区別できず、施設を選んだ直後なのに「近くの候補から
 * 選び直す」リストが出ていた。起点を型で持つことでこれを無くす。
 */
sealed interface ManualStopOrigin {
  /** 地図の POI をタップした。施設は確定しているので候補は出さない。 */
  data class Poi(val name: String?, val googlePlaceId: String?) : ManualStopOrigin

  /** 地図の何もない場所をタップした。候補は出さず、名前は任意入力。 */
  data object MapPoint : ManualStopOrigin

  /** 「今ここ」。地点を指していないので、近くの施設候補から選ばせる。 */
  data object CurrentLocation : ManualStopOrigin

  /** 地図の登録済みマーカーから。既存の場所へ紐付ける（新しい場所は作らない）。 */
  data class ExistingPlace(val placeId: Uuid, val name: String?) : ManualStopOrigin
}

/** 手動追加の対象（座標＋起点）。画面側はこれ 1 つを持てばよい。 */
data class ManualStopTarget(
  val latitude: Double,
  val longitude: Double,
  val origin: ManualStopOrigin,
)

/**
 * 手動追加で確定した内容。名前は出どころで分ける（[com.pathly.domain.query.PlaceView] の設計）。
 * [name] は自分で入力したぶんだけ（→ `places.name`）、施設から来た名前は [googleName]（→ `google_places.name`）。
 */
data class ManualStopInput(
  val latitude: Double,
  val longitude: Double,
  val arrivalTime: Date,
  val departureTime: Date,
  val name: String?,
  val googlePlaceId: String?,
  val googleName: String?,
)

/**
 * 手動での立ち寄り追加シート。記録画面と経路詳細で共有する。
 *
 * 地図を見ながら滞在区間を調整できるよう、[FloatingSheet]（非モーダル）で出す。
 * 近くの施設候補を出すのは [ManualStopOrigin.CurrentLocation] のときだけ。
 *
 * 施設がまだ決まっていない起点（地図の空き地点・「今ここ」）では、**名前でも探せる**ようにする。
 * 地図に POI が出ていない施設・代表点が敷地の中心にある広い施設は、地点を指すだけでは選べないため。
 *
 * 「今ここ」（[ManualStopOrigin.CurrentLocation]）は、終わった立ち寄りを足すのではなく**その場で立ち寄り中にする**ので、
 * 滞在区間は選ばせない（到着はシートを開いた時刻）。[liveStopArrival] があれば（もう立ち寄り中）、到着はそのままに場所を選び直す。
 * 場所は「登録済みの場所・施設の候補・新しい場所」のどれか 1 つを選び（[HerePlacePicker]）、確定は [onStartHere] に渡す。
 * 近くの登録済みの場所（[onFetchNearbyPlaces]）は先頭に並べ、いちばん古いもの（立ち寄り中なら今の場所 [livePlace]）を選んだ状態で開く。
 */
@Composable
fun ManualStopSheet(
  origin: ManualStopOrigin,
  latitude: Double,
  longitude: Double,
  points: List<GpsPoint>,
  onFetchCandidates: suspend (Double, Double) -> List<PlaceSearchResult>,
  onConfirm: (ManualStopInput) -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
  // 滞在区間の変更を地図のハイライトへ伝える（到着〜出発のインデックス）。
  onRangeChange: (start: Int, end: Int) -> Unit = { _, _ -> },
  // 名前での施設検索（両方そろったときだけ検索欄を出す）。座標の近くに出ない施設用。
  onSearchPredictions: (suspend (String) -> List<PlacePrediction>)? = null,
  onFetchPrediction: (suspend (String) -> PlaceSearchResult?)? = null,
  // 地図の下パディングを合わせたい画面は、自分で作った state を渡す。
  sheetState: FloatingSheetState = rememberFloatingSheetState(peekFraction = 0.5f),
  liveStopArrival: Date? = null,
  // 「今ここ」用: 近くの登録済みの場所（寄せる順）・立ち寄り中の今の場所・確定。
  onFetchNearbyPlaces: suspend (Double, Double) -> List<NearbyPlace> = { _, _ -> emptyList() },
  livePlace: NearbyPlace? = null,
  onStartHere: (arrivalTime: Date, place: LiveStopPlace) -> Unit = { _, _ -> },
) {
  // 「今ここ」は押した時刻を到着にして立ち寄り中を始める（区間は選ばない）。
  val isHere = origin is ManualStopOrigin.CurrentLocation
  val openedAt = remember(origin) { Date() }
  // 滞在区間は軌跡点のインデックスで調整する。点が2つ未満なら近傍から推定する。
  val hasRange = points.size >= 2 && !isHere
  val lastIdx = (points.size - 1).coerceAtLeast(0)
  var arrivalIdx by remember(origin, latitude, longitude, points) {
    mutableIntStateOf(if (hasRange) nearestPointIndex(points, latitude, longitude) else 0)
  }
  var departureIdx by remember(origin, latitude, longitude, points) {
    mutableIntStateOf(if (hasRange) defaultDepartureIndex(points, arrivalIdx) else 0)
  }
  val fallback = remember(latitude, longitude, points) { deriveStopWindow(points, latitude, longitude) }
  val arrival = when {
    isHere -> openedAt
    hasRange -> points[arrivalIdx].timestamp
    else -> fallback.first
  }
  val departure = when {
    isHere -> openedAt
    hasRange -> points[departureIdx].timestamp
    else -> fallback.second
  }

  LaunchedEffect(arrivalIdx, departureIdx) {
    if (hasRange) onRangeChange(arrivalIdx, departureIdx)
  }

  // 候補は「今ここ」のときだけ引く（null = 読込中）。
  var candidates by remember(origin) { mutableStateOf<List<PlaceSearchResult>?>(null) }
  var nearbyPlaces by remember(origin) { mutableStateOf(listOfNotNull(livePlace)) }
  // 「今ここ」で選んでいるもの。立ち寄り中なら今の場所、そうでなければ近くの場所が引けたら先頭を既定にする。
  var choice by remember(origin) { mutableStateOf<HereChoice?>(livePlace?.let(HereChoice::Existing)) }
  var newPlaceName by remember(origin) { mutableStateOf("") }
  // 近くの場所を引き終えるまでは始められない（既定が決まる前に押して、黙って新しい場所にしないため）。
  var nearbyLoaded by remember(origin) { mutableStateOf(false) }
  LaunchedEffect(origin, latitude, longitude) {
    if (!isHere) return@LaunchedEffect
    // 近くの登録済みの場所（端末の DB）と施設の候補（ネット）は別々に引き、待ち合わせない。
    launch {
      val places = onFetchNearbyPlaces(latitude, longitude)
      nearbyPlaces = listOfNotNull(livePlace) + places.filterNot { it.placeId == livePlace?.placeId }
      if (choice == null) choice = nearbyPlaces.firstOrNull()?.let(HereChoice::Existing)
      nearbyLoaded = true
    }
    launch {
      val fetched = onFetchCandidates(latitude, longitude)
      // 引いている間に名前で検索して選んだ施設は、消さずに先頭に残す（選んだものが見えなくならないように）。
      val picked = (choice as? HereChoice.Facility)?.result
      candidates = listOfNotNull(picked) + fetched.filterNot { it.googlePlaceId == picked?.googlePlaceId }
    }
  }

  // 名前欄は「自分で付けた名前」専用なので、施設名は初期値に入れず薄字の候補として見せる
  // （入っているかどうかで、自分で付けたのか Google の名前なのかが分かる）。
  var name by remember(origin) { mutableStateOf("") }

  // 空き地点で名前検索して選んだ施設（「今ここ」は [choice] で持つ）。
  var searchedFacility by remember(origin) { mutableStateOf<PlaceSearchResult?>(null) }

  // Google 由来の名前（POI タップならその施設、空き地点なら名前検索で選んだ施設）。「今ここ」は選んだ場所の行で見せる。
  val googleName = (searchedFacility?.name ?: (origin as? ManualStopOrigin.Poi)?.name)?.trim()?.ifBlank { null }

  FloatingSheet(state = sheetState, modifier = modifier, restoreLabel = MANUAL_STOP_RESTORE_LABEL) {
    // 見出しは場所の名前。名前欄は空で始まるので、識別はここが担う。
    SheetHeader(
      title = when {
        origin is ManualStopOrigin.ExistingPlace -> origin.name ?: "登録済みの場所"
        isHere -> if (liveStopArrival != null) "場所を選び直す" else ADD_HERE_NAME
        googleName != null -> googleName
        else -> "立ち寄りを足す"
      },
    )
    SheetFormLayout(
      actions = {
        TextButton(onClick = onCancel) { Text("やめる") }
        Button(
          enabled = !isHere || nearbyLoaded,
          onClick = {
            if (isHere) {
              onStartHere(arrival, choice.toLiveStopPlace(newPlaceName))
              return@Button
            }
            // 名前欄は空で始まるので、入力があれば自分で付けた名前。候補を書き換えずにそのまま
            // 確定したときは Google の名前と同じなので、ユーザー名としては残さない。
            // 施設との紐付け（googlePlaceId）は名前を変えても外さない。列が分かれているので
            // 「スタバだけど自分は休憩と呼ぶ」がそのまま表現でき、カテゴリ・住所も残る。
            val typed = name.trim().ifBlank { null }
            val userName = typed?.takeIf { it != googleName }
            val picked = searchedFacility
            val googleId = picked?.googlePlaceId ?: (origin as? ManualStopOrigin.Poi)?.googlePlaceId
            // 施設を選んだときはその施設の座標を使う（他経路と揃える）。
            val lat = picked?.latitude ?: latitude
            val lng = picked?.longitude ?: longitude
            onConfirm(ManualStopInput(lat, lng, arrival, departure, userName, googleId, googleName))
          },
        ) {
          Text(
            when {
              origin is ManualStopOrigin.ExistingPlace -> "この場所に足す"

              isHere -> if (liveStopArrival != null) "この場所にする" else "立ち寄り中にする"

              // 名前欄が空でも、施設の名前が使われるなら「名前を付けずに」ではない。
              googleName == null && name.isBlank() -> "名前を付けずに足す"

              else -> "足す"
            },
          )
        }
      },
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(PathlySpacing.md)) {
        // 「今ここ」で何が起きるかは、選ぶ前に読めるよう先頭に置く（選択肢と名前欄が並ぶので、下だとハーフで見えない）。
        if (isHere) {
          Text(
            text = if (liveStopArrival != null) {
              "いまの立ち寄り中の場所を選び直します（到着 ${DateFormatters.shortTime(liveStopArrival)} のまま）。"
            } else {
              "今から立ち寄り中にします。離れると立ち寄りとして残ります。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        when (origin) {
          // 既存の場所へ紐付ける。名前は編集しない（その場所のものを使う）。
          is ManualStopOrigin.ExistingPlace -> Text(
            text = "登録済みの場所に紐付けます（新しい場所は作りません）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          // 「今ここ」は地点を指していないので、近くの登録済みの場所・施設・新しい場所から 1 つ選ばせる。
          ManualStopOrigin.CurrentLocation -> HerePlacePicker(
            nearbyPlaces = nearbyPlaces,
            livePlaceId = livePlace?.placeId,
            candidates = candidates,
            choice = choice,
            onChoose = { choice = it },
            newPlaceName = newPlaceName,
            onNewPlaceNameChange = { newPlaceName = it },
          )

          // POI・空き地点は施設が確定済み（または名前なし）なので候補は出さない。
          else -> UserNameField(
            name = name,
            onNameChange = { name = it },
            googleName = googleName,
          )
        }

        // 施設がまだ決まっていない起点（空き地点・「今ここ」）は、名前でも探せるようにする。
        // 選ぶと施設が確定し、座標もその施設のものを使う（他の経路と揃う）。
        val searchable = origin is ManualStopOrigin.MapPoint || origin is ManualStopOrigin.CurrentLocation
        if (searchable && onSearchPredictions != null && onFetchPrediction != null) {
          PlaceNameSearchField(
            onSearchPredictions = onSearchPredictions,
            onFetchPrediction = onFetchPrediction,
            onPicked = { picked ->
              if (isHere) {
                // 検索で選んだ施設は候補の先頭に足して選んだ状態にする（そのまま始められる）。
                candidates = listOf(picked) + (candidates?.filterNot { it.googlePlaceId == picked.googlePlaceId } ?: emptyList())
                choice = HereChoice.Facility(picked)
              } else {
                // 空き地点: 施設が決まったものとして足す（座標は施設のもの）。
                searchedFacility = picked
              }
            },
            heading = "地図に出ていない場所は名前で検索",
          )
        }

        // 「今ここ」は区間を選ばない（説明は先頭）。
        when {
          isHere -> Unit

          hasRange -> StopRangeEditor(
            arrivalTime = arrival,
            departureTime = departure,
            arrivalIdx = arrivalIdx,
            departureIdx = departureIdx,
            lastIdx = lastIdx,
            onRangeChange = { s, e ->
              arrivalIdx = s
              departureIdx = e
            },
          )

          else -> Text(
            text = "この地点付近（滞在時間は軌跡から推定）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

/**
 * 「自分で付ける名前」の入力欄。名前欄は `places.name`（自分で付けた名前）専用なので、
 * Google 由来の名前は初期値に入れず薄字で見せ、欄が空のときだけ書き換えの導線を出す
 * （施設名を少し変えたいときに打ち直さずに済むように）。
 */
@Composable
private fun UserNameField(
  name: String,
  onNameChange: (String) -> Unit,
  googleName: String?,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier) {
    OutlinedTextField(
      value = name,
      onValueChange = onNameChange,
      label = { Text("自分で付ける名前（任意）") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )
    // 名前は見出しに出ているので、ここでは繰り返さない（1行に収める）。
    googleName?.takeIf { name.isEmpty() }?.let { candidate ->
      TextButton(
        onClick = { onNameChange(candidate) },
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
      ) {
        Text("この名前から書き換える", style = MaterialTheme.typography.labelLarge, maxLines = 1)
      }
    }
  }
}

/** 「今ここ」のシートで選んでいるもの（どれか 1 つ。混ぜない）。 */
internal sealed interface HereChoice {
  data class Existing(val place: NearbyPlace) : HereChoice
  data class Facility(val result: PlaceSearchResult) : HereChoice
  data object New : HereChoice
}

/** 選んだものを立ち寄り中の場所にする。何も選んでいなければ新しい場所（名前は後で自動で付く）。 */
internal fun HereChoice?.toLiveStopPlace(newPlaceName: String): LiveStopPlace = when (this) {
  is HereChoice.Existing -> LiveStopPlace.Existing(place.placeId)
  is HereChoice.Facility -> LiveStopPlace.Facility(result.googlePlaceId, result.name, result.latitude, result.longitude)
  HereChoice.New, null -> LiveStopPlace.New(newPlaceName.trim().ifBlank { null })
}

/**
 * 「今ここ」の場所を選ぶ: 近くの登録済みの場所（先頭）・近くの施設の候補・新しい場所（名前は任意）から 1 つ。
 * 名前欄は新しい場所の行だけにあり、フォーカスした時点で新しい場所が選ばれる（施設・登録済みの場所に名前を足して黙って捨てられる道を作らない）。
 */
@Composable
private fun HerePlacePicker(
  nearbyPlaces: List<NearbyPlace>,
  livePlaceId: Uuid?,
  candidates: List<PlaceSearchResult>?,
  choice: HereChoice?,
  onChoose: (HereChoice) -> Unit,
  newPlaceName: String,
  onNewPlaceNameChange: (String) -> Unit,
) {
  Text("場所", style = MaterialTheme.typography.labelLarge)
  Column(modifier = Modifier.selectableGroup()) {
    nearbyPlaces.forEach { place ->
      ChoiceRow(
        selected = (choice as? HereChoice.Existing)?.place?.placeId == place.placeId,
        title = place.name ?: "名前の無い場所",
        subtitle = if (place.placeId == livePlaceId) "いまの場所" else "登録済み・${place.distanceMeters.roundToInt()}m",
        onClick = { onChoose(HereChoice.Existing(place)) },
      )
    }
    if (nearbyPlaces.isNotEmpty()) {
      Text(
        "近くの施設",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = PathlySpacing.sm),
      )
    }
    when (candidates) {
      null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = PathlySpacing.xs)) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(PathlySpacing.sm))
        Text("近くの候補を検索中…", style = MaterialTheme.typography.bodySmall)
      }

      else -> {
        if (candidates.isEmpty()) {
          Text(
            text = "近くの施設は見つかりませんでした。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        candidates.forEach { poi ->
          ChoiceRow(
            selected = (choice as? HereChoice.Facility)?.result?.googlePlaceId == poi.googlePlaceId,
            title = poi.name ?: "（名称不明）",
            subtitle = poi.category?.label,
            onClick = { onChoose(HereChoice.Facility(poi)) },
          )
        }
      }
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = CHOICE_ROW_MIN_HEIGHT)
        .selectable(selected = choice == HereChoice.New, role = Role.RadioButton, onClick = { onChoose(HereChoice.New) }),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      RadioButton(selected = choice == HereChoice.New, onClick = null)
      Text("新しい場所", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = PathlySpacing.xs))
    }
    OutlinedTextField(
      value = newPlaceName,
      onValueChange = onNewPlaceNameChange,
      label = { Text("新しい場所の名前（任意）") },
      singleLine = true,
      // 字下げは行の名前の始まり（ラジオの幅＋間）にそろえ、新しい場所の行の名前欄だと分かるようにする。
      // 名前を付けようとした時点で新しい場所を作るつもりだと分かるので、打つ前のフォーカスで選ぶ。
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = CHOICE_RADIO_SIZE + PathlySpacing.xs)
        .onFocusChanged { if (it.isFocused) onChoose(HereChoice.New) },
    )
  }
}

/**
 * 畳んだシートの戻すボタンの文言。地図を広く見ながら選べるようシートは畳めるが、戻す手段が無いと
 * 見えないシートが開いたまま残って操作を見失うので、畳んだら必ずこのボタンを出す。
 */
internal const val MANUAL_STOP_RESTORE_LABEL = "▲ 立ち寄りの入力に戻る"

/** 選ぶ行の押せる高さ（Material の最小のタッチ領域）。ラジオ自体は押さず行で選ぶので、行にこの高さを持たせる。 */
private val CHOICE_ROW_MIN_HEIGHT = 48.dp

/** ラジオの大きさ（`RadioButton` に onClick を渡さないときの大きさ）。名前欄の字下げに使う。 */
private val CHOICE_RADIO_SIZE = 20.dp

/** ラジオで 1 つ選ぶ行（名前と、その下に薄字の補足）。 */
@Composable
private fun ChoiceRow(selected: Boolean, title: String, subtitle: String?, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = CHOICE_ROW_MIN_HEIGHT)
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(vertical = PathlySpacing.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null)
    Column(modifier = Modifier.padding(start = PathlySpacing.xs)) {
      Text(title, style = MaterialTheme.typography.bodyMedium)
      subtitle?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}
