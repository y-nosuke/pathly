package com.pathly.domain.usecase

import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.Undoable
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 立ち寄りを直す手順（再解析で足す・付け替える・期間・メモ・まとめる・消す・取り消す → docs/specs/stops.md）。
 *
 * どれも Unit of Work の中で経路の集約を読む → メソッドを呼ぶ → 保存する。行きたいの見直しは、集約が出す `StopsChanged` を受けた
 * ポリシーが同じトランザクションで行う（ここでは呼ばない）。消す・まとめるは取り消しの控えを取り、番号を返す。
 */
@Singleton
class StopEditUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val places: PlaceRepository,
  private val allocation: PlaceAllocation,
  private val clock: Clock,
  private val facilities: PickedFacilityResolver,
) {

  private val logger = Logger("StopEditUseCase")

  /**
   * 再解析の候補を立ち寄りとして足す。場所は候補の施設・座標で寄せるか作る。名前の無い場所は、ポリシーがアウトボックスに積み、
   * 後で Places で引く（→ adr/0074）。
   *
   * @return 足した件数。経路が無ければ 0。
   */
  suspend fun addCandidates(trackId: Uuid, candidates: List<StopCandidate>): Int {
    if (candidates.isEmpty()) return 0
    val edit = TrackEdit.AddStops(
      candidates.map { NewStop(StopId.new(), StayPeriod.of(it.detected.arrivalTime, it.detected.departureTime), NewStopPlace.Detected(it)) },
    )
    return unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run 0
      edit.applyTo(track, clock.instant(), AllocatingTrackEditPlaces(this, allocation, places))
      save(tracks, track)
      logger.i("Added ${candidates.size} stops for track $trackId")
      candidates.size
    }
  }

  /**
   * 誤検知の訂正: この訪問だけを、選んだ場所（[choice]）へ付け替える（→ docs/specs/stops.md の「場所を選ぶシート」）。
   * - [StopPlaceChoice.Existing]: その場所（作らない・名前も施設も変えない）。今の場所のままなら何もしない。
   * - [StopPlaceChoice.Facility]: 施設の同一性で寄せ、無ければ施設の座標で作る。
   * - [StopPlaceChoice.New]: 近くに場所があっても寄せずに新しく作る。地点は指した地点、無ければ前の場所のアンカー。名前が無ければ、
   *   検出の立ち寄りと同じく後で自動で名前を引けるように解決の記録を付けない。
   *
   * 付け替えで使われなくなった前の場所が検出由来なら、`StopsChanged` を受けたポリシーが回収する。
   */
  suspend fun reassign(trackId: Uuid, stopId: Uuid, choice: StopPlaceChoice) {
    val edit = TrackEdit.ReassignStop(StopId(stopId), choice)
    val resolved = facilities.resolveFacilities(listOf(edit))
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      val before = track.stops.firstOrNull { it.id == StopId(stopId) }?.placeId ?: return@run
      edit.applyTo(track, clock.instant(), AllocatingTrackEditPlaces(this, allocation, places, resolved))
      val after = track.stops.first { it.id == StopId(stopId) }.placeId
      if (after == before) return@run
      save(tracks, track)
      logger.i("Reassigned stop $stopId from place ${before.value} to ${after.value}")
    }
  }

  /** 立ち寄りのメモを直す（空なら消す）。 */
  suspend fun editNote(trackId: Uuid, stopId: Uuid, note: String?) {
    editTrack(trackId) { it.editStopNote(StopId(stopId), Note.of(note)) }
  }

  /**
   * 立ち寄りの期間を直す（GPS の点は触らない → adr/0024）。到着が出発より後の期間は作れないので、書かずに捨てる
   * （到着 = 出発はありうる → [StayPeriod]）。
   */
  suspend fun changePeriod(trackId: Uuid, stopId: Uuid, arrivalTime: Date, departureTime: Date) {
    val period = runCatching { StayPeriod.of(arrivalTime, departureTime) }.getOrElse {
      logger.w("Ignored invalid stop period for stop=$stopId (arrival after departure)")
      return
    }
    editTrack(trackId) { it.changeStopPeriod(StopId(stopId), period) }
  }

  /**
   * 選んだ立ち寄りを 1 件にまとめる（同じ場所の 2 件以上だけ → [Track.mergeStops]）。
   * 吸い込まれる立ち寄りで終わった行きたいの履歴は、残る立ち寄りへ指し直す（訪問は残るので → adr/0065）。
   *
   * @return まとめた結果と取り消しの番号。まとめられなければ null（何も書かない）。
   */
  suspend fun merge(trackId: Uuid, stopIds: List<Uuid>): Undoable<StopMergeResult>? {
    if (stopIds.size < 2) return null
    val undoable = unitOfWork.runUndoable {
      val track = load(tracks, TrackId(trackId)) ?: return@runUndoable null
      val merge = track.mergeStops(stopIds.map(::StopId)) ?: run {
        logger.w("Refused to merge ${stopIds.size} stops of different places")
        return@runUndoable null
      }
      save(tracks, track)
      AllocatingTrackEditPlaces(this, allocation, places).onMerged(merge)
      logger.i("Merged ${merge.count} stops into stop=${merge.survivorId.value}")
      StopMergeResult(survivingStopId = merge.survivorId.value, mergedCount = merge.count)
    }
    return undoable.result?.let { Undoable(it, undoable.undoToken) }
  }

  /**
   * 立ち寄りを消す（1 件でも複数でも）。使われなくなった検出由来の場所は、`StopsChanged` を受けたポリシーが場所ごと回収する
   * （ほかの履歴・行きたい・計画で使う場所と、自分で作った場所（USER）は残る）。取り消せば、立ち寄り・行きたい・回収した場所が消す前に戻る。
   */
  suspend fun delete(trackId: Uuid, stopIds: List<Uuid>): Undoable<StopDeletionResult> = unitOfWork.runUndoable {
    val track = load(tracks, TrackId(trackId)) ?: return@runUndoable StopDeletionResult(0)
    val removed = track.removeStops(stopIds.map(::StopId))
    if (removed.isEmpty()) return@runUndoable StopDeletionResult(0)
    save(tracks, track)
    logger.i("Deleted ${removed.size} stops")
    StopDeletionResult(stopsDeleted = removed.size)
  }

  /** 消す・まとめるを取り消す（[token] がもう新しくなければ何もしない → [UnitOfWork.undo]）。戻せたら true。 */
  suspend fun undo(token: UndoToken): Boolean = unitOfWork.undo(token)

  private suspend fun editTrack(trackId: Uuid, edit: (Track) -> Unit) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      edit(track)
      save(tracks, track)
    }
  }
}
