package com.pathly.domain.usecase

import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.TrackSmoother
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.recording.Recording
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録を始める・点を受ける・終える（→ docs/designs/domain-model.md の「記録」・docs/specs/recording.md）。記録サービスと、
 * 中断した記録を「完了にする」画面が呼ぶ。決まりは記録中の集約（[Recording]）とポリシーにあり、ここは読む・渡す・保存するだけ。
 *
 * - 生の点は事実なので、Unit of Work の前に単独のトランザクションで書く（失敗しても点は残り、次のバッチで追いつく → [RecordedPoints]）。
 * - 名前の解決（ネットワーク）は Unit of Work のコミットの後（`afterCommit`。ロックの外に出すのは #369）。
 */
@Singleton
class RecordingUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val recordings: RecordingRepository,
  private val points: RecordedPoints,
  private val stopPlaces: StopPlaces,
  private val planLinks: PlanLinkQueries,
  private val completion: PlanCompletionUseCase,
  private val clock: Clock,
) {

  /** 新しい経路で記録を始め、その id を返す（経路と記録中の集約を一緒に作る）。 */
  suspend fun start(): TrackId = unitOfWork.run {
    val trackId = save(tracks, Track.start(clock.instant()))
    save(recordings, Recording.start(trackId))
    trackId
  }

  /** 中断していた記録を続ける（止まっていた間にたまった点に追いつく）。 */
  suspend fun resume(trackId: TrackId) = advance(trackId)

  /**
   * 届いた点を受ける: 生の点を書き足し、補正・記録中の立ち寄りを進める。
   * 終えた経路に点を足さないのは呼び出し側（記録サービスは、終えた後に遅れて届いたバッチを捨てる）。
   */
  suspend fun record(trackId: TrackId, newPoints: List<GpsPoint>) {
    if (newPoints.isEmpty()) return
    points.appendRaw(trackId, newPoints)
    advance(trackId)
  }

  /**
   * 記録を終える（1 つの Unit of Work）: 末尾の補正の点と立ち寄りを確定し、総移動距離を焼き込み、経路を閉じる（→ adr/0021。順番はイベントの順）。
   * 失敗すれば全部戻り、経路は記録中のまま残る。
   *
   * @param endTime 経路の終了時刻（止めた時刻。中断した記録なら最後の点の時刻）。
   * @return 終えたら、その結果（結び付いた計画を完了にするか聞くなら、その中身）。記録中でなかったら null。
   */
  suspend fun finish(trackId: TrackId, endTime: Instant): FinishedRecording? {
    val finished = unitOfWork.run {
      val recording = loadRecording(this, trackId) ?: return@run false
      val smoothed = feed(recording, isFinal = true)
      recording.finish(endTime, TrackSmoother.totalDistanceMeters(smoothed))
      // 保存してから消す（手放した場所の片付けが、手放した後の姿を読むため）。
      save(recordings, recording)
      delete(recordings, recording)
      afterCommit { stopPlaces.resolveUnresolvedPlaces(trackId) }
      true
    }
    if (!finished) return null
    // 完了は自動で付けず、止めたときに聞く（→ adr/0060）。何も書かない判断なので、ポリシーにせず戻り値で返す。
    val today = clock.instant().atZone(ZoneId.systemDefault()).toLocalDate()
    val prompt = planLinks.planOfTrack(trackId)?.let { completion.checkOnStop(it.value, today) }
    return FinishedRecording(trackId, prompt)
  }

  /** 点を受けずに、補正・記録中の立ち寄りを進める。 */
  private suspend fun advance(trackId: TrackId) {
    unitOfWork.run {
      val recording = loadRecording(this, trackId) ?: return@run
      feed(recording, isFinal = false)
      save(recordings, recording)
      val stayPlace = recording.currentStay?.placeId
      // 確定した立ち寄りと立ち寄り中の場所の名前を引く（オフラインなら後のバッチで引く）。
      afterCommit {
        stopPlaces.resolveUnresolvedPlaces(trackId)
        stayPlace?.let { stopPlaces.resolvePlaceIfUnresolved(it) }
      }
    }
  }

  /** 生の点を全部補正して記録中の集約に渡し、補正の点（距離を求めるため）を返す。 */
  private suspend fun feed(recording: Recording, isFinal: Boolean): List<GpsPoint> {
    val trackId = recording.id
    val raw = points.raw(trackId)
    val smoothed = if (raw.size >= 2) TrackSmoother.smooth(raw) else emptyList()
    recording.recordPoints(
      smoothed = smoothed,
      persistedSmoothedCount = points.smoothedCount(trackId),
      storedTail = points.smoothedAfter(trackId, recording.detectionBoundary),
      latest = raw.lastOrNull(),
      isFinal = isFinal,
    )
    return smoothed
  }

  /**
   * 記録中の集約を読む。無いが経路が記録中なら作る（記録の集約ができる前から記録中だった経路。到達点は確定した立ち寄りの最後の出発）。
   * 経路が無い・終えていれば null。
   */
  private suspend fun loadRecording(scope: UnitOfWorkScope, trackId: TrackId): Recording? {
    scope.load(recordings, trackId)?.let { return it }
    val track = scope.load(tracks, trackId)?.takeIf { it.recording } ?: return null
    return Recording(trackId, track.stops.maxOfOrNull { it.period.departure }, detectedStay = null, manualStay = null)
  }
}

/** 記録を終えた結果（[RecordingUseCase.finish]）。[planCompletePrompt] は、結び付いた計画を完了にするか聞くなら、その中身。 */
data class FinishedRecording(val trackId: TrackId, val planCompletePrompt: PlanCompletePrompt?)
