package com.pathly.data.originals

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** 署名の正しさを、AWS の公開しているテスト値（Signature Version 4 の S3 の例）で確かめる。 */
class S3SignerTest {

  private val signer = S3Signer("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", region = "us-east-1")
  private val time = Instant.parse("2013-05-24T00:00:00Z")
  private val emptyHash = S3Signer.sha256(ByteArray(0))

  private fun headers(payloadHash: String, extra: Map<String, String> = emptyMap()) = mapOf(
    "host" to "examplebucket.s3.amazonaws.com",
    "x-amz-content-sha256" to payloadHash,
    "x-amz-date" to S3Signer.amzDate(time),
  ) + extra

  private fun signature(authorization: String) = authorization.substringAfter("Signature=")

  @Test
  fun `Range を付けた GET`() {
    val result = signer.authorization("GET", "/test.txt", emptyList(), headers(emptyHash, mapOf("range" to "bytes=0-9")), emptyHash, time)

    assertEquals(
      "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request," +
        "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date," +
        "Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41",
      result,
    )
  }

  @Test
  fun `符号化の要る名前の PUT`() {
    val hash = S3Signer.sha256("Welcome to Amazon S3.".toByteArray())
    val extra = mapOf("date" to "Fri, 24 May 2013 00:00:00 GMT", "x-amz-storage-class" to "REDUCED_REDUNDANCY")

    val result = signer.authorization("PUT", "/test\$file.text", emptyList(), headers(hash, extra), hash, time)

    assertEquals("98ad721746da40c64f1a55b78f14c238d841ea1380cd77a1b5971af0ece108bd", signature(result))
  }

  @Test
  fun `問い合わせ付きの GET は名前の順に並べて署名する`() {
    val result = signer.authorization("GET", "/", listOf("prefix" to "J", "max-keys" to "2"), headers(emptyHash), emptyHash, time)

    assertEquals("34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7", signature(result))
  }
}
