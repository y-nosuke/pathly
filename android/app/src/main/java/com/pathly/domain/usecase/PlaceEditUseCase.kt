package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityToLink
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.place.toFacilityLink
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.shared.VisitDate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 場所の登録・紐付け・編集の手順をまとめる。
 *
 * 記録画面・経路詳細・場所タブの3つの ViewModel がそれぞれ同じ処理を持っていた
 * （`savePlaceEdits` は約35行がほぼそのまま3コピー、登録・紐付けも同様）。さらに
 * 「近くに既存の場所があれば確認する」という判断が Composable 側に書かれていて、
 * 画面ごとに挙動がずれる余地があった。ここに集約して1箇所で直せるようにする。
 *
 * 表示メッセージは画面ごとに出し方が違う（スナックバー／トークン付き通知）ので、
 * ここでは結果だけを返し、文言と表示は呼び出し側の ViewModel に任せる。
 *
 * 場所を書き換える操作はアプリケーションサービスの形（→ docs/designs/domain-model.md の「書き込みの流れ」）:
 * [UnitOfWork] の中で場所の集約（[Place]）を読み → メソッドを呼び → 保存する。決まりは集約が持ち、ここは順番と結果だけを持つ。
 * ネットワーク（施設の詳細）は Unit of Work に入る前に引く。まとめる・消すは [MergePlacesUseCase]・[DeletePlaceUseCase]。
 */
