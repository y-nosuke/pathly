package com.pathly.data.originals

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * S3 互換の API の署名（AWS Signature Version 4。ライブラリを使わない理由は docs/adr/0089）。
 * 正しさは AWS の公開しているテスト値で確かめる（S3SignerTest）。
 */
internal class S3Signer(
  private val accessKeyId: String,
  private val secretAccessKey: String,
  private val region: String = R2_REGION,
) {
  /**
   * `Authorization` ヘッダーの値。[headers] は署名するヘッダーの全部（`host` と [amzDate] の `x-amz-date` を含める）。
   * [path] は符号化する前の `/` 始まりのパス。
   */
  fun authorization(
    method: String,
    path: String,
    query: List<Pair<String, String>>,
    headers: Map<String, String>,
    payloadHash: String,
    time: Instant,
  ): String {
    val sorted = headers.entries.associate { it.key.lowercase() to it.value.trim() }.toSortedMap()
    val signedHeaders = sorted.keys.joinToString(";")
    val canonical = listOf(
      method,
      encodePath(path),
      query.map { encode(it.first) to encode(it.second) }.sortedWith(compareBy({ it.first }, { it.second }))
        .joinToString("&") { "${it.first}=${it.second}" },
      sorted.entries.joinToString("") { "${it.key}:${it.value}\n" },
      signedHeaders,
      payloadHash,
    ).joinToString("\n")
    val day = DAY.format(time)
    val scope = "$day/$region/$SERVICE/aws4_request"
    val stringToSign = listOf(ALGORITHM, amzDate(time), scope, sha256(canonical.toByteArray())).joinToString("\n")
    val key = listOf(day, region, SERVICE, "aws4_request")
      .fold("AWS4$secretAccessKey".toByteArray()) { key, part -> hmac(key, part) }
    val signature = hmac(key, stringToSign).toHexString()
    return "$ALGORITHM Credential=$accessKeyId/$scope,SignedHeaders=$signedHeaders,Signature=$signature"
  }

  private fun hmac(key: ByteArray, data: String): ByteArray = Mac.getInstance(HMAC).run {
    init(SecretKeySpec(key, HMAC))
    doFinal(data.toByteArray())
  }

  companion object {
    /** R2 の地域は `auto`。 */
    const val R2_REGION = "auto"
    private const val SERVICE = "s3"
    private const val ALGORITHM = "AWS4-HMAC-SHA256"
    private const val HMAC = "HmacSHA256"
    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)
    private val AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun amzDate(time: Instant): String = AMZ_DATE.format(time)

    fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).toHexString()

    /** 署名と URL で同じ符号化を使う（`/` は区切りのまま）。 */
    fun encodePath(path: String): String = path.split("/").joinToString("/") { encode(it) }

    private fun encode(text: String): String = buildString {
      text.toByteArray().forEach { byte ->
        val char = byte.toInt().toChar()
        if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char in "-._~") {
          append(char)
        } else {
          append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
      }
    }
  }
}
