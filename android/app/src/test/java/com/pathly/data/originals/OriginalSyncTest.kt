package com.pathly.data.originals

import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.entity.OriginalEntity
import com.pathly.data.local.entity.OutboxEventEntity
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
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

/** → docs/specs/photos.md の「送る」と「消す」 */
class OriginalSyncTest {

  @get:Rule
  val folder = TemporaryFolder()

  private val now = Instant.parse("2026-12-30T00:00:00Z")
  private val config = MutableStateFlow<OriginalStorageConfig?>(OriginalStorageConfig("https://a.example.com", "photos", "id", "secret"))
  private val settings = mockk<OriginalStorageSettings>().also { every { it.config } returns config }
  private val outbox = mockk<OutboxDao>(relaxed = true)
  private val originals = mockk<OriginalDao>(relaxed = true)
  private val files = mockk<PhotoFiles>()
  private val storage = mockk<OriginalStorage>()
  private val cache by lazy { OriginalCache(folder.newFolder("cache"), 1_000) }
  private val sync by lazy { OriginalSync(outbox, originals, files, cache, settings, storage, Clock.fixed(now, ZoneOffset.UTC)) }

  private fun event(hash: String) = OutboxEventEntity(type = OutboxEventEntity.TYPE_SYNC_ORIGINAL, placeId = null, createdAt = Date.from(now), contentHash = hash)

  private fun given(hash: String, state: String, used: Boolean, key: String? = null): File {
    coEvery { originals.find(hash) } returns OriginalEntity(hash, Date(0), key, state)
    coEvery { originals.isUsed(hash) } returns used
    val copy = folder.root.resolve("copy-$hash")
    every { files.originalFile(hash) } returns copy
    return copy
  }

  @Test
  fun `使う写真があれば送って送信済みにし、端末の写しはキャッシュに移す`() = runTest {
    val copy = given("a", OriginalEntity.STATE_PENDING, used = true).apply { writeBytes(byteArrayOf(1)) }
    coEvery { outbox.originalEvents() } returns listOf(event("a"))
    coEvery { storage.upload(any(), any(), any(), false) } returns StorageCheckResult.OK

    assertEquals(true, sync.processAll())

    coVerify { originals.setSent("a", match { it.endsWith("_a.bin") }) }
    assertFalse(copy.exists())
    assertTrue(cache.file("a").isFile)
  }

  @Test
  fun `送る前に使う写真が無くなったら、ごみ箱に直接送って控えを消す`() = runTest {
    val copy = given("a", OriginalEntity.STATE_PENDING, used = false).apply { writeBytes(byteArrayOf(1)) }
    coEvery { outbox.originalEvents() } returns listOf(event("a"))
    coEvery { storage.upload(any(), any(), any(), true) } returns StorageCheckResult.OK

    assertEquals(true, sync.processAll())

    coVerify { originals.delete("a") }
    assertFalse(copy.exists())
    assertFalse(cache.file("a").exists())
  }

  @Test
  fun `送り済みで使う写真が無ければ、ごみ箱に移して控えを消す`() = runTest {
    given("a", OriginalEntity.STATE_SENT, used = false, key = "k.jpg")
    coEvery { outbox.originalEvents() } returns listOf(event("a"))
    coEvery { storage.moveToTrash(any(), "k.jpg") } returns StorageCheckResult.OK

    assertEquals(true, sync.processAll())

    coVerify { originals.delete("a") }
  }

  @Test
  fun `ほかの写真が使っている送り済みの原本は、そのままにする`() = runTest {
    given("a", OriginalEntity.STATE_SENT, used = true, key = "k.jpg")
    coEvery { outbox.originalEvents() } returns listOf(event("a"))

    assertEquals(true, sync.processAll())

    coVerify(exactly = 0) { storage.moveToTrash(any(), any()) }
    coVerify(exactly = 0) { originals.delete(any()) }
  }

  @Test
  fun `通信できなければ仕事と写しを残し、次の原本は試さない`() = runTest {
    val copies = listOf("a", "b").map { hash -> given(hash, OriginalEntity.STATE_PENDING, used = true).apply { writeBytes(byteArrayOf(1)) } }
    coEvery { outbox.originalEvents() } returns listOf(event("a"), event("b"))
    coEvery { storage.upload(any(), any(), any(), any()) } returns StorageCheckResult.UNREACHABLE

    assertEquals(false, sync.processAll())

    assertTrue(copies.all { it.exists() })
    coVerify { outbox.addOriginal("a", any()) }
    coVerify(exactly = 1) { storage.upload(any(), any(), any(), any()) }
  }

  @Test
  fun `保存先が未設定なら、何もしない`() = runTest {
    config.value = null

    assertEquals(true, sync.processAll())

    coVerify(exactly = 0) { outbox.originalEvents() }
  }

  @Test
  fun `写しの無い原本は、控えを消す`() = runTest {
    given("a", OriginalEntity.STATE_PENDING, used = true)
    coEvery { outbox.originalEvents() } returns listOf(event("a"))

    assertEquals(true, sync.processAll())

    coVerify { originals.delete("a") }
  }

  @Test
  fun `キャッシュは上限を超えたら、長く開いていないものから消す`() {
    val small = OriginalCache(folder.newFolder("small"), 3)
    small.file("old").writeBytes(ByteArray(2))
    small.file("old").setLastModified(1_000)
    small.file("new").writeBytes(ByteArray(2))

    small.trim()

    assertFalse(small.file("old").exists())
    assertTrue(small.file("new").exists())
  }
}
