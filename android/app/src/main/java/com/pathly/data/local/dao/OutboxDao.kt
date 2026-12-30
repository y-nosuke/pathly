package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.pathly.data.local.entity.OutboxEventEntity
import java.util.Date
import kotlin.uuid.Uuid

/** アウトボックス（`outbox_events` → [OutboxEventEntity]）の読み書き。 */
@Dao
interface OutboxDao {

  /**
   * [placeId] の場所に [type] の仕事を積む。同じ仕事がもうある・場所がもう無い（同じトランザクションの中で消した）なら何もしない。
   */
  @Query(
    "INSERT OR IGNORE INTO outbox_events (type, placeId, createdAt) " +
      "SELECT :type, :placeId, :createdAt WHERE EXISTS (SELECT 1 FROM places WHERE id = :placeId)",
  )
  suspend fun add(type: String, placeId: Uuid, createdAt: Date)

  /** [placeId] の場所の [type] の仕事を消す（済んだ）。 */
  @Query("DELETE FROM outbox_events WHERE type = :type AND placeId = :placeId")
  suspend fun remove(type: String, placeId: Uuid)

  /** 原本 [contentHash] の仕事を積む。もうあれば何もしない。 */
  @Query("INSERT OR IGNORE INTO outbox_events (type, contentHash, createdAt) VALUES ('${OutboxEventEntity.TYPE_SYNC_ORIGINAL}', :contentHash, :createdAt)")
  suspend fun addOriginal(contentHash: String, createdAt: Date)

  @Query("DELETE FROM outbox_events WHERE type = '${OutboxEventEntity.TYPE_SYNC_ORIGINAL}' AND contentHash = :contentHash")
  suspend fun removeOriginal(contentHash: String)

  /** 原本の仕事を古い順に。 */
  @Query("SELECT * FROM outbox_events WHERE contentHash IS NOT NULL ORDER BY id")
  suspend fun originalEvents(): List<OutboxEventEntity>

  /** 送っていない原本・使う写真の無い原本の仕事を積む（起動時の突き合わせ）。 */
  @Query(
    "INSERT OR IGNORE INTO outbox_events (type, contentHash, createdAt) " +
      "SELECT '${OutboxEventEntity.TYPE_SYNC_ORIGINAL}', contentHash, :createdAt FROM originals o " +
      "WHERE o.state = 'PENDING' OR NOT EXISTS (SELECT 1 FROM track_photos p WHERE p.contentHash = o.contentHash)",
  )
  suspend fun seedOriginals(createdAt: Date)

  /** 場所の仕事を、古い順に [limit] 件。[afterId] より後のものだけ（同じ回で、残した仕事を読み直さないため）。 */
  @Query("SELECT * FROM outbox_events WHERE id > :afterId AND placeId IS NOT NULL ORDER BY id LIMIT :limit")
  suspend fun oldest(afterId: Long, limit: Int): List<OutboxEventEntity>

  @Query("SELECT COUNT(*) FROM outbox_events")
  suspend fun count(): Int

  /**
   * 今の状態から、まだ積まれていない仕事を積む（起動時の突き合わせ・マイグレーションと同じ条件 → [SEED_NAME_SQL]・[SEED_REGION_SQL]）。
   * 取り消しで戻した場所・読み込んだファイルの場所のように、イベントを通らずに「引いていない」状態になった場所を拾う。
   */
  @Query(SEED_NAME_SQL)
  suspend fun seedNames(createdAt: Date)

  @Query(SEED_REGION_SQL)
  suspend fun seedRegions(createdAt: Date)

  companion object {
    /**
     * 名前: 解決の記録（`place_resolutions`）が無い場所のうち、立ち寄りがある・立ち寄り中のもの（→ adr/0014。座標から名前を引くのは使われた
     * 場所だけ）と、地図のアイコンの ID しか無いもの（自分で選んだ施設なので、立ち寄りが無くても確かめる → adr/0083）。
     * `:createdAt` は Room の型変換と同じ、エポックからのミリ秒。
     */
    const val SEED_NAME_SQL =
      "INSERT OR IGNORE INTO outbox_events (type, placeId, createdAt) " +
        "SELECT '${OutboxEventEntity.TYPE_RESOLVE_PLACE_NAME}', p.id, :createdAt FROM places p " +
        "WHERE NOT EXISTS (SELECT 1 FROM place_resolutions r WHERE r.placeId = p.id) " +
        "AND (EXISTS (SELECT 1 FROM stops s WHERE s.placeId = p.id) " +
        "OR EXISTS (SELECT 1 FROM recordings c WHERE c.detectedPlaceId = p.id OR c.manualPlaceId = p.id) " +
        "OR EXISTS (SELECT 1 FROM google_map_pois m WHERE m.placeId = p.id)) " +
        "ORDER BY p.id"

    /** 地域: まだ引いていない場所の全部（→ adr/0029）。 */
    const val SEED_REGION_SQL =
      "INSERT OR IGNORE INTO outbox_events (type, placeId, createdAt) " +
        "SELECT '${OutboxEventEntity.TYPE_RESOLVE_PLACE_REGION}', id, :createdAt FROM places " +
        "WHERE regionResolvedAt IS NULL ORDER BY id"
  }
}
