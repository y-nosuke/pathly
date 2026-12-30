package com.pathly.presentation.settings

import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.domain.usecase.SaveOriginalStorageUseCase
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** → docs/specs/photos.md の「保存先の設定」 */
@OptIn(ExperimentalCoroutinesApi::class)
class OriginalStorageViewModelTest {

  private class FakeSettings(initial: OriginalStorageConfig? = null) : OriginalStorageSettings {
    override val config = MutableStateFlow(initial)
    override fun save(config: OriginalStorageConfig): Boolean {
      this.config.value = config
      return true
    }

    override fun clear() {
      config.value = null
    }
  }

  private var result = StorageCheckResult.OK

  // 入っていれば、確認はこれが終わるまで返らない（通信は取り消しても途中で止まらないので、NonCancellable で真似る）。
  private var pending: CompletableDeferred<Unit>? = null
  private val storage = object : OriginalStorage {
    override suspend fun check(config: OriginalStorageConfig): StorageCheckResult {
      pending?.let { withContext(NonCancellable) { it.await() } }
      return result
    }

    override suspend fun upload(config: OriginalStorageConfig, key: String, bytes: ByteArray, trash: Boolean) = result

    override suspend fun moveToTrash(config: OriginalStorageConfig, key: String) = result

    override suspend fun download(config: OriginalStorageConfig, key: String, destination: File) = result
  }
  private val appSettings = mockk<AppSettings>(relaxed = true).also {
    every { it.sendOriginalsOnMobile } returns MutableStateFlow(false)
  }
  private val uploads = mockk<OriginalUploads>(relaxed = true)
  private val saved = OriginalStorageConfig("https://a.example.com", "photos", "key-id", "secret")

  private fun viewModel(settings: OriginalStorageSettings) = OriginalStorageViewModel(settings, storage, SaveOriginalStorageUseCase(storage, settings, uploads), appSettings, FakePhotoStore(), uploads)

  @Before
  fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After
  fun tearDown() = Dispatchers.resetMain()

  private fun OriginalStorageViewModel.fill(endpoint: String = "https://a.example.com", secret: String = "secret") {
    edit()
    changeForm(state.value.form!!.copy(endpoint = endpoint, bucket = "photos", accessKeyId = "key-id", secret = secret))
  }

  @Test
  fun `確かめられたら保存して、入力の画面を閉じる`() {
    val settings = FakeSettings()
    val viewModel = viewModel(settings)

    viewModel.fill()
    viewModel.save()

    assertEquals(saved, settings.config.value)
    assertNull(viewModel.state.value.form)
    assertEquals("photos", viewModel.state.value.savedBucket)
  }

  @Test
  fun `確かめられなければ保存せず、理由を出す`() {
    result = StorageCheckResult.BAD_CREDENTIALS
    val settings = FakeSettings()
    val viewModel = viewModel(settings)

    viewModel.fill()
    viewModel.save()

    assertNull(settings.config.value)
    assertEquals(StorageMessage.Checked(StorageCheckResult.BAD_CREDENTIALS), viewModel.state.value.message)
  }

  @Test
  fun `https でないエンドポイントは保存できない`() {
    val settings = FakeSettings()
    val viewModel = viewModel(settings)

    viewModel.fill(endpoint = "http://a.example.com")
    viewModel.save()

    assertNull(settings.config.value)
    assertEquals(StorageMessage.InvalidEndpoint, viewModel.state.value.message)
  }

  @Test
  fun `変更のとき、シークレットは出さず、空なら保存済みのものを使う`() {
    val settings = FakeSettings(saved)
    val viewModel = viewModel(settings)

    viewModel.edit()
    assertEquals("", viewModel.state.value.form!!.secret)
    viewModel.changeForm(viewModel.state.value.form!!.copy(accessKeyId = "new-id"))
    viewModel.save()

    assertEquals(saved.copy(accessKeyId = "new-id"), settings.config.value)
  }

  @Test
  fun `取り消した確認が後から終わっても、次の確認は進行中のまま`() {
    val viewModel = viewModel(FakeSettings(saved))
    val first = CompletableDeferred<Unit>()
    pending = first
    viewModel.check()
    viewModel.edit()
    pending = CompletableDeferred()
    viewModel.save()

    first.complete(Unit)

    assertTrue(viewModel.state.value.busy)
  }

  @Test
  fun `保存できたら、待っている原本の送信を予約し直す`() {
    val viewModel = viewModel(FakeSettings())

    viewModel.fill()
    viewModel.save()

    verify { uploads.reschedule() }
  }

  @Test
  fun `モバイル通信でも送るを切り替えたら、予約し直す`() {
    val viewModel = viewModel(FakeSettings(saved))

    viewModel.setSendOnMobile(true)

    assertTrue(viewModel.state.value.sendOnMobile)
    verify { appSettings.setSendOriginalsOnMobile(true) }
    verify { uploads.reschedule() }
  }

  @Test
  fun `削除は確認してから、端末の鍵を消す`() {
    val settings = FakeSettings(saved)
    val viewModel = viewModel(settings)

    viewModel.askDelete()
    assertEquals(saved, settings.config.value)
    viewModel.delete()

    assertNull(settings.config.value)
    assertNull(viewModel.state.value.savedBucket)
  }
}
