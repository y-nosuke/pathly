package com.pathly.domain.track

import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId

/**
 * 立ち寄りが変わった（足す・消す・まとめる・付け替える・期間を変える → docs/designs/domain-model.md の「経路」）。
 *
 * @property placeIds 立ち寄りが変わった場所。付け替えなら、前に指していた場所と今指す場所の両方（前の場所の行きたいも戻りうる → adr/0065）。
 *
 * 経路の集約（#365）が出す。それまでは、出す集約が無いので、今の呼び出し口が行きたいの見直しのポリシーを直接呼ぶ
 * （`com.pathly.domain.policy.ReconcileWishesPolicy.reconcile`）。
 */
data class StopsChanged(val placeIds: Set<PlaceId>) : DomainEvent
