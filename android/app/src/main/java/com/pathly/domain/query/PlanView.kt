package com.pathly.domain.query

import com.pathly.domain.plan.PlanArrangement
import com.pathly.domain.plan.PlanContent
import com.pathly.domain.plan.PlanItem
import com.pathly.domain.plan.PlanSlot
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.shared.PlaceId
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 計画（→ docs/specs/plans.md・adr/0050）。
 *
 * 日は「1日目・2日目…」で持ち、[startDate] があれば日付はそこから求める。[startDate] が null なら「日付なし」。
 */
data class PlanView(
  /** 計画の id。一度も保存していない（画面で作り始めた）計画は [Uuid.NIL]（→ [isSaved]）。 */
  val id: Uuid,
  val title: String,
  val note: String?,
  val startDate: LocalDate?,
  /** 1 以上（1 は日帰り）。 */
  val dayCount: Int,
  val createdAt: Date,
  val updatedAt: Date,
  /** 状態（→ docs/specs/plans.md の「計画の状態」）。一度も保存していない計画は準備中。 */
  val status: PlanStatus = PlanStatus.PLANNING,
  /** 状態が実際に変わった時刻（保存していない計画は null）。 */
  val statusChangedAt: Date? = null,
  /** 「完了にしますか？」を聞くのをやめた（ダイアログで「もう聞かない」を選んだ）か。 */
  val completionPromptOff: Boolean = false,
) {
  val isDayTrip: Boolean get() = dayCount <= 1

  /** 保存したことがある計画か（一度も保存していない計画の id は [Uuid.NIL]）。 */
  val isSaved: Boolean get() = id != Uuid.NIL

  /** [day] 日目（1 から）の日付。日付なしなら null。 */
  fun dateOf(day: Int): LocalDate? = startDate?.plusDays((day - 1).toLong())

  /** 最後の日の日付。日付なしなら null。 */
  val endDate: LocalDate? get() = dateOf(dayCount)

  /**
   * 一覧のどの区分に入るか（[today] は端末の今日）。状態と日付で決める。[tripLastDay] は旅行の最後の日
   * （[PlanStatusRules.tripLastDay]。日付なしの計画は結び付いた経路から求める）。
   */
  fun groupOn(today: LocalDate, tripLastDay: LocalDate? = endDate): PlanGroup = when (status) {
    // 最後の日が過ぎた旅行中は、完了にするかを決めてもらうものなので「日付が過ぎた」に入れる（→ adr/0060）。
    PlanStatus.TRAVELING -> if (tripLastDay?.isBefore(today) == true) PlanGroup.OVERDUE else PlanGroup.TRAVELING

    PlanStatus.DONE, PlanStatus.CANCELLED -> PlanGroup.FINISHED

    PlanStatus.PLANNING -> when {
      startDate == null -> PlanGroup.UNDATED
      endDate!!.isBefore(today) -> PlanGroup.OVERDUE
      else -> PlanGroup.UPCOMING
    }
  }
}

/** 計画の一覧の区分（→ specs/plans.md の「計画の一覧」）。この順に並べる。 */
enum class PlanGroup(val label: String) {
  /** 旅行中。 */
  TRAVELING("旅行中"),

  /** 最後の日が過ぎた（準備中で経路が無い・旅行中で完了にしていない）。 */
  OVERDUE("日付が過ぎた"),

  /** 準備中で、最後の日が今日以降。 */
  UPCOMING("これから"),

  /** 準備中で、日付なし。 */
  UNDATED("日付なし"),

  /** 完了・中止。 */
  FINISHED("終わった"),
}

/**
 * 計画の一覧の 1 行。保存済みの計画か、一度も保存していない新しい計画の下書き（[PlanView.id] が 0）。
 * 下書きがあれば、名前・日付・場所の数は下書きのもの（開くと下書きの続きから始まるため）。
 */
data class PlanSummary(
  val plan: PlanView,
  /** 場所の行の数。 */
  val placeCount: Int,
  /** 下書きの id（下書きが無ければ null）。 */
  val draftId: Uuid? = null,
  /** 結び付いた経路の数（日付で自動 ＋ 手で結び付け → [PlanActuals]）。 */
  val linkedTrackCount: Int = 0,
  /** 場所の行のうち「行った」の数。 */
  val visitedCount: Int = 0,
  /** 記録中の経路が結び付いている。 */
  val isRecording: Boolean = false,
  /**
   * 「終わった」の区分の並びに使う最後の日。日付ありなら最後の日、日付なしなら結び付いた経路が始まった日のうち最後の日、
   * どちらも無ければ状態が変わった日（→ specs/plans.md の「計画の一覧」）。
   */
  val lastDay: LocalDate? = null,
  /** 旅行の最後の日（[PlanStatusRules.tripLastDay]。一覧の区分に使う）。 */
  val tripLastDay: LocalDate? = plan.endDate,
) {
  val hasDraft: Boolean get() = draftId != null

  /** 一覧のどの区分に入るか（→ [PlanView.groupOn]）。 */
  fun groupOn(today: LocalDate): PlanGroup = plan.groupOn(today, tripLastDay)

  /** 一覧の中で見分ける鍵（保存済みは計画の id、新しい計画の下書きは下書きの id）。 */
  val key: String get() = if (plan.isSaved) "plan:${plan.id}" else "draft:$draftId"
}

