package com.pathly.presentation.history.photos

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.pathly.domain.track.PhotoPlace
import com.pathly.presentation.common.EdgeScrollAcceleration
import kotlin.uuid.Uuid

/** ドラッグで置ける所。[place] が null なら「撮影日時なし」の欄。 */
internal data class PhotoDropTarget(val place: PhotoPlace?, val bounds: Rect)

/** [position] にある置き先。どこにも掛かっていなければ null。 */
internal fun dropTargetAt(position: Offset, targets: Collection<PhotoDropTarget>): PhotoDropTarget? = targets.firstOrNull { position in it.bounds }

/**
 * 差し込む位置。[thumbnails] は区画の写真を並び順に（掴んでいるものを除く）。指より後ろになる最初の写真の id を返し、
 * null は末尾（写真の行から上下に外れているときも末尾）。
 */
internal fun insertionBefore(position: Offset, thumbnails: List<Pair<Uuid, Rect>>): Uuid? {
  if (thumbnails.isEmpty()) return null
  if (position.y < thumbnails.first().second.top || position.y > thumbnails.maxOf { it.second.bottom }) return null
  return thumbnails.firstOrNull { (_, rect) -> position.y < rect.top || (position.y <= rect.bottom && position.x < rect.center.x) }?.first
}

/** 置く所。[insertBefore] はその区画でこの写真の前に差し込む（null は末尾）。 */
internal data class PhotoDrop(val place: PhotoPlace?, val insertBefore: Uuid?)

/** 差し込む位置の線を引く写真と、その右側（末尾）か。 */
internal data class PhotoInsertionMark(val photoId: Uuid, val after: Boolean)

/**
 * 置き先を決める指の位置。一覧の上下にはみ出した指は、端に見えている置き先にいるものとして扱う
 * （シートは低く、指が外に出やすいため）。
 */
internal fun positionForDrop(pointer: Offset, listBounds: Rect, targets: List<Rect>): Offset {
  if (pointer.y >= listBounds.top && pointer.y < listBounds.bottom) return pointer
  val shown = targets.filterNot { it.isEmpty }
  if (shown.isEmpty()) return pointer
  val top = shown.minOf { it.top }
  return pointer.copy(y = pointer.y.coerceIn(top, maxOf(top, shown.maxOf { it.bottom } - 1f)))
}

/**
 * 端での送りの向きと強さ（-1 で上端いっぱい、1 で下端いっぱい、0 は送らない）。[edge] は端の帯の幅。
 */
internal fun edgeScrollRatio(y: Float, top: Float, bottom: Float, edge: Float): Float = when {
  y < top + edge -> -((top + edge - y) / edge).coerceAtMost(1f)
  y > bottom - edge -> ((y - (bottom - edge)) / edge).coerceAtMost(1f)
  else -> 0f
}

/**
 * 撮影日時のない写真をドラッグしている間の状態。位置はすべて画面の根の座標。
 *
 * 指の動きは一覧の外側（[photoDragSource]）で受ける。掴んだ写真の行が端の送りで画面の外に出ると、その行は捨てられるため。
 */
internal class PhotoDragState {
  /** 長押しで浮かせた写真（浮かせていなければ空）。動かす前から指の上に出し、置ける所の枠も出す。 */
  var liftedIds: List<Uuid> by mutableStateOf(emptyList())
    private set

  /** 浮かせた写真を動かし始めたか（置く所の判定と端の送りは、動かしてから）。 */
  var moving by mutableStateOf(false)
    private set
  var pointer: Offset by mutableStateOf(Offset.Zero)
    private set
  val dragging: Boolean get() = liftedIds.isNotEmpty()

  val targets = mutableStateMapOf<Any, PhotoDropTarget>()

  /** 写真の場所（差し込む位置を決める）と、そのうち掴めるもの。 */
  // 一覧が送られたら線の位置を計算し直すので、状態として持つ。
  val thumbnails = mutableStateMapOf<Uuid, Rect>()
  val draggable = HashSet<Uuid>()
  var listBounds: Rect = Rect.Zero

