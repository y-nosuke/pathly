package com.pathly.presentation.stops

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.presentation.common.MapFloatingToolbar
import com.pathly.presentation.common.mapControlsInset
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing

/**
 * 立ち寄りを手で足す脇役の操作。地図に対する操作なので、地図に浮かぶツールバー（[MapFloatingToolbar]）にして右下の地図の操作と
 * 同じ行の左に置く（記録画面と経路詳細で同じ名前・同じ並び・同じ形 → adr/0078）。シートの上端に沿って上下する。
 * ボタンはアイコンと短い名前（1 行）。長押しで元の名前（「今ここを立ち寄り」など）を吹き出しに出し、読み上げも元の名前。
 * 並んだボタンは同じ重さにし、どれも押された状態には見せない。
 *
 * - 「今ここ」（今ここを立ち寄り）: 記録中だけ（[onAddHere] が null なら出さない）。地点を指していないので、近くの施設候補から
 *   選ばせる。現在地がまだ取れていないあいだは [addHereEnabled] を false にして押せなくする。
 * - 「地図で指す」（地図で指して足す）: 地図で地点（施設・空き地点）を指して足す。[mapPickActive] の間だけ塗って「やめる」に
 *   なり、押すとやめる（記録画面のように、モードの間もこのボタンが見えている画面で使う）。軌跡の点が足りず到着/出発を
 *   決められない経路では [mapPickEnabled] を false にして押せなくする。
 *
 * 呼び出し側の Box で `.align(Alignment.BottomStart)` して使う。[bottomInset] は右下の操作と同じ値（[mapControlsInset]）。
 */
@Composable
internal fun AddStopToolbar(
  onAddHere: (() -> Unit)?,
  addHereEnabled: Boolean,
  onMapPick: () -> Unit,
  bottomInset: Dp,
  modifier: Modifier = Modifier,
  mapPickActive: Boolean = false,
  mapPickEnabled: Boolean = true,
) {
  MapFloatingToolbar(bottomInset = bottomInset, modifier = modifier.testTag(ADD_STOP_TOOLBAR_TAG)) {
    if (onAddHere != null) {
      ToolbarButton(
        icon = R.drawable.ic_place,
        label = "今ここ",
        fullName = ADD_HERE_NAME,
        onClick = onAddHere,
        enabled = addHereEnabled,
      )
    }
    if (mapPickActive) {
      ToolbarButton(
        icon = R.drawable.ic_close,
        label = "やめる",
        fullName = MAP_PICK_STOP_NAME,
        onClick = onMapPick,
        active = true,
      )
    } else {
      ToolbarButton(
        icon = R.drawable.ic_add,
        label = "地図で指す",
        fullName = MAP_PICK_NAME,
        onClick = onMapPick,
        enabled = mapPickEnabled,
      )
    }
  }
}

/** 浮かぶツールバーの testTag（出ている・出ていないをテストで見る）。 */
internal const val ADD_STOP_TOOLBAR_TAG = "addStopToolbar"

/** 「今ここ」のボタンの元の名前（長押しの吹き出し・読み上げ・仕様書の呼び名）。 */
internal const val ADD_HERE_NAME = "今ここを立ち寄り"

/** 「地図で指す」のボタンの元の名前。 */
internal const val MAP_PICK_NAME = "地図で指して足す"

/** 地図で指すモードの間の「やめる」のボタンの元の名前。 */
internal const val MAP_PICK_STOP_NAME = "地図で指すのをやめる"

/**
 * 浮かぶツールバーのボタン（アイコンの右に短い名前、1 行）。ふだんは塗らず、[active]（モードに入っている間）だけ塗る。
 * 長押しで [fullName] を吹き出しに出し、読み上げも [fullName]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolbarButton(
  @DrawableRes icon: Int,
  label: String,
  fullName: String,
  onClick: () -> Unit,
  enabled: Boolean = true,
  active: Boolean = false,
) {
  val scheme = MaterialTheme.colorScheme
  TooltipBox(
    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    tooltip = { PlainTooltip { Text(fullName) } },
    state = rememberTooltipState(),
  ) {
    Surface(
      onClick = onClick,
      enabled = enabled,
      shape = PathlyShapes.pill,
      color = if (active) scheme.secondaryContainer else Color.Transparent,
      contentColor = if (active) scheme.onSecondaryContainer else scheme.primary,
      modifier = Modifier
        .height(TOOLBAR_BUTTON_HEIGHT)
        .semantics { contentDescription = fullName },
    ) {
      Row(
        modifier = Modifier
          .alpha(if (enabled) 1f else DISABLED_ALPHA)
          .padding(horizontal = PathlySpacing.md),
        horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(painter = painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        Text(
          text = label,
          style = MaterialTheme.typography.labelLarge,
          color = if (active) scheme.onSecondaryContainer else scheme.onSurface,
          maxLines = 1,
        )
      }
    }
  }
}

/** ボタンの高さ（押しやすい大きさ。ツールバーの中身の既定の大きさ）。 */
private val TOOLBAR_BUTTON_HEIGHT = 48.dp

/** 押せないときの薄さ（Material の既定と同じ）。 */
private const val DISABLED_ALPHA = 0.38f