@Singleton
class PlaceEditUseCase @Inject constructor(
  private val placeQueries: PlaceQueries,
  private val placeSearch: PlaceSearch,
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val allocation: PlaceAllocation,
  private val placeStops: PlaceStopsQueries,
  private val mergePlaces: MergePlacesUseCase,
  private val deletePlaceUseCase: DeletePlaceUseCase,
  private val clock: Clock,
  private val facilities: PickedFacilityResolver,
) {

  /** 登録の結果。 */
  sealed interface RegisterResult {
    /** 登録できた（[alreadyExisted] が true なら既存の場所に相乗りした）。 */
    data class Registered(val placeId: Uuid, val alreadyExisted: Boolean) : RegisterResult

    /**
     * 近く（検出半径）に既存の場所が見つかったので、まだ登録していない。
     * 紐付けるか新規で作るかをユーザーに選ばせ、[linkToExisting] か [registerAsNew] を呼ぶ。
     */
    data class NearbyFound(val nearby: RegisteredPlace) : RegisterResult
  }

  /**
   * 地図タップからの場所登録。**近接確認の要否まで含めて判断する**。
   *
   * - 施設（[facility] あり）は施設の同一性で同定するので確認しない
   * - 近くの既存のうち、地図に見えているもの（[isShownOnMap] が true）は、ユーザーがその目で見たうえで
   *   空き地点をタップしているので確認しない
   * - 見えていないもの（表示 OFF、または地図の絞り込みで隠れている）が近くにあれば、最寄りのそれを
   *   [RegisterResult.NearbyFound] で返して判断を委ねる（同じ場所の重複登録を防ぐ）
   *
   * この分岐はもともと TrackingScreen と TrackDetailScreen の Composable に同じものが
   * 書かれていた（ドメインの判断が UI 層にあり、画面ごとにずれる余地があった）。
   */
  suspend fun registerWithNearbyCheck(
    latitude: Double,
    longitude: Double,
    name: String?,
    wishlist: Boolean,
    priority: Priority,
    visited: Boolean,
    memo: String?,
    facility: PickedFacility?,
    isShownOnMap: (RegisteredPlace) -> Boolean,
    knownDetails: PlaceSearchResult? = null,
  ): RegisterResult {
    if (facility != null) {
      // 施設同定に任せる（隣接する別施設に相乗りしない）。
      return register(
        latitude,
        longitude,
        name,
        wishlist,
        priority,
        visited,
        memo,
        facility,
        forceNewPlace = false,
        knownDetails = knownDetails,
      )
    }
    placeQueries.loadNearbyPlaces(latitude, longitude)
      .firstOrNull { !isShownOnMap(it) }
      ?.let { return RegisterResult.NearbyFound(it) }
    return register(latitude, longitude, name, wishlist, priority, visited, memo, facility = null, forceNewPlace = true)
  }

  /**
   * 同定方法を呼び出し側が決めている場合の登録（近接確認はしない）。
   * [forceNewPlace] が true なら座標同定せず必ず新しい場所を作る。
   * [knownDetails] があれば施設情報の取得を省く（キーワード検索は取得済み）。
   *
   * 施設の詳細（ネットワーク）を先に引き、場所を見つけるか作ってから、名前・メモ・施設・行きたい・訪問済みを 1 つの
   * Unit of Work で書く。名前は未命名の場所にだけ付け、施設情報は施設名がまだ分かっていない場所にだけ書く（ほかの場面で付けたものを上書きしない）。
   */
  suspend fun register(
    latitude: Double,
    longitude: Double,
    name: String?,
    wishlist: Boolean,
    priority: Priority,
    visited: Boolean,
    memo: String?,
    facility: PickedFacility?,
    forceNewPlace: Boolean,
    knownDetails: PlaceSearchResult? = null,
  ): RegisterResult.Registered {
    val toLink = facility?.let { facilityToLink(it, knownDetails) }
    val allocated = unitOfWork.run {
      // 施設を選んだときは施設の同一性で寄せる（隣の店と分け、同じ施設はまとめる）。forceNewPlace（近接確認で「新規」・
      // 表示 ON でそのまま登録）なら座標で寄せず必ず新しく作る。どちらでもなければ 30m 以内に寄せる（→ PlaceAllocation）。
      val allocated = allocation.forUser(
        this,
        anchor = Coordinate(latitude, longitude),
        facility = toLink,
        name = PlaceName.of(name),
        newPlace = forceNewPlace,
        markResolved = false,
      )
      val place = checkNotNull(load(places, allocated.placeId)) { "見つけた・作った場所が無い" }
      val now = clock.instant()
      Note.of(memo)?.let { place.editNote(it, now) }
      if (wishlist) place.addWish(priority, now)
      // 行きたいとは独立の軸。「前に行ったことがある場所」を登録と同時に訪問済みにできる。
      if (visited) place.markVisited(true, placeStops.loadStopsOf(place.id), now)
      save(places, place)
      allocated
    }
    // 相乗りと言うのは、施設の同一性で既存の場所に寄せたときだけ（座標で寄せたときは言わない。前からの決まり）。
    return RegisterResult.Registered(allocated.placeId.value, alreadyExisted = facility != null && !allocated.created)
  }

  /**
   * 登録で場所に付ける施設。オフライン等で詳細が取れなくても、選んだときに分かっている ID と施設名は控える（少なくとも未命名には
   * ならない）。地図のアイコンの ID は API の ID とは別に持ち、後で確かめる（→ adr/0083）。
   */
  private suspend fun facilityToLink(facility: PickedFacility, knownDetails: PlaceSearchResult?): FacilityToLink = when (facility) {
    is PickedFacility.OnMap -> facilities.resolve(facility)

    is PickedFacility.Confirmed -> {
      val id = facility.googlePlaceId
      // 施設名がもう分かっている施設なら、その場所に相乗りするだけなので引かない（Google を二度叩かない。分かっている施設情報は上書きしない）。
      val details = if (placeQueries.isFacilityNamed(id)) null else knownDetails?.takeIf { it.googlePlaceId == id } ?: placeSearch.fetch(id)
      FacilityToLink(details?.toFacilityLink() ?: FacilityLink(googlePlaceId = id, name = facility.name))
    }
  }

  /** 選んだ施設（地図のアイコン・検索の結果）を持つ登録済みの場所。無ければ null（→ [PickedFacilityResolver.findHolder]）。 */
  suspend fun findRegistered(facility: PickedFacility): SameFacilityPlace? = facilities.findHolder(facility)?.let { placeQueries.loadNamedPlace(it.value) }

  /** 近接確認で「この場所に紐付け」を選んだとき。既存の場所に行きたい／訪問済み／メモを反映する（新規は作らない）。 */
  suspend fun linkToExisting(placeId: Uuid, wishlist: Boolean, priority: Priority, visited: Boolean, memo: String?) {
    editPlace(placeId) { place, now ->
      Note.of(memo)?.let { place.editNote(it, now) }
      if (wishlist) place.addWish(priority, now)
      if (visited) place.markVisited(true, placeStops.loadStopsOf(place.id), now)
    }
  }

  /**
   * 場所の編集内容を差分適用する（名前・メモ・行きたい・優先度・訪問済み）。
   *
   * 訪問済みは**行きたいとは独立**に付け外しする（adr/0020）。行きたいを外しても印は残る。
   * 手動の印は立ち寄り記録が無いときだけ意味を持つ（記録があればそれ自体で訪問済みなので、UI でも切替を出さない）。
   *
   * [link] が非 null なら、先に Google 施設への紐付け（座標・カテゴリ等の補完）も行う。
   *
   * [wishVisit] が非 null で、いま行きたいなら、その行きたいを「行った」として終える。その場所の立ち寄りを選んだなら
   * その立ち寄りに結び付け（→ adr/0082）、記録なしなら行った日で終える（→ adr/0064）。優先度を直していれば、直した優先度で
   * 履歴に残す。記録なしで終えた立ち寄りの無い場所には訪問済みの印も付く。
   *
   * [undoFulfillmentId] が非 null で、いま行きたいでなければ、その回（手で終えた最後の回）を取り消して行きたいに戻す
   * （履歴の「行きたいに戻す」→ adr/0082。決まりは [Place.undoFulfillment]）。優先度を直していれば、戻した行きたいに入れる。
   * 戻した行きたいに、入れた後の立ち寄りがもうあれば、その立ち寄りで改めて終える（[Place.reconcileWithStops]。ここで見ないと、
   * 後で関係のない立ち寄りを直したときに突然終わる）。
   *
   * **全部を 1 つの Unit of Work で書く**（→ adr/0066）。途中の姿が画面に流れず、途中で失敗したらどれも入らない。
   * 差分は [item]（編集部が見せていた保存済みの値）と比べ、違う項目だけを直す。触っていない項目は [item] と同じ値で来るので直さない
   * （編集している間にほかの画面で直された値を、古い値で上書きしない）。行きたいは、編集部が見せていた回（[PlaceListItem.wishlistId]）が
   * まだ今の回のときだけ直す（その間に立ち寄りで終わっていたら、終わった回を書き換えない）。
   */
  suspend fun saveEdits(
    item: PlaceListItem,
    name: String,
    note: String,
    wishlist: Boolean,
    priority: Priority,
    visited: Boolean,
    link: PlaceSearchResult? = null,
    wishVisit: WishVisit? = null,
    undoFulfillmentId: Uuid? = null,
  ): SaveResult = unitOfWork.run {
    val place = load(places, PlaceId(item.place.id)) ?: return@run SaveResult(linkRefused = false)
    val now = clock.instant()
    // 同じ施設を他の場所が既に持っていると紐付けは断られる（→ adr/0025）。名前・メモなど
    // 他の編集はそのまま保存し、断られたことだけ呼び出し側へ返す。
    var linkRefused = false
    if (link != null) {
      if (placeQueries.loadPlaceHoldingFacility(link.googlePlaceId, exceptPlaceId = item.place.id) != null) {
        // どちらの施設か分かったことは記録し、まとめる・選び直す・別のまま残すをユーザーに選んでもらう（→ adr/0037）。
        place.refuseFacility(link.googlePlaceId, now)
        linkRefused = true
      } else {
        place.chooseFacility(link.toFacilityLink(), now)
      }
    }
    if (name.trim() != (item.place.name ?: "").trim()) place.rename(PlaceName.of(name), now)
    val newNote = note.ifBlank { null }
    if (newNote != item.note) place.editNote(Note.of(newNote), now)

    val shownWish = item.wishlistId
    // 編集部が見せていた行きたいが、まだ今の回か（その間に立ち寄りで終わっていない）。
    val shownWishIsCurrent = shownWish != null && place.wish?.rowId == shownWish
    // 「行った」で終えたか（その行きたいが先に立ち寄りで終わっていた・選んだ立ち寄りが無くなっていた なら false）。
    var fulfilledByVisit = false
    var visitRefused = false
    var undoRefused = false
    var fulfilledAgain = false
    when {
      // 行きたいに戻す（その回を履歴から消し、その回の優先度・入れた日時で戻す）。直した優先度があれば入れる。
      undoFulfillmentId != null && shownWish == null -> {
        val restored = place.undoFulfillment(undoFulfillmentId, now)
        if (restored && wishlist && priority != place.wish?.priority) place.changeWishPriority(priority, now)
        // 戻せないのは、その間にほかで行きたいに入れ直した・ほかの回が後にできた とき。
        undoRefused = !restored
        if (restored) {
          place.reconcileWithStops(placeStops.loadStopsOf(place.id), now)
          fulfilledAgain = place.wish == null
        }
      }

      // 行った（行きたいから外し、履歴に 1 回残す）。直した優先度で残す。
      wishVisit != null && shownWish != null -> if (shownWishIsCurrent) {
        fulfilledByVisit = fulfill(place, priority, wishVisit, now)
        // 行きたいはまだ今の回なのに終えられなかったのは、選んだ立ち寄りが無くなっていた（消えた・付け替わった）とき。
        visitRefused = !fulfilledByVisit
      }

      // 新たに「行きたい」へ（ほかで入れていれば、その回のまま）。
      wishlist && shownWish == null -> place.addWish(priority, now)

      // 既に「行きたい」。優先度の変更分だけ反映する。
      wishlist && shownWish != null -> if (shownWishIsCurrent && priority != item.priority) place.changeWishPriority(priority, now)

      // 「行きたい」を外す（場所自体も訪問済みの印も残す）。
      !wishlist && shownWish != null -> if (shownWishIsCurrent) place.removeWish()
    }
    // 訪問済みは行きたいの有無に関わらず、変更分だけ反映する。
    // 行ったで終えたなら、印は終えるときに一緒に付けた（記録なし）か、立ち寄りがあって要らないので触らない。
    // 行ったを断ったなら、[visited] は行った後の姿（訪問済み）で来ているので反映しない（溜めたまま選び直してもらう）。
    if (!fulfilledByVisit && !visitRefused && item.visitCount == 0 && visited != item.isManuallyVisited) {
      place.markVisited(visited, placeStops.loadStopsOf(place.id), now)
    }
    save(places, place)
    SaveResult(linkRefused = linkRefused, visitRefused = visitRefused, undoRefused = undoRefused, fulfilledAgain = fulfilledAgain)
  }

  /** [visit] で [place] のいまの行きたいを「行った」として終える。終えたら true。 */
  private suspend fun fulfill(place: Place, priority: Priority, visit: WishVisit, now: Instant): Boolean {
    val stops = placeStops.loadStopsOf(place.id)
    return when (visit) {
      is WishVisit.AtStop -> place.fulfillAtChosenStop(priority, StopId(visit.stopId), stops)

      is WishVisit.Unrecorded -> {
        val zone = ZoneId.systemDefault()
        place.fulfillWithoutRecord(priority, visit.toVisitDate(today = now.atZone(zone).toLocalDate()), zone, stops, now)
      }
    }
  }

  /**
   * 「行きたい」をワンタップで付け外しする（場所タブの一覧の旗・経路詳細の立ち寄りの旗）。
   *
   * 今の状態は**画面が持っている値ではなく DB から読み直して**決める。経路詳細では同じ場所への
   * 立ち寄りが何行もあり、画面の値が古いまま押されると、付けたつもりで外す（逆も）ことになるため。
   * 読んでから書くまでは Unit of Work のロックで直列になる（旗を素早く 2 回押しても、2 回目は 1 回目の結果を読む）。
   * 付けるときの優先度は「中」（場所タブの一覧の旗と同じ）。訪問済みの印には触らない（→ adr/0020）。
   *
   * @return 付け外しのあとに行きたいに入っているか。場所が無ければ null（何もしない）。
   */
  suspend fun toggleWishlist(placeId: Uuid): Boolean? = editPlace(placeId) { place, now ->
    if (place.wish != null) {
      place.removeWish()
      false
    } else {
      place.addWish(Priority.MEDIUM, now)
      true
    }
  }

  /**
   * 場所の名前（自分で付けた名前）を変える（空なら未命名に戻す。その場所の全ての訪問に効く）。
   * 立ち寄り中の表示は、場所の表から読み出すので、すぐ変わる（書き込み側から押し込まない）。
   */
  suspend fun rename(placeId: Uuid, name: String) {
    editPlace(placeId) { place, now -> place.rename(PlaceName.of(name), now) }
  }

  /** 場所のメモを変える（空ならメモなし。行きたいと独立）。 */
  suspend fun editNote(placeId: Uuid, note: String?) {
    editPlace(placeId) { place, now -> place.editNote(Note.of(note), now) }
  }

  /** 手動の訪問済みの印を付け外しする（行きたいと独立 → adr/0020。立ち寄りのある場所では何もしない）。 */
  suspend fun setVisited(placeId: Uuid, visited: Boolean) {
    editPlace(placeId) { place, now -> place.markVisited(visited, placeStops.loadStopsOf(place.id), now) }
  }

  /** [placeId] の場所を読み、[edit] で直して保存する（1 つの Unit of Work）。場所が無ければ何もせず null。 */
  private suspend fun <T> editPlace(placeId: Uuid, edit: suspend UnitOfWorkScope.(Place, Instant) -> T): T? = unitOfWork.run {
    val place = load(places, PlaceId(placeId)) ?: return@run null
    val result = edit(place, clock.instant())
    save(places, place)
    result
  }

  /**
   * 手でまとめる相手の候補（場所の編集の「ほかの場所とまとめる」→ docs/specs/places.md）。
   * [item] から [MERGE_RADIUS_METERS] 以内のほかの場所を、近い順に返す（[item] 自身は除く）。
   */
  suspend fun findMergeCandidates(item: PlaceListItem): List<PlaceWithDistance> = placeQueries.loadPlacesAround(item.place.latitude, item.place.longitude, MERGE_RADIUS_METERS)
    .filter { it.place.placeId != item.place.id }

  /**
   * 場所を相手にまとめる（[placeId] は消える → adr/0037）。同じ施設と分かったときと、手でまとめるときの両方で使う。
   *
   * @return 取り消しの番号（[undo] に渡す）。どちらかが無い・同じ場所なら null。
   */
  suspend fun mergeIntoSameFacility(placeId: Uuid, otherPlaceId: Uuid): UndoToken? = mergePlaces.merge(placeId, otherPlaceId)

  /** 場所を消す（立ち寄りのある場所は消さない → [DeletePlaceUseCase]）。 */
  suspend fun deletePlace(placeId: Uuid): DeletePlaceUseCase.Result = deletePlaceUseCase.delete(placeId)

  /** 直近のまとめ・削除を取り消す（スナックバーの「取り消す」。[token] がもう新しくなければ何もしない）。戻せたら true。 */
  suspend fun undo(token: UndoToken): Boolean = unitOfWork.undo(token)

  /** 同じ施設の相手がいても、施設情報なしで別の場所として残す（二度と聞かない → adr/0037）。 */
  suspend fun keepAsSeparatePlace(placeId: Uuid) {
    unitOfWork.run {
      val place = load(places, PlaceId(placeId)) ?: return@run
      if (place.keepSeparate(clock.instant())) save(places, place)
    }
  }

  companion object {
    /**
     * 手でまとめる相手を探す半径。重複はたいてい近くにできるが、立ち寄りの判定に使う 30m では
     * 同じ敷地の別の入口・駐車場などが入りきらないので広めに取る。
     */
    const val MERGE_RADIUS_METERS = 200.0
  }

  /** [saveEdits] の結果。保存そのものは常に行い、施設の紐付けだけが断られることがある。 */
  data class SaveResult(
    /** 同じ施設を他の場所が既に持っていたため、Google 施設の紐付けを行わなかった。 */
    val linkRefused: Boolean,
    /**
     * 「行った」で選んだ立ち寄りが無くなっていた（消えた・ほかの場所へ付け替わった）ため、行きたいを終えなかった（→ adr/0082）。
     * ほかの編集は保存してある。
     */
    val visitRefused: Boolean = false,
    /** 「行きたいに戻す」の回が、もう戻せなかった（→ adr/0082）。ほかの編集は保存してある。 */
    val undoRefused: Boolean = false,
    /** 「行きたいに戻す」で戻したが、入れた後の立ち寄りがもうあったので、その立ち寄りで改めて「行った」になった（→ adr/0082）。 */
    val fulfilledAgain: Boolean = false,
  )
}

/** 画面で選んだ行った日（今日以前しか選べない）を値オブジェクトにする。[today] は注入した Clock の今日（端末のタイムゾーン）。 */
private fun WishVisit.Unrecorded.toVisitDate(today: LocalDate): VisitDate? = visitedOn?.let { VisitDate.of(it, today) }