  /** 区画に並んでいる写真。一覧を描く側が入れる。 */
  var sectionOf: (PhotoPlace?) -> List<PhotoItem> = { emptyList() }

  /** 一覧をタップして置く写真（タップで置く間でなければ空）。 */
  var placingIds: List<Uuid> by mutableStateOf(emptyList())

  val placing: Boolean get() = placingIds.isNotEmpty()

  /** 置ける所の枠を出すか（浮かせている間と、タップで置く間）。 */
  val open: Boolean get() = dragging || placing

  /** [position] に置くとどこに入るか。置き先でなければ null。 */
  fun dropAt(position: Offset): PhotoDrop? = dropTargetAt(position, targets.values)?.let { PhotoDrop(it.place, insertionBefore(position, shownIn(it.place))) }

  /** 一覧の端への寄り具合（[edgeScrollRatio]）。掴んでいなければ 0。 */
  fun edgeRatio(edge: Float): Float = if (moving) edgeScrollRatio(pointer.y, listBounds.top, listBounds.bottom, edge) else 0f

  private val dropPosition: Offset get() = positionForDrop(pointer, listBounds, targets.values.map { it.bounds })

  val hovered: PhotoDropTarget? get() = if (moving) dropTargetAt(dropPosition, targets.values) else null

  val drop: PhotoDrop? get() = if (moving) dropAt(dropPosition) else null

  val mark: PhotoInsertionMark? by derivedStateOf {
    val drop = drop ?: return@derivedStateOf null
    drop.insertBefore?.let { PhotoInsertionMark(it, after = false) }
      ?: shownIn(drop.place).lastOrNull()?.let { PhotoInsertionMark(it.first, after = true) }
  }

  // 掴んでいる写真を除いた、区画の写真の場所（画面に出ているものだけ）。
  private fun shownIn(place: PhotoPlace?): List<Pair<Uuid, Rect>> = sectionOf(place)
    .filterNot { it.id in liftedIds || it.id in placingIds }
    .mapNotNull { photo -> thumbnails[photo.id]?.takeIf { !it.isEmpty }?.let { photo.id to it } }

  fun thumbnailAt(position: Offset): Uuid? = thumbnails.entries.firstOrNull { it.key in draggable && position in it.value && position in listBounds }?.key

  /** 長押しできた。 */
  fun lift(ids: List<Uuid>, position: Offset) {
    pointer = position
    liftedIds = ids
  }

  /** 浮かせた写真を動かし始めた。 */
  fun start(position: Offset) {
    pointer = position
    moving = true
  }

  fun moveTo(position: Offset) {
    pointer = position
  }

  /** 離した・打ち切られた。 */
  fun end() {
    moving = false
    liftedIds = emptyList()
  }
}

/** この場所を置き先として覚える。画面から外れたら忘れる。 */
internal fun Modifier.photoDropTarget(drag: PhotoDragState, key: Any, place: PhotoPlace?): Modifier = composed {
  DisposableEffect(drag, key) { onDispose { drag.targets.remove(key) } }
  onGloballyPositioned { drag.targets[key] = PhotoDropTarget(place, it.boundsInRoot()) }
}

/** この写真の場所を覚える。[draggable] なら掴める。 */
internal fun Modifier.photoDragItem(drag: PhotoDragState?, id: Uuid, draggable: Boolean): Modifier = if (drag == null) {
  this
} else {
  composed {
    DisposableEffect(drag, id, draggable) {
      if (draggable) drag.draggable.add(id)
      onDispose {
        drag.thumbnails.remove(id)
        drag.draggable.remove(id)
      }
    }
    onGloballyPositioned { drag.thumbnails[id] = it.boundsInRoot() }
  }
}

/**
 * 一覧の外側に付ける。撮影日時のない写真を長押しすると浮き、動かせばドラッグ、動かさず離せば [onLongPress]。
 * 長押しになった後の指は、子（押す・一覧のスクロール）に渡さない。
 *
 * タップで置く間（[PhotoDragState.placing]）は、置き先を押したら [onPlace]。指を動かせば一覧のスクロールになる。
 *
 * @param idsFor 掴んだ写真から、一緒に動かす写真を決める。
 * @param isScrolling 一覧が流れている最中か（流れを止めるタップでは置かない）。
 */
