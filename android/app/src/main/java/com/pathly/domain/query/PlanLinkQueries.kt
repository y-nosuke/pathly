package com.pathly.domain.query

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId

/**
 * 計画の集約を書くときに引く、集約をまたぐつながりの読み出し（実装は data）。アプリケーションサービスとポリシーが Unit of Work の中で使う。
 *
 * 画面の読み出し（[PlanQueries]）と分けるのは、ポリシーが Unit of Work から組み立てられるため。
 * 画面の読み出しは記録中の立ち寄り（Unit of Work を使う）に依存するので、同じ interface にすると依存が輪になる。
 */
interface PlanLinkQueries {

  /** [trackId] の経路が結び付いた計画（無ければ null）。 */
  suspend fun loadPlanOfTrack(trackId: TrackId): PlanId?

  /** [planId] の計画の下書き（無ければ null）。 */
  suspend fun loadDraftOfPlan(planId: PlanId): PlanDraftId?

  /** [trackIds] のうち、今もある経路。 */
  suspend fun loadExistingTracks(trackIds: Collection<TrackId>): Set<TrackId>

  /** [placeId] の場所の行がある計画（場所をまとめた・消したとき、行を直す計画を引く）。 */
  suspend fun loadPlansUsingPlace(placeId: PlaceId): List<PlanId>

  /** [placeIds] のうち、どれかの計画の行にある場所（計画に入れた場所は自動では回収しない・まとめない → adr/0050）。 */
  suspend fun loadPlacesInPlans(placeIds: Collection<PlaceId>): Set<PlaceId>
}
