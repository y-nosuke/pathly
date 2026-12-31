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
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.track.defaultDepartureIndex
import com.pathly.domain.track.deriveStopWindow
import com.pathly.domain.track.nearestPointIndex
import com.pathly.domain.usecase.StopPlaceChoice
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
  /** 地図の POI をタップした・名前で検索して施設を選んだ。施設は確定しているので候補は出さない。 */
  data class Poi(val facility: PickedFacility) : ManualStopOrigin

  /** 地図の何もない場所をタップした。候補は出さず、名前は任意入力。 */
  data object MapPoint : ManualStopOrigin

  /** 「今ここ」。地点を指していないので、場所を選ぶシート（[StopPlacePickerSheet]）で選ばせる。 */
  data object CurrentLocation : ManualStopOrigin

  /** 確定した立ち寄り [stopId] の「場所を選び直す」。場所を選ぶシートで選ばせる（[current] はいまの場所）。 */
  data class ReassignStop(val stopId: Uuid, val current: NearbyPlace) : ManualStopOrigin

  /** 地図の登録済みマーカーから。既存の場所へ紐付ける（新しい場所は作らない）。 */
  data class ExistingPlace(val placeId: Uuid, val name: String?) : ManualStopOrigin
}

/** 場所を選ぶシート（[StopPlacePickerSheet]）で場所を選ぶ起点か。この間は地図のタップがシートでの選択になる。 */
val ManualStopOrigin.picksPlace: Boolean
  get() = this is ManualStopOrigin.CurrentLocation || this is ManualStopOrigin.ReassignStop

/** 手動追加の対象（座標＋起点）。画面側はこれ 1 つを持てばよい。 */
data class ManualStopTarget(
  val latitude: Double,
  val longitude: Double,
  val origin: ManualStopOrigin,
)

/**
 * 手動追加で確定した内容。名前は出どころで分ける（[com.pathly.domain.query.PlaceView] の設計）。
 * [name] は自分で入力したぶんだけ（→ `places.name`）、施設から来た名前は [facility] が持つ。
 */
data class ManualStopInput(
  val latitude: Double,
  val longitude: Double,
  val arrivalTime: Date,
  val departureTime: Date,
  val name: String?,
  val facility: PickedFacility?,
)

