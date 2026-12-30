package com.pathly.presentation.history.photos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.track.OriginalState
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import kotlin.uuid.Uuid

/** → docs/specs/photos.md の「取ってくる」 */
@RunWith(AndroidJUnit4::class)
class PhotoViewerTest {

  @get:Rule
  val compose = createComposeRule()

  private val image = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "viewer.jpg").also {
    val bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
      drawColor(Color.BLUE)
      drawCircle(200f, 300f, 100f, Paint().apply { color = Color.YELLOW })
    }
    it.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
  }

  private val photos = listOf("a", "b").mapIndexed { i, hash ->
    PhotoItem(Uuid.random(), null, Instant.parse("2026-05-01T00:0$i:00Z"), image.path, OriginalState.SENT, hash)
  }
  private val requests = mutableListOf<Pair<String, Boolean>>()

  private fun show(originals: Map<String, OriginalImage>) = compose.setContent {
    PathlyAndroidTheme {
      PhotoViewer(
        photos = photos,
        currentId = photos.first().id,
        stops = emptyList(),
        stopIdOf = { null },
        onCurrentChange = {},
        onSetStop = { _, _ -> },
        onRemove = {},
        onClose = {},
        originals = originals,
        onShowOriginal = { hash, requested -> requests += hash to requested },
      )
    }
  }

  @Test
  fun opening_asksForOriginal_andButtonRequestsIt() {
    show(mapOf("a" to OriginalImage.NotFetched))

    compose.onNodeWithText("原寸を表示").performClick()

    assertEquals(listOf("a" to false, "a" to true), requests)
  }

  @Test
  fun failure_offersRetry() {
    show(mapOf("a" to OriginalImage.Failed))

    compose.onNodeWithText("原寸を取れませんでした（もう一度）").performClick()

    assertEquals("a" to true, requests.last())
  }

  @Test
  fun pinch_keepsPageWhileZoomed_andSwipeWorksAtNormalSize() {
    show(mapOf("a" to OriginalImage.Ready(image.path)))
    val photo = compose.onAllNodesWithTag("zoomablePhoto")[0]

    photo.performTouchInput {
      pinch(center - Offset(50f, 0f), center - Offset(250f, 0f), center + Offset(50f, 0f), center + Offset(250f, 0f))
    }
    compose.onNodeWithTag("photoViewer").performTouchInput { swipeLeft() }
    compose.waitForIdle()

    assertEquals("拡大している間は、次の写真に送らない", listOf("a" to false), requests)

    // 縮めると等倍に戻り、送れる。
    photo.performTouchInput {
      pinch(center - Offset(300f, 0f), center - Offset(20f, 0f), center + Offset(300f, 0f), center + Offset(20f, 0f))
    }
    compose.onNodeWithTag("photoViewer").performTouchInput { swipeLeft() }
    compose.waitForIdle()

    assertEquals("b" to false, requests.last())
  }

  @Test
  fun swipe_movesCurrentPhoto_andStaysOnItWhenOrderChanges() {
    var shown by mutableStateOf(photos)
    var currentId by mutableStateOf(photos.first().id)
    compose.setContent {
      PathlyAndroidTheme {
        PhotoViewer(
          photos = shown,
          currentId = currentId,
          stops = emptyList(),
          stopIdOf = { null },
          onCurrentChange = { currentId = it },
          onSetStop = { _, _ -> },
          onRemove = {},
          onClose = {},
        )
      }
    }

    compose.onNodeWithTag("photoViewer").performTouchInput { swipeLeft() }
    compose.waitForIdle()
    assertEquals(photos.last().id, currentId)

    // 立ち寄りを変えて並びが入れ替わっても、見ている写真のまま。
    shown = photos.reversed()
    compose.waitForIdle()
    assertEquals(photos.last().id, currentId)

    // 外すと、隣の写真に移る。
    shown = listOf(photos.first())
    compose.waitForIdle()
    assertEquals(photos.first().id, currentId)
  }
}