/** ある場所を使っている計画と、その場所が何日目に入っているか（[days] は小さい順。下書きの行にあれば下書きの日）。 */
data class PlanUsingPlace(val summary: PlanSummary, val days: List<Int>)

/** 保存した下書き（[detail] の計画の id は、一度も保存していなければ 0）。 */
data class StoredPlanDraft(
  val draftId: Uuid,
  val detail: PlanDetail,
  val updatedAt: Date,
  /** 外す予定の経路（下書きから保存したときに外す）。 */
  val unlinkTrackIds: Set<Uuid> = emptySet(),
  /** 結び付ける予定の経路（下書きから保存したときに結び付ける）。 */
  val linkTrackIds: Set<Uuid> = emptySet(),
)

/**
 * 計画の行。[place] があれば場所の行、null なら予定の行（内容は [title]）。
 * [plannedTime] は着く時刻（0 時からの分）、[stayMinutes] は滞在の目安（分）。どちらも任意。
 */
data class PlanItemView(
  val id: Uuid,
  val planId: Uuid,
  val dayIndex: Int,
  val position: Int,
  val place: PlanPlace?,
  val title: String?,
  val note: String?,
  val plannedTime: Int?,
  val stayMinutes: Int?,
) {
  val isPlace: Boolean get() = place != null

  /** 予定の出発時刻（着く時刻 ＋ 滞在の目安。どちらかが無ければ null）。日をまたげば 24 時を超える。 */
  val plannedDeparture: Int? get() = if (plannedTime != null && stayMinutes != null) plannedTime + stayMinutes else null

  /** 行に出す名前（場所の行は場所の表示名、予定の行は内容）。 */
  val label: String get() = place?.name ?: title.orEmpty()
}

/** 場所の行が指す場所（名前は場所のもの。座標はアンカー → adr/0050）。 */
data class PlanPlace(
  val placeId: Uuid,
  val name: String,
  val latitude: Double,
  val longitude: Double,
)

/** 計画と、日ごと・順番どおりに並んだ行。 */
data class PlanDetail(
  val plan: PlanView,
  val items: List<PlanItemView>,
) {
  /** [day] 日目の行（順番どおり）。 */
  fun itemsOn(day: Int): List<PlanItemView> = items.filter { it.dayIndex == day }

  /** 場所の行の日ごとの番号（1 から。予定の行は数えない）。行の id → 番号。 */
  val placeNumbers: Map<Uuid, Int> by lazy {
    buildMap {
      items.filter { it.isPlace }.groupBy { it.dayIndex }.values.forEach { dayItems ->
        dayItems.forEachIndexed { index, item -> put(item.id, index + 1) }
      }
    }
  }
}

/** 計画の中身（場所は id だけ）を取り出す。編集はこの形で行う（→ adr/0094）。 */
fun PlanDetail.toContent(): PlanContent = PlanContent(
  title = plan.title,
  note = plan.note,
  startDate = plan.startDate,
  dayCount = plan.dayCount,
  items = items.map { PlanItem(it.id, it.dayIndex, it.position, it.place?.placeId?.let(::PlaceId), it.title, it.note, it.plannedTime, it.stayMinutes) },
).arranged()

/** 行が指す場所の名前・座標（場所の id ごと）。 */
val PlanDetail.places: Map<Uuid, PlanPlace> get() = items.mapNotNull { it.place }.associateBy { it.placeId }

/**
 * 編集中の中身 [content] を、画面で読む形にする。id・日時・状態は [this] のもの、場所の名前・座標は [places] のもの。
 * [places] に無い場所の行は落とす（名前も座標も出せない。下書きの読み込みと同じ）。
 */
fun PlanView.withContent(content: PlanContent, places: Map<Uuid, PlanPlace>): PlanDetail = PlanDetail(
  plan = copy(title = content.title, note = content.note, startDate = content.startDate, dayCount = content.dayCount),
  items = content.items.mapNotNull { item ->
    val place = item.placeId?.let { places[it.value] ?: return@mapNotNull null }
    PlanItemView(item.id, id, item.dayIndex, item.position, place, item.title, item.note, item.plannedTime, item.stayMinutes)
  },
)

/** 行を日・順番で並べ、日ごとの順番を振り直す（版・下書きを読んだとき → [PlanArrangement.arrange]）。 */
fun PlanDetail.arranged(): PlanDetail = copy(
  items = PlanArrangement.arrange(items, { PlanSlot(it.id, it.dayIndex, it.position) }) { item, slot ->
    item.copy(dayIndex = slot.dayIndex, position = slot.position)
  },
)
