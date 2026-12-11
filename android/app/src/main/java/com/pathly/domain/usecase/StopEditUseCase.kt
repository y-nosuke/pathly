package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.model.StopDeletionResult
import com.pathly.domain.model.StopMergeResult
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.Undoable
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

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
  private val stopPlaces: StopPlaces,
  private val clock: Clock,
) {

  private val logger = Logger("StopEditUseCase")

  /**
   * 再解析の候補を立ち寄りとして足す。場所は候補の施設・座標で寄せるか作る。名前の無い場所は、コミットの後に Places で引く
   * （Unit of Work の中でネットワークを呼ばない）。
   *
   * @return 足した件数。経路が無ければ 0。
   */
  suspend fun addCandidates(trackId: Long, candidates: List<StopCandidate>): Int {
    if (candidates.isEmpty()) return 0
    val id = TrackId(trackId)
    return unitOfWork.run {
      val track = load(tracks, id) ?: return@run 0
      val now = clock.instant()
      for (candidate in candidates) {
        val d = candidate.detected
        track.addStop(stopPlaces.placeForCandidate(candidate), StayPeriod.of(d.arrivalTime, d.departureTime), note = null, now)
      }
      save(tracks, track)
      afterCommit { stopPlaces.resolveUnresolvedPlaces(id) }
      logger.i("Added ${candidates.size} stops for track $trackId")
      candidates.size
    }
  }

  /**
   * 誤検知の訂正: この訪問だけを、選んだ施設（[chosen]）か、名前だけ入れた新しい場所（[customName]）へ付け替える。
   * どちらも無い・同じ場所なら何もしない。付け替えで使われなくなった前の場所が検出由来なら片付ける。
   */
  suspend fun reassign(trackId: Long, stopId: Long, chosen: PlaceSearchResult?, customName: String?) {
    val name = customName?.trim()?.ifBlank { null }
    if (chosen == null && name == null) return
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      val stop = track.stops.firstOrNull { it.id == StopId(stopId) } ?: return@run
      val newPlaceId = if (chosen != null) stopPlaces.placeForChoice(chosen) else stopPlaces.newNamedPlaceAt(stop.placeId, checkNotNull(name))
      val oldPlaceId = track.reassignStop(StopId(stopId), newPlaceId) ?: return@run
      save(tracks, track)
      disposeIfUnused(listOf(oldPlaceId))
      logger.i("Reassigned stop $stopId from place ${oldPlaceId.value} to ${newPlaceId.value}")
    }
  }

  /** 立ち寄りのメモを直す（空なら消す）。 */
  suspend fun editNote(trackId: Long, stopId: Long, note: String?) {
    editTrack(trackId) { it.editStopNote(StopId(stopId), Note.of(note)) }
  }

  /**
   * 立ち寄りの期間を直す（GPS の点は触らない → adr/0024）。到着が出発より後の期間は作れないので、書かずに捨てる
   * （到着 = 出発はありうる → [StayPeriod]）。
   */
  suspend fun changePeriod(trackId: Long, stopId: Long, arrivalTime: Date, departureTime: Date) {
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
  suspend fun merge(trackId: Long, stopIds: List<Long>): Undoable<StopMergeResult>? {
    if (stopIds.size < 2) return null
    val undoable = unitOfWork.runUndoable {
      val track = load(tracks, TrackId(trackId)) ?: return@runUndoable null
      val merge = track.mergeStops(stopIds.map(::StopId)) ?: run {
        logger.w("Refused to merge ${stopIds.size} stops of different places")
        return@runUndoable null
      }
      save(tracks, track)
      // 行きたいの見直し（ポリシー）より先に指し直す。見直しに任せると、後の回がある回は履歴から消えてしまう。
      load(places, merge.placeId)?.let { place ->
        if (place.repointFulfillments(merge.absorbedIds, merge.survivorId)) save(places, place)
      }
      logger.i("Merged ${merge.count} stops into stop=${merge.survivorId.value}")
      StopMergeResult(survivingStopId = merge.survivorId.value, mergedCount = merge.count)
    }
    return undoable.result?.let { Undoable(it, undoable.undoToken) }
  }

  /**
   * 立ち寄りを消す（1 件でも複数でも）。使われなくなった検出由来の場所は場所ごと片付け、ほかの履歴・行きたい・計画で使う場所と、
   * 自分で作った場所（USER）は残す。取り消せば、立ち寄り・行きたい・片付けた場所が消す前に戻る。
   */
  suspend fun delete(trackId: Long, stopIds: List<Long>): Undoable<StopDeletionResult> = unitOfWork.runUndoable {
    val track = load(tracks, TrackId(trackId)) ?: return@runUndoable StopDeletionResult(0, 0, 0)
    val removed = track.removeStops(stopIds.map(::StopId))
    if (removed.isEmpty()) return@runUndoable StopDeletionResult(0, 0, 0)
    save(tracks, track)
    val affected = removed.map { it.placeId }.distinct()
    val disposed = disposeIfUnused(affected)
    logger.i("Deleted ${removed.size} stops (places: -$disposed, kept ${affected.size - disposed})")
    StopDeletionResult(stopsDeleted = removed.size, placesDeleted = disposed, placesKept = affected.size - disposed)
  }

  /** 消す・まとめるを取り消す（[token] がもう新しくなければ何もしない → [UnitOfWork.undo]）。戻せたら true。 */
  suspend fun undo(token: UndoToken): Boolean = unitOfWork.undo(token)

  private suspend fun editTrack(trackId: Long, edit: (Track) -> Unit) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      edit(track)
      save(tracks, track)
    }
  }

  /**
   * [placeIds] のうち、もう使われない検出由来の場所を消すと登録する（行を消すのはポリシーの後。取り消しの控えにも入る）。
   * 立ち寄りを保存した後に呼ぶ。行きたいの見直しは後で走るが、見直しで「行きたいか履歴があるか」は変わらないので、ここで判断してよい。
   * 片付けをポリシーにするのは #367。
   *
   * @return 消すと登録した数。
   */
  private suspend fun UnitOfWorkScope.disposeIfUnused(placeIds: List<PlaceId>): Int {
    var disposed = 0
    for (placeId in placeIds) {
      if (!stopPlaces.isDisposable(placeId)) continue
      val place = load(places, placeId) ?: continue
      delete(places, place)
      disposed++
    }
    return disposed
  }
}
