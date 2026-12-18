package com.pathly.presentation.places

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.formatApproxMeters
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 「ほかの場所とまとめる」（→ docs/specs/places.md の「手で場所をまとめる」）。
 *
 * 近くのほかの場所を近い順に出す。候補を押すと選ばれ、上の図（[item] → 選んだ場所）に入る。
 * ［まとめる］で [item] を選んだ場所にまとめる（[item] は消える）。押してすぐまとめず選んでから確定するのは、
 * 相手を一覧から選ぶ操作で、押し間違えると思っていない場所にまとまるため（→ adr/0079）。
 * まとめた後は、スナックバーの「取り消す」で戻せる（→ designs/ui-direction.md の「操作の確定のしかた」③b）。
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
  var selectedId by remember(item.place.id) { mutableStateOf<Uuid?>(null) }
  LaunchedEffect(item.place.id) {
    candidates = try {
      onFindCandidates(item)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      emptyList()
    }
  }
  val list = candidates
  val selected = list?.firstOrNull { it.place.placeId == selectedId }
  val noCandidates = list != null && list.isEmpty()
  // 二度押しで 2 回まとめないように、押したら閉じるまで押せなくする。
  var merging by remember(item.place.id) { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("ほかの場所とまとめる") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm)) {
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

          else -> {
            MergeDirection(from = item.displayName, to = selected?.place?.displayName)
            Text(
              "立ち寄り・メモ・行きたいは残る方へ移り、名前は残る方のものを使います。" +
                "まとめた後もスナックバーの「取り消す」で戻せます。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              "残す場所を選んでください（${PlaceEditUseCase.MERGE_RADIUS_METERS.roundToInt()} m 以内を近い順に）",
              style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            LazyColumn(
              modifier = Modifier
                .heightIn(max = 240.dp)
                .selectableGroup(),
            ) {
              items(list, key = { it.place.placeId }) { candidate ->
                CandidateRow(
                  candidate = candidate,
                  selected = candidate.place.placeId == selectedId,
                  lostFacilityNote = lostFacilityNote(item, candidate),
                  onClick = { selectedId = candidate.place.placeId },
                )
                HorizontalDivider()
              }
            }
          }
        }
      }
    },
    // ［やめる］はいつも同じ位置に置く（読み込みが終わってもボタンが入れ替わらないように）。候補が無いときは［まとめる］を出さない。
    confirmButton = {
      if (!noCandidates) {
        TextButton(
          onClick = {
            val target = selected ?: return@TextButton
            merging = true
            onMerge(SameFacilityPlace(target.place.placeId, target.place.displayName))
          },
          enabled = selected != null && !merging,
        ) { Text("まとめる") }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
  )
}

/**
 * まとめる向きの図。左が消える方（この場所）、右が残る方（選んだ場所）。選ぶ前は右を点線の空き枠にする。
 * 名前が長いときは枠の中で 3 行まで折り返し、超えた分は「…」にする。
 */
@Composable
private fun MergeDirection(from: String, to: String?) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    DirectionBox(
      name = from,
      label = "✕ 消える",
      labelColor = MaterialTheme.colorScheme.error,
      filled = true,
      modifier = Modifier.weight(1f),
    )
    Icon(
      painter = painterResource(R.drawable.ic_arrow_forward),
      contentDescription = null,
      modifier = Modifier.padding(horizontal = PathlySpacing.xs),
    )
    DirectionBox(
      name = to ?: "下から選ぶ",
      label = "✓ 残る",
      labelColor = MaterialTheme.colorScheme.primary,
      filled = to != null,
      modifier = Modifier.weight(1f),
    )
  }
}

/** 図の枠の 1 つ。[filled] が false なら点線の空き枠にする。 */
@Composable
private fun DirectionBox(name: String, label: String, labelColor: Color, filled: Boolean, modifier: Modifier) {
  val outline = MaterialTheme.colorScheme.outline
  val shape = MaterialTheme.shapes.small
  val boxModifier = if (filled) {
    Modifier.border(1.dp, outline, shape)
  } else {
    // 点線は border で描けないので、同じ形の輪郭を点線で描く。
    Modifier.drawBehind {
      drawOutline(
        outline = shape.createOutline(size, layoutDirection, this),
        color = outline,
        style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
      )
    }
  }
  Column(
    modifier = modifier
      .fillMaxHeight()
      .then(boxModifier)
      .padding(PathlySpacing.sm),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      name,
      style = MaterialTheme.typography.bodyMedium,
      color = if (filled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
    )
    Text(label, style = MaterialTheme.typography.labelMedium, color = labelColor)
  }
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
private fun CandidateRow(
  candidate: PlaceWithDistance,
  selected: Boolean,
  lostFacilityNote: String?,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(vertical = PathlySpacing.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = PathlySpacing.sm))
    Column {
      Text(candidate.place.displayName, style = MaterialTheme.typography.bodyLarge)
      Text(
        formatApproxMeters(candidate.distanceMeters) + LIST_SEPARATOR + candidate.place.statusLabel,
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
}