internal fun Modifier.photoDragSource(
  drag: PhotoDragState,
  idsFor: (Uuid) -> List<Uuid>,
  onLongPress: (Uuid) -> Unit,
  onDrop: (List<Uuid>, PhotoDrop) -> Unit,
  onPlace: (PhotoDrop) -> Unit,
  isScrolling: () -> Boolean,
): Modifier = composed {
  val currentIdsFor by rememberUpdatedState(idsFor)
  val currentOnLongPress by rememberUpdatedState(onLongPress)
  val currentOnDrop by rememberUpdatedState(onDrop)
  val currentOnPlace by rememberUpdatedState(onPlace)
  val haptic = LocalHapticFeedback.current
  val origin = androidx.compose.runtime.remember { arrayOf(Offset.Zero) }
  onGloballyPositioned {
    origin[0] = it.positionInRoot()
    drag.listBounds = it.boundsInRoot()
  }.pointerInput(drag) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      if (drag.placing) {
        if (isScrolling()) return@awaitEachGesture
        while (true) {
          val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
          if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
          if (!change.pressed) {
            // 置き先を押したときは、行やボタンには渡さない。
            drag.dropAt(down.position + origin[0])?.let {
              change.consume()
              currentOnPlace(it)
            }
            break
          }
        }
        return@awaitEachGesture
      }
      val id = drag.thumbnailAt(down.position + origin[0]) ?: return@awaitEachGesture
      // 長押しになる前に指が動いた・離れたら、何もしない（一覧のスクロールやタップに任せる）。
      val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
          val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
          if (change == null || !change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
        }
        true
      } == true
      if (endedEarly) return@awaitEachGesture
      haptic.performHapticFeedback(HapticFeedbackType.LongPress)
      var released = false
      drag.lift(currentIdsFor(id), down.position + origin[0])
      try {
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          event.changes.forEach { it.consume() }
          if (!change.pressed) {
            released = true
            break
          }
          val position = change.position + origin[0]
          if (drag.moving) {
            drag.moveTo(position)
          } else if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
            drag.start(position)
          }
        }
        if (released) {
          if (drag.moving) {
            drag.drop?.let { currentOnDrop(drag.liftedIds, it) }
          } else {
            currentOnLongPress(id)
          }
        }
      } finally {
        drag.end()
      }
    }
  }
}

private val AUTO_SCROLL_EDGE = 48.dp

// 端いっぱいでの初めの速さ。寄せ続けると速める（計画の並べ替えと同じ → adr/0051）。
private val AUTO_SCROLL_PER_SECOND = 300.dp

/** ドラッグしている間、指が一覧の端に寄っていれば一覧を送る。 */
@Composable
internal fun PhotoDragAutoScroll(drag: PhotoDragState, listState: LazyListState) {
  val density = LocalDensity.current
  val edge = with(density) { AUTO_SCROLL_EDGE.toPx() }
  // 端に寄せて送れる間だけフレームを回す（掴んでいるだけで回し続けると、画面が落ち着かない）。
  val scrolling by remember(drag, listState, edge) {
    derivedStateOf {
      val ratio = drag.edgeRatio(edge)
      (ratio < 0f && listState.canScrollBackward) || (ratio > 0f && listState.canScrollForward)
    }
  }
  LaunchedEffect(scrolling) {
    if (!scrolling) return@LaunchedEffect
    val speed = with(density) { AUTO_SCROLL_PER_SECOND.toPx() }
    val acceleration = EdgeScrollAcceleration(clock = SystemClock::uptimeMillis)
    var last = withFrameNanos { it }
    while (true) {
      val now = withFrameNanos { it }
      listState.scrollBy(speed * acceleration.factor() * drag.edgeRatio(edge) * (now - last) / 1_000_000_000f)
      last = now
    }
  }
}
