package com.pathly.presentation.plans

import com.pathly.domain.plan.PlanContent
import com.pathly.domain.plan.withDates
import com.pathly.domain.plan.withItemsOfPlacesRemoved
import com.pathly.domain.plan.withSavedChanges
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.StoredPlanDraft
import com.pathly.domain.query.places
import com.pathly.domain.query.toContent
import com.pathly.domain.query.withContent
import com.pathly.domain.shared.PlaceId
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 編集の中身の 1 組: 計画の中身と、外す・結び付ける予定の経路（どれも保存まで入らない編集）。
 * 今の中身・最後に書いた中身・一つ戻す・進めるで戻す先（→ docs/specs/plans.md の「一つ戻す・進める」）を、どれもこの形で持つ。
 * 編集できる項目を足すときは、ここと [sameAs] に足す。
 */
data class PlanEditSnapshot(
  val content: PlanContent,
  /** 外す予定の経路（手で外した・日付の変更で「結び付きを外す」を選んだ）。見た目では外し、「保存」で実際に外す。 */
  val unlinkTrackIds: Set<Uuid> = emptySet(),
  /** 結び付ける予定の経路（見た目では結び付け、「保存」で実際に結び付ける）。 */
  val linkTrackIds: Set<Uuid> = emptySet(),
) {
  /** 同じ中身か（変更ありか・一つ戻すに数えるかは、どれもこれで決める）。 */
  internal fun sameAs(other: PlanEditSnapshot): Boolean = content.sameAs(other.content) && unlinkTrackIds == other.unlinkTrackIds && linkTrackIds == other.linkTrackIds

  /** [trackId] を結び付ける（[linked]）・外すことにした中身。外す予定・結び付ける予定を打ち消すだけのこともある。 */
  internal fun withTrackLinked(trackId: Uuid, linked: Boolean): PlanEditSnapshot = if (linked) {
    if (trackId in unlinkTrackIds) copy(unlinkTrackIds = unlinkTrackIds - trackId) else copy(linkTrackIds = linkTrackIds + trackId)
  } else {
    if (trackId in linkTrackIds) copy(linkTrackIds = linkTrackIds - trackId) else copy(unlinkTrackIds = unlinkTrackIds + trackId)
  }
}

/**
 * 計画の詳細で編集している中身（→ docs/specs/plans.md の「保存と下書き」）。
 *
 * 編集は [current]（画面の中の下書き）にだけ入り、「保存」で計画に、「下書きに残す」で下書きに書く。
 * 編集の決まり（一つ戻すの積み方・保存中は受け付けない・書いた後の作り直し）は、どれもこのクラスの関数が
 * 新しい状態を返す形で持つ。ViewModel は受けた操作をここへ渡して、返った状態を入れるだけにする（→ docs/designs/architecture.md）。
 */
