package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

/**
 * 「ほかの場所とまとめる」（→ docs/specs/places.md の「手で場所をまとめる」）。
 *
 * 近くのほかの場所を近い順に出し、選ぶとすぐ [item] を選んだ場所にまとめる（[item] は消える）。
 * 確認は出さず、まとめた後のスナックバーの「取り消す」で戻す（→ designs/ui-direction.md の「操作の確定のしかた」③b）。
 * 両方に施設情報があるときは、[item] の施設情報が外れることを候補の行に出す（同じく④）。
 */
@Composable
internal fun PlaceMergePickerDialog(
  item: PlaceListItem,
  onFindCandidates: suspend (PlaceListItem) -> List<PlaceWithDistance>,
  onMerge: (other: SameFacilityPlace) -> Unit,
  onDismiss: () -> Unit,
) {
  // null は読み込み中。
  var candidates by remember(item.place.id) { mutableStateOf<List<PlaceWithDistance>?>(null) }
  LaunchedEffect(item.place.id) {
    candidates = try {
      onFindCandidates(item)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      emptyList()
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("ほかの場所とまとめる") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm)) {
        Text(
          "「${item.displayName}」と同じ場所を選んでください。" +
            "${PlaceEditUseCase.MERGE_RADIUS_METERS.roundToInt()}m 以内の場所を近い順に出します。",
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          "選ぶとすぐまとめます（この場所は消え、立ち寄り・メモ・行きたいは選んだ方へ。名前は選んだ方を優先）。" +
            "スナックバーの「取り消す」で戻せます。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val list = candidates
        when {
          list == null -> Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(PathlySpacing.lg),
            contentAlignment = Alignment.Center,
          ) { CircularProgressIndicator() }

          list.isEmpty() -> Text(
            "近くにほかの場所はありません",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          else -> LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
            items(list, key = { it.place.placeId }) { candidate ->
              CandidateRow(
                candidate = candidate,
                lostFacilityNote = lostFacilityNote(item, candidate),
                onClick = { onMerge(SameFacilityPlace(candidate.place.placeId, candidate.place.displayName)) },
              )
              HorizontalDivider()
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("閉じる") }
    },
  )
}

/**
 * [candidate] にまとめると [item] の施設情報が外れるときの注記。外れないなら null。
 * 施設は 1 つの場所にしか持てないので、両方にあれば残る方（選んだ方）のものだけが残る（→ adr/0037）。
 * 施設名は表示名と違うときだけ添える（自分で名前を付けていなければ表示名が施設名なので、重ねて出さない）。
 */
internal fun lostFacilityNote(item: PlaceListItem, candidate: PlaceWithDistance): String? {
  if (item.place.googlePlaceId == null || !candidate.place.hasGoogleInfo) return null
  val facility = item.place.googleName?.takeUnless { it == item.displayName }?.let { "（$it）" }.orEmpty()
  return "「${item.displayName}」の施設情報${facility}は外れます"
}

@Composable
private fun CandidateRow(candidate: PlaceWithDistance, lostFacilityNote: String?, onClick: () -> Unit) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(vertical = PathlySpacing.sm),
  ) {
    Text(candidate.place.displayName, style = MaterialTheme.typography.bodyLarge)
    Text(
      "${distanceLabel(candidate.distanceMeters)}・${candidate.place.statusLabel}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (lostFacilityNote != null) {
      Text(
        lostFacilityNote,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
  }
}

/** 「約 40m」。10m 未満は「10m 以内」（座標の誤差より細かく見せない）。 */
private fun distanceLabel(meters: Double): String = if (meters < 10.0) "10m 以内" else "約 ${(meters / 10.0).roundToInt() * 10}m"
