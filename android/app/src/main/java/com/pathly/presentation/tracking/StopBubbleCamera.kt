package com.pathly.presentation.tracking

import android.graphics.Point
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.pathly.domain.query.StopView
import kotlinx.coroutines.launch

// 立ち寄りのピンを押したとき、吹き出しが上の検索窓と「記録中」のピルに隠れない位置へ地図を寄せる。
// 記録画面はシートが高く、地図の見える所が狭いので、真ん中に寄せるだけ（地図の既定）では吹き出しの上が隠れる。

// ステータスバーの下からの、検索窓の下端と「記録中」のピルの下端（すき間込み）。
private val SEARCH_BAR_BOTTOM = 64.dp
private val RECORDING_PILL_BOTTOM = 108.dp

// 吹き出し（名前が 2 行のとき）の上端から、ピンの指す点まで。
private val BUBBLE_HEIGHT = 122.dp

// 吹き出しの幅の半分（最大の幅 240dp の半分）と、画面の端とのすき間。
private val BUBBLE_HALF_WIDTH = 128.dp

/**
 * 吹き出しを出すピンを置く画面の位置。[visible] はシートと上のバーを除いた地図の見える所、[statusBar] はステータスバーの高さ（どちらも px）。
 * 真ん中で隠れないなら null（真ん中に寄せる）。隠れるなら、左上のピルを避けて右へ、検索窓を避けて下へずらす。
 */
internal fun stopBubbleAnchor(visible: IntRect, statusBar: Int, density: Density): IntOffset? = with(density) {
  val center = visible.center
  val bubble = BUBBLE_HEIGHT.roundToPx()
  if (center.y >= statusBar + RECORDING_PILL_BOTTOM.roundToPx() + bubble) return null
  val belowSearchBar = statusBar + SEARCH_BAR_BOTTOM.roundToPx() + bubble
  IntOffset(
    x = maxOf(center.x, visible.right - BUBBLE_HALF_WIDTH.roundToPx()),
    y = minOf(maxOf(center.y, belowSearchBar), maxOf(center.y, visible.bottom)),
  )
}

/** 立ち寄りのピンを押したときに地図を寄せる関数（→ [stopBubbleAnchor]）。地図の既定の「真ん中へ寄せる」は止めておく（`centerOnStopClick`）。 */
@Composable
internal fun rememberStopBubbleCamera(camera: CameraPositionState): (StopView) -> Unit {
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  val statusBar = WindowInsets.statusBars.getTop(density)
  return remember(camera, scope, density, statusBar) {
    { stop ->
      scope.launch { camera.animate(CameraUpdateFactory.newLatLng(camera.targetFor(stop, statusBar, density))) }
    }
  }
}

private fun CameraPositionState.targetFor(stop: StopView, statusBar: Int, density: Density): LatLng {
  val position = LatLng(stop.place.latitude, stop.place.longitude)
  val projection = projection ?: return position
  // 見える所（シートと上のバーの余白を除いた範囲）の左上と右下。
  val topLeft = projection.toScreenLocation(projection.visibleRegion.farLeft)
  val bottomRight = projection.toScreenLocation(projection.visibleRegion.nearRight)
  val visible = IntRect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
  val anchor = stopBubbleAnchor(visible, statusBar, density) ?: return position
  val pin = projection.toScreenLocation(position)
  // カメラの対象は見える所の真ん中に来るので、ピンが [anchor] に来る分だけずらした点を真ん中にする。
  return projection.fromScreenLocation(Point(visible.center.x + pin.x - anchor.x, visible.center.y + pin.y - anchor.y))
}
