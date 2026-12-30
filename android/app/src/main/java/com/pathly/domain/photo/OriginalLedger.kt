package com.pathly.domain.photo

import com.pathly.domain.shared.DeferredEvent
import com.pathly.domain.track.Photo

/** 写真の原本の控え（`originals` の表 → docs/adr/0091）。集約ではない。 */
interface OriginalLedger {
  /** 原本の写しがある写真の原本を、送信待ちとして控える。もう控えてあれば何もしない。 */
  suspend fun register(photos: List<Photo>)
}

/** 原本 [contentHash] を、使う写真があるかに合わせて R2 に置く・ごみ箱に移す（アウトボックスで後から行う）。 */
data class SyncOriginal(val contentHash: String) : DeferredEvent
