package com.pathly.presentation.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.currentCameraPositionState
import com.pathly.R
import com.pathly.domain.place.PlaceCategoryGroup
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.util.DateFormatters
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.util.Date

// 記録画面と履歴詳細で共通の「経路の地図描画」。カメラや周辺のUIは各画面が持ち、
// GoogleMap の中身（帯・軌跡・マーカー）だけをここで一元化して見た目を揃える。

// マーカーは形で「確定しているか、これから決めるものか」を表す（→ adr/0018）。
// 丸バッジ＝確定（開始・終了・現在地・立ち寄り・登録済みの場所）／ピン＝これから決めるもの
// （再解析の候補・手動追加で指した地点・登録前に選んだ地点）。色は種別ではなく状態を担当する。

/**
 * 業種のグリフ。何の場所かを一目で分かるようにする（→ adr/0017）。
 *
 * 対応付けを DB ではなくここに置いているのは、`R.drawable` の ID は DB に入れられず、結局
 * コードで分岐することになるため。テーブルにすると変えるたびにマイグレーションが要るだけになる。
 */
@DrawableRes
internal fun categoryGlyph(group: PlaceCategoryGroup): Int = when (group) {
  PlaceCategoryGroup.FOOD -> R.drawable.ic_category_food

  PlaceCategoryGroup.CAFE -> R.drawable.ic_category_cafe

  PlaceCategoryGroup.SHOPPING -> R.drawable.ic_category_shopping

  PlaceCategoryGroup.PARK -> R.drawable.ic_category_park

  PlaceCategoryGroup.CULTURE -> R.drawable.ic_category_culture

  PlaceCategoryGroup.ENTERTAINMENT -> R.drawable.ic_category_entertainment

  PlaceCategoryGroup.TRANSIT -> R.drawable.ic_category_transit

  PlaceCategoryGroup.LODGING -> R.drawable.ic_category_lodging

  PlaceCategoryGroup.SERVICE -> R.drawable.ic_category_service

  // 業種が分からない場所は、これまでどおりの場所ピン。
  PlaceCategoryGroup.OTHER -> R.drawable.ic_place
}

/**
 * 立ち寄りの名札の頭に付ける業種のアイコン（→ specs/map.md）。業種が分からない場所は null（名前だけ）。
 * 場所ピンを出しても何の場所かは分からず、番号のバッジと紛らわしいだけなので付けない。
 */
@DrawableRes
internal fun stopLabelGlyph(place: PlaceView): Int? = PlaceCategoryGroup.of(place.category).takeIf { it != PlaceCategoryGroup.OTHER }?.let(::categoryGlyph)

/**
 * 立ち寄りの名札（業種のアイコン＋名前）を出すか。ズームが [STOP_LABEL_MIN_ZOOM] 以上のときだけ出す（→ specs/map.md）。
 * 引いた地図では立ち寄りが寄り集まって名札どうしが重なり、読めないうえに番号まで隠すため。
 *
 * 切り替えるのは地図が止まったときだけ（[RegisteredPlaceMarkers] のまとめ直しと同じ）。ピンチの途中で
 * 段をまたぐたびにマーカーの画像を差し替えると、ちらつく。GoogleMap の content 内で呼ぶ。
 */
@Composable
internal fun rememberStopLabelsVisible(): Boolean {
  val cameraPositionState = currentCameraPositionState
  var visible by remember(cameraPositionState) { mutableStateOf(cameraPositionState.position.zoom >= STOP_LABEL_MIN_ZOOM) }
  LaunchedEffect(cameraPositionState) {
    snapshotFlow { if (cameraPositionState.isMoving) null else cameraPositionState.position.zoom >= STOP_LABEL_MIN_ZOOM }
      .filterNotNull()
      .collect { visible = it }
  }
  return visible
}

// 立ち寄りの名札を出す最小のズーム。15 で画面の幅がおよそ 1.5km（街の一角が入るくらい）。
private const val STOP_LABEL_MIN_ZOOM = 15f

// ピンの寸法。頭は丸バッジと同じ直径にして、並んだときに大きさが揃って見えるようにする。
private val PinWidth = 38.dp
private val PinHeight = 50.dp
private val PinBorder = 2.dp

