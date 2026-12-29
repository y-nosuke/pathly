package com.pathly.data.settings

import android.content.Context
import androidx.core.content.edit
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [OriginalStorageSettings] の SharedPreferences による実装。シークレットは [KeystoreSecretCipher] で暗号化する。
 *
 * ほかの設定とはファイルを分け、データの書き出し（data/backup）の対象に入れない。端末の自動バックアップと
 * 機種変更の引き継ぎからも外す（res/xml。Keystore の鍵は移らないので、移っても読めない）。
 */
@Singleton
class PrefsOriginalStorageSettings @Inject constructor(
  @ApplicationContext context: Context,
  private val cipher: KeystoreSecretCipher,
) : OriginalStorageSettings {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val logger = Logger("PrefsOriginalStorageSettings")

  private val _config = MutableStateFlow(read())
  override val config: StateFlow<OriginalStorageConfig?> = _config.asStateFlow()

  override fun save(config: OriginalStorageConfig): Boolean {
    val secret = try {
      cipher.encrypt(config.secretAccessKey)
    } catch (e: Exception) {
      logger.w("Failed to encrypt the secret: ${e.javaClass.simpleName}")
      return false
    }
    prefs.edit {
      putString(KEY_ENDPOINT, config.endpoint)
      putString(KEY_BUCKET, config.bucket)
      putString(KEY_ACCESS_KEY_ID, config.accessKeyId)
      putString(KEY_SECRET, secret)
    }
    _config.value = config
    return true
  }

  override fun clear() {
    prefs.edit { clear() }
    _config.value = null
  }

  private fun read(): OriginalStorageConfig? {
    val endpoint = prefs.getString(KEY_ENDPOINT, null) ?: return null
    val bucket = prefs.getString(KEY_BUCKET, null) ?: return null
    val accessKeyId = prefs.getString(KEY_ACCESS_KEY_ID, null) ?: return null
    val encrypted = prefs.getString(KEY_SECRET, null) ?: return null
    return try {
      OriginalStorageConfig(endpoint, bucket, accessKeyId, cipher.decrypt(encrypted))
    } catch (e: Exception) {
      // 読めない鍵は未設定と同じ扱いにして、入れ直してもらう。
      logger.w("Failed to decrypt the secret: ${e.javaClass.simpleName}")
      null
    }
  }

  companion object {
    /** 端末のバックアップの除外（res/xml）と揃える。 */
    const val PREFS_NAME = "pathly_original_storage"
    private const val KEY_ENDPOINT = "endpoint"
    private const val KEY_BUCKET = "bucket"
    private const val KEY_ACCESS_KEY_ID = "access_key_id"
    private const val KEY_SECRET = "secret_access_key"
  }
}
