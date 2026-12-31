package com.pathly.domain.place

import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.VisitDate
import com.pathly.domain.shared.newUuid
import java.time.Instant
import java.time.ZoneId
import kotlin.uuid.Uuid

/**
 * 場所の集約（→ adr/0068・docs/designs/domain-model.md の「場所」）。名前・メモ・アンカー座標・由来・地域・施設の紐付けと解決の状態、
 * 行きたい・手動の訪問済みの印・行きたいの履歴を持ち、行きたいの決まり（→ docs/specs/places.md の「行きたい」）を守る。
 *
 * 画面の読み出しの `com.pathly.domain.query.PlaceView`（表示名などを持つ読み出しのモデル）とは別物。
 *
 * - 立ち寄りの事実（[PlaceStops]）は経路の側にあるので、要るメソッドは引数で受け取る。集約は Repository もクエリも持たない。
 * - 「今」は呼び出し側が渡す（テストで時刻を決められるように）。
 * - 読み書きは [com.pathly.domain.shared.UnitOfWorkScope] を通す。
 *
 * コンストラクタは Repository が DB から組み立てるためのもの。新しい場所は [create] で作る（寄せるか作るかを決めるのは場所の確保 [PlaceAllocation]）。
 */
class Place(
  override val id: PlaceId,
  /** 同定に使うアンカー。作ったときに決まり、変えない（→ adr/0023）。 */
  val anchor: Coordinate,
  source: PlaceSource,
  name: PlaceName?,
  note: Note?,
  region: ResolvedRegion?,
  facility: FacilityLink?,
  mapPois: List<MapPoi>,
  resolution: FacilityResolution?,
  wish: Wish?,
  visitedMarkedAt: Instant?,
  fulfillments: List<WishFulfillment>,
  val createdAt: Instant,
  updatedAt: Instant,
) : AggregateRoot<PlaceId>() {

  /** 引いた地域（`places` の地域の列。Geocoder の住所のまま持ち、揃えるのは読むとき → [PlaceRegion.of]）。 */
  data class ResolvedRegion(val region: PlaceRegion, val resolvedAt: Instant)

  /** 由来。自分で作った（[PlaceSource.USER]）場所は自動では回収しない。USER から DETECTED には戻さない。 */
  var source: PlaceSource = source
    private set

  /** 自分で付けた名前。null は未命名（Google の施設名は [facility] にある）。 */
  var name: PlaceName? = name
    private set
  var note: Note? = note
    private set

  /** 地域。null ならまだ引いていない（引いたが分からなかったときは、分からない地域で入る）。 */
  var region: ResolvedRegion? = region
    private set
  var facility: FacilityLink? = facility
    private set

  /** この場所を指す地図のアイコンの ID（id 順。→ adr/0083）。 */
  var mapPois: List<MapPoi> = mapPois.sortedBy { it.id }
    private set
  var resolution: FacilityResolution? = resolution
    private set

  /** 地図のアイコンで選んだ施設を、まだ API で確かめていない（通信できないときに登録した など）。後で確かめる（→ adr/0083）。 */
  val awaitsFacility: Boolean get() = facility == null && mapPois.isNotEmpty() && resolution == null

  /** いまの行きたい。null なら行きたいでない。 */
  var wish: Wish? = wish
    private set

  /** 手動の訪問済みの印を付けた日時（実際に行った日時ではない）。null なら印なし（→ adr/0020）。 */
  var visitedMarkedAt: Instant? = visitedMarkedAt
    private set

  /** 行きたいの履歴（回ごと）。 */
  var fulfillments: List<WishFulfillment> = fulfillments.toList()
    private set
  var updatedAt: Instant = updatedAt
    private set

  // ---- 由来・解決の記録 ----

  /**
   * 自分で触った（手で足した・選んだ・登録した）場所を、自動の回収から守る（DETECTED → USER）。もう USER なら何もしない。
   * USER から DETECTED には戻さない。画面に出ない値なのでイベントは出さない。
   *
   * @return 上げたら true（保存が要る）。
   */
  fun claimByUser(): Boolean {
    if (source == PlaceSource.USER) return false
    source = PlaceSource.USER
    return true
  }

  /**
   * 施設の解決の記録がまだ無ければ付ける（以後、自動の名前の解決をしない）。手で足した場所に、自分で決めた印として付ける。
   * 記録があれば（確認待ち・別のまま残すを含めて）そのまま。
   *
   * @return 付けたら true（保存が要る）。
   */
  fun markFacilityResolved(now: Instant): Boolean {
    if (resolution != null) return false
    resolution = FacilityResolution(resolvedAt = now)
    return true
  }

  // ---- 名前・メモ ----

  /** 自分で付けた名前を直す（null で未命名に戻す）。変わらなければ何もしない。 */
  fun rename(newName: PlaceName?, now: Instant) {
    if (newName == name) return
    name = newName
    touched(now)
    record(PlaceEdited(id))
  }

  /** 未命名のときだけ名前を付ける（登録・手で足す立ち寄りで、ほかの場面で付けた名前を上書きしない）。付けたら true。 */
  fun nameIfUnnamed(newName: PlaceName?, now: Instant): Boolean {
    if (name != null || newName == null) return false
    rename(newName, now)
    return true
  }

  /** メモを直す（null でメモなし）。変わらなければ何もしない。 */
  fun editNote(newNote: Note?, now: Instant) {
    if (newNote == note) return
    note = newNote
    touched(now)
    record(PlaceEdited(id))
  }

  // ---- 行きたい ----

  /** 行きたいに入れる。もう行きたいなら何もしない（優先度も変えない。1 つの場所に最大 1 件）。 */
  fun addWish(priority: Priority, now: Instant) {
    if (wish != null) return
    wish = Wish(rowId = newUuid(), priority = priority, wishedAt = now, updatedAt = now)
    record(WishChanged(id))
  }

  /** 見せていた回 [round] の行きたいの優先度を変える。もう今の回でない・同じ優先度なら何もしない。 */
  fun changeWishPriority(round: Uuid, priority: Priority, now: Instant) {
    val current = currentWish(round) ?: return
    if (current.priority == priority) return
    wish = current.copy(priority = priority, updatedAt = now)
    record(WishChanged(id))
  }

  /**
   * 編集部が見せていた回 [round] が、まだ今の回ならその行きたい。その間に立ち寄りで終わった・ほかで入れ直したなら null
   * （終わった回・入れ直した回を、古い画面の操作で書き換えないため）。
   */
  private fun currentWish(round: Uuid): Wish? = wish?.takeIf { it.rowId == round }

  /** 見せていた回 [round] を行きたいから外す（→ [removeWish]）。もう今の回でなければ何もしない。 */
  fun removeWish(round: Uuid) {
    if (currentWish(round) != null) removeWish()
  }

  /** 行きたいから外す（行かずにやめた。履歴には残らない。場所と訪問済みの印は残る）。行きたいでなければ何もしない。 */
  fun removeWish() {
    if (wish == null) return
    wish = null
    record(WishChanged(id))
  }

  /**
   * 記録なしで行った（→ adr/0064）。いまの行きたいを「行った」として終え、履歴に 1 回残す。
   * 立ち寄りの無い場所なら、手動の訪問済みの印も付ける（もう付いていれば付けた日時はそのまま）。
   *
   * @param round 見せていた回。もう今の回でなければ、行きたいには触らず訪問済みの印だけ付ける（[FulfillResult.ALREADY_ENDED]）。
   * @param priority 履歴に残す優先度（編集で直していればその値）。
   * @param visitDate 行った日。分からなければ null。その日の 0 時（[zone]）を行った日時にする。
   */
  fun fulfillWithoutRecord(round: Uuid, priority: Priority, visitDate: VisitDate?, zone: ZoneId, stops: PlaceStops, now: Instant): FulfillResult {
    val current = currentWish(round) ?: return alreadyEnded(stops, now)
    fulfillments = fulfillments + WishFulfillment(
      rowId = newUuid(),
      priority = priority,
      wishedAt = current.wishedAt,
      fulfilledAt = visitDate?.value?.atStartOfDay(zone)?.toInstant(),
      source = WishFulfillmentSource.UNRECORDED,
      stopId = null,
    )
    wish = null
    if (!stops.any && visitedMarkedAt == null) visitedMarkedAt = now
    record(WishFulfilled(id))
    return FulfillResult.FULFILLED
  }

  /**
   * その場所の立ち寄りを選んで行った（→ adr/0082）。いまの行きたいを「行った」として終え、選んだ立ち寄りを指す回を履歴に残す。
   * 行った日時はその到着。入れる前の立ち寄りでもよい（入れる前に行った回を結び付けるため）。
   *
   * @param round 見せていた回。もう今の回でなければ、行きたいには触らず訪問済みの印だけ付ける（[FulfillResult.ALREADY_ENDED]）。
   * @param priority 履歴に残す優先度（編集で直していればその値）。
   * @param stopId 選んだ立ち寄り。その場所の立ち寄りでない（消えた・付け替わった）・ほかの回がもう指しているなら、
   *   何もしない（[FulfillResult.STOP_UNAVAILABLE]）。
   */
  fun fulfillAtChosenStop(round: Uuid, priority: Priority, stopId: StopId, stops: PlaceStops, now: Instant): FulfillResult {
    val current = currentWish(round) ?: return alreadyEnded(stops, now)
    val stop = stops.stops.firstOrNull { it.stopId == stopId } ?: return FulfillResult.STOP_UNAVAILABLE
    // 同じ訪問を 2 回の「行きたいで行った」に数えない。
    if (fulfillments.any { it.stopId == stopId }) return FulfillResult.STOP_UNAVAILABLE
    fulfillments = fulfillments + WishFulfillment(
      rowId = newUuid(),
      priority = priority,
      wishedAt = current.wishedAt,
      fulfilledAt = stop.arrival,
      source = WishFulfillmentSource.CHOSEN_STOP,
      stopId = stopId,
    )
    wish = null
    // 立ち寄りのある場所なので、手動の訪問済みの印は触らない（立ち寄りそれ自体で訪問済み → adr/0020）。
    record(WishFulfilled(id))
    return FulfillResult.FULFILLED
  }

  /** 「行った」の前に、見せていた回がもう終わっていた。行ったことは確かなので、立ち寄りの無い場所なら訪問済みの印を付ける。 */
  private fun alreadyEnded(stops: PlaceStops, now: Instant): FulfillResult {
    markVisited(true, stops, now)
    return FulfillResult.ALREADY_ENDED
  }

  /** 「行った」で行きたいを終えようとした結果。 */
  enum class FulfillResult {
    /** 終えて、履歴に 1 回残した。 */
    FULFILLED,

    /** 見せていた回が先に終わっていた（立ち寄りで終わった など）。 */
    ALREADY_ENDED,

    /** 選んだ立ち寄りを使えない（消えた・付け替わった・ほかの回がもう指している）。行きたいのまま。 */
    STOP_UNAVAILABLE,
  }

  /**
   * 手で終えた最後の回を取り消し、行きたいに戻す（履歴の「行きたいに戻す」→ adr/0082）。
   * 間違えて「行った」を保存したときに直すため。その回を履歴から消し、その回の入れた日時で行きたいに戻す。
   * 訪問済みの印は触らない（行きたいとは別の軸 → adr/0020。行ったこと自体が誤りなら、訪問済みのボタンで外す）。
   *
   * 戻した行きたいに、入れた後の立ち寄りがもうあれば、その立ち寄りで改めて終える（[reconcileWithStops]。ここで見ないと、
   * 後で関係のない立ち寄りを直したときに突然終わる）。
   *
   * @param rowId 戻す回（画面で見ていた回）。
   * @param priority 戻した行きたいの優先度（編集で直していればその値。改めて終えるときも、この優先度で履歴に残す）。
   */
  fun undoFulfillment(rowId: Uuid, priority: Priority, stops: PlaceStops, now: Instant): UndoFulfillmentResult {
    if (wish != null) return UndoFulfillmentResult.REFUSED
    val last = fulfillments.lastWished() ?: return UndoFulfillmentResult.REFUSED
    if (last.rowId != rowId || !last.source.byHand) return UndoFulfillmentResult.REFUSED
    fulfillments = fulfillments - last
    wish = Wish(rowId = newUuid(), priority = priority, wishedAt = last.wishedAt, updatedAt = now)
    record(WishRestored(id))
    reconcileWithStops(stops, now)
    return if (wish == null) UndoFulfillmentResult.FULFILLED_AGAIN else UndoFulfillmentResult.RESTORED
  }

  /** 手で終えた回を取り消そうとした結果。 */
  enum class UndoFulfillmentResult {
    /** 行きたいに戻した。 */
    RESTORED,

    /** 戻したが、入れた後の立ち寄りがもうあったので、その立ち寄りで改めて終えた。 */
    FULFILLED_AGAIN,

    /** いま行きたい・最後の回でない・手で終えた回でない、のどれか。何もしていない。 */
    REFUSED,
  }

  /**
   * 行きたいと履歴を、その場所の立ち寄りの事実に合わせる（立ち寄りが変わった後に、ポリシーから呼ぶ）。
   *
   * 1. 終わらせた立ち寄りを失った回（指す立ち寄りが無い・到着が入れた日時より前になった。選んで結び付けた回は、到着を比べない）を
   *    履歴から消す（→ adr/0065・adr/0082）。まとめて 2 つ以上の回が同じ立ち寄りを指すことになったら、失っていない回のうち
   *    最初に入れた回だけを残し、後の回は失ったことにする（同じ訪問を 2 回に数えない）。
   *    そのうち、後に入れた回が無い回を行きたいに戻す（入れた日時・優先度はその回のもの）。もう行きたいなら戻さない。
   * 2. 行きたいに入れた後の立ち寄りがあれば、その中で最初の到着で「行った」として終え、履歴に 1 回残す（→ adr/0036）。
   *    1 で戻した行きたいも、ほかに入れた後の立ち寄りがあれば、ここで改めて終わる。
   *
   * 記録なしで行った回は立ち寄りを指さないので、1 では消えない。
   *
   * @return 何か変わったら true（保存が要る）。
   */
  fun reconcileWithStops(stops: PlaceStops, now: Instant): Boolean {
    var changed = false
    val (gone, standing) = fulfillments.partition { it.isLostAmong(stops) }
    val duplicated = standing.filter { it.stopId != null }.groupBy { it.stopId }.values.flatMap { rounds -> rounds - rounds.minBy { it.wishedAt } }
    val lost = gone + duplicated
    if (lost.isNotEmpty()) {
      // 後の回がある回は戻さない（戻すと、後の回と同じ立ち寄りで二重に数える）。後の回は、消える回も含めて見る。
      val restorable = lost.filter { f -> fulfillments.none { it.wishedAt.isAfter(f.wishedAt) } }.firstOrNull()
      fulfillments = fulfillments - lost.toSet()
      if (restorable != null && wish == null) {
        wish = Wish(rowId = newUuid(), priority = restorable.priority, wishedAt = restorable.wishedAt, updatedAt = now)
        record(WishRestored(id))
      }
      changed = true
    }
    val current = wish
    if (current != null) {
      val reaching = stops.stops
        .filter { !it.arrival.isBefore(current.wishedAt) }
        .minWithOrNull(compareBy<StopFact> { it.arrival }.thenBy { it.stopId.value })
      if (reaching != null) {
        fulfillments = fulfillments + WishFulfillment(
          rowId = newUuid(),
          priority = current.priority,
          wishedAt = current.wishedAt,
          fulfilledAt = reaching.arrival,
          source = WishFulfillmentSource.STOP,
          stopId = reaching.stopId,
        )
        wish = null
        record(WishFulfilled(id))
        changed = true
      }
    }
    return changed
  }

  /**
   * 立ち寄りをまとめたとき、吸い込まれる立ち寄り（[absorbed]）で終わった回を、残る立ち寄り（[survivor]）で終わったことにする
   * （訪問は残るので、履歴も残す → adr/0065）。立ち寄りが変わった後の見直し（[reconcileWithStops]）より先に呼ぶ。
   * 見直しに任せると、後の回がある回は「戻せない回」として履歴から消えてしまう。
   * 指し直した結果、2 つ以上の回が残る立ち寄りを指すなら、どの回を残すかは見直しで決める（まとめた後の到着で、失っていない回から選ぶ）。
   *
   * @return 指し直した回があれば true（保存が要る）。
   */
  fun repointFulfillments(absorbed: Set<StopId>, survivor: StopId): Boolean {
    if (fulfillments.none { it.stopId in absorbed }) return false
    fulfillments = fulfillments.map { if (it.stopId in absorbed) it.copy(stopId = survivor) else it }
    return true
  }

  /**
   * 立ち寄りを指す回で、終わらせた立ち寄りを失った。入れた後の立ち寄りで終わった回（[WishFulfillmentSource.STOP]）は、
   * 消えた・ほかの場所へ移った・到着が入れた日時より前になった。選んで結び付けた回（[WishFulfillmentSource.CHOSEN_STOP]）は、
   * 消えた・ほかの場所へ移った（入れる前の立ち寄りを選ぶので、到着は入れた日時と比べない → adr/0082）。
   */
  private fun WishFulfillment.isLostAmong(stops: PlaceStops): Boolean = when (source) {
    WishFulfillmentSource.STOP -> stops.stops.none { it.stopId == stopId && !it.arrival.isBefore(wishedAt) }
    WishFulfillmentSource.CHOSEN_STOP -> stops.stops.none { it.stopId == stopId }
    WishFulfillmentSource.UNRECORDED -> false
  }

  /**
   * 立ち寄りを直すのと同じ保存で、旗の値にする。立ち寄りの変化に合わせる見直し（ポリシー）はこの後に走るので、ここで先に済ませる。
   * 後に任せると、立ち寄りを消して戻った前の回の行きたいが、外した旗をまた付けてしまう。付けるときは、もう行きたいならそのまま
   * （優先度も入れた日時も変えない）。新しく入れるときの優先度は「中」（見直しで戻った行きたいは、その回の優先度のまま）。
   * 立ち寄りが変わらない付け外し（場所タブの旗など）には見直しが要らないので、[addWish]・[removeWish] を直接使う。
   */
  fun setWishWithStopChange(wishlisted: Boolean, stops: PlaceStops, now: Instant) {
    if (wishlisted) {
      if (wish != null) return
      reconcileWithStops(stops, now)
      addWish(Priority.MEDIUM, now)
    } else {
      removeWish()
      reconcileWithStops(stops, now)
      removeWish()
    }
  }

  // ---- 訪問済み ----

  /**
   * 手動の訪問済みの印を付け外しする（行きたいとは別の軸 → adr/0020）。立ち寄りのある場所は、それ自体で訪問済みなので
   * 受け付けない（何もしない）。付けるとき、もう付いていれば付けた日時はそのまま。
   */
  fun markVisited(visited: Boolean, stops: PlaceStops, now: Instant) {
    if (stops.any) return
    when {
      visited && visitedMarkedAt == null -> visitedMarkedAt = now
      !visited && visitedMarkedAt != null -> visitedMarkedAt = null
      else -> return
    }
    record(PlaceEdited(id))
  }

  // ---- 施設 ----

  /**
   * 施設に紐付ける（施設情報を置き換え、解決の記録を新しくする → 確認待ち・別のまま残すも消える）。アンカーは動かさない。
   * 同じ施設をほかの場所が持っているかは集約をまたぐので、呼び出し側が確かめてから呼ぶ（持っていれば [refuseFacility]）。
   */
  fun linkFacility(link: FacilityLink, now: Instant) {
    facility = link
    dropMapPoiOfFacility()
    resolution = FacilityResolution(resolvedAt = now)
    record(PlaceLinked(id))
  }

  /** 施設の名前がまだ分かっていないときだけ紐付ける（登録・手で足す立ち寄りで、分かっている施設情報を上書きしない）。紐付けたら true。 */
  fun linkFacilityIfUnnamed(link: FacilityLink, now: Instant): Boolean {
    if (facility?.name != null) return false
    linkFacility(link, now)
    return true
  }

  /**
   * 施設を選び直した（場所の編集）。前の施設のアイコンの ID は捨てる（残すと、前の施設のアイコンでこの場所が開く。
   * 選んだ施設のアイコンの ID は、次に押したときに覚え直す）。
   */
  fun chooseFacility(link: FacilityLink, now: Instant) {
    if (facility?.googlePlaceId != link.googlePlaceId) mapPois = emptyList()
    linkFacility(link, now)
  }

  /**
   * 地図のアイコン [poi] がこの場所を指すと覚える（次からは問い合わせずに分かる）。ほかの場所が持っていないことは呼び出し側が確かめる。
   *
   * @return 足したら true（保存が要る）。
   */
  fun rememberMapPoi(poi: MapPoi): Boolean {
    if (mapPois.any { it.id == poi.id }) return false
    mapPois = (mapPois + poi).sortedBy { it.id }
    return true
  }

  /**
   * 確かめた施設の ID と同じなら、アイコンの ID ではなく API の ID だったので外す（どちらか分からないまま移した行 → adr/0083）。
   * 本当にアイコンの ID も同じ施設なら、次に押したときに覚え直す。
   */
  private fun dropMapPoiOfFacility() {
    mapPois = mapPois.filterNot { it.id == facility?.googlePlaceId }
  }

  /**
   * 選んだ施設を、ほかの場所がもう持っていた（→ adr/0025・0037）。紐付けず、どの施設か分かったことだけ記録する
   * （場所詳細に「確認待ち」として出る）。
   */
  fun refuseFacility(googlePlaceId: String, now: Instant) {
    resolution = FacilityResolution(resolvedAt = now, sameFacilityGooglePlaceId = googlePlaceId)
    record(PlaceLinked(id))
  }

  /**
   * 同じ施設の相手がいても、施設情報なしで別の場所として残す（→ adr/0037）。以後は聞かず、「未取得」にも数えず、問い合わせ直さない。
   *
   * 残す印は場所ごとの決定で、どの施設と別にしたかは持たない（確認待ちの記録があれば、それに印を足す）。
   * 確認待ちのダイアログからも、場所の編集で施設を選んだ直後（保存の前。まだ記録が無いことがある）のダイアログからも呼ばれる。
   * 付いている施設情報には触れない。もう残すと決めていれば何もしない。
   *
   * @return 変えたら true（保存が要る）。
   */
  fun keepSeparate(now: Instant): Boolean {
    val current = resolution
    if (current?.keptSeparate == true) return false
    resolution = (current ?: FacilityResolution(resolvedAt = now)).copy(keptSeparate = true)
    return true
  }

  // ---- 地域 ----

  /** 引いた地域を入れる（→ adr/0029）。 */
  fun resolveRegion(region: PlaceRegion, now: Instant) {
    this.region = ResolvedRegion(region, now)
    record(PlaceRegionResolved(id))
  }

  // ---- まとめる・消す（→ adr/0037・docs/specs/places.md の「手で場所をまとめる」「消す」） ----

  /**
   * [other] をこの場所に吸い込む（[other] は消える → [PlaceMerged]）。決まりは adr/0037:
   *
   * - 名前はこの場所を優先し、空なら [other] のものを使う。メモは両方にあればつなげる（この場所が先）。
   * - 行きたい・手動の訪問済みの印は、どちらかにあれば付ける。行きたいが両方にあれば、優先度は高い方。
   * - 行きたいの履歴は、[other] の回もこの場所の回にする。
   * - 施設の紐付けはこの場所を優先し、無ければ [other] のものを移す（[other] からは外す。施設は 1 つの場所にしか付かない）。
   *   地図のアイコンの ID は両方のものを合わせる（どちらのアイコンを押してもこの場所が開く → adr/0083）。
   * - どちらかが自分で作った場所（USER）なら、この場所も USER にする（自動の回収から守る）。
   *
   * 立ち寄り・計画の行は、ほかの集約にあるので [PlaceMerged] を受けたポリシーが付け替える。
   * [other] の行を消すのは呼び出し側（`UnitOfWorkScope.delete`）。**[other] を先に保存**してから、この場所を保存する
   * （[other] から外した施設を、この場所に付けるため）。
   *
   * @return 吸い込んだら true。同じ場所なら false で、何も変えない。
   */
  fun absorb(other: Place, now: Instant): Boolean {
    if (other.id == id) return false
    name = name ?: other.name
    note = Note.of(listOfNotNull(note?.value, other.note?.value).joinToString("\n"))
    if (other.source == PlaceSource.USER) source = PlaceSource.USER

    val otherWish = other.wish
    val currentWish = wish
    when {
      otherWish == null -> Unit

      // 行の id は付け替えず、この場所の新しい行にする（相手の行は相手と一緒に消える）。
      currentWish == null -> wish = otherWish.copy(rowId = newUuid())

      otherWish.priority.value > currentWish.priority.value -> wish = currentWish.copy(priority = otherWish.priority, updatedAt = now)
    }
    if (visitedMarkedAt == null) visitedMarkedAt = other.visitedMarkedAt
    fulfillments = fulfillments + other.fulfillments.map { it.copy(rowId = newUuid()) }

    val otherFacility = other.facility
    if (facility == null && otherFacility != null) {
      facility = otherFacility
      if (resolution == null) resolution = FacilityResolution(resolvedAt = other.resolution?.resolvedAt ?: now)
    }
    other.facility = null
    // 相手がまだ確かめていない施設なら、引き継いで確かめる（この場所の「見つからなかった」「自分で名前を決めた」の記録に止めさせない）。
    // 別のまま残す・確認待ちは、ユーザーの決定とその待ちなので消さない。
    if (facility == null && other.awaitsFacility && resolution?.let { !it.keptSeparate && it.sameFacilityGooglePlaceId == null } == true) resolution = null
    mapPois = (mapPois + other.mapPois).sortedBy { it.id }
    other.mapPois = emptyList()
    dropMapPoiOfFacility()
    updatedAt = now
    other.record(PlaceMerged(other.id, id))
    return true
  }

  /**
   * 聞かずにほかの場所へまとめてよいか（同じ施設と分かったときの自動のまとめ → adr/0037・adr/0050）。
   * 名前・メモ・行きたい・行きたいの履歴・訪問済みの印が何も無く、計画にも入っていない（[inPlan]）なら、まとめても失うものが無い。
   * 中身を入れた場所は、名前・メモが相手に混ざって分け直せないので聞く。由来（USER／DETECTED）は見ない。
   */
  fun isMergeableWithoutAsking(inPlan: Boolean): Boolean = name == null &&
    note == null &&
    wish == null &&
    fulfillments.isEmpty() &&
    visitedMarkedAt == null &&
    !inPlan

  /**
   * 手で消す（→ [PlaceDeleted]。行きたい・訪問済みの印・行きたいの履歴・施設の紐付けも一緒に消える。計画の行はポリシーが消す）。
   * **立ち寄りのある場所は消せない**（立ち寄りの記録は残す方針）。行を消すのは呼び出し側（`UnitOfWorkScope.delete`）。
   *
   * @return 消してよければ true。立ち寄りがあれば false で、何も変えない。
   */
  fun delete(stops: PlaceStops): Boolean {
    if (stops.any) return false
    record(PlaceDeleted(id))
    return true
  }

  /**
   * どこからも使われなくなった自動の場所を回収する（立ち寄りが変わった後に、ポリシーから呼ぶ → [PlaceDeleted]）。
   * 回収するのは、検出が作った場所（DETECTED）で、立ち寄り・行きたい・行きたいの履歴・計画（[inPlan]）のどれからも使われていないものだけ。
   * 自分で作った場所（USER）は、使われていなくても残す。行を消すのは呼び出し側（`UnitOfWorkScope.delete`）。
   *
   * @return 回収するなら true。
   */
  fun recycleIfUnused(stops: PlaceStops, inPlan: Boolean): Boolean {
    if (source != PlaceSource.DETECTED || stops.any || wish != null || fulfillments.isNotEmpty() || inPlan) return false
    record(PlaceDeleted(id))
    return true
  }

  /**
   * 記録中の立ち寄り中のために作ったが、使わなくなった場所を片付ける（選び直した・やめた → ポリシーから → [PlaceDeleted]）。
   * 自分で作った場所（USER）でも消すが、立ち寄り・行きたい・行きたいの履歴・計画（[inPlan]）のどれかから使われていれば残す。
   * 行を消すのは呼び出し側（`UnitOfWorkScope.delete`）。
   *
   * @return 消すなら true。
   */
  fun discardIfUnused(stops: PlaceStops, inPlan: Boolean): Boolean {
    if (stops.any || wish != null || fulfillments.isNotEmpty() || inPlan) return false
    record(PlaceDeleted(id))
    return true
  }

  private fun touched(now: Instant) {
    updatedAt = now
  }

  private fun recordCreated() = record(PlaceCreated(id))

  companion object {
    /**
     * 新しい場所（名前・メモ・施設・行きたいなし）を作る（→ [PlaceCreated]）。id は作るときに振る（→ adr/0077）。
     * 寄せるか作るかは場所の確保（[PlaceAllocation]）が決める。
     *
     * @param anchor 同定に使うアンカー（検出した重心・押した地点・施設の座標）。後から動かさない（→ adr/0023）。
     */
    fun create(anchor: Coordinate, source: PlaceSource, now: Instant, id: PlaceId = PlaceId.new()): Place = Place(
      id = id,
      anchor = anchor,
      source = source,
      name = null,
      note = null,
      region = null,
      facility = null,
      mapPois = emptyList(),
      resolution = null,
      wish = null,
      visitedMarkedAt = null,
      fulfillments = emptyList(),
      createdAt = now,
      updatedAt = now,
    ).also { it.recordCreated() }
  }
}
