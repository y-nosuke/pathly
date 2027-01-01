package com.pathly.domain.recording

import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.TrackSmoother
import java.time.Instant

/**
 * 記録中の集約（→ adr/0069・adr/0072・docs/designs/domain-model.md の「記録」）。記録中の経路 1 本に 1 つあり、記録を終えると消える。
 *
 * 点を受けて記録中の立ち寄りを決める（→ docs/specs/recording.md・docs/specs/stops.md）。持つのは、点の列と確定した立ち寄りだけからは
 * 決まらない記録中の状態だけ:
 * - [detectionBoundary]: 検出の到達点。これより後の補正の点だけを検出にかける（→ adr/0002）。削除では下げないので、
 *   記録中に消した立ち寄りを検出がまた足さない。
 * - [detectedStay]: 検出の立ち寄り中（3 分を超えた末尾の滞在）と、その滞在のために確保した場所（→ adr/0023。1 つの滞在に 1 回）。
 * - [manualStay]: 「今ここを立ち寄り」で手で始めた立ち寄り中。あるあいだは同じ時間帯の検出を保存しない。
 *
 * 決めたことはイベントで出し、ポリシーが経路・場所・補正の点を直す（同じトランザクション）。場所を作る・名前を引くのは集約の外。
 * 「今」は呼び出し側が渡す。コンストラクタは Repository が DB から組み立てるためのもの。新しい記録は [start] で作る。
 */
