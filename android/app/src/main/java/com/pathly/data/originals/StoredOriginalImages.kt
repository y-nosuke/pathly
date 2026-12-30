package com.pathly.data.originals

import android.content.Context
import android.net.ConnectivityManager
import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.OriginalImages
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** [OriginalImages] の実装。 */
class StoredOriginalImages @Inject constructor(
  @ApplicationContext private val context: Context,
  private val originals: OriginalDao,
  private val files: PhotoFiles,
  private val cache: OriginalCache,
  private val settings: OriginalStorageSettings,
  private val storage: OriginalStorage,
) : OriginalImages {

  override suspend fun localPath(contentHash: String): String? = withContext(Dispatchers.IO) {
    (files.originalFile(contentHash).takeIf { it.isFile } ?: cache.get(contentHash))?.path
  }

  override suspend fun fetch(contentHash: String): String? = withContext(Dispatchers.IO) {
    val config = settings.config.value ?: return@withContext null
    val key = originals.find(contentHash)?.key ?: return@withContext null
    val destination = cache.file(contentHash)
    if (storage.download(config, key, destination) != StorageCheckResult.OK) return@withContext null
    cache.trim()
    cache.get(contentHash)?.path
  }

  override fun isUnmetered(): Boolean = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
}
