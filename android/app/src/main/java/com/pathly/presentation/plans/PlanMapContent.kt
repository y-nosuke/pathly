package com.pathly.presentation.plans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.pathly.domain.query.PlanItemView
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapMarker
import kotlin.uuid.Uuid

// 計画を地図に描く部品（計画の詳細と記録画面で同じ見た目にする → docs/specs/plans.md・adr/0051）。

/**
 * 計画の場所の行を、日の色の丸に白い番号のマーカーで置き、同じ日の場所を日の色の点線の直線で結ぶ。
 *
 * @param items 地図に出す場所の行（日ごと・順番どおり。メモ・予定の行は入れない）。
 * @param numbers 行の id → 日ごとの番号（[com.pathly.domain.query.PlanDetail.placeNumbers]）。
 * @param snippetOf 吹き出しの 2 行目。
 * @param keyPrefix 同じ地図に計画をいくつも描くときに、マーカーを見分ける鍵（計画の id など）。
 * @param bubbleAction 吹き出しの末尾の 1 行（「計画を開く ›」）。[onInfoWindowClick] と一緒に渡す。
 */
@Composable
@GoogleMapComposable
@Suppress("ktlint:standard:annotation")
internal fun PlanMapItems(
  items: List<PlanItemView>,
  numbers: Map<Uuid, Int>,
  infoWindow: MapInfoWindowState,
  snippetOf: (PlanItemView) -> String?,
  markerZIndex: Float,
  keyPrefix: Any = Unit,
  bubbleAction: String? = null,
  onInfoWindowClick: ((PlanItemView) -> Unit)? = null,
) {
  val density = LocalDensity.current
  // 予定なので点線にし、実際の経路（実線）と見分ける。
  val pattern = remember(density) { with(density) { listOf(Dash(PlanDash.toPx()), Gap(PlanGap.toPx())) } }
  val width = with(density) { PlanLineWidth.toPx() }
  items.filter { it.place != null }.groupBy { it.dayIndex }.forEach { (day, dayItems) ->
    if (dayItems.size >= 2) {
      Polyline(
        points = dayItems.map { LatLng(it.place!!.latitude, it.place.longitude) },
        color = planDayColor(day),
        width = width,
        pattern = pattern,
      )
    }
  }
  items.forEach { item ->
    val place = item.place ?: return@forEach
    val number = numbers[item.id] ?: return@forEach
    key(keyPrefix, item.id) {
      val markerState = remember(place.latitude, place.longitude) { MarkerState(LatLng(place.latitude, place.longitude)) }
      // シートの番号の丸と同じ日の色（行ったかは、シートの ✓ と実際の立ち寄りの印で分かる）。
      val color = planDayColor(item.dayIndex)
      MapMarker(
        "plan-item",
        keyPrefix,
        item.id,
        number,
        color,
        infoWindow = infoWindow,
        state = markerState,
        title = place.name,
        snippet = snippetOf(item),
        bubbleColor = color,
        // 番号の丸の真ん中を場所に置く（線が丸の中心を通るように）。
        anchor = Offset(0.5f, 0.5f),
        zIndex = markerZIndex,
        bubbleAction = bubbleAction,
        onInfoWindowClick = onInfoWindowClick?.let { { it(item) } },
      ) {
        PlanNumberBadge(number = number, color = color)
      }
    }
  }
}

/** 計画の線（点線）の太さと、線と間の長さ。 */
private val PlanLineWidth = 4.dp
private val PlanDash = 10.dp
private val PlanGap = 6.dp
