package com.pathly.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.domain.usecase.SaveOriginalStorageUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 設定の「写真の原本の保存先」（→ docs/specs/photos.md の「保存先の設定」）。 */
@HiltViewModel
class OriginalStorageViewModel @Inject constructor(
  private val settings: OriginalStorageSettings,
  private val storage: OriginalStorage,
  private val saveStorage: SaveOriginalStorageUseCase,
  private val appSettings: AppSettings,
  private val photos: PhotoStore,
  private val uploads: OriginalUploads,
) : ViewModel() {

  private val _state = MutableStateFlow(
    OriginalStorageUiState(savedBucket = settings.config.value?.bucket, sendOnMobile = appSettings.sendOriginalsOnMobile.value),
  )
  val state: StateFlow<OriginalStorageUiState> = _state.asStateFlow()

  private var job: Job? = null

  init {
    viewModelScope.launch {
      photos.observePendingOriginalCount().collect { count -> _state.update { it.copy(pendingCount = count) } }
    }
  }

  fun setSendOnMobile(send: Boolean) {
    appSettings.setSendOriginalsOnMobile(send)
    _state.update { it.copy(sendOnMobile = send) }
    // 予約の通信の条件を入れ替える。
    uploads.reschedule()
  }

  /** 入力の画面を開く。保存済みのシークレットは出さない。 */
  fun edit() {
    cancel()
    val saved = settings.config.value
    val form = StorageForm(
      endpoint = saved?.endpoint.orEmpty(),
      bucket = saved?.bucket.orEmpty(),
      accessKeyId = saved?.accessKeyId.orEmpty(),
      hasSavedSecret = saved != null,
    )
    _state.update { it.copy(form = form, message = null) }
  }

  fun changeForm(form: StorageForm) {
    if (_state.value.busy) return
    _state.update { it.copy(form = form, message = null) }
  }

  fun closeForm() {
    cancel()
    _state.update { it.copy(form = null, message = null) }
  }

  fun save() {
    val form = _state.value.form ?: return
    if (_state.value.busy || !form.isComplete) return
    val bucket = form.bucket.trim()
    if (!OriginalStorageConfig.isBucketName(bucket)) {
      _state.update { it.copy(message = StorageMessage.InvalidBucket) }
      return
    }
    val endpoint = OriginalStorageConfig.normalizeEndpoint(form.endpoint, bucket)
    if (endpoint == null) {
      _state.update { it.copy(message = StorageMessage.InvalidEndpoint) }
      return
    }
    val secret = form.secret.trim().ifEmpty { settings.config.value?.secretAccessKey.orEmpty() }
    run {
      val result = saveStorage(OriginalStorageConfig(endpoint, bucket, form.accessKeyId.trim(), secret))
      _state.update {
        when (result) {
          SaveOriginalStorageUseCase.Result.Saved -> it.copy(form = null, savedBucket = bucket, message = StorageMessage.Saved)
          SaveOriginalStorageUseCase.Result.NotStored -> it.copy(message = StorageMessage.NotStored)
          is SaveOriginalStorageUseCase.Result.CheckFailed -> it.copy(message = StorageMessage.Checked(result.reason))
        }
      }
    }
  }

  /** 保存した鍵で、接続を確かめる。 */
  fun check() {
    val config = settings.config.value ?: return
    if (_state.value.busy) return
    run {
      val result = storage.check(config)
      _state.update { it.copy(message = StorageMessage.Checked(result)) }
    }
  }

  fun askDelete() {
    cancel()
    _state.update { it.copy(confirmingDelete = true, message = null) }
  }

  fun cancelDelete() {
    _state.update { it.copy(confirmingDelete = false) }
  }

  fun delete() {
    settings.clear()
    _state.update { it.copy(confirmingDelete = false, savedBucket = null) }
  }

  private fun run(block: suspend () -> Unit) {
    _state.update { it.copy(busy = true, message = null) }
    job = viewModelScope.launch {
      try {
        block()
      } finally {
        // 取り消した確認は、通信が終わってから遅れてここに来る。後の操作の busy は触らない。
        if (isActive) _state.update { it.copy(busy = false) }
      }
    }
  }

  private fun cancel() {
    job?.cancel()
    _state.update { it.copy(busy = false) }
  }
}

data class OriginalStorageUiState(
  /** 保存してあるバケットの名前。未設定なら null。 */
  val savedBucket: String? = null,
  /** 入力の画面（閉じていれば null）。 */
  val form: StorageForm? = null,
  val busy: Boolean = false,
  val message: StorageMessage? = null,
  val confirmingDelete: Boolean = false,
  /** 原本の送信を待っている写真の枚数。 */
  val pendingCount: Int = 0,
  val sendOnMobile: Boolean = false,
)

data class StorageForm(
  val endpoint: String = "",
  val bucket: String = "",
  val accessKeyId: String = "",
  val secret: String = "",
  /** 保存済みのシークレットがある（空のままなら、それを使う）。 */
  val hasSavedSecret: Boolean = false,
) {
  val isComplete: Boolean
    get() = endpoint.isNotBlank() && bucket.isNotBlank() && accessKeyId.isNotBlank() && (hasSavedSecret || secret.isNotBlank())

  // シークレットがログに混ざらないようにする。
  override fun toString(): String = "StorageForm(bucket=$bucket)"
}

sealed interface StorageMessage {
  data object Saved : StorageMessage
  data object NotStored : StorageMessage
  data object InvalidEndpoint : StorageMessage
  data object InvalidBucket : StorageMessage
  data class Checked(val result: StorageCheckResult) : StorageMessage
}
