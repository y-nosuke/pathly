package com.pathly.data.originals

import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Date
import kotlin.uuid.Uuid

/** → docs/specs/photos.md の「送る」 */
class OriginalUploaderTest {

  @get:Rule
  val folder = TemporaryFolder()

  private val config = MutableStateFlow<OriginalStorageConfig?>(OriginalStorageConfig("https://a.example.com", "photos", "id", "secret"))
  private val settings = mockk<OriginalStorageSettings>().also { every { it.config } returns config }
  private val dao = mockk<TrackPhotoDao>(relaxed = true).also { coEvery { it.originalKeyOf(any()) } returns null }
  private val files = mockk<PhotoFiles>()
  private val storage = mockk<OriginalStorage>()
  private val uploader = OriginalUploader(dao, files, settings, storage)

  private fun pending(hash: String) = TrackPhotoEntity(Uuid.random(), Uuid.random(), null, Date(0), hash, "PENDING")

  private fun copyOf(photo: TrackPhotoEntity) = folder.newFile().also {
    it.writeBytes(byteArrayOf(1))
    every { files.originalFile(photo.id) } returns it
  }

  @Test
  fun `送れたら送信済みにして、端末の写しを消す`() = runTest {
    val photo = pending("a")
    val copy = copyOf(photo)
    coEvery { dao.pendingOriginals() } returns listOf(photo)
    coEvery { storage.upload(any(), any(), any()) } returns StorageCheckResult.OK

    assertTrue(uploader.uploadPending())

    coVerify { dao.setOriginalSent(photo.id, match { it.endsWith("_a.bin") }) }
    assertFalse(copy.exists())
  }

  @Test
  fun `同じ原本を送り済みなら、同じ名前で送る`() = runTest {
    val photo = pending("a")
    copyOf(photo)
    coEvery { dao.originalKeyOf("a") } returns "2026/12/sent.jpg"
    coEvery { dao.pendingOriginals() } returns listOf(photo)
    coEvery { storage.upload(any(), "2026/12/sent.jpg", any()) } returns StorageCheckResult.OK

    assertTrue(uploader.uploadPending())

    coVerify { dao.setOriginalSent(photo.id, "2026/12/sent.jpg") }
  }

  @Test
  fun `通信できなければ写しを残し、後でやり直す`() = runTest {
    val photos = listOf(pending("a"), pending("b"))
    val copies = photos.map(::copyOf)
    coEvery { dao.pendingOriginals() } returns photos
    coEvery { storage.upload(any(), any(), any()) } returns StorageCheckResult.UNREACHABLE

    assertFalse(uploader.uploadPending())

    assertTrue(copies.all { it.exists() })
    coVerify(exactly = 1) { storage.upload(any(), any(), any()) }
  }

  @Test
  fun `保存先が未設定なら、写しを置いたまま何もしない`() = runTest {
    config.value = null

    assertTrue(uploader.uploadPending())

    coVerify(exactly = 0) { dao.pendingOriginals() }
  }

  @Test
  fun `写しの無い写真は、送る対象から外す`() = runTest {
    val photo = pending("a")
    every { files.originalFile(photo.id) } returns folder.root.resolve("missing")
    coEvery { dao.pendingOriginals() } returns listOf(photo)

    assertEquals(true, uploader.uploadPending())

    coVerify { dao.setOriginalState(photo.id, "NONE") }
  }
}
