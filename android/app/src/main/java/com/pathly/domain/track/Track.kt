package com.pathly.domain.track

import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.TrackSmoother
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 経路の集約（→ adr/0068・docs/designs/domain-model.md の「経路」）。開始・終了・記録中か・名前・お気に入り・総移動距離と、
 * 立ち寄り（[Stop]）と写真（[Photo]）を持ち、立ち寄りの決まり（→ docs/specs/stops.md の「直す」「消す」）と写真の決まり（→ docs/specs/photos.md）を守る。
 *
 * 画面の読み出しの `com.pathly.domain.query.TrackView`・`com.pathly.domain.query.StopView` とは別物。GPS の点・補正の点は持たない（→ adr/0069）。
 *
 * - 立ち寄りの場所は id（[PlaceId]）でしか持たない。場所を作る・名前を引くのはアプリケーションサービス。
 * - 立ち寄りを変える操作は [StopsChanged] を出し、行きたいの見直しはポリシーが行う（集約は場所を知らない）。
 * - 期間の決まり（到着 ≤ 出発）は [StayPeriod] だけに置き、ここに同じ決まりを書かない。
 * - 「今」は呼び出し側が渡す（テストで時刻を決められるように）。
 *
 * コンストラクタは Repository が DB から組み立てるためのもの。新しい経路は [start] で作る。
 */
