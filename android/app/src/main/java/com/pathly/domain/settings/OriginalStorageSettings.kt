package com.pathly.domain.settings

import kotlinx.coroutines.flow.StateFlow
import java.net.URI
import java.net.URISyntaxException

/** 写真の原本の保存先（S3 互換。→ docs/specs/photos.md の「保存先の設定」）。 */
data class OriginalStorageConfig(
  /** `https://` で始まり、パスを含まない。 */
  val endpoint: String,
  val bucket: String,
  val accessKeyId: String,
  val secretAccessKey: String,
) {
  // シークレットがログや例外の文に混ざらないようにする。
  override fun toString(): String = "OriginalStorageConfig(bucket=$bucket)"

  companion object {
    private val BUCKET_NAME = Regex("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")

    /** R2 のバケット名の形か。`/` などが混ざると、ファイルが別の階層に入る。 */
    fun isBucketName(bucket: String): Boolean = BUCKET_NAME.matches(bucket)

    /**
     * 入力されたエンドポイントを整える。`https://ホスト` にできなければ null。
     * バケットの画面に出る URL は末尾に `/バケット名` が付くので、それは取り除く。
     */
    fun normalizeEndpoint(input: String, bucket: String): String? {
      val uri = try {
        URI(input.trim())
      } catch (e: URISyntaxException) {
        return null
      }
      val path = uri.path.orEmpty().trim('/')
      val valid = uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && (path.isEmpty() || path == bucket)
      if (!valid) return null
      val port = if (uri.port == -1 || uri.port == HTTPS_PORT) "" else ":${uri.port}"
      return "https://${uri.host}$port"
    }

    private const val HTTPS_PORT = 443
  }
}

/** 写真の原本の保存先の置き場。この端末だけに持ち、書き出しと端末の自動バックアップには入れない。 */
interface OriginalStorageSettings {
  /** 保存した保存先。未設定（や、読めなくなったとき）は null。 */
  val config: StateFlow<OriginalStorageConfig?>

  /** 保存する。シークレットを暗号化できなければ false。 */
  fun save(config: OriginalStorageConfig): Boolean

  fun clear()
}
