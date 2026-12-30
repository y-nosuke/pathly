package com.pathly.data.originals

import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.photos.PhotoFiles
import javax.inject.Inject

/** 起動時の後始末: 保存に失敗して残った原本の写し（控えに無いもの）を消す。 */
class OriginalCleanup @Inject constructor(
  private val originals: OriginalDao,
  private val files: PhotoFiles,
) {
  suspend fun deleteOrphanCopies() = files.deleteOriginalsExcept(originals.hashes().toSet())
}
