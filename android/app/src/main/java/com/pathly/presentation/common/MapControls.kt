package com.pathly.presentation.common

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlySpacing

// 地図の画面の型（docs/designs/ui-direction.md）の「右下」と、その左に浮かぶ「脇役の操作」。

/**
 * 右下の地図の操作（現在地・全体を見る）を縦に積む。シートの上端に沿わせるため、[bottomInset] に
 * いま出ているシートの高さ（段の確定値。畳んだシートは戻すボタンの分）を渡す。段が変わると動いて追いつく。
 *
 * 呼び出し側の Box で `.align(Alignment.BottomEnd)` して使う。
 */
@Composable
fun MapControls(
  bottomInset: Dp,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val inset by animateDpAsState(targetValue = bottomInset, label = "mapControlsInset")
  Column(
    modifier = modifier.padding(end = PathlySpacing.mapEdge, bottom = inset + PathlySpacing.mapEdge),
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
    content = content,
  )
}

/**
 * 地図に対する脇役の操作（記録中の「今ここを立ち寄り」「地図で指して足す」など）を浮かべる横長のツールバー
 * （Material 3 Expressive の [HorizontalFloatingToolbar]）。右下の [MapControls] と同じ行の左に置き、同じく [bottomInset] で
 * シートの上端に沿わせる（→ adr/0078・docs/designs/ui-direction.md の「脇役の置き場所」）。
 *
 * 呼び出し側の Box で `.align(Alignment.BottomStart)` して使う。
 */
@Composable
fun MapFloatingToolbar(
  bottomInset: Dp,
  modifier: Modifier = Modifier,
  content: @Composable RowScope.() -> Unit,
) {
  val inset by animateDpAsState(targetValue = bottomInset, label = "mapFloatingToolbarInset")
  HorizontalFloatingToolbar(
    expanded = true,
    modifier = modifier.padding(start = PathlySpacing.mapEdge, bottom = inset + PathlySpacing.mapEdge),
    colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surface),
    contentPadding = PaddingValues(PathlySpacing.xs),
    // 地図の上で浮いて見えるよう、右下の丸いボタンと同じ影を付ける（既定は影なし）。
    expandedShadowElevation = PathlyElevation.floating,
    content = content,
  )
}

/** いま出ているシートに対して、右下の操作・浮かぶツールバーを置く下の余白（畳んだシートは戻すボタンか、畳んだときの帯の上）。 */
@Composable
fun FloatingSheetState.mapControlsInset(): Dp = if (detent == SheetDetent.HIDDEN) foldedHeight ?: SheetRestoreButtonInset else heightOf(detent)

/** いま出ているシートが地図の下を覆う高さ（地図の下の余白）。畳んだシートは、畳んだときの帯があればその分（Google のロゴを隠さない）。 */
@Composable
fun FloatingSheetState.mapContentInset(): Dp = if (detent == SheetDetent.HIDDEN) foldedHeight ?: 0.dp else heightOf(detent)

/** 浮かぶツールバーの高さ（中身のボタン 48dp と上下の余白）。地図の下の余白を決めるのに使う。 */
val MapFloatingToolbarHeight: Dp = 56.dp

/**
 * 浮かぶツールバーが出ている間の、地図の下の余白（地図の contentPadding）。Google のロゴは地図の左下に出て隠せないので、
 * ツールバーの上に来るよう空ける。
 */
@Composable
fun FloatingSheetState.mapPaddingAboveFloatingToolbar(): Dp = mapControlsInset() + PathlySpacing.mapEdge + MapFloatingToolbarHeight

/** 畳んだシートの戻すボタン（[FloatingSheet] の restoreLabel）が占める高さ。右下の操作をその上に置くのに使う。 */
val SheetRestoreButtonInset: Dp = 64.dp