class Track(
  override val id: TrackId,
  val startTime: Instant,
  endTime: Instant?,
  recording: Boolean,
  name: String?,
  favorite: Boolean,
  totalDistanceMeters: Double?,
  stops: List<Stop>,
  photos: List<Photo>,
  val createdAt: Instant,
  updatedAt: Instant,
) : AggregateRoot<TrackId>() {

  /** 記録を終えた時刻。記録中は null。 */
  var endTime: Instant? = endTime
    private set

  /** 記録中か（終えていない。中断して残った経路も記録中のまま → adr/0021）。 */
  var recording: Boolean = recording
    private set

  /** ユーザーが付けた経路名。null は未命名（一覧では日付を見出しに使う）。 */
  var name: String? = name
    private set
  var favorite: Boolean = favorite
    private set

  /** 補正後の点列で計算した総移動距離（メートル）。null はまだ計算していない。 */
  var totalDistanceMeters: Double? = totalDistanceMeters
    private set

  /** 立ち寄り（順は問わない。画面は到着順に並べ替えて読む）。 */
  var stops: List<Stop> = stops.toList()
    private set

  /** 写真（撮影時刻の順）。 */
  var photos: List<Photo> = photos.sortedForTrack()
    private set
  var updatedAt: Instant = updatedAt
    private set

  // ---- 記録 ----

  /** 記録を終える（→ adr/0021。確定してから閉じる順は呼び出し側が守る）。もう終えていれば何もしない。 */
  fun finish(endTime: Instant, now: Instant) {
    if (!recording) return
    recording = false
    this.endTime = endTime
    updatedAt = now
    record(TrackFinalized(id))
  }

  /** 総移動距離を焼き込む（記録の確定・起動時の埋め直し）。一覧はこの値だけを読む。 */
  fun bakeDistance(meters: Double) {
    totalDistanceMeters = meters
  }

  /**
   * 生の点から作り直した補正の点 [smoothed] に差し替える（欠落をまたいで平均された点の作り直し → adr/0022）。
   * 総移動距離も焼き直し、[TrackResmoothed] を出す（補正の点を書くのは投影のポリシー）。記録中の経路は何もしない
   * （末尾は記録中の集約が書き足している）。
   */
  fun resmooth(smoothed: List<GpsPoint>) {
    if (recording) return
    bakeDistance(TrackSmoother.totalDistanceMeters(smoothed))
    record(TrackResmoothed(id, smoothed))
  }

  // ---- 名前・お気に入り ----

  /** 名前を変える。前後の空白を落とし、空なら未命名に戻す。変わらなければ何もしない。 */
  fun rename(newName: String?, now: Instant) {
    val normalized = newName?.trim()?.ifEmpty { null }
    if (normalized == name) return
    name = normalized
    updatedAt = now
    record(TrackEdited(id))
  }

  /** お気に入りを付け外しする。変わらなければ何もしない。 */
  fun changeFavorite(favorite: Boolean, now: Instant) {
    if (favorite == this.favorite) return
    this.favorite = favorite
    updatedAt = now
    record(TrackEdited(id))
  }

  // ---- 立ち寄り ----

  /**
   * 立ち寄りを足す（記録中の検出・再解析・手で足す）。[id] は足す側が先に振ってもよい（経路詳細で溜めた操作が、足した立ち寄りを
   * この id で指す → com.pathly.domain.usecase.TrackEdit）。
   */
  fun addStop(placeId: PlaceId, period: StayPeriod, note: Note?, now: Instant, id: StopId = StopId.new()) {
    stops = stops + Stop(id = id, placeId = placeId, period = period, note = note, createdAt = now)
    record(StopsChanged(setOf(placeId)))
  }

  /** [stopIds] の立ち寄りを消し、消した立ち寄りを返す（無い id は飛ばす）。 */
  fun removeStops(stopIds: Collection<StopId>): List<Stop> {
    val ids = stopIds.toSet()
    val removed = stops.filter { it.id in ids }
    if (removed.isEmpty()) return emptyList()
    stops = stops - removed.toSet()
    record(StopsChanged(removed.map { it.placeId }.toSet()))
    return removed
  }

  /**
   * [stopIds] の立ち寄りを 1 件にまとめる（→ docs/specs/stops.md の「まとめる」）。
   *
   * まとめてよいのは、この経路の同じ場所への 2 件以上だけ（混ざっていたら、どれが正か決められない。この経路に無い id が混ざっていても断る）。残すのは到着が最も早い 1 件で、
   * 期間は全体を覆い、メモは到着順に改行でつなぐ。
   *
   * @return まとめた結果。まとめられないときは null で、何も変えない。
   */
  fun mergeStops(stopIds: Collection<StopId>): StopMerge? {
    val ids = stopIds.toSet()
    val targets = stops.filter { it.id in ids }.sortedWith(compareBy<Stop> { it.period.arrival }.thenBy { it.id.value })
    if (targets.size < 2 || targets.size != ids.size || targets.distinctBy { it.placeId }.size > 1) return null
    val survivor = targets.first()
    val absorbed = targets.drop(1)
    val merged = survivor.copy(
      period = StayPeriod(targets.minOf { it.period.arrival }, targets.maxOf { it.period.departure }),
      note = Note.of(targets.mapNotNull { it.note?.value }.joinToString("\n")),
    )
    stops = stops.map { if (it.id == survivor.id) merged else it } - absorbed.toSet()
    record(StopsChanged(setOf(survivor.placeId)))
    val absorbedIds = absorbed.map { checkNotNull(it.id) }.toSet()
    record(StopsMerged(checkNotNull(survivor.id), absorbedIds))
    // 消える立ち寄りを指定していた写真は、残る立ち寄りへ移す。
    photos = photos.map { if (it.stopId?.let(::StopId) in absorbedIds) it.copy(stopId = survivor.id.value) else it }
    return StopMerge(
      survivorId = checkNotNull(survivor.id),
      absorbedIds = absorbedIds,
      placeId = survivor.placeId,
    )
  }

  /**
   * [stopId] の立ち寄りを [placeId] の場所へ付け替える（誤検知の訂正）。
   *
   * @return 付け替える前の場所。立ち寄りが無い・同じ場所なら null で、何も変えない。
   */
  fun reassignStop(stopId: StopId, placeId: PlaceId): PlaceId? {
    val stop = stopOf(stopId) ?: return null
    if (stop.placeId == placeId) return null
    replace(stop.copy(placeId = placeId))
    record(StopsChanged(setOf(stop.placeId, placeId)))
    return stop.placeId
  }

  /**
   * [from] の場所の立ち寄りを、すべて [into] の場所へ付け替える（場所をまとめたとき → ポリシーから）。立ち寄りの id・期間・メモは変えない。
   * [StopsChanged] には [into] だけを入れる（[from] は消える場所なので、行きたいを見直す・回収する相手にしない）。
   *
   * @return 付け替えた立ち寄り。無ければ空で、何も変えない。
   */
  fun repointPlace(from: PlaceId, into: PlaceId): List<StopId> {
    if (from == into) return emptyList()
    val moved = stops.filter { it.placeId == from }
    if (moved.isEmpty()) return emptyList()
    stops = stops.map { if (it.placeId == from) it.copy(placeId = into) else it }
    record(StopsChanged(setOf(into)))
    return moved.mapNotNull { it.id }
  }

  /** 立ち寄りの期間を直す（GPS の点は触らない → adr/0024）。ほかの立ち寄りと重なってもよい。変わらなければ何もしない。 */
  fun changeStopPeriod(stopId: StopId, period: StayPeriod) {
    val stop = stopOf(stopId) ?: return
    if (stop.period == period) return
    replace(stop.copy(period = period))
    // 到着を後ろへずらすと、行きたいに入れた後の立ち寄りになる・前の回を終わらせた立ち寄りでなくなることがある。
    record(StopsChanged(setOf(stop.placeId)))
  }

  /** 立ち寄りのメモを直す（null でメモなし）。立ち寄りの事実は変わらないので、イベントは出さない。 */
  fun editStopNote(stopId: StopId, note: Note?) {
    val stop = stopOf(stopId) ?: return
    if (stop.note == note) return
    replace(stop.copy(note = note))
  }

  // ---- 写真 ----

  /**
   * 写真を足す。同じ id の写真（保存した直後の下書き）と、同じ中身の写真は足さない。[stopId] を渡すと、[movedIds] の写真
   * （立ち寄りの行から選んだ追加済みのもの）の指定をその立ち寄りにする。
   */
  fun addPhotos(added: List<Photo>, movedIds: Set<Uuid> = emptySet(), stopId: Uuid? = null) {
    movedIds.forEach { setPhotoStop(it, stopId) }
    val ids = photos.mapTo(HashSet()) { it.id }
    val hashes = photos.mapTo(HashSet()) { it.contentHash }
    val new = added.filter { ids.add(it.id) && hashes.add(it.contentHash) }
    if (new.isEmpty()) return
    var position = nextPhotoPosition()
    val placed = new.map { if (it.takenAt == null) it.copy(position = position++) else it }
    photos = (photos + placed).sortedForTrack()
    record(PhotosAdded(id, placed))
  }

  /** 写真を外す。無ければ何もしない。 */
  fun removePhoto(photoId: Uuid) {
    val photo = photos.firstOrNull { it.id == photoId } ?: return
    photos = photos - photo
    if (photo.takenAt != null) {
      // 目印の写真を外したら、次の撮影日時のある写真の前に付け替える（同じ区画に無ければ末尾に並ぶ）。
      val next = photos.firstOrNull { it.takenAt != null && it.takenAt >= photo.takenAt }?.id
      photos = photos.map { if (it.beforePhotoId == photoId) it.copy(beforePhotoId = next) else it }
    }
    record(PhotosRemoved(id, setOf(photo.contentHash)))
  }

  /** 写真の立ち寄りの指定を変える（null で指定なし）。撮影日時のない写真は、その立ち寄りの下に置く。 */
  fun setPhotoStop(photoId: Uuid, stopId: Uuid?) {
    val photo = photos.firstOrNull { it.id == photoId } ?: return
    if (photo.takenAt == null) {
      movePhotos(listOf(photoId), stopId?.let { PhotoPlace(PhotoArea.AT_STOP, it) })
    } else {
      photos = photos.map { if (it.id == photoId) it.copy(stopId = stopId) else it }
    }
  }

  /**
   * 撮影日時のない写真を [place]（null で「撮影日時なし」の欄）へ移す。撮影日時のある写真は動かさない。
   *
   * [order] が null なら末尾へ（[photoIds] の順に並ぶ。もうそこにある写真は動かさない）。
   * 間に差し込むときは、[beforePhotoId] に後ろに来る撮影日時のある写真（無ければ null）を、
   * [order] に移した後のその区画の撮影日時のない写真の並びを渡す。
   */
  fun movePhotos(photoIds: List<Uuid>, place: PhotoPlace?, beforePhotoId: Uuid? = null, order: List<Uuid>? = null) {
    var position = nextPhotoPosition()
    val moved = photoIds.distinct()
      .mapNotNull { id -> photos.firstOrNull { it.id == id && it.takenAt == null && (order != null || it.place != place) } }
      .associate { it.id to it.copy(area = place?.area, stopId = place?.stopId, beforePhotoId = beforePhotoId, position = position++) }
    if (moved.isEmpty()) return
    val positions = order.orEmpty().withIndex().associate { it.value to it.index }
    photos = photos.map { photo ->
      val next = moved[photo.id] ?: photo
      positions[next.id]?.takeIf { next.takenAt == null }?.let { next.copy(position = it) } ?: next
    }.sortedForTrack()
  }

  private fun nextPhotoPosition(): Int = (photos.filter { it.takenAt == null }.maxOfOrNull { it.position } ?: -1) + 1

  // ---- 消す ----

  /** 経路を消す（立ち寄り・写真も一緒に消える）。行を消すのは Unit of Work（[com.pathly.domain.shared.UnitOfWorkScope.delete]）。 */
  fun delete() {
    if (photos.isNotEmpty()) record(PhotosRemoved(id, photos.map { it.contentHash }.toSet()))
    record(TrackDeleted(id, stops.map { it.placeId }.toSet(), stops.map { it.id }.toSet()))
  }

  private fun stopOf(stopId: StopId): Stop? = stops.firstOrNull { it.id == stopId }

  private fun replace(stop: Stop) {
    stops = stops.map { if (it.id == stop.id) stop else it }
  }

  companion object {
    /** 記録を始める（新しい経路。id は作るときに振る → adr/0077）。 */
    fun start(now: Instant, id: TrackId = TrackId.new()): Track = Track(
      id = id,
      startTime = now,
      endTime = null,
      recording = true,
      name = null,
      favorite = false,
      totalDistanceMeters = null,
      stops = emptyList(),
      photos = emptyList(),
      createdAt = now,
      updatedAt = now,
    )
  }
}

// 撮影日時のある写真を時刻の順に、その後に撮影日時のない写真を置いた順に。
private fun List<Photo>.sortedForTrack(): List<Photo> = sortedWith(compareBy<Photo, Instant?>(nullsLast()) { it.takenAt }.thenBy { it.position }.thenBy { it.id })

/**
 * 経路の 1 回の立ち寄り（`stops` の 1 行）。経路の集約の中のエンティティ。
 *
 * @property id 行の id（足したときに振る）。行きたいの履歴がこの id で指すので、保存で変えない。
 * @property placeId どの場所に立ち寄ったか（場所の集約を id で指す）。
 * @property note その訪問のメモ（場所のメモとは別物）。
 */
data class Stop(
  val id: StopId,
  val placeId: PlaceId,
  val period: StayPeriod,
  val note: Note?,
  val createdAt: Instant,
)

/** 立ち寄りをまとめた結果（[Track.mergeStops]）。 */
data class StopMerge(val survivorId: StopId, val absorbedIds: Set<StopId>, val placeId: PlaceId) {
  /** まとめた件数（残る 1 件を含む）。 */
  val count: Int get() = absorbedIds.size + 1
}