/**
 * 「これから決める地点」のピン。先端が座標を指す。
 *
 * マーカーの基準点は既定で下端中央なので、**先端をビットマップの下端中央に置く**ことで
 * 指す座標がそのまま合う（丸バッジが下端＝円の底で合わせているのと同じ考え方）。
 */
@Composable
internal fun MapPinMarker(bg: Color, @DrawableRes glyph: Int) {
  Box(contentAlignment = Alignment.TopCenter) {
    Canvas(modifier = Modifier.size(PinWidth, PinHeight)) {
      val border = PinBorder.toPx()
      val radius = (size.width - border * 2f) / 2f
      val centerX = size.width / 2f
      val centerY = border + radius
      val tipY = size.height - border
      val path = Path().apply {
        moveTo(centerX, tipY)
        // 先端から頭の左端へ。頭の輪郭に滑らかに繋がるよう制御点を取る。
        cubicTo(
          centerX - radius * 0.34f,
          centerY + (tipY - centerY) * 0.58f,
          centerX - radius,
          centerY + radius * 0.60f,
          centerX - radius,
          centerY,
        )
        // 頭（左端から上を回って右端へ）。
        arcTo(
          rect = Rect(centerX - radius, centerY - radius, centerX + radius, centerY + radius),
          startAngleDegrees = 180f,
          sweepAngleDegrees = 180f,
          forceMoveTo = false,
        )
        cubicTo(
          centerX + radius,
          centerY + radius * 0.60f,
          centerX + radius * 0.34f,
          centerY + (tipY - centerY) * 0.58f,
          centerX,
          tipY,
        )
        close()
      }
      // 白フチは輪郭の外側へ出す（線幅の半分が外に出るので 2 倍で描いてから塗りを重ねる）。
      drawPath(path, color = PathlyMapColors.OnMarker, style = Stroke(width = border * 2f))
      drawPath(path, color = bg)
    }
    // グリフは頭の中心に置く（先端側ではない）。
    Box(
      modifier = Modifier.size(PinWidth),
      contentAlignment = Alignment.Center,
    ) {
      MarkerGlyph(glyph)
    }
  }
}

/**
 * 取れなかった区間を結ぶ破線の色と模様（→ adr/0022）。
 *
 * **色と模様の両方**で軌跡と分ける。模様だけに頼れないのは、模様の長さが画面のピクセル基準
 * だから。縮尺を小さくすると区間が画面上で数十ピクセルまで縮み、破片が1〜2個しか描けず
 * 実線と見分けが付かなくなる。色なら縮尺に関係なく効く。
 *
 * 色は**軌跡と同じ濃さの灰色**にする。薄くすると地図に埋もれて見つけられず（最初そうして
 * 失敗した）、かといってオレンジのままでは縮尺を小さくしたときに区別が付かない。
 * 灰色は「分からない区間」を表すのにも素直で、前後をオレンジの実線が挟むので
 * 同じ経路の一部であることは形から分かる。
 */
private val GapPattern = listOf(Dash(12f), Gap(8f))

/** 立ち寄りの到着〜出発に対応する軌跡点（滞在区間）。時刻で範囲を切り出す（両端含む）。 */
internal fun stopSegmentPoints(points: List<GpsPoint>, arrival: Date, departure: Date): List<GpsPoint> = points.filter { !it.timestamp.before(arrival) && !it.timestamp.after(departure) }

/** マーカーをまとめ直すズーム（[clusterZoomLevel]）。地図が止まったときだけ変わる。GoogleMap の content の中で呼ぶ。 */
@Composable
@GoogleMapComposable
internal fun rememberClusterZoom(): Float {
  val cameraPositionState = currentCameraPositionState
  var zoomLevel by remember(cameraPositionState) {
    mutableFloatStateOf(clusterZoomLevel(cameraPositionState.position.zoom))
  }
  // 動いている間は null にして読み飛ばす。止まっている間のズームの変化（アニメーションなしの
  // 瞬間移動）も拾えるよう、isMoving の切り替わりではなく「止まっているときの段」を見る。
  LaunchedEffect(cameraPositionState) {
    snapshotFlow {
      if (cameraPositionState.isMoving) null else clusterZoomLevel(cameraPositionState.position.zoom)
    }
      .filterNotNull()
      .collect { zoomLevel = it }
  }
  return zoomLevel
}