class Recording(
  override val id: TrackId,
  detectionBoundary: Instant?,
  detectedStay: DetectedStay?,
  manualStay: ManualStay?,
) : AggregateRoot<TrackId>() {

  var detectionBoundary: Instant? = detectionBoundary
    private set
  var detectedStay: DetectedStay? = detectedStay
    private set
  var manualStay: ManualStay? = manualStay
    private set

  /**
   * 立ち寄り中として見せるもの。手で始めたものがあればそれ（やめたものなら何も見せない）。
   * 無ければ、検出の立ち寄り中で、今の位置が半径の中にあり、場所を確保済みのもの。
   */
  val currentStay: CurrentStay?
    get() {
      manualStay?.let { manual ->
        if (manual.dismissed) return null
        return CurrentStay(manual.placeId, StayPeriod(manual.arrival, maxOf(manual.arrival, manual.lastInside)), manual.note)
      }
      val detected = detectedStay?.takeIf { it.visible } ?: return null
      val placeId = detected.placeId ?: return null
      return CurrentStay(placeId, detected.period, note = null)
    }

  /** 記録中の滞在（検出・手で始めたもの）が使っている場所。まだ立ち寄りの行が無いので、消す・まとめるときに見る。 */
  val heldPlaces: Set<PlaceId>
    get() = setOfNotNull(detectedStay?.placeId, manualStay?.placeId)

  // ---- 点を受ける ----

  /**
   * 点を受け、補正の点を確定し、記録中の立ち寄りを進める。
   *
   * - 補正の点: 記録中は、[smoothed]（生の点を全部、記録中の補正にかけたもの）のうち [persistedSmoothedCount] から先で確定したものを
   *   [PointsRecorded] で出す。末尾の [TrackSmoother.LIVE_LOOKAHEAD] 点はまだ動くので残す。[isFinal] なら書き足さず、
   *   経路全体を補正し直した [rewritten] に丸ごと差し替えるよう [PointsSmoothed] で出す（立ち寄りは [smoothed] のほうで決めるので、
   *   記録中に見せた立ち寄り中と食い違わない）。
   * - 手で始めた立ち寄り中: 押した地点から半径の外に出たのが 1 分続いた（または [isFinal]）なら確定し、[StopEnded] を出す（やめたものは出さない）。
   * - 検出: [storedTail]（保存済みで、到達点より後の補正の点）と、いま確定した補正の点から立ち寄りを検出する。離れた滞在は [StopEnded] を出し、
   *   到達点を進める。手で始めた立ち寄り中と重なる滞在は保存しない。末尾の滞在は立ち寄り中として持ち、初めて見せるときに [StopStarted] を出す。
   *
   * @param latest 最新の生の点（離れたかの判定と、立ち寄り中を見せるかに使う）。点が無ければ null。
   */
  fun recordPoints(
    smoothed: List<GpsPoint>,
    persistedSmoothedCount: Int,
    storedTail: List<GpsPoint>,
    latest: GpsPoint?,
    isFinal: Boolean,
    rewritten: List<GpsPoint> = smoothed,
  ) {
    val newSmoothed = confirmSmoothed(smoothed, persistedSmoothedCount, isFinal)
    if (isFinal) {
      // 測れた点が 1 つも無ければ rewritten は空。記録中に書き足した点を残さないよう、空でも差し替える。
      if (smoothed.isNotEmpty()) record(PointsSmoothed(id, rewritten))
    } else if (newSmoothed.isNotEmpty()) {
      record(PointsRecorded(id, persistedSmoothedCount, newSmoothed))
    }

    val manualFinish = advanceManualStay(latest, isFinal)
    val manualActive = manualStay
    val manualStart = (manualActive ?: manualFinish?.stay)?.arrival
    val manualEnd = if (manualActive != null) Instant.MAX else manualFinish?.stay?.lastInside
    fun overlapsManual(d: DetectedStop): Boolean = manualStart != null && manualEnd != null &&
      !d.arrivalTime.toInstant().isAfter(manualEnd) && !d.departureTime.toInstant().isBefore(manualStart)

    val boundary = detectionBoundary
    val tail = storedTail + newSmoothed.filter { boundary == null || it.timestamp.toInstant().isAfter(boundary) }
    val detected = StopDetector.detect(tail)
    // 末尾の点を含む最後の滞在は、まだ続いている（暫定）。isFinal なら末尾も確定する。
    val lastTimestamp = tail.lastOrNull()?.timestamp
    val provisional = if (isFinal) null else detected.lastOrNull()?.takeIf { it.departureTime == lastTimestamp }
    val finalized = if (provisional != null) detected.dropLast(1) else detected

    var highWater = listOfNotNull(boundary, manualFinish?.stay?.lastInside).maxOrNull()
    fun advanceTo(time: Instant) {
      if (highWater == null || time.isAfter(highWater)) highWater = time
    }
    manualFinish?.takeIf { it.persist }?.stay?.let { stay ->
      record(StopEnded(id, stay.placeId, stay.anchor, stay.period, stay.note))
    }
    for (d in finalized) {
      val period = d.period()
      // 到達点より後の点だけを見ているので、確定した滞在はどれもまだ保存していない。
      val held = detectedStay?.takeIf { it.period.arrival == period.arrival }
      if (held != null) detectedStay = null
      if (overlapsManual(d)) {
        // 手で始めた立ち寄りと同じ滞在。保存せず、先に確保した場所が使われなくなれば片付ける。
        held?.placeId?.let { record(StayPlaceReleased(id, it, createdForStay = false)) }
      } else {
        // 滞在中に確保した場所があればそれを使う（確保し直すと、重心が動いた分だけ別の場所ができる → adr/0023）。
        record(StopEnded(id, held?.placeId, d.center(), period, note = null))
      }
      advanceTo(period.departure)
    }
    detectionBoundary = highWater

    detectedStay = when {
      // 記録を終える・滞在が終わった（暫定の滞在が無い）なら、覚えていた場所を忘れる。
      provisional == null -> null

      // 手で始めた立ち寄り中があれば、そちらを見せる（検出の立ち寄り中は持ち越すだけで、場所も確保しない）。
      manualActive != null -> detectedStay

      else -> nextDetectedStay(provisional, visible = !overlapsManual(provisional) && isInside(provisional.center(), latest))
    }
  }

  /** 末尾の滞在を立ち寄り中にする。見せるのに場所がまだ無ければ [StopStarted] を出す（ポリシーが確保して [assignStayPlace] を呼ぶ）。 */
  private fun nextDetectedStay(provisional: DetectedStop, visible: Boolean): DetectedStay {
    val period = provisional.period()
    val placeId = detectedStay?.takeIf { it.period.arrival == period.arrival }?.placeId
    if (visible && placeId == null) record(StopStarted(id, period.arrival, provisional.center()))
    return DetectedStay(period, provisional.center(), placeId, visible)
  }

  /** 補正の点のうち、いま確定したもの（[persisted] から先）。 */
  private fun confirmSmoothed(smoothed: List<GpsPoint>, persisted: Int, isFinal: Boolean): List<GpsPoint> {
    val confirmed = if (isFinal) smoothed.size else (smoothed.size - TrackSmoother.LIVE_LOOKAHEAD).coerceAtLeast(0)
    return if (confirmed > persisted) smoothed.subList(persisted, confirmed).toList() else emptyList()
  }

  /** 手で始めた立ち寄り中を、最新の生の点で進める。確定したら [manualStay] から外して返す。 */
  private fun advanceManualStay(latest: GpsPoint?, isFinal: Boolean): ManualFinish? {
    val stay = manualStay ?: return null
    val updated = when {
      latest == null -> stay

      isInside(stay.anchor, latest) -> {
        val at = latest.timestamp.toInstant()
        stay.copy(lastInside = maxOf(stay.lastInside, at), outsideSince = null)
      }

      // 外に出たら、出た時刻を覚える。中に戻れば忘れる（屋内の GPS の飛びで 1 点だけ外れても確定しない）。
      else -> stay.copy(outsideSince = stay.outsideSince ?: latest.timestamp.toInstant())
    }
    val left = updated.outsideSince != null && latest != null &&
      latest.timestamp.toInstant().toEpochMilli() - updated.outsideSince.toEpochMilli() >= LEAVE_CONFIRM_MILLIS
    if (!isFinal && !left) {
      manualStay = updated
      return null
    }
    manualStay = null
    // やめた立ち寄り中は保存しない（同じ滞在を検出が保存しないよう、区間は返す）。
    return ManualFinish(updated, persist = !updated.dismissed)
  }

  /** 確定した、手で始めた立ち寄り中。[persist] が false（やめたもの）なら保存しない。 */
  private class ManualFinish(val stay: ManualStay, val persist: Boolean)

  /** 検出の立ち寄り中に確保した場所を覚える（ポリシーから → [StopStarted]。覚えたら [StayPlaceAssigned]）。その滞在がもう終わっていれば何もしない。 */
  fun assignStayPlace(arrival: Instant, placeId: PlaceId) {
    val stay = detectedStay ?: return
    if (stay.period.arrival != arrival || stay.placeId != null) return
    detectedStay = stay.copy(placeId = placeId)
    record(StayPlaceAssigned(id, placeId))
  }

  // ---- 今ここを立ち寄り・直す・やめる ----

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中を始める（3 分待たない）。押した地点（[anchor]）から半径の外に出たら確定する。
   * すでに立ち寄り中（検出・手で始めたもののどちらでも）なら、到着はそのままに場所だけ選び直す。やめた立ち寄り中は引き継がない。
   *
   * @param createdPlace [placeId] の場所を、この立ち寄り中のために新しく作ったか（選び直す・やめるときに片付ける）。
   *   手で始めた立ち寄り中で同じ場所を選び直したときは、前の印を引き継ぐ（このために作った場所を、選び直しただけで片付け漏らさない）。
   */
  fun startStay(placeId: PlaceId, createdPlace: Boolean, anchor: Coordinate, pressedAt: Instant) {
    val manual = manualStay?.takeUnless { it.dismissed }
    val detected = if (manual == null) detectedStay?.takeIf { it.visible && it.placeId != null } else null
    val arrival = manual?.arrival ?: detected?.period?.arrival ?: pressedAt
    if (detected != null) {
      detectedStay = null
      // 検出の立ち寄り中に確保していた場所は使わなくなる。誰も使っていなければ片付ける。
      if (detected.placeId != placeId) record(StayPlaceReleased(id, checkNotNull(detected.placeId), createdForStay = false))
    }
    // 手で始めた立ち寄り中の場所を選び直したら、前にこのために作った場所は、誰も使っていなければ片付ける。
    if (manual != null && manual.createdPlace && manual.placeId != placeId) {
      record(StayPlaceReleased(id, manual.placeId, createdForStay = true))
    }
    manualStay = ManualStay(
      placeId = placeId,
      arrival = arrival,
      anchor = manual?.anchor ?: anchor,
      lastInside = maxOf(manual?.lastInside ?: arrival, pressedAt),
      createdPlace = if (manual?.placeId == placeId) manual.createdPlace || createdPlace else createdPlace,
      outsideSince = null,
      note = manual?.note,
      dismissed = false,
    )
    record(StayPlaceAssigned(id, placeId))
  }

  /** 立ち寄り中のメモを付ける・直す（null で消す）。確定した立ち寄りに入る。立ち寄り中でなければ何もしない。 */
  fun editStayNote(note: Note?) {
    val stay = takeOverStay() ?: return
    manualStay = stay.copy(note = note)
  }

  /** 立ち寄り中の到着を直す。出発は離れたときに決まるので直さない。立ち寄り中でなければ何もしない。 */
  fun editStayArrival(arrival: Instant) {
    val stay = takeOverStay() ?: return
    manualStay = stay.copy(arrival = arrival, lastInside = maxOf(stay.lastInside, arrival))
  }

  /**
   * 立ち寄り中をやめる（誤検知の取り消し）。表示を消し、その場を離れるまで同じ滞在を立ち寄りにしない（離れた後・記録を終えた後も保存しない）。
   * 立ち寄り中でなければ何もしない。
   */
  fun dismissStay() {
    val stay = takeOverStay() ?: return
    manualStay = stay.copy(dismissed = true)
    record(StayPlaceReleased(id, stay.placeId, createdForStay = stay.createdPlace))
  }

  /**
   * いまの立ち寄り中を、手で始めたものとして受け取る。検出の立ち寄り中なら、その到着・場所のまま手で始めたものに切り替える
   * （直した内容を確定まで持つため。押した地点は滞在の重心）。立ち寄り中でなければ null。
   */
  private fun takeOverStay(): ManualStay? {
    manualStay?.let { return it.takeUnless { stay -> stay.dismissed } }
    val detected = detectedStay?.takeIf { it.visible } ?: return null
    val placeId = detected.placeId ?: return null
    detectedStay = null
    return ManualStay(
      placeId = placeId,
      arrival = detected.period.arrival,
      anchor = detected.center,
      lastInside = detected.period.departure,
      createdPlace = false,
      outsideSince = null,
      note = null,
      dismissed = false,
    ).also { manualStay = it }
  }

  // ---- 場所をまとめた ----

  /** [from] の場所を使っている立ち寄り中を [into] に差し替える（場所をまとめたとき → ポリシーから）。差し替えたら true。 */
  fun repointPlace(from: PlaceId, into: PlaceId): Boolean {
    var changed = false
    detectedStay?.takeIf { it.placeId == from }?.let {
      detectedStay = it.copy(placeId = into)
      changed = true
    }
    manualStay?.takeIf { it.placeId == from }?.let {
      manualStay = it.copy(placeId = into)
      changed = true
    }
    return changed
  }

  // ---- 終える ----

  /**
   * 記録を終える（→ [RecordingFinished]。経路を閉じるのはポリシー）。先に `recordPoints(isFinal = true)` で末尾を確定しておく
   * （立ち寄りを足してから閉じる → adr/0021。イベントは先入れ先出しなので、この順に処理される）。
   * 集約を消すのは呼び出し側（`UnitOfWorkScope.delete`）。
   */
  fun finish(endTime: Instant, totalDistanceMeters: Double) {
    record(RecordingFinished(id, endTime, totalDistanceMeters))
  }

  /** 状態を写す（Repository が読んだときの姿を控えるため）。 */
  fun copy(): Recording = Recording(id, detectionBoundary, detectedStay, manualStay)

  /** 状態が同じか（変わっていなければ書かないため）。イベントは比べない。 */
  fun sameStateAs(other: Recording): Boolean = id == other.id && detectionBoundary == other.detectionBoundary &&
    detectedStay == other.detectedStay && manualStay == other.manualStay

  private fun isInside(center: Coordinate, latest: GpsPoint?): Boolean = latest == null ||
    center.distanceTo(Coordinate(latest.latitude, latest.longitude)) <= StopDetector.RADIUS_METERS

  companion object {
    /** 手で始めた立ち寄り中を「離れた」とみなすまで、半径の外にいる時間。屋内の GPS の飛びで早く確定しないため。 */
    const val LEAVE_CONFIRM_MILLIS = 60_000L

    /** 記録を始める（経路を作った直後）。 */
    fun start(trackId: TrackId): Recording = Recording(trackId, detectionBoundary = null, detectedStay = null, manualStay = null)

    private fun DetectedStop.period(): StayPeriod = StayPeriod.of(arrivalTime, departureTime)
    private fun DetectedStop.center(): Coordinate = Coordinate(latitude, longitude)
  }
}

