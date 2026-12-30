package com.pathly.data.originals

import com.pathly.BuildConfig
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** S3 互換の API への 1 回の要求。 */
internal class S3Request(
  val method: String,
  val url: String,
  val headers: Map<String, String>,
  val body: ByteArray?,
)

internal class S3Response(val status: Int, val bytes: ByteArray) {
  constructor(status: Int, body: String) : this(status, body.toByteArray())

  /** 失敗の中身（XML）を読むとき。 */
  val body: String get() = bytes.decodeToString()
}

/** [OriginalStorage] の実装（S3 互換の API。Cloudflare R2）。 */
@Singleton
class S3OriginalStorage internal constructor(
  private val send: (S3Request) -> S3Response,
  private val now: () -> Instant,
) : OriginalStorage {

  @Inject
  constructor() : this(::sendOverHttp, Instant::now)

  private val logger = Logger("S3OriginalStorage")

  override suspend fun check(config: OriginalStorageConfig): StorageCheckResult = withContext(Dispatchers.IO) {
    // 開発版とリリース版が同じバケットを使っても、互いのファイルに触らない（→ docs/adr/0089）。
    val key = "check/${BuildConfig.APPLICATION_ID}"
    guarded {
      val put = request(config, "PUT", key, "pathly".toByteArray())
      resultOf(if (put.status in SUCCESS) request(config, "DELETE", key, null) else put)
    }
  }

  // 置き場所は版ごとに分ける（→ docs/adr/0089）。
  private fun originalPath(key: String) = "originals/${BuildConfig.APPLICATION_ID}/$key"

  // ごみ箱は R2 のライフサイクルの設定で 30 日後に消える（→ docs/development/r2-setup.md）。
  private fun trashPath(key: String) = "trash/${BuildConfig.APPLICATION_ID}/$key"

  override suspend fun upload(config: OriginalStorageConfig, key: String, bytes: ByteArray, trash: Boolean): StorageCheckResult = withContext(Dispatchers.IO) {
    guarded { resultOf(request(config, "PUT", if (trash) trashPath(key) else originalPath(key), bytes)) }
  }

  override suspend fun moveToTrash(config: OriginalStorageConfig, key: String): StorageCheckResult = withContext(Dispatchers.IO) {
    guarded {
      val source = S3Signer.encodePath("/${config.bucket}/${originalPath(key)}")
      val copied = request(config, "PUT", trashPath(key), ByteArray(0), mapOf("x-amz-copy-source" to source))
      when {
        // もう無い（前の回で移して、消した後に止まった・手で消した）。
        ERROR_CODE.find(copied.body)?.groupValues?.get(1) == "NoSuchKey" -> StorageCheckResult.OK

        // 写しは、成功の番号でも中身が失敗のことがある。
        copied.status !in SUCCESS || "<Error>" in copied.body -> resultOf(copied).takeIf { it != StorageCheckResult.OK } ?: StorageCheckResult.FAILED

        else -> resultOf(request(config, "DELETE", originalPath(key), null))
      }
    }
  }

  override suspend fun download(config: OriginalStorageConfig, key: String, destination: File): StorageCheckResult = withContext(Dispatchers.IO) {
    guarded {
      val response = request(config, "GET", originalPath(key), null)
      val result = resultOf(response)
      if (result == StorageCheckResult.OK) {
        // 書きかけを原本として読ませないよう、別の名前に書いてから入れ替える。
        destination.parentFile?.mkdirs()
        val staged = File(destination.parentFile, "${destination.name}.tmp")
        try {
          staged.writeBytes(response.bytes)
          if (!staged.renameTo(destination)) throw IOException("Cannot rename")
        } finally {
          staged.delete()
        }
      }
      result
    }
  }

  private inline fun guarded(block: () -> StorageCheckResult): StorageCheckResult = try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: IOException) {
    logger.w("Failed to reach the storage: ${e.javaClass.simpleName}")
    StorageCheckResult.UNREACHABLE
  } catch (e: Exception) {
    // 例外の文には鍵や URL が混ざりうるので、種類だけを残す。
    logger.w("Failed to call the storage: ${e.javaClass.simpleName}")
    StorageCheckResult.FAILED
  }

  private fun request(
    config: OriginalStorageConfig,
    method: String,
    key: String,
    body: ByteArray?,
    extraHeaders: Map<String, String> = emptyMap(),
  ): S3Response {
    val path = "/${config.bucket}/$key"
    val time = now()
    val payloadHash = S3Signer.sha256(body ?: ByteArray(0))
    val headers = mapOf(
      "host" to URL(config.endpoint).authority,
      "x-amz-content-sha256" to payloadHash,
      "x-amz-date" to S3Signer.amzDate(time),
    ) + extraHeaders
    val authorization = S3Signer(config.accessKeyId, config.secretAccessKey)
      .authorization(method, path, emptyList(), headers, payloadHash, time)
    // Host は通信の側が URL から付ける。
    return send(S3Request(method, config.endpoint + S3Signer.encodePath(path), headers - "host" + ("Authorization" to authorization), body))
  }

  private fun resultOf(response: S3Response): StorageCheckResult {
    if (response.status in SUCCESS) return StorageCheckResult.OK
    val code = ERROR_CODE.find(response.body)?.groupValues?.get(1).orEmpty()
    logger.w("The storage refused the request: ${response.status} $code")
    return when {
      code == "NoSuchBucket" -> StorageCheckResult.NO_BUCKET
      response.status == HttpURLConnection.HTTP_UNAUTHORIZED || code in CREDENTIAL_ERRORS -> StorageCheckResult.BAD_CREDENTIALS
      response.status == HttpURLConnection.HTTP_FORBIDDEN -> StorageCheckResult.FORBIDDEN
      else -> StorageCheckResult.FAILED
    }
  }

  private companion object {
    val SUCCESS = 200..299
    val ERROR_CODE = Regex("<Code>([A-Za-z]+)</Code>")
    val CREDENTIAL_ERRORS = setOf("SignatureDoesNotMatch", "InvalidAccessKeyId", "Unauthorized")
  }
}

private const val TIMEOUT_MILLIS = 15_000

private fun sendOverHttp(request: S3Request): S3Response {
  val connection = URL(request.url).openConnection() as HttpURLConnection
  try {
    connection.requestMethod = request.method
    connection.connectTimeout = TIMEOUT_MILLIS
    connection.readTimeout = TIMEOUT_MILLIS
    connection.instanceFollowRedirects = false
    request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
    if (request.body != null) {
      connection.doOutput = true
      connection.setFixedLengthStreamingMode(request.body.size)
      connection.setRequestProperty("Content-Type", "application/octet-stream")
      connection.outputStream.use { it.write(request.body) }
    }
    val status = connection.responseCode
    val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) connection.inputStream else connection.errorStream
    return S3Response(status, stream?.use { it.readBytes() } ?: ByteArray(0))
  } finally {
    connection.disconnect()
  }
}
