package com.pathly.data.repository

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import com.pathly.domain.shared.PlaceId
import com.pathly.testing.uuid
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 行きたいの見直しの重さ（→ #364 の完了の条件）。
 *
 * - **問い合わせの回数**（いつも回す）: 見直し 1 回の読み出しの回数が、場所の数で増えないこと（集約をまとめて読み、保存で読み直さない）。
 *   書き込みは変わった場所ごとに行うので、変わった場所の数に比例する（1 か所あたりの上限を見る）。
 * - **置き換える前の SQL と同じ結果になる**こと（いつも回す）。
 * - **時間**（手で回すときだけ）: 時間は端末と負荷で数倍ぶれるので、合否にしない。引数 `measureCost=true` を渡したときだけ測り、
 *   ログ（タグ `ReconcileCost`）に出す。前の SQL（#364 で消した `WishlistFulfillmentDao.reconcileWithStops`）の時間も同じデータで並べる。
 *   `run-instrumented.sh -Pandroid.testInstrumentationRunnerArguments.class=com.pathly.data.repository.ReconcileWishesCostTest -Pandroid.testInstrumentationRunnerArguments.measureCost=true`
 *
 * 毎回作り直した DB で行う（見直しは DB を変えるので、同じ DB で続けると 2 回目からは仕事が無い）。
 */
@RunWith(AndroidJUnit4::class)
class ReconcileWishesCostTest {

  @Test
  fun reconcileAll_readsDoNotGrowWithPlaces(): Unit = runBlocking {
    val small = countQueries(places = 100)
    // 見直す場所の id は 500 件ずつに分けて引くので、分けずに済む数どうしで比べる（場所が増えても 1 件ずつ読まないこと）。
    val large = countQueries(places = 450)
    Log.i(TAG, "queries small=$small large=$large")

    assertEquals("読み出しの回数が場所の数で増えた（小 $small / 大 $large）", small.reads, large.reads)
    for (count in listOf(small, large)) {
      assertTrue("変わった場所がない", count.changed > 0)
      assertTrue("1 か所あたりの書き込みが多い（$count）", count.writes <= WRITES_PER_CHANGED_PLACE * count.changed)
    }
  }

  @Test
  fun bothWays_endInTheSameState() = runBlocking {
    val byAggregate = withSeededDatabase { database ->
      reconcileAll(PlaceAggregateTestKit(database), allPlaces(database))
      snapshot(database)
    }
    val bySql = withSeededDatabase { database ->
      database.withTransaction { reconcileWithOldSql(database) }
      snapshot(database)
    }

    assertEquals(bySql, byAggregate)
  }

  /** 時間を測ってログに出す（合否にしない）。引数 `measureCost=true` のときだけ回す。 */
  @Test
  fun measureReconcileTime(): Unit = runBlocking {
    assumeTrue("measureCost=true のときだけ測る", InstrumentationRegistry.getArguments().getString("measureCost") == "true")
    val aggregate = List(RUNS) { measure { database -> reconcileAll(PlaceAggregateTestKit(database), allPlaces(database)) } }
    val sql = List(RUNS) { measure { database -> database.withTransaction { reconcileWithOldSql(database) } } }

    Log.i(TAG, "aggregate=${aggregate}ms median=${aggregate.sorted()[RUNS / 2]}ms / oldSql=${sql}ms median=${sql.sorted()[RUNS / 2]}ms")
  }

  /** 全部の場所（見直しの対象を絞らずに、全部の場所を見直す）。 */
  private suspend fun allPlaces(database: PathlyDatabase): List<PlaceId> = database.placeDao().getAll().map { PlaceId(it.id) }

  private suspend fun reconcileAll(kit: PlaceAggregateTestKit, places: List<PlaceId>): Int = kit.unitOfWork.run { kit.reconcileWishesPolicy.reconcile(places, this) }

  private data class QueryCount(val reads: Int, val writes: Int, val changed: Int)