data class PlanEditState(
  /** 今の中身。 */
  val current: PlanEditSnapshot,
  /** 保存済みの計画（一度も保存していなければ null）。結び付きの予定は持たない。 */
  val saved: PlanDetail?,
  /** 最後に書いた中身（保存か下書き。新しい計画なら開いたときの空の中身）。離れるときに下書きに残すかの基準。 */
  val persisted: PlanEditSnapshot,
  /** 下書きの id と保存した日時（下書きが無ければ null）。 */
  val draftId: Uuid? = null,
  val draftUpdatedAt: Date? = null,
  /** 一つ戻すで戻る先（古い順。最後が直前の操作の前）。保存・下書きを捨てるで空になる。 */
  val undoStack: List<PlanEditSnapshot> = emptyList(),
  /** 一つ進めるで進む先（最後が直前に戻した操作の後）。新しい操作で空になる。 */
  val redoStack: List<PlanEditSnapshot> = emptyList(),
  /**
   * 保存を書いている最中（→ adr/0066）。この間は中身を見せたまま編集を受け付けず、［保存］は「保存中…」で押せない。
   * 書けたら保存した中身で作り直し、書けなかったら下書き（[current]）をそのまま残す。
   */
  val isSaving: Boolean = false,
  /** 行が指す場所の名前・座標（場所の id ごと）。中身は場所を id で指すだけなので、画面に出すときにここから引く。 */
  val places: Map<Uuid, PlanPlace> = emptyMap(),
) {
  /** 画面で読む形の今の中身（id・日時は保存済みの計画のもの）。 */
  val detail: PlanDetail by lazy { (saved?.plan ?: NEW_PLAN).withContent(current.content, places) }

  // 画面などが読むための近道（値は [current] だけが持つ）。
  val unlinkTrackIds: Set<Uuid> get() = current.unlinkTrackIds
  val linkTrackIds: Set<Uuid> get() = current.linkTrackIds

  val isNew: Boolean get() = saved == null

  val canUndo: Boolean get() = undoStack.isNotEmpty()
  val canRedo: Boolean get() = redoStack.isNotEmpty()

  /** [next] の中身にする。中身が変わったら、今の中身を一つ戻すの先に積み、進めるの先は捨てる（変わらなければ数えない）。 */
  internal fun edited(next: PlanEditSnapshot): PlanEditState {
    if (next.sameAs(current)) return this
    return copy(
      current = next,
      undoStack = (undoStack + current).takeLast(UNDO_LIMIT),
      redoStack = emptyList(),
    )
  }

  /**
   * 1 つの操作（一つ戻すの 1 つ）で中身・結び付きの予定を変える（→ docs/specs/plans.md の「一つ戻す・進める」）。
   * 書いている間は受け付けない（書き終えると保存した中身で作り直すので、消えてしまう）。
   */
  internal fun changed(transform: (PlanEditSnapshot) -> PlanEditSnapshot): PlanEditState = if (isSaving) this else edited(transform(current))

  /** 1 つの操作で計画の中身を変える（[changed] の中身だけの形）。[added] は、変えた中身で初めて指す場所の名前・座標。 */
  internal fun contentChanged(added: Collection<PlanPlace> = emptyList(), transform: (PlanContent) -> PlanContent): PlanEditState {
    val next = changed { it.copy(content = transform(it.content)) }
    return if (next === this || added.isEmpty()) next else next.copy(places = places + added.associateBy { it.placeId })
  }

  /** 日付と日数を変え、[unlinkTrackIds] の経路を外す予定にする（日付と「結び付きを外す」は 1 つの操作で、一つ戻すで一緒に戻る）。 */
  internal fun withDates(startDate: LocalDate?, dayCount: Int, unlinkTrackIds: Collection<Uuid> = emptyList()): PlanEditState = changed { s ->
    unlinkTrackIds.fold(s.copy(content = s.content.withDates(startDate, dayCount))) { acc, id -> acc.withTrackLinked(id, linked = false) }
  }

  /** 経路を結び付ける・外す予定にする（1 回が一つ戻すの 1 つ）。 */
  internal fun withTrackLinked(trackId: Uuid, linked: Boolean): PlanEditState = changed { it.withTrackLinked(trackId, linked) }

  /** 一つ戻す（戻す先が無い・書いている間はそのまま）。 */
  internal fun undone(): PlanEditState {
    val back = undoStack.lastOrNull()?.takeUnless { isSaving } ?: return this
    return copy(current = back, undoStack = undoStack.dropLast(1), redoStack = redoStack + current)
  }

  /** 一つ進める（進む先が無い・書いている間はそのまま）。 */
  internal fun redone(): PlanEditState {
    val forward = redoStack.lastOrNull()?.takeUnless { isSaving } ?: return this
    return copy(current = forward, undoStack = undoStack + current, redoStack = redoStack.dropLast(1))
  }

  /**
   * 行が持つ場所の名前・座標を、場所の一覧の今の値 [known] に合わせる（場所の名前は場所のもの → docs/specs/plans.md）。
   * 中身は場所を id で指すだけなので、一つ戻すの控えにも効き、「変更あり」にもならない。変わらなければ同じものを返す。
   */
  internal fun withFreshPlaces(known: Map<Uuid, PlanPlace>): PlanEditState {
    val fresh = places.mapValues { (id, place) -> known[id] ?: place }
    return if (fresh == places) this else copy(places = fresh)
  }

  /**
   * 保存済みの中身が、この画面の外で [after] に変わった（場所を消した・まとめた・その取り消し
   * → docs/specs/plans.md の「計画で使っている場所」）。操作には数えない。
   * 手を付けていなければ（下書きも無く、保存済みのまま）そのまま取り直す。そうでなければ、変わった分を今の中身に当てる。
   * どちらでも、一つ戻す・進めるの控えにも当てる（戻してから保存しても、もう無い場所を指さないように）。
   */
  internal fun withSavedChanged(after: PlanDetail): PlanEditState {
    val before = saved ?: return this
    if (before == after) return this
    val was = before.toContent()
    val now = after.toContent()
    fun PlanEditSnapshot.rebased() = copy(content = content.withSavedChanges(was, now))
    val untouched = draftId == null && current.content.sameAs(was)
    return copy(
      current = if (untouched) current.copy(content = now) else current.rebased(),
      saved = after,
      // 下書きが無ければ最後に書いたのは保存済みの中身。下書きがあれば下書きのまま（直した行は「下書き」で残せる）。
      persisted = if (draftId == null) persisted.copy(content = now) else persisted,
      undoStack = undoStack.map { it.rebased() },
      redoStack = redoStack.map { it.rebased() },
      places = places + after.places,
    )
  }

  /**
   * 場所 [placeIds] が消えた。それを指す行（足したばかりの行・下書きの行）を、今の中身と一つ戻す・進めるの控えから外す。
   * 保存済みの中身にある場所は、その変化（[withSavedChanged]）を待つ（まとめたときは付け替わるため。どちらが先に届くかは決まらない）。
   * 操作には数えない。
   */
  internal fun withPlacesGone(placeIds: Set<Uuid>): PlanEditState {
    if (placeIds.isEmpty()) return this
    val gone = placeIds.mapTo(HashSet(), ::PlaceId)
    val savedContent = saved?.toContent()
    fun PlanEditSnapshot.cleaned() = copy(content = content.withItemsOfPlacesRemoved(gone, savedContent))
    val next = copy(
      current = current.cleaned(),
      undoStack = undoStack.map { it.cleaned() },
      redoStack = redoStack.map { it.cleaned() },
    )
    return if (next == this) this else next
  }

  /** 保存を書き始めた・書けなかった（書けなかったら下書きを残したまま編集に戻す）。 */
  internal fun withSaving(saving: Boolean): PlanEditState = copy(isSaving = saving)

  /** [written] を下書き [draftId] に書いた。書いている間に続けた編集は残す（[current] は今のまま、最後に書いた中身だけ変える）。 */
  internal fun draftWritten(written: PlanEditSnapshot, draftId: Uuid, at: Date): PlanEditState = copy(
    persisted = written,
    draftId = draftId,
    draftUpdatedAt = at,
  )

  /** 今の中身のまま、下書きを消した（下書きに残す前の中身に戻っていたとき）。一つ戻す・進めるの控えは残す。 */
  internal fun draftRemoved(): PlanEditState = copy(
    persisted = current,
    draftId = null,
    draftUpdatedAt = null,
  )

  /** 下書きを捨てて保存済みの中身に戻した状態（一度も保存していなければ null。画面を離れる）。 */
  internal fun discarded(): PlanEditState? = saved?.let { ofSaved(it) }

  /** [day] 日目がまだあればそれ、無くなっていれば null（選んでいた日を「すべて」に戻す）。 */
  internal fun dayStillThere(day: Int?): Int? = day?.takeIf { it <= current.content.dayCount }

  /** 「この版から編集する」で置き換えるものがある（保存していない変更か下書きがある）。 */
  val hasEditsToReplace: Boolean get() = hasUnsavedChanges || draftId != null

  /** 保存できる（保存済みと違う・結び付きを変える。新しい計画は中身があれば）。 */
  val canSave: Boolean get() = saved?.let { !current.sameAs(PlanEditSnapshot(it.toContent())) } ?: (draftId != null || hasUnsavedChanges)

  /** 離れるときに下書きに残す（最後に書いた中身・結び付きの予定から変えた）。 */
  val hasUnsavedChanges: Boolean get() = !current.sameAs(persisted)

  /** シートの下端の操作の行（戻す・進める・下書き・保存）を出す。押せるもの（保存・下書き・戻す・進める）があるときだけ。 */
  val showsEditActions: Boolean get() = canSave || hasUnsavedChanges || canUndo || canRedo

  companion object {
    /** 一つ戻すで戻れる数（古いものから捨てる）。 */
    const val UNDO_LIMIT = 50

    /** 一度も保存していない計画の見出し（名前などは中身から入れる → [detail]）。 */
    private val NEW_PLAN = PlanView(Uuid.NIL, title = "", note = null, startDate = null, dayCount = 1, createdAt = Date(0), updatedAt = Date(0))

    /** 保存済みの中身をそのまま開いた（保存した直後・下書きを捨てた後も）。 */
    internal fun ofSaved(saved: PlanDetail): PlanEditState = PlanEditSnapshot(saved.toContent()).let { PlanEditState(current = it, saved = saved, persisted = it, places = saved.places) }

    /** 下書きを開いた（[saved] は保存済みの中身。一度も保存していなければ null）。 */
    internal fun ofDraft(draft: StoredPlanDraft, saved: PlanDetail?): PlanEditState = PlanEditSnapshot(draft.detail.toContent(), draft.unlinkTrackIds, draft.linkTrackIds).let {
      PlanEditState(current = it, saved = saved, persisted = it, draftId = draft.draftId, draftUpdatedAt = draft.updatedAt, places = saved?.places.orEmpty() + draft.detail.places)
    }

    /** 新しい計画を開いた（まだ何も書いていない）。 */
    internal fun ofNew(title: String): PlanEditState = PlanEditSnapshot(PlanContent.empty(title)).let { PlanEditState(current = it, saved = null, persisted = it) }
  }
}