/**
 * 「登録済みの場所」マーカー群。トラックの有無に依らず単独で描画できるよう切り出し、
 * 記録画面（トラック未確定でも表示）・経路詳細でも使い回す。GoogleMap の content 内で呼ぶ。
 *
 * 画面上で近い場所は件数入りの丸にまとめ、寄ると 1 件ずつに戻る（[clusterPlaces]）。
 */
@Composable
@GoogleMapComposable
internal fun RegisteredPlaceMarkers(
  registeredPlaces: List<RegisteredPlace>,
  infoWindow: MapInfoWindowState,
  // まとまりをタップして地図を寄せるとき。現在地に追従する画面は、ここで追従を止める。
  // onRegisteredPlaceClick より前に置き、末尾ラムダが今までどおり onRegisteredPlaceClick に付くようにする。
  onClusterExpand: () -> Unit = {},
  // 同じ地図で他のマーカーも画像のキャッシュを使うときは、それを渡して 1 つにまとめる。
  icons: MarkerIconCache = rememberMarkerIconCache(),
  onRegisteredPlaceClick: (RegisteredPlace) -> Unit = {},
) {
  // 画面上で近い場所は 1 つにまとめる（→ adr/0028）。
  //
  // **まとめ直すのは地図が止まったときだけ。** まとめ直すとマーカーを数十個作り直す。ピンチや
  // まとまりのタップで寄せている途中にこれが何度も走ると、地図の動きがもっさりする。
  // 止まった時点のズームを 0.5 段に丸めて使う。
  //
  // マーカーの画像は見た目ごとに 1 回だけ描いて使い回す（[MarkerIconCache]）。マーカーごとに
  // Compose で描くと、作り直しのたびに地図が 1 秒近く止まる。
  val cameraPositionState = currentCameraPositionState
  val zoomLevel = rememberClusterZoom()
  val entries = remember(registeredPlaces, zoomLevel) { clusterPlaces(registeredPlaces, zoomLevel) }
  val scope = rememberCoroutineScope()
  val boundsPaddingPx = with(LocalDensity.current) { ClusterBoundsPadding.roundToPx() }

  // 立ち寄りと同じ理由で 1 件ずつ独立させる（登録・削除・絞り込み・まとめ直しで並びが変わる）。
  // key は when の外に置く。分岐の中に置くと、Compose は分岐の並びの位置でマーカーを見分けるので、
  // まとめ直しで 1 件とまとまりの並びが変わると、残っているマーカーまで作り直されて吹き出しが消える。
  entries.forEach { entry ->
    key(entry.mapKey) {
      when (entry) {
        is PlaceMapEntry.Single -> RegisteredPlaceSingleMarker(entry.place, icons, infoWindow, onRegisteredPlaceClick)

        is PlaceMapEntry.Cluster -> RegisteredPlaceClusterMarker(entry, icons) {
          // 吹き出しの出ていたマーカーがまとまりに隠れることがあるので、先に閉じる。
          infoWindow.close()
          onClusterExpand()
          val update = if (entry.isTooCloseToSplit) {
            CameraUpdateFactory.newLatLngZoom(LatLng(entry.latitude, entry.longitude), MAX_CLUSTER_ZOOM)
          } else {
            val bounds = LatLngBounds.builder().apply {
              entry.places.forEach { include(LatLng(it.latitude, it.longitude)) }
            }.build()
            CameraUpdateFactory.newLatLngBounds(bounds, boundsPaddingPx)
          }
          // 操作で割り込まれたら animate は打ち切られる（例外はこのコルーチンの中で終わる）。
          scope.launch { cameraPositionState.animate(update) }
        }
      }
    }
  }
}

// 登録済みの場所（1 件・まとまり）は、他のマーカー（立ち寄り・場所詳細の主マーカーなど）より奥に描く。
// ズームの段が変わるたびに作り直すので、描く順だけに頼ると後から足されたこちらが前に出てしまう。
// 他のマーカーは [MapMarker] の既定（[DEFAULT_MARKER_Z_INDEX]）で 1 つ上に置く。
// **負の値にしない。** 地図（LATEST レンダラー）は負の zIndex を効かせず、0 と同じ扱いで後から足した方を前に出す。
private const val REGISTERED_PLACE_Z_INDEX = 0f