/**
 * 手動での立ち寄り追加シート。記録画面と経路詳細で共有する。
 *
 * 地図を見ながら滞在区間を調整できるよう、[FloatingSheet]（非モーダル）で出す。
 * 「今ここ」・場所の選び直し（[picksPlace] な起点）はこのシートではなく [StopPlacePickerSheet] で出す。
 *
 * 施設がまだ決まっていない起点（地図の空き地点）では、**名前でも探せる**ようにする。
 * 地図に POI が出ていない施設・代表点が敷地の中心にある広い施設は、地点を指すだけでは選べないため。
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
) {
  // 滞在区間は軌跡点のインデックスで調整する。点が2つ未満なら近傍から推定する。
  val hasRange = points.size >= 2
  val lastIdx = (points.size - 1).coerceAtLeast(0)
  var arrivalIdx by remember(origin, latitude, longitude, points) {
    mutableIntStateOf(if (hasRange) nearestPointIndex(points, latitude, longitude) else 0)
  }
  var departureIdx by remember(origin, latitude, longitude, points) {
    mutableIntStateOf(if (hasRange) defaultDepartureIndex(points, arrivalIdx) else 0)
  }
  val fallback = remember(latitude, longitude, points) { deriveStopWindow(points, latitude, longitude) }
  val arrival = when {
    hasRange -> points[arrivalIdx].timestamp
    else -> fallback.first
  }
  val departure = when {
    hasRange -> points[departureIdx].timestamp
    else -> fallback.second
  }

  LaunchedEffect(arrivalIdx, departureIdx) {
    if (hasRange) onRangeChange(arrivalIdx, departureIdx)
  }

  // 名前欄は「自分で付けた名前」専用なので、施設名は初期値に入れず薄字の候補として見せる
  // （入っているかどうかで、自分で付けたのか Google の名前なのかが分かる）。
  var name by remember(origin) { mutableStateOf("") }

  // 空き地点で名前検索して選んだ施設。
  var searchedFacility by remember(origin) { mutableStateOf<PlaceSearchResult?>(null) }

  // Google 由来の名前（POI タップならその施設、空き地点なら名前検索で選んだ施設）。
  val facility = searchedFacility?.toPickedFacility() ?: (origin as? ManualStopOrigin.Poi)?.facility
  val googleName = facility?.name?.trim()?.ifBlank { null }

  FloatingSheet(state = sheetState, modifier = modifier, restoreLabel = MANUAL_STOP_RESTORE_LABEL) {
    // 見出しは場所の名前。名前欄は空で始まるので、識別はここが担う。
    SheetHeader(
      title = when {
        origin is ManualStopOrigin.ExistingPlace -> origin.name ?: "登録済みの場所"
        googleName != null -> googleName
        else -> "立ち寄りを足す"
      },
    )
    SheetFormLayout(
      actions = {
        TextButton(onClick = onCancel) { Text("やめる") }
        Button(
          onClick = {
            // 名前欄は空で始まるので、入力があれば自分で付けた名前。候補を書き換えずにそのまま
            // 確定したときは Google の名前と同じなので、ユーザー名としては残さない。
            // 施設との紐付け（facility）は名前を変えても外さない。列が分かれているので
            // 「スタバだけど自分は休憩と呼ぶ」がそのまま表現でき、カテゴリ・住所も残る。
            val typed = name.trim().ifBlank { null }
            val userName = typed?.takeIf { it != googleName }
            val picked = searchedFacility
            // 施設を選んだときはその施設の座標を使う（他経路と揃える）。
            val lat = picked?.latitude ?: latitude
            val lng = picked?.longitude ?: longitude
            onConfirm(ManualStopInput(lat, lng, arrival, departure, userName, facility))
          },
        ) {
          Text(
            when {
              origin is ManualStopOrigin.ExistingPlace -> "この場所に足す"

              // 名前欄が空でも、施設の名前が使われるなら「名前を付けずに」ではない。
              googleName == null && name.isBlank() -> "名前を付けずに足す"

              else -> "足す"
            },
          )
        }
      },
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(PathlySpacing.md)) {
        when (origin) {
          // 既存の場所へ紐付ける。名前は編集しない（その場所のものを使う）。
          is ManualStopOrigin.ExistingPlace -> Text(
            text = "登録済みの場所に紐付けます（新しい場所は作りません）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          // POI・空き地点は施設が確定済み（または名前なし）なので候補は出さない。
          else -> UserNameField(
            name = name,
            onNameChange = { name = it },
            googleName = googleName,
          )
        }

        // 施設がまだ決まっていない起点（空き地点）は、名前でも探せるようにする。
        // 選ぶと施設が確定し、座標もその施設のものを使う（他の経路と揃う）。
        if (origin is ManualStopOrigin.MapPoint && onSearchPredictions != null && onFetchPrediction != null) {
          PlaceNameSearchField(
            onSearchPredictions = onSearchPredictions,
            onFetchPrediction = onFetchPrediction,
            // 空き地点: 施設が決まったものとして足す（座標は施設のもの）。
            onPicked = { searchedFacility = it },
            heading = "地図に出ていない場所は名前で検索",
          )
        }

        when {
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

/**
 * 畳んだシートの戻すボタンの文言。地図を広く見ながら選べるようシートは畳めるが、戻す手段が無いと
 * 見えないシートが開いたまま残って操作を見失うので、畳んだら必ずこのボタンを出す。
 */
internal const val MANUAL_STOP_RESTORE_LABEL = "▲ 立ち寄りの入力に戻る"
