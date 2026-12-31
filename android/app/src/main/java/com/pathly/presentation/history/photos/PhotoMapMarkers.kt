package com.pathly.presentation.history.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.pathly.presentation.common.DEFAULT_MARKER_Z_INDEX
import com.pathly.presentation.common.rememberClusterZoom
import com.pathly.ui.theme.PathlyMapColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

// 地図の写真の印: 白いふちの小さな写真と、下向きの三角。2 枚以上は右上に枚数。

private const val THUMBNAIL_DP = 44f
private const val BORDER_DP = 2f
private const val CORNER_DP = 6f
private const val TAIL_DP = 6f
private const val BADGE_DP = 18f
private const val BADGE_TEXT_DP = 11f

// 立ち寄りの位置の印は、番号の丸（34dp）の上に出す。
private const val STOP_LIFT_DP = 34f

// 見えている写真を押したら写真が開くように、立ち寄り・開始・終了のピン（[DEFAULT_MARKER_Z_INDEX]）より手前に置く。
private const val PHOTO_Z_INDEX = DEFAULT_MARKER_Z_INDEX + 1

/** 地図の写真の印。GoogleMap の content の中で呼ぶ。押すと [onClick]。 */
@Composable
@GoogleMapComposable
internal fun PhotoMapMarkers(points: List<PhotoMapPoint>, onClick: (PhotoMapPin) -> Unit) {
  val zoom = rememberClusterZoom()
  val pins = remember(points, zoom) { photoMapPins(points, zoom) }
  pins.forEach { pin ->
    key(pin.id) { PhotoMapMarker(pin, onClick) }
  }
}

@Composable
@GoogleMapComposable
private fun PhotoMapMarker(pin: PhotoMapPin, onClick: (PhotoMapPin) -> Unit) {
  val density = LocalDensity.current.density
  val path = pin.coverPath
  val image = produceState<Bitmap?>(initialValue = null, path, density) {
    value = path?.let { withContext(Dispatchers.IO) { decodeThumbnail(it, (THUMBNAIL_DP * density).roundToInt()) } }
  }.value
  val state = remember(pin.position) { MarkerState(position = LatLng(pin.position.latitude, pin.position.longitude)) }
  val bitmap = remember(image, pin.photos.size, density) { drawPin(image, pin.photos.size, density) }
  val icon = remember(bitmap) { BitmapDescriptorFactory.fromBitmap(bitmap) }
  val iconHeight = bitmap.height
  Marker(
    state = state,
    icon = icon,
    // 立ち寄りの写真は番号の丸の上に出す。画像に余白を足すと、その余白が丸へのタップを取るので、指す点を画像の下に外す。
    anchor = Offset(0.5f, if (pin.atStop) 1f + STOP_LIFT_DP * density / iconHeight else 1f),
    zIndex = PHOTO_Z_INDEX,
    contentDescription = "写真 ${pin.photos.size}件",
    // 吹き出しと地図の移動は出さず、拡大表示を開く。
    onClick = {
      onClick(pin)
      true
    },
  )
}

/** [path] の画像を、短い辺が [edge] 前後になるよう間引いて読む。読めなければ null。 */
private fun decodeThumbnail(path: String, edge: Int): Bitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(path, bounds)
  val shortEdge = minOf(bounds.outWidth, bounds.outHeight)
  if (shortEdge <= 0) return null
  return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = max(1, shortEdge / edge) })
}

private fun drawPin(image: Bitmap?, count: Int, density: Float): Bitmap {
  fun dp(value: Float) = value * density
  val size = dp(THUMBNAIL_DP)
  // 枚数の丸が角からはみ出す分。左右に同じだけ取って、指す点を画像の中央に保つ。
  val margin = dp(BADGE_DP) / 2
  val width = (size + margin * 2).roundToInt()
  val tail = dp(TAIL_DP)
  val height = (margin + size + tail).roundToInt()
  val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  return createBitmap(width, height).applyCanvas {
    val frame = RectF(margin, margin, margin + size, margin + size)
    paint.color = android.graphics.Color.WHITE
    drawRoundRect(frame, dp(CORNER_DP), dp(CORNER_DP), paint)
    val center = width / 2f
    drawPath(
      Path().apply {
        moveTo(center - tail, frame.bottom - 1f)
        lineTo(center + tail, frame.bottom - 1f)
        lineTo(center, frame.bottom + tail)
        close()
      },
      paint,
    )
    val inner = RectF(frame).apply { inset(dp(BORDER_DP), dp(BORDER_DP)) }
    drawCover(image, inner, dp(CORNER_DP - BORDER_DP), paint)
    if (count > 1) drawCount(count, frame.right, frame.top, density, paint)
  }
}

// 画像の中央を正方形に切り抜いて描く。まだ読めていない・画像が無いときは灰色。
private fun Canvas.drawCover(image: Bitmap?, inner: RectF, corner: Float, paint: Paint) {
  val clip = Path().apply { addRoundRect(inner, corner, corner, Path.Direction.CW) }
  save()
  clipPath(clip)
  if (image == null) {
    paint.color = android.graphics.Color.LTGRAY
    drawRect(inner, paint)
  } else {
    val edge = minOf(image.width, image.height)
    val left = (image.width - edge) / 2
    val top = (image.height - edge) / 2
    drawBitmap(image, android.graphics.Rect(left, top, left + edge, top + edge), inner, Paint(Paint.FILTER_BITMAP_FLAG))
  }
  restore()
}

private fun Canvas.drawCount(count: Int, centerX: Float, centerY: Float, density: Float, paint: Paint) {
  val radius = BADGE_DP * density / 2
  paint.color = PathlyMapColors.Route.toArgb()
  drawCircle(centerX, centerY, radius, paint)
  paint.color = PathlyMapColors.OnMarker.toArgb()
  paint.textSize = BADGE_TEXT_DP * density
  paint.typeface = Typeface.DEFAULT_BOLD
  paint.textAlign = Paint.Align.CENTER
  val text = if (count > 99) "99+" else count.toString()
  drawText(text, centerX, centerY - (paint.ascent() + paint.descent()) / 2, paint)
}