// 検索で選んだ登録済みの場所。ほかの印（経路・立ち寄り・計画の番号）より手前に出す。
private const val HIGHLIGHTED_PLACE_Z_INDEX = 10f

// まとまりをタップして寄ったとき、端の場所が画面の縁に貼り付かないための余白。
private val ClusterBoundsPadding = 64.dp

/**
 * 1 件の登録済みの場所のマーカー。タップの意味（編集／紐付け）は呼び出し側が決める。
 * まとまりにせず 1 件だけ出すとき（検索で選んだ施設が登録済みのとき）にも使う。
 *
 * @param highlighted 検索で選んだ場所として目立たせるか。ほかの印より手前に出し、名前の吹き出しを初めから出す
 *   （登録済みの場所が密集したところでも、どれか分かるように）。吹き出しは画面の一部なので、バックでは閉じない。
 */
@Composable
@GoogleMapComposable
internal fun RegisteredPlaceSingleMarker(
  place: RegisteredPlace,
  icons: MarkerIconCache,
  infoWindow: MapInfoWindowState,
  onRegisteredPlaceClick: (RegisteredPlace) -> Unit = {},
  highlighted: Boolean = false,
) {
  val placeMarkerState = remember(place.latitude, place.longitude) {
    MarkerState(position = LatLng(place.latitude, place.longitude))
  }
  if (highlighted) {
    LaunchedEffect(placeMarkerState) { placeMarkerState.showInfoWindow() }
  }
  // 色＝訪問状態、グリフ＝業種、右上の旗＝行きたい（いま行きたい／行きたいで行ったことがある）。バッジの見た目はこの 3 つだけで決まるので、それを画像のキーにする。
  // バッジの下に名前を添える（→ specs/map.md）。名前は場所ごとに違うので、キャッシュが Canvas で書き足す。
  val group = place.categoryGroup
  val flag = WishlistFlag.of(place.isWishlisted, place.fulfilledWishCount)
  val icon = icons.getLabeled(RegisteredPlaceIconKey(place.isVisited, group, flag), place.displayName) {
    RegisteredPlaceMarker(
      bg = if (place.isVisited) PathlyMapColors.PlaceVisited else PathlyMapColors.PlaceUnvisited,
      glyph = categoryGlyph(group),
      wishlistFlag = flag,
    )
  }
  MapMarker(
    icon = icon.icon,
    infoWindow = infoWindow,
    state = placeMarkerState,
    title = place.displayName,
    snippet = place.statusLabel,
    anchor = icon.anchor,
    zIndex = if (highlighted) HIGHLIGHTED_PLACE_Z_INDEX else REGISTERED_PLACE_Z_INDEX,
    dismissWithBack = !highlighted,
    bubbleColor = if (place.isVisited) PathlyMapColors.PlaceVisited else PathlyMapColors.PlaceUnvisited,
    onClick = { onRegisteredPlaceClick(place) },
  )
}

// 登録済みの場所のマーカー画像のキー（[MarkerIconCache]）。見た目を決める値をすべて持つ。
private data class RegisteredPlaceIconKey(val visited: Boolean, val group: PlaceCategoryGroup, val flag: WishlistFlag)

private data class ClusterIconKey(val label: String, val wishlisted: Boolean)

/**
 * 近い登録済みの場所のまとまり。タップでまとまりの中の場所が全部入るまで寄る（[onClick]）。
 *
 * 吹き出しを出さないので [MapMarker] ではなく素の [Marker] で置き、クリックで `true` を返して
 * 地図の既定の挙動（吹き出し・カメラを寄せる）を止める。寄せ方は [onClick] 側の animate に任せる。
 * タップの意味はモード（編集／紐付け）に依らず同じ。まとまりのままでは 1 件を選べないため。
 */
