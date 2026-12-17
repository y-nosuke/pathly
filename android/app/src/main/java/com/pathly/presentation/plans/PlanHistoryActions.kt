package com.pathly.presentation.plans

import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.normalized
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.uuid.Uuid

/** 版の中身を読み込んだ結果（[dropped] は、もう無い場所の行で外した数）。 */
internal data class VersionLoad(val detail: PlanDetail, val dropped: Int)

/**
 * 今の中身 [current] に、版 [version] の中身（題名・メモ・日付・日数・行）を入れる（→ docs/specs/plans.md の「版を見る」）。
 * もう無い場所の行は読み込めないので外す（下書きを開いたときと同じ）。場所の名前・座標は今の値 [known] にし、行には [newItemId] で仮の id を振る。
 */
internal fun PlanDetail.withVersionContent(version: PlanDetail, known: Map<Uuid, PlanPlace>, newItemId: () -> Uuid): VersionLoad {
  val items = version.items.filter { item -> item.place == null || item.place.placeId in known }
  val loaded = copy(
    plan = plan.copy(title = version.plan.title, note = version.plan.note, startDate = version.plan.startDate, dayCount = version.plan.dayCount),
    items = items.map { item -> item.copy(id = newItemId(), planId = plan.id, place = item.place?.let { known[it.placeId] }) },
  ).normalized()
  return VersionLoad(loaded, dropped = version.items.size - items.size)
}

/**
 * 計画の詳細の「変更の履歴」（→ docs/specs/plans.md の「変更の履歴」「版を見る」）。履歴を読む・版から編集する・
 * 詳細に戻ったときの一言を受け持つ。
 *
 * 編集中の中身（[state]）は読むだけで、版の中身を入れるのは [applyVersion]（ViewModel の 1 つの操作）を通す。
 */
internal class PlanHistoryActions(
  private val scope: CoroutineScope,
  private val planQueries: PlanQueries,
  /** 画面の引数の計画の id（一度も保存していなければ 0）。 */
  private val planId: () -> Uuid,
  private val state: StateFlow<PlanDetailState>,
  private val places: StateFlow<Map<Uuid, PlanPlace>>,
  private val newItemId: () -> Uuid,
  /** 日付と日数をそうしたときに日付の外になる、結び付いた経路。 */
  private val tracksOutside: (startDate: LocalDate?, dayCount: Int) -> List<TrackView>,
  /** 読み込んだ中身を、保存していない変更として入れる（一つ戻すの 1 つ）。 */
  private val applyVersion: (PlanDetail) -> Unit,
) {
  private val logger = Logger("PlanHistoryActions")

  private val edit: PlanEditState? get() = (state.value as? PlanDetailState.Loaded)?.edit

  private val _log = MutableStateFlow<PlanHistoryLog?>(null)

  /** 変更の履歴（[load] で読む。読むまでは null）。 */
  val log: StateFlow<PlanHistoryLog?> = _log.asStateFlow()

  private val _failed = MutableStateFlow(false)

  /** 変更の履歴を読めなかった（履歴の画面に出す。詳細のスナックバーはその間見えないため）。 */
  val failed: StateFlow<Boolean> = _failed.asStateFlow()

  /**
   * 変更の履歴を読み直す（履歴の一覧を開いたとき。保存済みの計画だけ）。計画の id は画面の引数から取る
   * （アプリが裏で落とされて戻ったときは、詳細の読み込みより先に履歴の画面が呼ぶため）。
   */
  fun load() {
    val planId = planId().takeIf { it != Uuid.NIL } ?: return
    scope.launch {
      try {
        _log.value = planQueries.loadHistory(planId)
        _failed.value = false
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to load plan history", e)
        _failed.value = true
      }
    }
  }

  /** 「この版から編集する」で置き換えるものがある（保存していない変更か下書きがある）。 */
  val hasEditsToReplace: Boolean get() = edit?.hasEditsToReplace == true

  /**
   * 「この版から編集する」: [versionId] の版の中身を、保存していない変更として読み込む（一つ戻すの 1 つ）。
   * 読み込めたら true（詳細がまだ読み込み中・版が無ければ false）。
   */
  fun editFromVersion(versionId: Uuid): Boolean {
    val version = _log.value?.versions?.firstOrNull { it.id == versionId }?.detail ?: return false
    val current = edit?.detail ?: return false
    val (loaded, dropped) = current.withVersionContent(version, places.value, newItemId)
    applyVersion(loaded)
    // 日付の外になる結び付いた経路は、そのまま残す（外すかは「日付と日数」で選べる）。気付けるように一言に添える。
    val outside = tracksOutside(loaded.plan.startDate, loaded.plan.dayCount).size
    // 版を見る画面から詳細へ戻ってから出す（今は詳細の画面が無く、一言を受け取る人がいない）。
    val notes = listOfNotNull(
      "もう無い場所の行 $dropped 件は外しました".takeIf { dropped > 0 },
      "日付の外の経路 ${outside}本は結び付いたままです".takeIf { outside > 0 },
    )
    _pendingMessage.value = "版を読み込みました" + if (notes.isEmpty()) "" else notes.joinToString("・", prefix = "（", postfix = "）")
    return true
  }

  private val _pendingMessage = MutableStateFlow<String?>(null)

  /** 詳細の画面に戻ったときに出す一言（「この版から編集する」の結果）。出したら [consumePendingMessage]。 */
  val pendingMessage: StateFlow<String?> = _pendingMessage.asStateFlow()

  fun consumePendingMessage() {
    _pendingMessage.value = null
  }
}
