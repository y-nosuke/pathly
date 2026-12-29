package com.pathly.presentation.history.photos

import com.pathly.domain.photo.PhotoStore
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 写真を外すのを、取り消せる間だけ待つ入れ物（経路の削除の TrackDeletionQueue と同じ考え）。
 * 外すと画像のファイルが消えて戻せないので、待つ。待っている間は画面から隠し（[hiddenIds]）、
 * 「取り消す」を押されずにスナックバーが閉じるか、画面を離れたら本当に外す（[commit]）。
 */
@Singleton
class PhotoRemovalQueue @Inject constructor(
  private val photos: PhotoStore,
) {
  private val _pending = MutableStateFlow<Uuid?>(null)

  /** 取り消しを待っている写真。 */
  val pending: StateFlow<Uuid?> = _pending.asStateFlow()

  // 画面から隠す写真。外した後も隠したままにする（先に戻すと、古い一覧で一瞬見える。id は使い回さない）。
  private val _hiddenIds = MutableStateFlow<Set<Uuid>>(emptySet())
  val hiddenIds: StateFlow<Set<Uuid>> = _hiddenIds.asStateFlow()

  // 外す処理は画面を離れても続ける。テストでは差し替える。
  internal var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val logger = Logger("PhotoRemovalQueue")

  /** [id] を外す予定にする。前に待っていた写真があれば、それは今外す。 */
  fun request(id: Uuid) {
    commit()
    _hiddenIds.update { it + id }
    _pending.value = id
  }

  /** 待っている削除をやめる。 */
  fun undo() {
    val id = _pending.value ?: return
    _pending.value = null
    _hiddenIds.update { it - id }
  }

  /** 待っている写真があれば、今外す。 */
  fun commit() {
    val id = _pending.value ?: return
    _pending.value = null
    scope.launch { remove(id) }
  }

  /** [commit] と同じだが、外し終わるまで待つ（外した直後に同じ写真を追加し直せるように）。 */
  suspend fun commitNow() {
    val id = _pending.value ?: return
    _pending.value = null
    remove(id)
  }

  private suspend fun remove(id: Uuid) {
    try {
      photos.remove(listOf(id))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // 外せなかったときは画面に戻すだけにする（アプリは落とさない）。
      logger.e("Failed to remove photo $id", e)
      _hiddenIds.update { it - id }
    }
  }
}
