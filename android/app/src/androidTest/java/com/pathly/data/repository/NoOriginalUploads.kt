package com.pathly.data.repository

import com.pathly.domain.gateway.OriginalUploads

/** 原本の送信を予約しない偽物。 */
object NoOriginalUploads : OriginalUploads {
  override fun schedule() = Unit

  override fun ensureScheduled() = Unit

  override fun reschedule() = Unit
}