  /** [places] の場所の DB で見直しを 1 回行い、その間の読み出し・書き込みの文を数える。 */
  private suspend fun countQueries(places: Long): QueryCount {
    val statements = mutableListOf<String>()
    var counting = false
    return withSeededDatabase(places, onQuery = { sql -> if (counting) statements += sql }) { database ->
      val kit = PlaceAggregateTestKit(database)
      val all = allPlaces(database)
      counting = true
      val changed = reconcileAll(kit, all)
      counting = false
      // 変更の通知のために Room が裏で読む表は、回数がタイミングで変わるので数えない。
      val own = statements.filterNot { it.contains("room_table_modification_log") }.map { it.trimStart().substringBefore(' ').uppercase() }
      QueryCount(reads = own.count { it == "SELECT" }, writes = own.count { it in WRITE_VERBS }, changed = changed)
    }
  }

  /** 行きたい・履歴の中身（行の id・更新日時は比べない）。 */
  private suspend fun snapshot(database: PathlyDatabase): Pair<List<String>, List<String>> {
    val wishes = (1L..PLACES).mapNotNull { database.wishlistDao().getByPlaceId(uuid(it)) }.map { "${it.placeId}/${it.priority}/${it.createdAt.time}" }
    val rounds = (1L..PLACES).flatMap { database.wishlistFulfillmentDao().getByPlaceId(uuid(it)) }
      .map { "${it.placeId}/${it.priority}/${it.wishedAt.time}/${it.fulfilledAt?.time}/${it.source}/${it.stopId}" }
      .sorted()
    return wishes to rounds
  }

  private suspend fun measure(block: suspend (PathlyDatabase) -> Unit): Long = withSeededDatabase { database ->
    val start = System.nanoTime()
    block(database)
    (System.nanoTime() - start) / 1_000_000
  }

  private suspend fun <T> withSeededDatabase(places: Long = PLACES, onQuery: ((String) -> Unit)? = null, block: suspend (PathlyDatabase) -> T): T {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val builder = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
    // 文を出した順に数えるため、同じスレッドで呼ぶ。
    if (onQuery != null) builder.setQueryCallback({ sql, _ -> onQuery(sql) }, { it.run() })
    val database = builder.build()
    try {
      seed(database, places)
      return block(database)
    } finally {
      database.close()
    }
  }

  /**
   * 場所 1..[places] に立ち寄りを 3 つずつ。w = [places] / 10 として（[PLACES] なら w = 100）:
   * - 行きたい w: 場所 1..w。偶数の場所は立ち寄りより前に入れた（見直しで終わる）、奇数は後に入れた（終わらない）。
   * - 履歴 w: 場所 w+1..2w の立ち寄りで終わった回。10 か所に 1 か所は終わらせた立ち寄りを失っている（別の場所の立ち寄りを指す → 行きたいに戻る）。
   */
  private suspend fun seed(database: PathlyDatabase, places: Long) = database.withTransaction {
    val trackId = GpsTrackEntity(startTime = Date(BASE), endTime = Date(BASE), isActive = false, createdAt = Date(BASE), updatedAt = Date(BASE)).also { database.gpsTrackDao().insertTrack(it) }.id
    val firstStop = mutableMapOf<Long, Uuid>()
    for (place in 1L..places) {
      database.placeAggregateDao().insertPlace(PlaceEntity(id = uuid(place), latitude = 35.0 + place * 1e-4, longitude = 135.0, createdAt = Date(BASE), updatedAt = Date(BASE)))
      for (n in 0 until 3) {
        val arrival = Date(BASE + (n + 1) * DAY + place * MINUTE)
        // 立ち寄りの id も決めておく（2 つの DB の中身を比べるため）。
        val stopId = StopEntity(id = uuid(place * 10 + n), placeId = uuid(place), trackId = trackId, arrivalTime = arrival, departureTime = arrival).also { database.stopDao().insert(it) }.id
        if (n == 0) firstStop[place] = stopId
      }
    }
    val w = places / 10
    for (place in 1L..w) {
      val wishedAt = if (place % 2 == 0L) BASE else BASE + 10 * DAY
      database.wishlistDao().insert(WishlistEntity(placeId = uuid(place), priority = (place % 3).toInt(), createdAt = Date(wishedAt), updatedAt = Date(wishedAt)))
    }
    val rounds = (w + 1..2 * w).map { place ->
      val lost = place % 10 == 0L
      val stopId = firstStop.getValue(if (lost) place + places / 2 else place)
      WishlistFulfillmentEntity(placeId = uuid(place), priority = 1, wishedAt = Date(BASE), fulfilledAt = Date(BASE + DAY), source = "STOP", stopId = stopId)
    }
    database.wishlistFulfillmentDao().insertAll(rounds)
  }

