package com.pathly.domain.gateway

/** 原本の送信の予約（実際に送るのは、条件の合う通信があるとき）。 */
interface OriginalUploads {
  /** 送る原本が増えた。 */
  fun schedule()

  /** 起動したときなどに、残りがあれば送られるようにする（もう予約してあれば何もしない）。 */
  fun ensureScheduled()

  /** 保存先や通信の条件が変わったので、予約し直す。 */
  fun reschedule()
}
