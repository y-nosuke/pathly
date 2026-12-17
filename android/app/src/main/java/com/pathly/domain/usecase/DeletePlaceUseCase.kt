package com.pathly.domain.usecase

import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.util.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 場所を手で消す手順（→ docs/specs/places.md の「消す」）。
 *
 * Unit of Work の中で、場所の集約（[Place.delete]）が立ち寄りの事実を見て断るか決め、消すと登録する（`PlaceDeleted`）。
 * 計画の行は `PlaceDeleted` を受けたポリシーが消し、計画に理由付きの版が残る。取り消しの控えを取り、取り消すと
 * 場所・行きたい・履歴・計画の行が戻り、消したことで残した版は消える。
 */
@Singleton
class DeletePlaceUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val placeStops: PlaceStopsQueries,
  private val recordings: RecordingQueries,
) {

  private val logger = Logger("DeletePlaceUseCase")

  /** 消した結果。 */
  sealed interface Result {
    /** 消した。[undoToken] で取り消せる。 */
    data class Deleted(val undoToken: UndoToken) : Result

    /** 立ち寄りのある（記録中の滞在の）場所なので消さなかった（画面は立ち寄りのある場所には消すボタンを出さない）。 */
    data object HasStops : Result

    /** 場所がもう無い。 */
    data object NotFound : Result
  }

  suspend fun delete(placeId: Uuid): Result {
    val id = PlaceId(placeId)
    val undoable = unitOfWork.runUndoable {
      val place = load(places, id) ?: return@runUndoable Result.NotFound
      // 記録中の滞在の場所も立ち寄りのある場所として断る（まだ行が無いだけで、確定すると立ち寄りになる）。
      if (recordings.loadHeldPlaces(listOf(id)).isNotEmpty() || !place.delete(placeStops.loadStopsOf(id))) return@runUndoable Result.HasStops
      delete(places, place)
      null
    }
    val refused = undoable.result
    if (refused != null) {
      logger.w("Refused to delete place $placeId: $refused")
      return refused
    }
    logger.i("Deleted place $placeId")
    return Result.Deleted(undoable.undoToken)
  }

  /** 取り消す（[token] がもう新しくなければ何もしない → [UnitOfWork.undo]）。戻せたら true。 */
  suspend fun undo(token: UndoToken): Boolean = unitOfWork.undo(token)
}
