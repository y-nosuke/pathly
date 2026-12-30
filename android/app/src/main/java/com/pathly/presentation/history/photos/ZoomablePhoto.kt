package com.pathly.presentation.history.photos

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import java.io.File

/**
 * ピンチで拡大できる写真。拡大している間は 1 本指で動かせ、等倍のときだけ左右に送れる。
 * 縮小版の上に原本を重ねるので、原本を読んでいる間も写真は消えない。
 *
 * @param shown 今出しているページか。送ったら等倍に戻す。
 */
@Composable
internal fun ZoomablePhoto(path: String?, originalPath: String?, shown: Boolean, modifier: Modifier = Modifier) {
  var scale by remember(path) { mutableFloatStateOf(1f) }
  var offset by remember(path) { mutableStateOf(Offset.Zero) }
  LaunchedEffect(shown) {
    if (!shown) {
      scale = 1f
      offset = Offset.Zero
    }
  }
  Box(
    modifier = modifier
      .clipToBounds()
      .testTag("zoomablePhoto")
      .pointerInput(path) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false)
          do {
            val event = awaitPointerEvent()
            // 等倍の 1 本指は、左右に送る操作に渡す。
            if (event.changes.count { it.pressed } >= 2 || scale > 1f) {
              val next = (scale * event.calculateZoom()).coerceIn(1f, MAX_SCALE)
              val factor = next / scale
              val centroid = event.calculateCentroid(useCurrent = false)
              // 指の間の点がずれないように動かし、写真の端より外は見せない。
              if (centroid != Offset.Unspecified) {
                val fromCenter = centroid - Offset(size.width / 2f, size.height / 2f)
                val moved = fromCenter - (fromCenter - offset) * factor + event.calculatePan()
                val maxX = size.width * (next - 1f) / 2f
                val maxY = size.height * (next - 1f) / 2f
                offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                scale = next
              }
              event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
          } while (event.changes.any { it.pressed })
        }
      },
  ) {
    Box(
      modifier = Modifier.fillMaxSize().graphicsLayer {
        scaleX = scale
        scaleY = scale
        translationX = offset.x
        translationY = offset.y
      },
    ) {
      // 縮小版が無くても原本があれば、「画像がありません」は出さない。
      if (path != null || originalPath == null) {
        PhotoImage(path = path, contentScale = ContentScale.Fit, textColor = Color.White, modifier = Modifier.fillMaxSize())
      }
      if (originalPath != null) {
        val context = LocalPlatformContext.current
        val request = remember(originalPath) {
          // 大きすぎる画像は描けないので、長辺を抑えて読む。
          ImageRequest.Builder(context).data(File(originalPath)).size(MAX_DECODE_EDGE).precision(Precision.INEXACT).build()
        }
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().testTag("originalImage"))
      }
    }
  }
}

private const val MAX_SCALE = 5f
private const val MAX_DECODE_EDGE = 4096
