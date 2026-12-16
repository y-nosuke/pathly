package com.pathly.presentation.tracking

import com.pathly.domain.query.StopView
/**
 * 記録画面の ViewModel に残る状態（記録中の経路の立ち寄りと、結果の一言・エラー）。
 * 記録の開始・停止・復帰は [RecordingControlState]、地図の登録済みの場所は [TrackingMapPlaces] が持つ。
 */
data class TrackingState(
  val errorMessage: String? = null,
  // 記録中の「立ち寄り中」（3分超で place 先行確定・メモリ保持）。離れたら null。
  val currentStop: StopView? = null,
  // 記録中トラックの確定済み立ち寄り（地図にマーカー表示するため。詳細画面と同じ見た目）。
  val stops: List<StopView> = emptyList(),
  // 場所の登録・立ち寄りの追加などの直後の一時メッセージ（表示後クリア）。場所の確認待ち・削除の取り消しは
  // 部品（PlaceEditActions・ManualStopActions）が持つ。
  val placeRegisteredMessage: String? = null,
)