@Composable
@GoogleMapComposable
private fun RegisteredPlaceClusterMarker(cluster: PlaceMapEntry.Cluster, icons: MarkerIconCache, onClick: () -> Unit) {
  val markerState = remember(cluster.latitude, cluster.longitude) {
    MarkerState(position = LatLng(cluster.latitude, cluster.longitude))
  }
  val label = if (cluster.places.size > 99) "99+" else cluster.places.size.toString()
  val icon = icons.get(ClusterIconKey(label, cluster.hasWishlisted)) {
    WithWishlistFlag(if (cluster.hasWishlisted) WishlistFlag.ACTIVE else WishlistFlag.NONE) {
      RouteBadgeMarker(bg = PathlyMapColors.Cluster, size = ClusterBadgeSize) {
        Text(text = label, color = PathlyMapColors.OnMarker, fontSize = 14.sp, fontWeight = FontWeight.Bold)
      }
    }
  }
  Marker(
    state = markerState,
    icon = icon,
    zIndex = REGISTERED_PLACE_Z_INDEX,
    onClick = {
      onClick()
      true
    },
  )
}

// まとまりの丸。1 件ずつの丸（34dp）より一回り大きくし、訪問状態の緑・グレーと被らない濃い色にする。
private val ClusterBadgeSize = 38.dp

/**
 * 登録済みの場所のマーカー。丸バッジ（色＝訪問状態／グリフ＝業種）の右上に、[wishlistFlag] に応じた
 * 小さな旗を重ねる。
 */
@Composable
internal fun RegisteredPlaceMarker(bg: Color, @DrawableRes glyph: Int, wishlistFlag: WishlistFlag) {
  WithWishlistFlag(wishlistFlag) {
    RouteBadgeMarker(bg = bg) { MarkerGlyph(glyph) }
  }
}

/**
 * [badge] の右上へ「行きたい」の小さな旗を重ねる。1 件のマーカーとまとまりで共用。
 * いま行きたい＝紅の丸に塗りの旗、行きたいで行ったことがある＝琥珀の丸に、輪郭の旗と丸いチェック
 * （一覧の旗 [WishlistFlagButton] と同じ 3 通り。色で「いま」を目立たせる → adr/0036）、それ以外＝旗なし。
 *
 * 業種をグリフに使うようになって、旗をグリフで示せなくなったため別の場所へ逃がした。
 * 余白を左右対称に取り、下端をバッジの下端に揃えているのは、**マーカーの基準点（下端中央）を
 * ずらさない**ため。ここを崩すとピンが指す座標が実際の場所からずれる。
 *
 * 旗は丸のフチに半分かぶせ、余白を最小（4〜5dp）にしている。マーカーは画像の矩形でタップを拾う
 * （形で当たり判定を切り抜く API は無い）ので、透明な余白が広いと丸の外側のタップまで
 * マーカーに取られるため。
 *
 * いま行きたいの旗は、引いた地図でも拾えるよう一回り大きくする（20dp。行きたいで行ったの旗は 16dp → adr/0063）。
 */
@Composable
private fun WithWishlistFlag(flag: WishlistFlag, badge: @Composable () -> Unit) {
  if (flag == WishlistFlag.NONE) {
    badge()
    return
  }
  val active = flag == WishlistFlag.ACTIVE
  val inset = if (active) 5.dp else 4.dp
  Box(contentAlignment = Alignment.TopEnd) {
    Box(modifier = Modifier.padding(start = inset, end = inset, top = inset)) {
      badge()
    }
    Box(
      modifier = Modifier
        .size(if (active) 20.dp else 16.dp)
        .background(if (flag == WishlistFlag.ACTIVE) PathlyMapColors.Wishlist else PathlyMapColors.WishFulfilled, CircleShape)
        .border(1.5.dp, PathlyMapColors.OnMarker, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = painterResource(
          if (flag == WishlistFlag.ACTIVE) R.drawable.ic_flag_filled else R.drawable.ic_flag_check,
        ),
        contentDescription = null,
        tint = PathlyMapColors.OnMarker,
        // 輪郭の旗は細いので、丸に対して大きめにして潰れないようにする。
        modifier = Modifier.size(if (active) 12.dp else 11.dp),
      )
    }
  }
}

/** バッジの中央に置くグリフ（白・18dp）。 */
@Composable
private fun MarkerGlyph(@DrawableRes glyph: Int) {
  Icon(
    painter = painterResource(glyph),
    contentDescription = null,
    tint = PathlyMapColors.OnMarker,
    modifier = Modifier.size(18.dp),
  )
}