  /** #364 で消した `WishlistFulfillmentDao.reconcileWithStops` の SQL（比べるためだけにここへ写す）。 */
  private fun reconcileWithOldSql(database: PathlyDatabase) {
    val db = database.openHelper.writableDatabase
    val now = System.currentTimeMillis()
    db.query("SELECT COUNT(DISTINCT f.placeId) FROM wishlist_fulfillments f WHERE $LOST AND NOT $HAS_LATER AND NOT EXISTS (SELECT 1 FROM wishlist w WHERE w.placeId = f.placeId)").close()
    val lost = db.query("SELECT COUNT(*) FROM wishlist_fulfillments f WHERE $LOST").use {
      it.moveToFirst()
      it.getInt(0)
    }
    if (lost > 0) {
      db.execSQL(
        // id は振られなくなった（→ adr/0077）ので、消える履歴の行の id を使う（比べるときに行の id は見ない）。
        "INSERT OR IGNORE INTO wishlist (id, placeId, priority, createdAt, updatedAt) " +
          "SELECT f.id, f.placeId, f.priority, f.wishedAt, ? FROM wishlist_fulfillments f WHERE $LOST AND NOT $HAS_LATER",
        arrayOf<Any>(now),
      )
      db.execSQL("DELETE FROM wishlist_fulfillments WHERE id IN (SELECT f.id FROM wishlist_fulfillments f WHERE $LOST)")
    }
    val reached = db.query("SELECT COUNT(*) FROM wishlist w WHERE $REACHED").use {
      it.moveToFirst()
      it.getInt(0)
    }
    if (reached > 0) {
      db.execSQL(
        // id は振られなくなった（→ adr/0077）ので、消える行きたいの行の id を使う（比べるときに行の id は見ない）。
        "INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) " +
          "SELECT w.id, w.placeId, w.priority, w.createdAt, " +
          "(SELECT s2.arrivalTime FROM stops s2 WHERE s2.id = ($FIRST_REACHING_STOP)), 'STOP', ($FIRST_REACHING_STOP) " +
          "FROM wishlist w WHERE $REACHED",
      )
      db.execSQL("DELETE FROM wishlist WHERE id IN (SELECT w.id FROM wishlist w WHERE $REACHED)")
    }
  }

  private companion object {
    const val TAG = "ReconcileCost"
    const val RUNS = 5

    /** 変わった場所 1 か所あたりの書き込みの上限（行きたいを消して履歴を入れる・履歴を消して行きたいを入れる、の 2 つ）。 */
    const val WRITES_PER_CHANGED_PLACE = 2
    val WRITE_VERBS = setOf("INSERT", "UPDATE", "DELETE", "REPLACE")
    const val PLACES = 1000L
    const val BASE = 1_760_000_000_000L
    const val MINUTE = 60_000L
    const val DAY = 24 * 60 * MINUTE

    const val REACHED = "EXISTS (SELECT 1 FROM stops s WHERE s.placeId = w.placeId AND s.arrivalTime >= w.createdAt)"
    const val FIRST_REACHING_STOP =
      "SELECT s.id FROM stops s WHERE s.placeId = w.placeId AND s.arrivalTime >= w.createdAt ORDER BY s.arrivalTime, s.id LIMIT 1"
    const val LOST =
      "f.source = 'STOP' AND NOT EXISTS (SELECT 1 FROM stops s WHERE s.id = f.stopId AND s.placeId = f.placeId AND s.arrivalTime >= f.wishedAt)"
    const val HAS_LATER = "EXISTS (SELECT 1 FROM wishlist_fulfillments g WHERE g.placeId = f.placeId AND g.wishedAt > f.wishedAt)"
  }
}
