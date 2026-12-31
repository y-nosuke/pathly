package com.pathly.presentation.history.photos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.pathly.R
import com.pathly.domain.query.StopView
import com.pathly.domain.track.OriginalState
import com.pathly.domain.track.PhotoPlace
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 写真の拡大表示（全画面・黒地）。左右に送ると、一覧の並び順で前後の写真を出す。
 *
 * @param photos 並び順の写真。[currentId] がこの中に無くなった（外した）ら、隣の写真を出す。1 枚も無ければ閉じる。
 * @param stopIdOf いま並んでいる立ち寄り（行の間なら null）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoViewer(
  photos: List<PhotoItem>,
  currentId: Uuid,
  stops: List<StopView>,
  stopIdOf: (PhotoItem) -> Uuid?,
  onCurrentChange: (Uuid) -> Unit,
  onSetStop: (photoId: Uuid, stopId: Uuid?) -> Unit,
  onRemove: (Uuid) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  onMove: (photoIds: List<Uuid>, place: PhotoPlace?) -> Unit = { _, _ -> },
  originals: Map<String, OriginalImage> = emptyMap(),
  onShowOriginal: (contentHash: String, requested: Boolean) -> Unit = { _, _ -> },
) {
  BackHandler(onBack = onClose)
  if (photos.isEmpty()) {
    LaunchedEffect(Unit) { onClose() }
    return
  }
  val index = photos.indexOfFirst { it.id == currentId }
  val pager = rememberPagerState(initialPage = index.coerceAtLeast(0)) { photos.size }
  // 立ち寄りを変えると並びが変わるので、同じ写真を追いかける。
  LaunchedEffect(index) {
    if (index >= 0 && index != pager.currentPage) pager.scrollToPage(index)
  }
  // 送った先を今の写真にする。並びが変わったときは書き戻さない（上で同じ写真を追いかける）。
  LaunchedEffect(pager.settledPage) {
    photos.getOrNull(pager.settledPage)?.let { onCurrentChange(it.id) }
  }
  // 今の写真を外したら、同じ位置に来た隣の写真に移す。
  LaunchedEffect(photos) {
    if (index < 0) photos.getOrNull(pager.currentPage.coerceIn(photos.indices))?.let { onCurrentChange(it.id) }
  }
  val current = photos[pager.currentPage.coerceIn(photos.indices)]
  val stopName = stops.firstOrNull { it.id == stopIdOf(current) }?.place?.displayName
  var choosingStop by remember { mutableStateOf(false) }
  // 送り終わって写しがキャッシュに移っても出せるように、状態が変わったら用意し直す。
  LaunchedEffect(current.contentHash, current.original) {
    if (current.original != OriginalState.NONE) onShowOriginal(current.contentHash, false)
  }

  Surface(color = Color.Black, contentColor = Color.White, modifier = modifier.fillMaxSize().testTag("photoViewer")) {
    Column(modifier = Modifier.statusBarsPadding().navigationBarsPadding()) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = PathlySpacing.xs)) {
        IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "閉じる") }
        Text(
          text = listOfNotNull(current.takenAt?.let { DateFormatters.shortTime(Date.from(it)) } ?: "撮影日時なし", stopName).joinToString(LIST_SEPARATOR),
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f),
        )
        // ふつうは送り済みなので、送れていないときだけ知らせる。
        if (current.original == OriginalState.PENDING) {
          Icon(painterResource(R.drawable.ic_cloud_upload), contentDescription = "原本は送信待ち", modifier = Modifier.padding(end = PathlySpacing.sm))
        }
      }
      HorizontalPager(state = pager, key = { photos.getOrNull(it)?.id?.toString() ?: it }, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
        val photo = photos.getOrNull(page)
        val original = photo?.takeIf { it.original != OriginalState.NONE }?.let { originals[it.contentHash] }
        Box(modifier = Modifier.fillMaxSize()) {
          ZoomablePhoto(
            path = photo?.path,
            originalPath = (original as? OriginalImage.Ready)?.path,
            shown = page == pager.currentPage,
            modifier = Modifier.fillMaxSize(),
          )
          if (photo != null && original != null) {
            OriginalStatus(
              original = original,
              onRequest = { onShowOriginal(photo.contentHash, true) },
              modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = PathlySpacing.sm),
            )
          }
        }
      }
      Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(horizontal = PathlySpacing.md)) {
        // 黒地なので、テーマの色ではなく白で描く（押せないときは薄く）。
        val colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = 0.38f))
        // 撮影日時のない写真は、立ち寄り以外の所にも置ける。
        if (current.takenAt == null) {
          TextButton(onClick = { choosingStop = true }, colors = colors) { Text("表示する場所を変える") }
        } else {
          TextButton(onClick = { choosingStop = true }, enabled = stops.isNotEmpty(), colors = colors) { Text("立ち寄りを変える") }
        }
        TextButton(onClick = { onRemove(current.id) }, colors = colors) { Text("外す") }
      }
    }
  }

  if (choosingStop && current.takenAt == null) {
    PhotoPlaceSheet(
      stops = stops,
      selected = PhotoPlaceChoice(displayedPlace(current, stops)),
      onChoose = {
        choosingStop = false
        onMove(listOf(current.id), it)
      },
      onDismiss = { choosingStop = false },
    )
  } else if (choosingStop) {
    val choose: (Uuid?) -> Unit = { stopId ->
      choosingStop = false
      onSetStop(current.id, stopId)
    }
    // 指定している立ち寄りが一覧に無ければ、指定なしとして扱う。
    val assigned = current.stopId?.takeIf { id -> stops.any { it.id == id } }
    ModalBottomSheet(onDismissRequest = { choosingStop = false }) {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        StopChoice(label = "指定なし（撮った時刻で並べる）", selected = assigned == null, onClick = { choose(null) })
        stops.forEach { stop ->
          StopChoice(label = stop.place.displayName, selected = assigned == stop.id, onClick = { choose(stop.id) })
        }
      }
    }
  }
}

/** 原本をまだ出していないときの、写真の下の知らせと操作。 */
@Composable
private fun OriginalStatus(original: OriginalImage, onRequest: () -> Unit, modifier: Modifier = Modifier) {
  val colors = ButtonDefaults.textButtonColors(containerColor = Color.Black.copy(alpha = 0.6f), contentColor = Color.White)
  when (original) {
    is OriginalImage.Ready -> Unit
    OriginalImage.Loading -> CircularProgressIndicator(color = Color.White, modifier = modifier.testTag("originalLoading"))
    OriginalImage.NotFetched -> TextButton(onClick = onRequest, colors = colors, modifier = modifier) { Text("原寸を表示") }
    OriginalImage.Failed -> TextButton(onClick = onRequest, colors = colors, modifier = modifier) { Text("原寸を取れませんでした（もう一度）") }
  }
}

@Composable
internal fun StopChoice(label: String, selected: Boolean, onClick: () -> Unit) {
  ListItem(
    headlineContent = { Text(label) },
    leadingContent = { RadioButton(selected = selected, onClick = null) },
    modifier = Modifier.clickable(onClick = onClick),
  )
}