/**
 * 検出の立ち寄り中（末尾の、3 分を超えた滞在）。
 *
 * @property period 到着（滞在の同一性。滞在が伸びても動かない）〜今のところの出発。
 * @property center 滞在の重心。
 * @property placeId その滞在のために確保した場所。まだなら null。
 * @property visible 立ち寄り中として見せるか（今の位置が半径の中。離れたらすぐ消すため。保存する立ち寄りには効かない）。
 */
data class DetectedStay(val period: StayPeriod, val center: Coordinate, val placeId: PlaceId?, val visible: Boolean)

/**
 * 「今ここを立ち寄り」で手で始めた立ち寄り中。
 *
 * @property anchor 押した地点（ここから半径の外に出たら確定する）。
 * @property lastInside 最後に半径の中にいた時刻（確定したときの出発）。
 * @property createdPlace この立ち寄り中のために場所を新しく作ったか。
 * @property outsideSince 半径の外に出た時刻（中に戻ると null）。
 * @property dismissed やめた。見せも保存もしないが、離れるまで同じ滞在を検出に立ち寄りにさせない。
 */
data class ManualStay(
  val placeId: PlaceId,
  val arrival: Instant,
  val anchor: Coordinate,
  val lastInside: Instant,
  val createdPlace: Boolean,
  val outsideSince: Instant?,
  val note: Note?,
  val dismissed: Boolean,
) {
  /** 確定したときの期間（到着〜最後に中にいた時刻。到着を後ろへ直していても、到着より前にはしない）。 */
  val period: StayPeriod get() = StayPeriod(arrival, maxOf(arrival, lastInside))
}

/** 立ち寄り中として見せるもの（[Recording.currentStay]）。 */
data class CurrentStay(val placeId: PlaceId, val period: StayPeriod, val note: Note?)
