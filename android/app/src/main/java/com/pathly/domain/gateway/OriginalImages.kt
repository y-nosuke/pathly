package com.pathly.domain.gateway

/** 拡大表示で見る原本（→ docs/specs/photos.md の「取ってくる」）。 */
interface OriginalImages {
  /** 端末にある原本（送る前の写し・取ってきたキャッシュ）のパス。無ければ null。 */
  suspend fun localPath(contentHash: String): String?

  /** 保存先から取ってきて、パスを返す。取れなければ null。 */
  suspend fun fetch(contentHash: String): String?

  /** 従量でない通信（Wi-Fi）につながっているか。 */
  fun isUnmetered(): Boolean
}
