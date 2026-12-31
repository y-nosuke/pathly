package com.pathly.presentation.history.photos

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pathly.domain.query.StopView
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace

/** 撮影日時のない写真を置く所の選択肢 1 つ。[place] が null なら「撮影日時なし」の欄。 */
data class PhotoPlaceChoice(val place: PhotoPlace?)

/** 「表示する場所を変える」の選択肢と名前（→ docs/specs/photos.md の「撮影日時のない写真を移す」）。一覧の並びと同じ順。 */
fun photoPlaceOptions(stops: List<StopView>): List<Pair<PhotoPlaceChoice, String>> = buildList {
  fun option(place: PhotoPlace?, label: String) = add(PhotoPlaceChoice(place) to label)
  option(null, "撮影日時なし（一番下の欄）")
  option(PhotoPlace(PhotoArea.BEFORE_START), "開始前")
  option(PhotoPlace(PhotoArea.BEFORE_STOPS), if (stops.isEmpty()) "記録の時間内" else "1 の前（移動中）")
  stops.forEachIndexed { index, stop ->
    val number = index + 1
    option(PhotoPlace(PhotoArea.AT_STOP, stop.id), "$number. ${stop.place.displayName}")
    val label = if (number == stops.size) "$number の後（移動中）" else "$number と ${number + 1} の間（移動中）"
    option(PhotoPlace(PhotoArea.AFTER_STOP, stop.id), label)
  }
  option(PhotoPlace(PhotoArea.AFTER_END), "終了後")
}

/** 撮影日時のない写真を置く所を、下から出した一覧で選ぶ。[selected] は今の所（何枚もまとめて移すときは null）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoPlaceSheet(
  stops: List<StopView>,
  selected: PhotoPlaceChoice?,
  onChoose: (PhotoPlace?) -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
      photoPlaceOptions(stops).forEach { (choice, label) ->
        StopChoice(label = label, selected = choice == selected, onClick = { onChoose(choice.place) })
      }
    }
  }
}
