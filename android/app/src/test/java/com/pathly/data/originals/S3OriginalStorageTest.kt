package com.pathly.data.originals

import com.pathly.BuildConfig
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.Instant

/** → docs/specs/photos.md の「保存先の設定」 */
class S3OriginalStorageTest {

  @get:Rule
  val folder = TemporaryFolder()

  private val config = OriginalStorageConfig("https://account.r2.cloudflarestorage.com", "photos", "key-id", "secret")
  private val requests = mutableListOf<S3Request>()

  private fun storage(vararg responses: S3Response): S3OriginalStorage {
    val queue = ArrayDeque(responses.toList())
    return S3OriginalStorage(
      send = {
        requests += it
        queue.removeFirst()
      },
      now = { Instant.parse("2026-12-30T00:00:00Z") },
    )
  }

  private fun error(status: Int, code: String) = S3Response(status, "<Error><Code>$code</Code></Error>")

  @Test
  fun `小さなファイルを置いて消せたら、接続できた`() = runTest {
    val result = storage(S3Response(200, ""), S3Response(204, "")).check(config)

    assertEquals(StorageCheckResult.OK, result)
    assertEquals(listOf("PUT", "DELETE"), requests.map { it.method })
    assertTrue(requests.first().url.startsWith("https://account.r2.cloudflarestorage.com/photos/check/"))
    assertTrue(requests.first().headers.getValue("Authorization").contains("/20261230/auto/s3/aws4_request"))
  }

  @Test
  fun `消せなければ、接続できたことにしない`() = runTest {
    val result = storage(S3Response(200, ""), error(403, "AccessDenied")).check(config)

    assertEquals(StorageCheckResult.FORBIDDEN, result)
  }

  @Test
  fun `断られた理由を分ける`() = runTest {
    val cases = mapOf(
      error(403, "SignatureDoesNotMatch") to StorageCheckResult.BAD_CREDENTIALS,
      error(401, "Unauthorized") to StorageCheckResult.BAD_CREDENTIALS,
      error(403, "AccessDenied") to StorageCheckResult.FORBIDDEN,
      error(404, "NoSuchBucket") to StorageCheckResult.NO_BUCKET,
      S3Response(500, "") to StorageCheckResult.FAILED,
    )

    cases.forEach { (response, expected) -> assertEquals(expected, storage(response).check(config)) }
  }

  @Test
  fun `通信できなければ、そう返す`() = runTest {
    val storage = S3OriginalStorage(send = { throw IOException("offline") }, now = Instant::now)

    assertEquals(StorageCheckResult.UNREACHABLE, storage.check(config))
  }

  @Test
  fun `原本は、版ごとの場所に置く`() = runTest {
    val result = storage(S3Response(200, "")).upload(config, "2026/12/a.jpg", byteArrayOf(1, 2, 3))

    assertEquals(StorageCheckResult.OK, result)
    assertEquals("PUT", requests.single().method)
    assertTrue(requests.single().url.endsWith("/photos/originals/${BuildConfig.APPLICATION_ID}/2026/12/a.jpg"))
  }

  @Test
  fun `ごみ箱には、写してから元を消して移す`() = runTest {
    val result = storage(S3Response(200, "<CopyObjectResult/>"), S3Response(204, "")).moveToTrash(config, "2026/12/a.jpg")

    assertEquals(StorageCheckResult.OK, result)
    assertEquals(listOf("PUT", "DELETE"), requests.map { it.method })
    assertTrue(requests[0].url.endsWith("/photos/trash/${BuildConfig.APPLICATION_ID}/2026/12/a.jpg"))
    assertEquals("/photos/originals/${BuildConfig.APPLICATION_ID}/2026/12/a.jpg", requests[0].headers["x-amz-copy-source"])
    assertTrue(requests[0].headers.getValue("Authorization").contains("x-amz-copy-source"))
    assertTrue(requests[1].url.endsWith("/photos/originals/${BuildConfig.APPLICATION_ID}/2026/12/a.jpg"))
  }

  @Test
  fun `写せなければ、元を消さない`() = runTest {
    val result = storage(S3Response(200, "<Error><Code>InternalError</Code></Error>")).moveToTrash(config, "a.jpg")

    assertEquals(StorageCheckResult.FAILED, result)
    assertEquals(1, requests.size)
  }

  @Test
  fun `移す元がもう無ければ、移せたことにする`() = runTest {
    assertEquals(StorageCheckResult.OK, storage(error(404, "NoSuchKey")).moveToTrash(config, "a.jpg"))
  }

  @Test
  fun `取ってきた中身を、そのまま置く`() = runTest {
    val destination = folder.root.resolve("cache/a")

    val result = storage(S3Response(200, byteArrayOf(1, -1, 3))).download(config, "a.jpg", destination)

    assertEquals(StorageCheckResult.OK, result)
    assertArrayEquals(byteArrayOf(1, -1, 3), destination.readBytes())
  }

  @Test
  fun `取れなければ、ファイルを作らない`() = runTest {
    val destination = folder.root.resolve("a")

    storage(error(404, "NoSuchKey")).download(config, "a.jpg", destination)

    assertFalse(destination.exists())
  }
}