/** 地図の丸バッジ型マーカー（白フチ＋中央にグリフ/番号）。出発・到着・立ち寄りで共用。 */
@Composable
internal fun RouteBadgeMarker(bg: Color, size: Dp = 34.dp, content: @Composable () -> Unit) {
  Box(
    modifier = Modifier
      .size(size)
      .background(bg, CircleShape)
      .border(2.dp, PathlyMapColors.OnMarker, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    content()
  }
}

/** 手動追加で指した地点・場所を選ぶシートで選んだ場所の青いピン（記録画面・経路詳細で共通）。 */
@Composable
@GoogleMapComposable
internal fun ManualPickMapMarker(target: LatLng, infoWindow: MapInfoWindowState) {
  val state = androidx.compose.runtime.remember(target) { MarkerState(position = target) }
  MapMarker(
    "manual-pick",
    target.latitude,
    target.longitude,
    infoWindow = infoWindow,
    state = state,
    title = "足す地点",
    bubbleColor = PathlyMapColors.Picked,
  ) {
    MapPinMarker(bg = PathlyMapColors.Picked, glyph = R.drawable.ic_add)
  }
}

/**
 * 経路の共通描画（GoogleMap の中身）。呼び出しは GoogleMap の content 内で行う。
 *
 * 描画順（下から）: 確定立ち寄りの帯 → 立ち寄り中の帯 → 軌跡ポリライン →
 * 開始/終了マーカー → 立ち寄りマーカー（番号）→ 立ち寄り中マーカー（滞在時間ラベル付き）。
 *
 * @param showEndMarker 終了/現在地マーカーを出すか。記録画面は端末の現在地ドットがあるので false。
 * @param onStopReassign 確定した立ち寄りの吹き出しを押したとき（「場所を選び直す ›」）。選び直せない間（立ち寄りを足している・
 *   場所を選んでいるなど）は null にする。吹き出しに出さず、出ていた吹き出しは閉じる。
 */
@Composable
@GoogleMapComposable
internal fun RouteMapContent(
  track: TrackView,
  displayPoints: List<GpsPoint>,
  infoWindow: MapInfoWindowState,
  stops: List<StopView> = emptyList(),
  stopSegments: List<List<GpsPoint>> = emptyList(),
  currentStop: StopView? = null,
  currentStopSegment: List<GpsPoint> = emptyList(),
  showEndMarker: Boolean = true,
  onStopClick: (StopView) -> Unit = {},
  onStopReassign: ((StopView) -> Unit)? = null,
  // false なら、ピンを押したときに地図を寄せるのは [onStopClick] の側（→ [MapMarker]）。
  centerOnStopClick: Boolean = true,
  // 「登録済みの場所」マーカー（トグルON時）。タップは②の紐付け用（既定は無反応）。
  registeredPlaces: List<RegisteredPlace> = emptyList(),
  onRegisteredPlaceClick: (RegisteredPlace) -> Unit = {},
) {
  // 吹き出しは出したときの画像のまま残るので、選び直せなくなったら閉じる（押せない「場所を選び直す ›」を残さない）。
  val canReassign = onStopReassign != null
  LaunchedEffect(canReassign) { if (!canReassign) infoWindow.close() }

  // 確定した立ち寄りの滞在区間（軌跡の下に濃い青の帯）。
  stopSegments.forEach { segment ->
    if (segment.size >= 2) {
      Polyline(
        points = segment.map { LatLng(it.latitude, it.longitude) },
        color = PathlyMapColors.StopSegment,
        width = 26f,
      )
    }
  }

  // 立ち寄り中の滞在区間（ティールの帯）。確定分と見分ける。
  if (currentStopSegment.size >= 2) {
    Polyline(
      points = currentStopSegment.map { LatLng(it.latitude, it.longitude) },
      color = PathlyMapColors.CurrentStopSegment,
      width = 26f,
    )
  }

  if (displayPoints.size >= 2) {
    // 途切れた区間は実線で結ばない。繋ぐと「通っていない直線」を描いてしまう（→ adr/0022）。
    // 代わりに、前後の位置関係が分かるよう点線で結ぶ（実測ではない、という見た目にする）。
    val segments = remember(displayPoints) { TrackSegments.split(displayPoints) }
    segments.forEach { segment ->
      if (segment.size >= 2) {
        Polyline(
          points = segment.map { LatLng(it.latitude, it.longitude) },
          color = PathlyMapColors.Route,
          width = 6f,
        )
      }
    }
    segments.zipWithNext { before, after ->
      val from = before.lastOrNull()
      val to = after.firstOrNull()
      if (from != null && to != null) {
        Polyline(
          points = listOf(LatLng(from.latitude, from.longitude), LatLng(to.latitude, to.longitude)),
          color = PathlyMapColors.RouteGap,
          width = 6f,
          pattern = GapPattern,
        )
      }
    }

    // 出発は緑の ▶ グリフ（色だけでなく形でも「開始」と分かる）。
    val startPoint = displayPoints.first()
    val startMarkerState = androidx.compose.runtime.remember(startPoint) {
      MarkerState(position = LatLng(startPoint.latitude, startPoint.longitude))
    }
    MapMarker(
      "start",
      startPoint.latitude,
      startPoint.longitude,
      infoWindow = infoWindow,
      state = startMarkerState,
      title = "開始",
      snippet = "記録開始地点 - ${DateFormatters.shortTime(track.startTime)}",
      bubbleColor = PathlyMapColors.Start,
    ) {
      RouteBadgeMarker(bg = PathlyMapColors.Start) {
        Icon(
          painter = painterResource(R.drawable.ic_play_arrow),
          contentDescription = null,
          tint = PathlyMapColors.OnMarker,
          modifier = Modifier.size(20.dp),
        )
      }
    }

    if (showEndMarker) {
      val endPoint = displayPoints.last()
      val endMarkerState = androidx.compose.runtime.remember(endPoint) {
        MarkerState(position = LatLng(endPoint.latitude, endPoint.longitude))
      }
      // 到着は赤の ■。記録中は青＋白丸（現在地）。
      MapMarker(
        "end",
        endPoint.latitude,
        endPoint.longitude,
        track.isActive,
        infoWindow = infoWindow,
        state = endMarkerState,
        title = if (track.isActive) "現在地" else "終了",
        snippet = track.endTime?.let {
          "記録終了地点 - ${DateFormatters.shortTime(it)}"
        } ?: "記録中の最新地点",
        bubbleColor = if (track.isActive) PathlyMapColors.Current else PathlyMapColors.End,
      ) {
        if (track.isActive) {
          RouteBadgeMarker(bg = PathlyMapColors.Current) {
            Box(modifier = Modifier.size(12.dp).background(PathlyMapColors.OnMarker, CircleShape))
          }
        } else {
          RouteBadgeMarker(bg = PathlyMapColors.End) {
            Icon(
              painter = painterResource(R.drawable.ic_stop),
              contentDescription = null,
              tint = PathlyMapColors.OnMarker,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }
  }

  // マーカーの画像のキャッシュは GoogleMap 1 つにつき 1 つ。登録済みの場所と立ち寄りで共有する。
  val icons = rememberMarkerIconCache()
  val showStopLabels = rememberStopLabelsVisible()

  // 登録済みの場所（トグルON時）。立ち寄りマーカーの下に敷き、重なりでは立ち寄りを前面にする。
  RegisteredPlaceMarkers(registeredPlaces, infoWindow, icons = icons, onRegisteredPlaceClick = onRegisteredPlaceClick)

  // 立ち寄りのマーカーには、バッジの下に名札（業種のアイコン＋名前）を添える。引いた地図では番号だけ（→ specs/map.md）。
  // 確定した立ち寄りのバッジは番号ごとに 1 回だけ描き、名札はキャッシュが Canvas で書き足す。
  // 立ち寄り中は滞在時間で見た目が変わり続けるので、キャッシュに入れずに描く（下）。

  // 立ち寄り場所（訪問順の番号つき紫バッジ）。番号でルートの順序が読める。
  //
  // **key(stop.id) が要る。** 付けないと Compose はマーカーを並びの位置で使い回すので、
  // 途中に立ち寄りが増えるとスロットの担当が別の立ち寄りに入れ替わり、remember で作っている
  // MarkerState が別インスタンスに差し替わる。maps-compose の Marker は 1 つの MarkerState に
  // 紐づく前提なので、差し替えるとマーカーが地図から外れ、ピンが消えて番号が飛んで見える。
  stops.forEachIndexed { index, stop ->
    key(stop.id) {
      val stopMarkerState = androidx.compose.runtime.remember(stop.place.latitude, stop.place.longitude) {
        MarkerState(position = LatLng(stop.place.latitude, stop.place.longitude))
      }
      val number = index + 1
      val label = stop.place.displayName.takeIf { showStopLabels }
      val icon = icons.getLabeled(StopIconKey(number), label, stopLabelGlyph(stop.place)) {
        RouteBadgeMarker(bg = PathlyMapColors.Stop) {
          Text(
            text = "$number",
            color = PathlyMapColors.OnMarker,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
          )
        }
      }
      MapMarker(
        icon = icon.icon,
        infoWindow = infoWindow,
        state = stopMarkerState,
        // 吹き出しの見出しは、マーカーの下の名前と揃える。
        title = stop.place.displayName,
        snippet = "${DateFormatters.shortTime(stop.arrivalTime)}$LIST_SEPARATOR${formatStay(stop.durationMinutes)}",
        anchor = icon.anchor,
        bubbleColor = PathlyMapColors.Stop,
        onClick = { onStopClick(stop) },
        bubbleAction = when {
          !canReassign -> null
          stop.place.needsPlaceChoice -> "場所を選ぶ ›"
          else -> "場所を選び直す ›"
        },
        onInfoWindowClick = onStopReassign?.let { { it(stop) } },
        centerOnClick = centerOnStopClick,
        // 立ち寄りを足している・場所を選んでいる間のタップは、その場所を選ぶ操作なので閉じる操作にしない。
        closeOnReclick = canReassign,
      )
    }
  }

  // 立ち寄り中（ライブ）: ティールのバッジ＋滞在時間ラベルを常時表示（緯度経度はタップで）。
  // 名前は分かるときだけ下に添える。滞在中は名前を引く前のことが多く、座標を出しても読めないため
  // （座標は吹き出しに出している）。
  currentStop?.let { stop ->
    val liveMarkerState = androidx.compose.runtime.remember(stop.place.latitude, stop.place.longitude) {
      MarkerState(position = LatLng(stop.place.latitude, stop.place.longitude))
    }
    val name = stop.place.name ?: stop.place.googleName ?: stop.place.googleAddress
    val label = name?.takeIf { showStopLabels }
    val glyph = stopLabelGlyph(stop.place)
    // 滞在時間が 1 分ごとに変わるので、キャッシュには入れず、変わったときだけ描き直す。
    val icon = remember(icons, stop.durationMinutes, label, glyph) { icons.createLabeled(label, glyph) { CurrentStopBadge(stop.durationMinutes) } }
    MapMarker(
      icon = icon.icon,
      infoWindow = infoWindow,
      state = liveMarkerState,
      title = name ?: "立ち寄り中",
      snippet = "%.5f, %.5f".format(stop.place.latitude, stop.place.longitude) + LIST_SEPARATOR + formatStay(stop.durationMinutes),
      anchor = icon.anchor,
      bubbleColor = PathlyMapColors.CurrentStop,
    )
  }
}

// 立ち寄りのマーカー画像のキー（[MarkerIconCache]）。見た目を決める値をすべて持つ。
private data class StopIconKey(val number: Int)

/** 立ち寄り中のバッジ。上に滞在時間のラベル、下にティールの丸。 */
@Composable
private fun CurrentStopBadge(durationMinutes: Int) {
  // ラベルはバッジの「上」に出す。マーカーは既定で点が下端（バッジ）に来るので、
  // 端末の現在地ドット（青）や現在地マーカーと重ならず読める。白フチ＋影でコントラストも確保する。
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Box(
      modifier = Modifier
        .shadow(3.dp, RoundedCornerShape(8.dp))
        .background(PathlyMapColors.CurrentStop, RoundedCornerShape(8.dp))
        .border(1.dp, PathlyMapColors.OnMarker, RoundedCornerShape(8.dp))
        .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
      Text(
        text = formatStay(durationMinutes),
        color = PathlyMapColors.OnMarker,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
      )
    }
    Box(modifier = Modifier.padding(top = 2.dp)) {
      RouteBadgeMarker(bg = PathlyMapColors.CurrentStop) {
        // 「今ここに滞在中」が一目で分かるよう、白の場所ピンのグリフにする（ただの白丸より識別しやすい）。
        Icon(
          painter = painterResource(R.drawable.ic_location_on),
          contentDescription = null,
          tint = PathlyMapColors.OnMarker,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}
