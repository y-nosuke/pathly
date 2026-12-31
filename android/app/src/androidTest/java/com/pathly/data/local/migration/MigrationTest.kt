package com.pathly.data.local.migration

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pathly.data.local.PathlyDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room マイグレーションの検証（MigrationTestHelper）。
 *
 * 各バージョンのスキーマは `app/schemas/` に出力（exportSchema=true）し、androidTest の
 * assets として読み込む。開始バージョンで DB を作成 → マイグレーション適用 → 生成された
 * スキーマが目標バージョンの JSON と一致するかを検証する。
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

  @get:Rule
  val helper = MigrationTestHelper(
    InstrumentationRegistry.getInstrumentation(),
    PathlyDatabase::class.java,
  )

  @Test
  fun migrate4To5_addsWishlistTable() {
    // v4 のスキーマで DB を作成し、FK 用に place を1件入れておく。
    helper.createDatabase(TEST_DB, 4).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, address, createdAt, updatedAt) " +
          "VALUES (1, 'テスト場所', 35.0, 139.0, NULL, 0, 0)",
      )
      close()
    }

    // 4→5 を適用。生成スキーマが 5.json と一致しなければここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      5,
      true,
      DatabaseMigrations.MIGRATION_4_5,
    )

    // wishlist に挿入でき、値が保持されることを確認。
    db.execSQL(
      "INSERT INTO wishlist (id, placeId, priority, memo, visitedAt, createdAt, updatedAt) " +
        "VALUES (1, 1, 2, 'また行きたい', NULL, 0, 0)",
    )
    db.query("SELECT placeId, priority, memo FROM wishlist WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1L, cursor.getLong(0))
      assertEquals(2, cursor.getInt(1))
      assertEquals("また行きたい", cursor.getString(2))
    }
    db.close()
  }

  @Test
  fun migrate5To6_addsStopNoteColumn() {
    // v5 のスキーマで DB を作成し、FK 用に track と place を入れておく。
    helper.createDatabase(TEST_DB, 5).apply {
      execSQL(
        "INSERT INTO gps_tracks (id, startTime, endTime, isActive, createdAt, updatedAt) " +
          "VALUES (1, 0, NULL, 0, 0, 0)",
      )
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, address, createdAt, updatedAt) " +
          "VALUES (1, 'テスト場所', 35.0, 139.0, NULL, 0, 0)",
      )
      close()
    }

    // 5→6 を適用。生成スキーマが 6.json と一致しなければここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      6,
      true,
      DatabaseMigrations.MIGRATION_5_6,
    )

    // 追加した note 列に立ち寄りのメモを保存でき、保持されることを確認。
    db.execSQL(
      "INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) " +
        "VALUES (1, 1, 1, 0, 60000, '限定パフェが美味しかった', 0)",
    )
    db.query("SELECT note FROM stops WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("限定パフェが美味しかった", cursor.getString(0))
    }
    db.close()
  }

  @Test
  fun migrate6To7_separatesGoogleData_andMigratesMemoToNote() {
    // v6 のスキーマで DB を作成し、住所つき place・解決済み（googlePlaceId 有）・memo つき wishlist を入れる。
    helper.createDatabase(TEST_DB, 6).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, address, createdAt, updatedAt) " +
          "VALUES (1, NULL, 35.0, 139.0, '東京都千代田区', 0, 0)",
      )
      execSQL(
        "INSERT INTO place_resolutions (placeId, resolvedAt, googlePlaceId) VALUES (1, 100, 'gp-1')",
      )
      execSQL(
        "INSERT INTO wishlist (id, placeId, priority, memo, visitedAt, createdAt, updatedAt) " +
          "VALUES (1, 1, 2, 'また行きたい', NULL, 0, 0)",
      )
      close()
    }

    // 6→7 を適用。生成スキーマが 7.json と一致しなければここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      7,
      true,
      DatabaseMigrations.MIGRATION_6_7,
    )

    // wishlist.memo が places.note に移送されている。
    db.query("SELECT note FROM places WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("また行きたい", cursor.getString(0))
    }

    // 解決済みの googlePlaceId と places.address が google_places に移送されている。
    db.query("SELECT googlePlaceId, address FROM google_places WHERE placeId = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("gp-1", cursor.getString(0))
      assertEquals("東京都千代田区", cursor.getString(1))
    }

    // wishlist は priority を保持したまま（memo 列は削除済み）。
    db.query("SELECT priority FROM wishlist WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(2, cursor.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate10To11_addsTotalDistanceColumn() {
    // v10 のスキーマで DB を作成し、既存の完了済み経路を1件入れておく。
    helper.createDatabase(TEST_DB, 10).apply {
      execSQL(
        "INSERT INTO gps_tracks (id, startTime, endTime, isActive, name, isFavorite, createdAt, updatedAt) " +
          "VALUES (1, 0, 100, 0, '散歩', 1, 0, 0)",
      )
      close()
    }

    // 10→11 を適用。生成スキーマが 11.json と一致しなければここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      11,
      true,
      DatabaseMigrations.MIGRATION_10_11,
    )

    // 既存行は距離が未計算（NULL）で残り、他の列は保持される。NULL は起動時のバックフィル対象。
    db.query("SELECT name, isFavorite, totalDistanceMeters FROM gps_tracks WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("散歩", cursor.getString(0))
      assertEquals(1, cursor.getInt(1))
      assertTrue("既存経路の距離は未計算(NULL)", cursor.isNull(2))
    }

    // 新しい列に値を書ける。
    db.execSQL("UPDATE gps_tracks SET totalDistanceMeters = 1234.5 WHERE id = 1")
    db.query("SELECT totalDistanceMeters FROM gps_tracks WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1234.5, cursor.getDouble(0), 0.001)
    }
    db.close()
  }

  @Test
  fun migrate11To12_addsPlaceLocationIndex() {
    // v11 のスキーマで DB を作成し、既存の場所を1件入れておく。
    helper.createDatabase(TEST_DB, 11).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, 'テスト場所', 35.0, 139.0, NULL, 'USER', 0, 0)",
      )
      close()
    }

    // 11→12 を適用。索引名が Room の生成規約とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      12,
      true,
      DatabaseMigrations.MIGRATION_11_12,
    )

    // 既存行は保持される。
    db.query("SELECT name FROM places WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("テスト場所", cursor.getString(0))
    }

    // 座標の索引が作られている（近傍検索が全表走査にならない根拠）。
    db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'places'").use { cursor ->
      val names = buildList {
        while (cursor.moveToNext()) add(cursor.getString(0))
      }
      assertTrue("座標索引がある: $names", names.contains("index_places_latitude_longitude"))
    }
    db.close()
  }

  @Test
  fun migrate12To13_normalizesCategoryIntoMasterTable() {
    // v12 のスキーマで DB を作成し、旧形式（表示名を直接持つ）の Google データを1件入れておく。
    helper.createDatabase(TEST_DB, 12).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, 'テスト場所', 35.0, 139.0, NULL, 'USER', 0, 0)",
      )
      execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, category) " +
          "VALUES (1, 'gp-1', 'テストカフェ', '東京都1-1', 'カフェ')",
      )
      close()
    }

    // 12→13 を適用。作り直した google_places の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      13,
      true,
      DatabaseMigrations.MIGRATION_12_13,
    )

    // 名前・住所・googlePlaceId は作り直しをまたいで保持される。業種は引き直すので未設定。
    db.query("SELECT googlePlaceId, name, address, categoryId FROM google_places WHERE placeId = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("gp-1", cursor.getString(0))
      assertEquals("テストカフェ", cursor.getString(1))
      assertEquals("東京都1-1", cursor.getString(2))
      assertTrue("業種は引き直すので null", cursor.isNull(3))
    }

    // マスタに業種を入れて参照できる（外部キーが張れている＝参照先が正しい）。
    db.execSQL("INSERT INTO google_place_categories (id, code, displayName) VALUES (1, 'cafe', 'カフェ')")
    db.execSQL("UPDATE google_places SET categoryId = 1 WHERE placeId = 1")
    db.query(
      "SELECT c.code, c.displayName FROM google_places g " +
        "JOIN google_place_categories c ON c.id = g.categoryId WHERE g.placeId = 1",
    ).use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("cafe", cursor.getString(0))
      assertEquals("カフェ", cursor.getString(1))
    }
    db.close()
  }

  @Test
  fun migrate13To14_movesManualVisitedOutOfWishlist() {
    // v13 のスキーマで、行きたい＋訪問済みの場所と、行きたいだけの場所を用意する。
    helper.createDatabase(TEST_DB, 13).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, '訪問済みの場所', 35.0, 139.0, NULL, 'USER', 0, 0), " +
          "(2, '未訪問の場所', 35.1, 139.1, NULL, 'USER', 0, 0)",
      )
      execSQL(
        "INSERT INTO wishlist (id, placeId, priority, visitedAt, createdAt, updatedAt) " +
          "VALUES (10, 1, 2, 1700000000000, 0, 0), (11, 2, 1, NULL, 0, 0)",
      )
      close()
    }

    // 13→14 を適用。作り直した wishlist の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      14,
      true,
      DatabaseMigrations.MIGRATION_13_14,
    )

    // 印があったものだけ visited_places へ移る（日時はそのまま）。
    db.query("SELECT placeId, markedAt FROM visited_places").use { cursor ->
      assertEquals(1, cursor.count)
      assertTrue(cursor.moveToFirst())
      assertEquals(1L, cursor.getLong(0))
      assertEquals(1700000000000L, cursor.getLong(1))
    }

    // wishlist は id・優先度を保ったまま残る（訪問済みの列だけが消える）。
    db.query("SELECT id, placeId, priority FROM wishlist ORDER BY id").use { cursor ->
      assertEquals(2, cursor.count)
      assertTrue(cursor.moveToFirst())
      assertEquals(10L, cursor.getLong(0))
      assertEquals(1L, cursor.getLong(1))
      assertEquals(2, cursor.getInt(2))
    }

    // 行きたいを外しても訪問済みの印は残る（これが v14 の目的）。
    db.execSQL("DELETE FROM wishlist WHERE placeId = 1")
    db.query("SELECT COUNT(*) FROM visited_places WHERE placeId = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1, cursor.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate15To16_keepsOldestFacilityRowAndAddsUniqueIndex() {
    // v15 で寄せられなかった重複（触られた place が2つ以上ある施設）を用意する。
    helper.createDatabase(TEST_DB, 15).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, 'こっちが先', 35.7, 139.7, NULL, 'USER', 0, 0), " +
          "(2, 'あとから登録', 35.8, 139.8, 'メモあり', 'USER', 0, 0), " +
          "(3, '別の施設', 35.1, 139.1, NULL, 'USER', 0, 0)",
      )
      execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId, latitude, longitude) " +
          "VALUES (1, 'gp-same', '清瀧神社', NULL, NULL, 35.7, 139.7), " +
          "(2, 'gp-same', '清瀧神社', NULL, NULL, 35.7, 139.7), " +
          "(3, 'gp-other', '別の施設', NULL, NULL, 35.1, 139.1)",
      )
      close()
    }

    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      16,
      true,
      DatabaseMigrations.MIGRATION_15_16,
    )

    // 施設情報は最も古い1件だけが残る。重複していない施設はそのまま。
    db.query("SELECT placeId FROM google_places ORDER BY placeId").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1L, cursor.getLong(0))
      assertTrue(cursor.moveToNext())
      assertEquals(3L, cursor.getLong(0))
      assertFalse(cursor.moveToNext())
    }

    // place そのものは消さない（名前・メモを守る）。施設情報が落ちるだけ。
    db.query("SELECT COUNT(*) FROM places").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(3, cursor.getInt(0))
    }

    // 以後は同じ施設を2つ持てない。
    var rejected = false
    try {
      db.execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId, latitude, longitude) " +
          "VALUES (2, 'gp-same', '清瀧神社', NULL, NULL, 35.7, 139.7)",
      )
    } catch (e: android.database.sqlite.SQLiteConstraintException) {
      rejected = true
    }
    assertTrue("同じ googlePlaceId は UNIQUE で弾かれること", rejected)
    db.close()
  }

  @Test
  fun migrate14To15_movesGoogleCoordinateOutOfPlaces() {
    // v14 のスキーマで、施設に紐付いた場所（座標は既に施設のものへ上書き済み）と、
    // 紐付いていない場所を用意する。
    helper.createDatabase(TEST_DB, 14).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, NULL, 35.7, 139.7, NULL, 'DETECTED', 0, 0), " +
          "(2, '名前だけの場所', 35.1, 139.1, NULL, 'USER', 0, 0)",
      )
      execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId) " +
          "VALUES (1, 'gp-1', '清瀧神社', '千葉県浦安市…', NULL)",
      )
      close()
    }

    // 14→15 を適用。追加した列の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      15,
      true,
      DatabaseMigrations.MIGRATION_14_15,
    )

    // 表示位置を変えないため、いまの places の座標を google_places へ引き継ぐ。
    db.query("SELECT latitude, longitude FROM google_places WHERE placeId = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(35.7, cursor.getDouble(0), 1e-9)
      assertEquals(139.7, cursor.getDouble(1), 1e-9)
    }

    // places の座標（同定のアンカー）はそのまま。紐付いていない場所にも影響しない。
    db.query("SELECT latitude FROM places ORDER BY id").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(35.7, cursor.getDouble(0), 1e-9)
      assertTrue(cursor.moveToNext())
      assertEquals(35.1, cursor.getDouble(0), 1e-9)
    }
    db.close()
  }

  @Test
  fun migrate14To15_mergesDuplicatePlacesOfSameFacility() {
    // 同じ施設に化けた place が3つ（1つはユーザーが名前を付けている）。それぞれに立ち寄りがある。
    helper.createDatabase(TEST_DB, 14).apply {
      execSQL(
        "INSERT INTO gps_tracks (id, startTime, endTime, isActive, name, isFavorite, totalDistanceMeters, createdAt, updatedAt) " +
          "VALUES (1, 0, NULL, 0, NULL, 0, NULL, 0, 0)",
      )
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, NULL, 35.0, 139.0, NULL, 'DETECTED', 0, 0), " +
          "(2, 'いつもの神社', 35.0001, 139.0, NULL, 'DETECTED', 0, 0), " +
          "(3, NULL, 35.0002, 139.0, NULL, 'DETECTED', 0, 0)",
      )
      execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId) " +
          "VALUES (1, 'gp-shrine', '清瀧神社', NULL, NULL), " +
          "(2, 'gp-shrine', '清瀧神社', NULL, NULL), " +
          "(3, 'gp-shrine', '清瀧神社', NULL, NULL)",
      )
      execSQL(
        "INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) " +
          "VALUES (1, 1, 1, 0, 1000, NULL, 0), (2, 3, 1, 2000, 3000, NULL, 0)",
      )
      close()
    }

    val db = helper.runMigrationsAndValidate(
      TEST_DB,
      15,
      true,
      DatabaseMigrations.MIGRATION_14_15,
    )

    // ユーザーが名前を付けた place が生き残り、未編集の2つは吸収される。
    db.query("SELECT id FROM places ORDER BY id").use { cursor ->
      assertEquals(1, cursor.count)
      assertTrue(cursor.moveToFirst())
      assertEquals(2L, cursor.getLong(0))
    }
    // 立ち寄りは消えず、寄せ先を指すようになる。
    db.query("SELECT placeId FROM stops ORDER BY id").use { cursor ->
      assertEquals(2, cursor.count)
      assertTrue(cursor.moveToFirst())
      assertEquals(2L, cursor.getLong(0))
      assertTrue(cursor.moveToNext())
      assertEquals(2L, cursor.getLong(0))
    }
    // 子テーブルに孤児が残らない（CASCADE に頼らず明示的に消しているため）。
    db.query("SELECT COUNT(*) FROM google_places").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1, cursor.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate16To17_addsGpsPointLatLngIndex_keepingPoints() {
    helper.createDatabase(TEST_DB, 16).apply {
      execSQL(
        "INSERT INTO gps_tracks (id, startTime, endTime, isActive, createdAt, updatedAt, isFavorite) " +
          "VALUES (1, 0, 1, 0, 0, 0, 0)",
      )
      execSQL(
        "INSERT INTO gps_points (id, trackId, latitude, longitude, accuracy, elapsedRealtimeNanos, isMock, timestamp, createdAt) " +
          "VALUES (1, 1, 35.68, 139.76, 5.0, 0, 0, 0, 0)",
      )
      close()
    }

    // 索引の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 17, true, DatabaseMigrations.MIGRATION_16_17)

    db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'gps_points'").use { cursor ->
      val names = buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
      assertTrue("索引が無い: $names", "index_gps_points_latitude_longitude" in names)
    }
    // 中身は変えない。
    db.query("SELECT COUNT(*) FROM gps_points").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(1, cursor.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate17To18_addsRegionColumnsToPlaces_asUnresolved() {
    helper.createDatabase(TEST_DB, 17).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) " +
          "VALUES (1, '自分の名前', 35.68, 139.76, NULL, 'USER', 0, 0)",
      )
      close()
    }

    // 足した列の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 18, true, DatabaseMigrations.MIGRATION_17_18)

    // 既存の場所はまだ引いていない扱い（裏のキャッチアップが埋める）。ほかの列はそのまま。
    db.query("SELECT name, prefecture, city, regionResolvedAt FROM places WHERE id = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("自分の名前", cursor.getString(0))
      assertTrue(cursor.isNull(1))
      assertTrue(cursor.isNull(2))
      assertTrue(cursor.isNull(3))
    }
    db.close()
  }

  @Test
  fun migrate18To19_addsCountry_marksJapanAndRelooksUpTheRest() {
    helper.createDatabase(TEST_DB, 18).apply {
      // 1: 日本の都道府県が入っている → 日本。2: 海外の州が入っている → 引き直し。
      // 3: 引いたが分からなかった → 引き直し。4: まだ引いていない → そのまま。
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt, prefecture, city, regionResolvedAt) VALUES " +
          "(1, '東京', 35.68, 139.76, NULL, 'USER', 0, 0, '東京都', '千代田区', 100), " +
          "(2, 'ホノルル', 21.30, -157.85, NULL, 'USER', 0, 0, 'ハワイ州', 'ホノルル', 100), " +
          "(3, '海', 30.0, 140.0, NULL, 'USER', 0, 0, NULL, NULL, 100), " +
          "(4, '新しい', 35.0, 135.7, NULL, 'USER', 0, 0, NULL, NULL, NULL)",
      )
      close()
    }

    // 足した列の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 19, true, DatabaseMigrations.MIGRATION_18_19)

    db.query("SELECT id, countryCode, prefecture, city, regionResolvedAt FROM places ORDER BY id").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals("JP", cursor.getString(1))
      assertEquals("東京都", cursor.getString(2))
      assertEquals("千代田区", cursor.getString(3))
      assertEquals(100L, cursor.getLong(4))
      repeat(3) {
        assertTrue(cursor.moveToNext())
        for (column in 1..4) assertTrue("id=${cursor.getLong(0)} column=$column", cursor.isNull(column))
      }
    }
    db.close()
  }

  @Test
  fun migrate19To20_addsWishlistHistory_endsWishesAlreadyVisited() {
    helper.createDatabase(TEST_DB, 19).apply {
      // 1: 入れた後に行った（旧仕様の「また行きたい」）。2: 入れる前にだけ行った。3: まだ行っていない。
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES " +
          "(1, 'カフェ', 35.68, 139.76, NULL, 'USER', 0, 0), " +
          "(2, '公園', 35.69, 139.76, NULL, 'USER', 0, 0), " +
          "(3, '寺', 35.70, 139.76, NULL, 'USER', 0, 0)",
      )
      execSQL(
        "INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (1, 0, 1000, 0, 0, 0, 0)",
      )
      execSQL(
        "INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES " +
          "(1, 1, 1, 200, 250, NULL, 0), (2, 1, 1, 400, 450, NULL, 0), (3, 2, 1, 50, 60, NULL, 0)",
      )
      execSQL(
        "INSERT INTO wishlist (id, placeId, priority, createdAt, updatedAt) VALUES " +
          "(1, 1, 2, 100, 100), (2, 2, 1, 100, 100), (3, 3, 0, 100, 100)",
      )
      close()
    }

    // 足した表の DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 20, true, DatabaseMigrations.MIGRATION_19_20)

    // 入れた後に行っていた行きたい（1）は終わって履歴へ。入れる前にだけ行った（2）・まだ行っていない（3）は残る。
    db.query("SELECT placeId, createdAt FROM wishlist ORDER BY placeId").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals(2L, cursor.getLong(0))
      assertEquals("入れた日時はそのまま", 100L, cursor.getLong(1))
      assertTrue(cursor.moveToNext())
      assertEquals(3L, cursor.getLong(0))
      assertFalse(cursor.moveToNext())
    }
    db.query("SELECT placeId, priority, wishedAt, fulfilledAt FROM wishlist_fulfillments").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals(1L, cursor.getLong(0))
      assertEquals(2, cursor.getInt(1))
      assertEquals(100L, cursor.getLong(2))
      assertEquals("入れた後の最初の到着", 200L, cursor.getLong(3))
      assertFalse(cursor.moveToNext())
    }
    db.close()
  }

  @Test
  fun migrate20To21_addsSameFacilityColumns_leavingExistingRowsUndecided() {
    helper.createDatabase(TEST_DB, 20).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES " +
          "(1, '神社', 35.68, 139.76, NULL, 'USER', 0, 0)",
      )
      execSQL("INSERT INTO place_resolutions (placeId, resolvedAt) VALUES (1, 100)")
      close()
    }

    // 足した列の DDL（既定値を含む）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 21, true, DatabaseMigrations.MIGRATION_20_21)

    // 既存の行は「相手なし・未決定」。どの施設とぶつかったかは分からないので埋めない。
    db.query("SELECT placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate FROM place_resolutions").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals(1L, cursor.getLong(0))
      assertEquals("問い合わせた日時はそのまま", 100L, cursor.getLong(1))
      assertTrue(cursor.isNull(2))
      assertEquals(0, cursor.getInt(3))
      assertFalse(cursor.moveToNext())
    }
    db.close()
  }

  @Test
  fun migrate21To22_addsPlanTables_keepingExistingPlaces() {
    helper.createDatabase(TEST_DB, 21).apply {
      execSQL(
        "INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES " +
          "(1, '神社', 35.68, 139.76, NULL, 'USER', 0, 0)",
      )
      close()
    }

    // 足した表の DDL（外部キー・索引を含む）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 22, true, DatabaseMigrations.MIGRATION_21_22)

    db.query("SELECT COUNT(*) FROM places").use {
      assertTrue(it.moveToFirst())
      assertEquals(1, it.getInt(0))
    }
    db.query("SELECT COUNT(*) FROM plans").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
    }
    // 計画と行が入り、場所を消すと行も消える（CASCADE）。
    db.execSQL("PRAGMA foreign_keys = ON")
    db.execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt) VALUES (1, '鎌倉', NULL, NULL, 1, 0, 0)")
    db.execSQL("INSERT INTO plan_items (planId, dayIndex, position, placeId) VALUES (1, 1, 0, 1)")
    db.execSQL("INSERT INTO plan_items (planId, dayIndex, position, title) VALUES (1, 1, 1, '昼食')")
    db.execSQL("DELETE FROM places WHERE id = 1")
    db.query("SELECT title FROM plan_items").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals("予定の行は残る", "昼食", cursor.getString(0))
      assertFalse(cursor.moveToNext())
    }
    db.close()
  }

  @Test
  fun migrate22To23_addsPlanTracks_oneTrackPerPlan_cascadingFromPlansAndTracks() {
    helper.createDatabase(TEST_DB, 22).apply {
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt) VALUES (1, '鎌倉', NULL, NULL, 1, 0, 0)")
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt) VALUES (2, '箱根', NULL, NULL, 1, 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, 1, 0, 0, 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (11, 0, 1, 0, 0, 0, 0)")
      close()
    }

    // 足した表の DDL（主キー・外部キー・索引を含む）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 23, true, DatabaseMigrations.MIGRATION_22_23)

    db.query("SELECT COUNT(*) FROM plans").use {
      assertTrue(it.moveToFirst())
      assertEquals("計画は残る", 2, it.getInt(0))
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    db.execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (10, 1, 'START')")
    db.execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (11, 2, 'MANUAL')")
    // 1 つの経路は 1 つの計画だけ（経路が主キー）。
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (10, 2, 'MANUAL')")
    }
    // 経路を消すと結び付きも消え、計画を消しても経路は残る（どちらも CASCADE は結び付きだけ）。
    db.execSQL("DELETE FROM gps_tracks WHERE id = 10")
    db.execSQL("DELETE FROM plans WHERE id = 2")
    db.query("SELECT COUNT(*) FROM plan_tracks").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
    }
    db.query("SELECT id FROM gps_tracks").use { cursor ->
      assertTrue(cursor.moveToNext())
      assertEquals(11L, cursor.getLong(0))
      assertFalse(cursor.moveToNext())
    }
    db.close()
  }

  @Test
  fun migrate27To28_defersPlanTrackAndDraftForeignKeys_keepingRows() {
    helper.createDatabase(TEST_DB, 27).apply {
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt, status, statusChangedAt, completionPromptOff) VALUES (3, '旅行', NULL, NULL, 1, 0, 0, 'TRAVELING', 5, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, 1, 0, 0, 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (11, 2, 3, 0, 0, 0, 0)")
      execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (10, 3, 'START')")
      execSQL("INSERT INTO plan_drafts (id, planId, json, updatedAt) VALUES (4, 3, '{\"title\":\"下書き\"}', 7)")
      execSQL("INSERT INTO plan_drafts (id, planId, json, updatedAt) VALUES (5, NULL, '{\"title\":\"新しい計画\"}', 8)")
      close()
    }

    // 外部キーの向き・ON DELETE が Room の生成物とずれていればここで失敗する（確認を遅らせるかは見ないので、下で確かめる）。
    val db = helper.runMigrationsAndValidate(TEST_DB, 28, true, DatabaseMigrations.MIGRATION_27_28)

    db.query("SELECT trackId, planId, source FROM plan_tracks").use {
      assertTrue(it.moveToFirst())
      assertEquals(10L, it.getLong(0))
      assertEquals(3L, it.getLong(1))
      assertEquals("START", it.getString(2))
      assertFalse(it.moveToNext())
    }
    db.query("SELECT id, planId, json, updatedAt FROM plan_drafts ORDER BY id").use {
      assertTrue(it.moveToFirst())
      assertEquals("id もそのまま", 4L, it.getLong(0))
      assertEquals(3L, it.getLong(1))
      assertEquals("{\"title\":\"下書き\"}", it.getString(2))
      assertEquals(7L, it.getLong(3))
      assertTrue(it.moveToNext())
      assertEquals(5L, it.getLong(0))
      assertTrue("一度も保存していない計画の下書きもそのまま", it.isNull(1))
      assertFalse(it.moveToNext())
    }
    for (table in listOf("plan_tracks", "plan_drafts")) {
      db.query("SELECT sql FROM sqlite_master WHERE name = '$table'").use {
        assertTrue(it.moveToFirst())
        assertTrue("$table は確認を遅らせた外部キー", it.getString(0).contains("DEFERRABLE INITIALLY DEFERRED"))
      }
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    // 結び付きを外さずに経路を消すと、コミットで外部キーの違反になる（DB は黙って書き換えない → adr/0070）。
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM gps_tracks WHERE id = 10")
    }
    // 下書きを消さずに計画を消しても同じ。
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM plans WHERE id = 3")
    }
    // 同じトランザクションで結び付きと下書きを直せば、経路も計画も消せる（計画の中の結び付きは CASCADE のまま）。
    db.beginTransaction()
    try {
      db.execSQL("DELETE FROM plan_tracks WHERE trackId = 10")
      db.execSQL("DELETE FROM gps_tracks WHERE id = 10")
      db.execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (11, 3, 'MANUAL')")
      db.execSQL("DELETE FROM plan_drafts WHERE planId = 3")
      db.execSQL("DELETE FROM plans WHERE id = 3")
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    db.query("SELECT COUNT(*) FROM plan_tracks").use {
      assertTrue(it.moveToFirst())
      assertEquals("計画を消すと結び付きも消える", 0, it.getInt(0))
    }
    db.query("SELECT COUNT(*) FROM gps_tracks WHERE id = 11").use {
      assertTrue(it.moveToFirst())
      assertEquals("計画を消しても経路は残る", 1, it.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate28To29_defersStopAndPlanItemPlaceForeignKeys_keepingRows() {
    helper.createDatabase(TEST_DB, 28).apply {
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (1, '場所', 35.0, 135.0, NULL, 'USER', 0, 0)")
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (2, '相手', 35.0, 135.0, NULL, 'USER', 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, 1, 0, 0, 0, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 150, 160, 'メモ', 5)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (7, 1, 2, 100, 150, 'STOP', 21)")
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt, status, statusChangedAt, completionPromptOff) VALUES (3, '旅行', NULL, NULL, 2, 0, 0, 'PLANNING', 0, 0)")
      execSQL("INSERT INTO plan_items (id, planId, dayIndex, position, placeId, title, note, plannedTime, stayMinutes) VALUES (31, 3, 1, 0, 1, NULL, '行のメモ', 600, 30)")
      execSQL("INSERT INTO plan_items (id, planId, dayIndex, position, placeId, title, note, plannedTime, stayMinutes) VALUES (32, 3, 2, 0, NULL, '昼食', NULL, NULL, NULL)")
      close()
    }

    // 外部キーの向き・ON DELETE が Room の生成物とずれていればここで失敗する（確認を遅らせるかは見ないので、下で確かめる）。
    val db = helper.runMigrationsAndValidate(TEST_DB, 29, true, DatabaseMigrations.MIGRATION_28_29)

    db.query("SELECT id, placeId, trackId, arrivalTime, departureTime, note, createdAt FROM stops").use {
      assertTrue(it.moveToFirst())
      assertEquals("id もそのまま", 21L, it.getLong(0))
      assertEquals(1L, it.getLong(1))
      assertEquals(10L, it.getLong(2))
      assertEquals(150L, it.getLong(3))
      assertEquals(160L, it.getLong(4))
      assertEquals("メモ", it.getString(5))
      assertEquals(5L, it.getLong(6))
      assertFalse(it.moveToNext())
    }
    db.query("SELECT id, planId, dayIndex, position, placeId, title, note, plannedTime, stayMinutes FROM plan_items ORDER BY id").use {
      assertTrue(it.moveToFirst())
      assertEquals(31L, it.getLong(0))
      assertEquals(3L, it.getLong(1))
      assertEquals(1, it.getInt(2))
      assertEquals(0, it.getInt(3))
      assertEquals(1L, it.getLong(4))
      assertTrue(it.isNull(5))
      assertEquals("行のメモ", it.getString(6))
      assertEquals(600, it.getInt(7))
      assertEquals(30, it.getInt(8))
      assertTrue(it.moveToNext())
      assertEquals(32L, it.getLong(0))
      assertTrue("予定の行は場所を指さない", it.isNull(4))
      assertEquals("昼食", it.getString(5))
      assertFalse(it.moveToNext())
    }
    for (table in listOf("stops", "plan_items")) {
      db.query("SELECT sql FROM sqlite_master WHERE name = '$table'").use {
        assertTrue(it.moveToFirst())
        assertTrue("$table は確認を遅らせた外部キー", it.getString(0).contains("DEFERRABLE INITIALLY DEFERRED"))
      }
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    // 作り直した立ち寄りを、行きたいの履歴は今も指している（立ち寄りを消すとコミットで違反になる）。
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM stops WHERE id = 21")
    }
    // 立ち寄り・計画の行を付け替えずに場所を消すと、コミットで外部キーの違反になる（計画の行は黙って消えない → adr/0070）。
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM places WHERE id = 1")
    }
    // 同じトランザクションで立ち寄り・計画の行・履歴を付け替えれば、場所を消せる（場所をまとめるのと同じ流れ）。
    db.beginTransaction()
    try {
      db.execSQL("UPDATE stops SET placeId = 2 WHERE placeId = 1")
      db.execSQL("UPDATE plan_items SET placeId = 2 WHERE placeId = 1")
      db.execSQL("DELETE FROM places WHERE id = 1")
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    db.query("SELECT COUNT(*) FROM plan_items WHERE placeId = 2").use {
      assertTrue(it.moveToFirst())
      assertEquals("計画の行は付け替えた先に残る", 1, it.getInt(0))
    }
    // 経路を消すと立ち寄りも消える（経路の中なので CASCADE のまま）。
    db.beginTransaction()
    try {
      db.execSQL("DELETE FROM wishlist_fulfillments WHERE stopId = 21")
      db.execSQL("DELETE FROM gps_tracks WHERE id = 10")
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    db.query("SELECT COUNT(*) FROM stops").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate30To31_queuesPlacesNotYetResolved() {
    helper.createDatabase(TEST_DB, 30).apply {
      fun place(id: Int, regionResolvedAt: String = "NULL") = execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt, regionResolvedAt) VALUES ($id, NULL, 35.0, 135.0, NULL, 'DETECTED', 0, 0, $regionResolvedAt)")
      place(1) // 立ち寄りあり・名前を引いていない
      place(2) // 立ち寄りあり・名前を引いた
      place(3) // 立ち寄りなし（行きたいに座標だけで登録した場所など）
      place(4) // 記録中の立ち寄り中が使っている
      place(5, regionResolvedAt = "1") // 地域を引いた
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, NULL, 1, 0, 0, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 0, 10, NULL, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (22, 2, 10, 20, 30, NULL, 0)")
      execSQL("INSERT INTO place_resolutions (placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate) VALUES (2, 0, NULL, 0)")
      execSQL(
        "INSERT INTO recordings (trackId, detectionBoundary, detectedVisible, manualPlaceId, manualArrival, manualCreatedPlace, manualDismissed) " +
          "VALUES (10, NULL, 0, 4, 40, 1, 0)",
      )
      close()
    }

    // 表・索引・外部キーの DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 31, true, DatabaseMigrations.MIGRATION_30_31)

    val queued = mutableListOf<String>()
    db.query("SELECT type, placeId FROM outbox_events ORDER BY id").use {
      while (it.moveToNext()) queued += "${it.getString(0)}:${it.getLong(1)}"
    }
    assertEquals(
      "名前は立ち寄り・立ち寄り中に使われた未解決の場所、地域は未解決の場所の全部（→ adr/0074）",
      listOf(
        "RESOLVE_PLACE_NAME:1",
        "RESOLVE_PLACE_NAME:4",
        "RESOLVE_PLACE_REGION:1",
        "RESOLVE_PLACE_REGION:2",
        "RESOLVE_PLACE_REGION:3",
        "RESOLVE_PLACE_REGION:4",
      ),
      queued,
    )
    db.execSQL("PRAGMA foreign_keys = ON")
    // 場所を消すと、その場所のイベントも消える（CASCADE）。同じ種類・場所は 2 つ積まない。
    db.execSQL("INSERT OR IGNORE INTO outbox_events (type, placeId, createdAt) VALUES ('RESOLVE_PLACE_NAME', 1, 0)")
    db.execSQL("DELETE FROM stops WHERE placeId = 1")
    db.execSQL("DELETE FROM places WHERE id = 1")
    db.query("SELECT COUNT(*) FROM outbox_events WHERE placeId = 1").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate29To30_createsRecordingsForTracksBeingRecorded() {
    helper.createDatabase(TEST_DB, 29).apply {
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (1, '場所', 35.0, 135.0, NULL, 'USER', 0, 0)")
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (2, '立ち寄り中', 35.0, 135.0, NULL, 'DETECTED', 0, 0)")
      // 記録中の経路（立ち寄りあり・なし）と、終えた経路。
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, NULL, 1, 0, 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (11, 0, NULL, 1, 0, 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (12, 0, 1, 0, 0, 0, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 150, 160, NULL, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (22, 1, 10, 300, 420, NULL, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (23, 1, 12, 500, 900, NULL, 0)")
      close()
    }

    val db = helper.runMigrationsAndValidate(TEST_DB, 30, true, DatabaseMigrations.MIGRATION_29_30)

    db.query("SELECT trackId, detectionBoundary, detectedPlaceId, manualPlaceId, detectedVisible, manualCreatedPlace, manualDismissed FROM recordings ORDER BY trackId").use {
      assertTrue(it.moveToFirst())
      assertEquals(10L, it.getLong(0))
      assertEquals("到達点は確定した立ち寄りの最後の出発（消した立ち寄りを検出がまた足さない）", 420L, it.getLong(1))
      assertTrue(it.isNull(2))
      assertTrue(it.isNull(3))
      assertEquals(0, it.getInt(4))
      assertEquals(0, it.getInt(5))
      assertEquals(0, it.getInt(6))
      assertTrue(it.moveToNext())
      assertEquals(11L, it.getLong(0))
      assertTrue("立ち寄りが無ければ到達点も無い", it.isNull(1))
      assertFalse("終えた経路には作らない", it.moveToNext())
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    // 記録中の滞在が使っている場所を消すと、コミットで外部キーの違反になる。
    db.execSQL("UPDATE recordings SET manualPlaceId = 2 WHERE trackId = 11")
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM places WHERE id = 2")
    }
    db.close()
  }

  @Test
  fun migrate26To27_defersStopForeignKey_keepingHistory() {
    helper.createDatabase(TEST_DB, 26).apply {
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (1, '場所', 35.0, 135.0, NULL, 'USER', 0, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, 1, 0, 0, 0, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 150, 160, NULL, 0)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (7, 1, 2, 100, 150, 'STOP', 21)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (8, 1, 1, 300, NULL, 'UNRECORDED', NULL)")
      close()
    }

    // 外部キーの向き・ON DELETE が Room の生成物とずれていればここで失敗する（確認を遅らせるかは見ないので、下で確かめる）。
    val db = helper.runMigrationsAndValidate(TEST_DB, 27, true, DatabaseMigrations.MIGRATION_26_27)

    db.query("SELECT id, placeId, priority, wishedAt, fulfilledAt, source, stopId FROM wishlist_fulfillments ORDER BY id").use {
      assertTrue(it.moveToFirst())
      assertEquals("id もそのまま", 7L, it.getLong(0))
      assertEquals(2, it.getInt(2))
      assertEquals(150L, it.getLong(4))
      assertEquals("STOP", it.getString(5))
      assertEquals("指す立ち寄りもそのまま", 21L, it.getLong(6))
      assertTrue(it.moveToNext())
      assertEquals(8L, it.getLong(0))
      assertTrue("行った日が分からない回もそのまま", it.isNull(4))
      assertFalse(it.moveToNext())
    }
    db.query("SELECT sql FROM sqlite_master WHERE name = 'wishlist_fulfillments'").use {
      assertTrue(it.moveToFirst())
      assertTrue("確認を遅らせた外部キー", it.getString(0).contains("DEFERRABLE INITIALLY DEFERRED"))
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    // 同じトランザクションで履歴を直せば、立ち寄りを消せる（確かめるのはコミットのとき → adr/0070）。
    db.beginTransaction()
    try {
      db.execSQL("DELETE FROM stops WHERE id = 21")
      db.execSQL("DELETE FROM wishlist_fulfillments WHERE id = 7")
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    db.query("SELECT COUNT(*) FROM wishlist_fulfillments").use {
      assertTrue(it.moveToFirst())
      assertEquals(1, it.getInt(0))
    }
    // 履歴を直さずに立ち寄りを消すと、コミットで外部キーの違反になる（DB は黙って書き換えない）。
    db.execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (22, 1, 10, 400, 410, NULL, 0)")
    db.execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (9, 1, 1, 350, 400, 'STOP', 22)")
    assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
      db.execSQL("DELETE FROM stops WHERE id = 22")
    }
    db.query("SELECT stopId FROM wishlist_fulfillments WHERE id = 9").use {
      assertTrue(it.moveToFirst())
      assertEquals("消えずに残る", 22L, it.getLong(0))
    }
    db.close()
  }

  @Test
  fun migrate25To26_rebuildsHistory_withSourceAndStop_andRestoresLostWishes() {
    helper.createDatabase(TEST_DB, 25).apply {
      for (id in 1..6) {
        execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES ($id, '場所$id', 35.0, 135.0, NULL, 'USER', 0, 0)")
      }
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, 1, 0, 0, 0, 0)")
      // 場所 1: 入れた後の立ち寄りが 2 つ。行った日時と到着が同じ方（22）を指す。
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 150, 160, NULL, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (22, 1, 10, 200, 210, NULL, 0)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (7, 1, 2, 100, 200)")
      // 場所 2: 到着が同じ立ち寄りは無い（時刻を直した）。入れた後の最初の立ち寄り（23）を指す。
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (23, 2, 10, 500, 510, NULL, 0)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (8, 2, 1, 400, 450)")
      // 場所 3: 終わらせた立ち寄りが消えた（#353）。行きたいに戻る。
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (9, 3, 2, 100, 200)")
      // 場所 4: 消えた回が 2 つ。最後の回だけを戻す。
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (10, 4, 0, 100, 200)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (11, 4, 1, 300, 350)")
      // 場所 5: 消えたが、もう入れ直していま行きたい。履歴だけ消す。
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (12, 5, 2, 100, 200)")
      execSQL("INSERT INTO wishlist (id, placeId, priority, createdAt, updatedAt) VALUES (30, 5, 0, 900, 900)")
      // 場所 6: 前の回の立ち寄りは消えた。次の回の立ち寄り（24）を前の回に取らせない。
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (24, 6, 10, 400, 410, NULL, 0)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (13, 6, 1, 100, 200)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt) VALUES (14, 6, 1, 300, 400)")
      close()
    }

    // 作り直した表の DDL（NULL 可・外部キー・索引）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 26, true, DatabaseMigrations.MIGRATION_25_26)

    db.query("SELECT id, placeId, priority, wishedAt, fulfilledAt, source, stopId FROM wishlist_fulfillments ORDER BY id").use {
      assertTrue(it.moveToFirst())
      assertEquals("id もそのまま", 7L, it.getLong(0))
      assertEquals(1L, it.getLong(1))
      assertEquals(2, it.getInt(2))
      assertEquals(100L, it.getLong(3))
      assertEquals(200L, it.getLong(4))
      assertEquals("今ある行は立ち寄りで終わったもの", "STOP", it.getString(5))
      assertEquals("到着が行った日時と同じ立ち寄り", 22L, it.getLong(6))
      assertTrue(it.moveToNext())
      assertEquals(8L, it.getLong(0))
      assertEquals("入れた後の最初の立ち寄り", 23L, it.getLong(6))
      assertTrue(it.moveToNext())
      assertEquals("場所 6 は次の回だけ残る", 14L, it.getLong(0))
      assertEquals(24L, it.getLong(6))
      assertFalse("終わらせた立ち寄りが無い行は消える", it.moveToNext())
    }
    db.query("SELECT placeId, priority, createdAt FROM wishlist ORDER BY placeId").use {
      assertTrue(it.moveToFirst())
      assertEquals("場所 3 は行きたいに戻る", 3L, it.getLong(0))
      assertEquals("優先度は履歴から", 2, it.getInt(1))
      assertEquals("入れた日時は履歴から", 100L, it.getLong(2))
      assertTrue(it.moveToNext())
      assertEquals(4L, it.getLong(0))
      assertEquals("最後の回を戻す", 1, it.getInt(1))
      assertEquals(300L, it.getLong(2))
      assertTrue(it.moveToNext())
      assertEquals(5L, it.getLong(0))
      assertEquals("いまの行きたいはそのまま", 0, it.getInt(1))
      assertEquals(900L, it.getLong(2))
      assertFalse("後の回がある場所 6 は戻さない", it.moveToNext())
    }
    // 記録なしで、行った日が分からない回を残せる（→ adr/0064）。
    db.execSQL("INSERT INTO wishlist_fulfillments (placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (1, 1, 300, NULL, 'UNRECORDED', NULL)")
    db.execSQL("PRAGMA foreign_keys = ON")
    // 立ち寄りを消すと、指していた行の stopId は NULL になる（行は残り、アプリが戻す → adr/0065）。
    db.execSQL("DELETE FROM stops WHERE id = 22")
    db.query("SELECT stopId FROM wishlist_fulfillments WHERE id = 7").use {
      assertTrue(it.moveToFirst())
      assertTrue(it.isNull(0))
    }
    // 場所を消すと履歴も消える（CASCADE は作り直しても残る）。
    db.execSQL("DELETE FROM stops WHERE placeId = 1")
    db.execSQL("DELETE FROM places WHERE id = 1")
    db.query("SELECT COUNT(*) FROM wishlist_fulfillments WHERE placeId = 1").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
    }
    db.close()
  }

  @Test
  fun migrate24To25_addsCompletionPromptOff_dropsStatusSetManually_keepingPlans() {
    helper.createDatabase(TEST_DB, 24).apply {
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt, status, statusSetManually, statusChangedAt) VALUES (1, '鎌倉', NULL, NULL, 1, 0, 0, 'TRAVELING', 0, 0)")
      // 自動で付いた完了（statusSetManually = 0）は、そのまま完了として残る。
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt, status, statusSetManually, statusChangedAt) VALUES (2, '箱根', NULL, NULL, 1, 0, 0, 'DONE', 0, 7000)")
      close()
    }

    // 足した列・消した列の DDL（既定値を含む）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 25, true, DatabaseMigrations.MIGRATION_24_25)

    db.query("SELECT title, status, completionPromptOff FROM plans WHERE id = 1").use {
      assertTrue(it.moveToFirst())
      assertEquals("鎌倉", it.getString(0))
      assertEquals("TRAVELING", it.getString(1))
      assertEquals("今ある計画は聞く", 0, it.getInt(2))
    }
    db.query("SELECT status, statusChangedAt FROM plans WHERE id = 2").use {
      assertTrue(it.moveToFirst())
      assertEquals("自動で付いた完了は完了のまま", "DONE", it.getString(0))
      assertEquals(7000L, it.getLong(1))
    }
    db.query("SELECT * FROM plans LIMIT 0").use {
      assertEquals("手で付けたかの列は消える", -1, it.getColumnIndex("statusSetManually"))
    }
    db.close()
  }

  @Test
  fun migrate23To24_addsPlanStatusAndHistory_keepingPlans() {
    helper.createDatabase(TEST_DB, 23).apply {
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt) VALUES (1, '鎌倉', NULL, NULL, 1, 0, 5000)")
      execSQL("INSERT INTO plan_items (id, planId, dayIndex, position, placeId, title, note, plannedTime, stayMinutes) VALUES (1, 1, 1, 0, NULL, '昼食', NULL, NULL, NULL)")
      close()
    }

    // 足した列・表の DDL（既定値・外部キー・索引を含む）が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 24, true, DatabaseMigrations.MIGRATION_23_24)

    db.query("SELECT status, statusSetManually, statusChangedAt, (SELECT COUNT(*) FROM plan_items) FROM plans WHERE id = 1").use {
      assertTrue(it.moveToFirst())
      assertEquals("今ある計画は準備中", "PLANNING", it.getString(0))
      assertEquals(0, it.getInt(1))
      assertEquals("状態の時刻は計画を直した時刻", 5000L, it.getLong(2))
      assertEquals("行は残る", 1, it.getInt(3))
    }
    db.query("SELECT (SELECT COUNT(*) FROM plan_versions), (SELECT COUNT(*) FROM plan_status_changes)").use {
      assertTrue(it.moveToFirst())
      assertEquals("今ある計画の版は作らない", 0, it.getInt(0))
      assertEquals(0, it.getInt(1))
    }
    db.execSQL("PRAGMA foreign_keys = ON")
    db.execSQL("INSERT INTO plan_versions (id, planId, createdAt, reason, json) VALUES (1, 1, 0, NULL, '{}')")
    db.execSQL("INSERT INTO plan_status_changes (id, planId, changedAt, status, reason, versionId) VALUES (1, 1, 0, 'TRAVELING', 'DATES_CHANGED', 1)")
    // 版を消すと、状態の変化のひも付けだけ外れる（SET NULL）。
    db.execSQL("DELETE FROM plan_versions WHERE id = 1")
    db.query("SELECT versionId FROM plan_status_changes WHERE id = 1").use {
      assertTrue(it.moveToFirst())
      assertTrue(it.isNull(0))
    }
    // 計画を消すと、版と状態の変化も消える（CASCADE）。
    db.execSQL("INSERT INTO plan_versions (id, planId, createdAt, reason, json) VALUES (2, 1, 0, 'PLACE_DELETED', '{}')")
    db.execSQL("DELETE FROM plans WHERE id = 1")
    db.query("SELECT (SELECT COUNT(*) FROM plan_versions), (SELECT COUNT(*) FROM plan_status_changes)").use {
      assertTrue(it.moveToFirst())
      assertEquals(0, it.getInt(0))
      assertEquals(0, it.getInt(1))
    }
    db.close()
  }

  @Test
  fun migrate31To32_turnsIdsIntoUuids_keepingReferencesAndJson() {
    helper.createDatabase(TEST_DB, 31).apply {
      execSQL("INSERT INTO google_place_categories (id, code, displayName) VALUES (3, 'cafe', 'カフェ')")
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (1, '店', 35.0, 135.0, NULL, 'USER', 0, 0)")
      execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES (2, NULL, 35.1, 135.1, NULL, 'DETECTED', 0, 0)")
      execSQL("INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId) VALUES (1, 'gp-1', '店', NULL, 3)")
      execSQL("INSERT INTO place_resolutions (placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate) VALUES (2, 0, NULL, 0)")
      execSQL("INSERT INTO gps_tracks (id, startTime, endTime, isActive, isFavorite, createdAt, updatedAt) VALUES (10, 0, NULL, 1, 0, 0, 0)")
      execSQL("INSERT INTO gps_points (id, trackId, latitude, longitude, accuracy, elapsedRealtimeNanos, isMock, timestamp, createdAt) VALUES (500, 10, 35.0, 135.0, 5.0, 0, 0, 0, 0)")
      execSQL("INSERT INTO smoothed_points (id, trackId, seq, latitude, longitude, timestamp, sourcePointId, createdAt) VALUES (600, 10, 0, 35.0, 135.0, 0, 500, 0)")
      execSQL("INSERT INTO stops (id, placeId, trackId, arrivalTime, departureTime, note, createdAt) VALUES (21, 1, 10, 0, 10, NULL, 0)")
      execSQL("INSERT INTO wishlist (id, placeId, priority, createdAt, updatedAt) VALUES (31, 2, 1, 0, 0)")
      execSQL("INSERT INTO visited_places (id, placeId, markedAt) VALUES (41, 1, 0)")
      execSQL("INSERT INTO wishlist_fulfillments (id, placeId, priority, wishedAt, fulfilledAt, source, stopId) VALUES (51, 1, 1, 0, 10, 'STOP', 21)")
      execSQL("INSERT INTO plans (id, title, note, startDate, dayCount, createdAt, updatedAt) VALUES (60, '鎌倉', NULL, NULL, 1, 0, 0)")
      execSQL("INSERT INTO plan_items (id, planId, dayIndex, position, placeId, title) VALUES (61, 60, 1, 0, 1, NULL)")
      execSQL("INSERT INTO plan_items (id, planId, dayIndex, position, placeId, title) VALUES (62, 60, 1, 1, NULL, '昼食')")
      execSQL(
        "INSERT INTO plan_drafts (id, planId, json, updatedAt) VALUES " +
          "(70, 60, '{\"v\":1,\"title\":\"鎌倉\",\"dayCount\":1,\"items\":[{\"day\":1,\"placeId\":2},{\"day\":1,\"title\":\"昼食\"}],\"unlink\":[10],\"link\":[11]}', 0)",
      )
      execSQL("INSERT INTO plan_tracks (trackId, planId, source) VALUES (10, 60, 'START')")
      execSQL("INSERT INTO plan_versions (id, planId, createdAt, reason, json) VALUES (80, 60, 0, NULL, '{\"v\":1,\"title\":\"鎌倉\",\"dayCount\":1,\"items\":[{\"day\":1,\"placeId\":1}]}')")
      execSQL("INSERT INTO plan_status_changes (id, planId, changedAt, status, reason, versionId) VALUES (90, 60, 0, 'TRAVELING', 'MANUAL', 80)")
      execSQL(
        "INSERT INTO recordings (trackId, detectionBoundary, detectedPlaceId, detectedVisible, manualPlaceId, manualArrival, manualCreatedPlace, manualDismissed) " +
          "VALUES (10, NULL, 1, 0, 2, 40, 1, 0)",
      )
      execSQL("INSERT INTO outbox_events (id, type, placeId, createdAt) VALUES (7, 'RESOLVE_PLACE_NAME', 2, 0)")
      close()
    }

    // 表・索引・外部キーの DDL が Room の生成物とずれていればここで失敗する（外部キーが _new の表を指したままでも落ちる）。
    val db = helper.runMigrationsAndValidate(TEST_DB, 32, true, DatabaseMigrations.MIGRATION_31_32)

    fun rows(sql: String): List<List<String?>> {
      val out = mutableListOf<List<String?>>()
      db.query(sql).use { c ->
        while (c.moveToNext()) out += (0 until c.columnCount).map { c.getString(it) }
      }
      return out
    }
    assertEquals("場所", listOf(listOf(u(1)), listOf(u(2))), rows("SELECT id FROM places ORDER BY name IS NULL"))
    assertEquals(listOf(listOf(u(3), "cafe")), rows("SELECT id, code FROM google_place_categories"))
    assertEquals(listOf(listOf(u(1), "gp-1", u(3))), rows("SELECT placeId, googlePlaceId, categoryId FROM google_places"))
    assertEquals(listOf(listOf(u(2))), rows("SELECT placeId FROM place_resolutions"))
    assertEquals(listOf(listOf(u(10))), rows("SELECT id FROM gps_tracks"))
    assertEquals("点の id は数のまま", listOf(listOf("500", u(10))), rows("SELECT id, trackId FROM gps_points"))
    assertEquals(listOf(listOf("600", u(10), "500")), rows("SELECT id, trackId, sourcePointId FROM smoothed_points"))
    assertEquals(listOf(listOf(u(21), u(1), u(10))), rows("SELECT id, placeId, trackId FROM stops"))
    assertEquals(listOf(listOf(u(31), u(2))), rows("SELECT id, placeId FROM wishlist"))
    assertEquals(listOf(listOf(u(41), u(1))), rows("SELECT id, placeId FROM visited_places"))
    assertEquals(listOf(listOf(u(51), u(1), u(21))), rows("SELECT id, placeId, stopId FROM wishlist_fulfillments"))
    assertEquals(listOf(listOf(u(60), "鎌倉")), rows("SELECT id, title FROM plans"))
    assertEquals("予定の行の場所は NULL のまま", listOf(listOf(u(61), u(60), u(1)), listOf(u(62), u(60), null)), rows("SELECT id, planId, placeId FROM plan_items ORDER BY position"))
    assertEquals(listOf(listOf(u(10), u(60))), rows("SELECT trackId, planId FROM plan_tracks"))
    assertEquals(listOf(listOf(u(90), u(60), u(80))), rows("SELECT id, planId, versionId FROM plan_status_changes"))
    assertEquals(listOf(listOf(u(10), u(1), u(2))), rows("SELECT trackId, detectedPlaceId, manualPlaceId FROM recordings"))
    assertEquals("アウトボックスの id は数のまま", listOf(listOf("7", u(2))), rows("SELECT id, placeId FROM outbox_events"))

    // 下書き・版の JSON の中の id も同じ式で写る（それ以外はそのまま）。
    val (draftId, draftPlan, draftJson) = rows("SELECT id, planId, json FROM plan_drafts").single()
    assertEquals(u(70), draftId)
    assertEquals(u(60), draftPlan)
    val draft = JSONObject(draftJson!!)
    assertEquals(u(2), draft.getJSONArray("items").getJSONObject(0).getString("placeId"))
    assertFalse(draft.getJSONArray("items").getJSONObject(1).has("placeId"))
    assertEquals("昼食", draft.getJSONArray("items").getJSONObject(1).getString("title"))
    assertEquals(u(10), draft.getJSONArray("unlink").getString(0))
    assertEquals(u(11), draft.getJSONArray("link").getString(0))
    val (versionId, versionPlan, versionJson) = rows("SELECT id, planId, json FROM plan_versions").single()
    assertEquals(u(80), versionId)
    assertEquals(u(60), versionPlan)
    assertEquals(u(1), JSONObject(versionJson!!).getJSONArray("items").getJSONObject(0).getString("placeId"))

    assertEquals("外部キーの違反が無い", emptyList<List<String?>>(), rows("PRAGMA foreign_key_check"))
    // 名前を戻した表の外部キーが効く（計画を消すと行・版・状態の変化も消える）。
    db.execSQL("PRAGMA foreign_keys = ON")
    db.execSQL("DELETE FROM plan_drafts")
    db.execSQL("DELETE FROM plans WHERE id = '${u(60)}'")
    assertEquals(listOf(listOf("0", "0", "0")), rows("SELECT (SELECT COUNT(*) FROM plan_items), (SELECT COUNT(*) FROM plan_versions), (SELECT COUNT(*) FROM plan_status_changes)"))
    db.close()
  }

  @Test
  fun migrate32To33_movesUnconfirmedFacilitiesToMapPois_andResolvesThemAgain() {
    helper.createDatabase(TEST_DB, 32).apply {
      (1..6).forEach { execSQL("INSERT INTO places (id, name, latitude, longitude, note, source, createdAt, updatedAt) VALUES ('${u(it)}', NULL, 35.0, 139.0, NULL, 'USER', 0, 0)") }
      execSQL("INSERT INTO google_place_categories (id, code, displayName) VALUES ('${u(9)}', 'cafe', 'カフェ')")
      fun google(place: Int, id: String, address: String?, category: String?, lat: String) = execSQL(
        "INSERT INTO google_places (placeId, googlePlaceId, name, address, categoryId, latitude, longitude) VALUES " +
          "('${u(place)}', '$id', '施設$place', ${address?.let { "'$it'" }}, ${category?.let { "'$it'" }}, $lat, $lat)",
      )
      // 詳細がある（API で確かめた）: 住所・業種・座標のどれか 1 つでもあれば残す。
      google(1, "gp-1", "住所", null, "NULL")
      google(2, "gp-2", null, u(9), "NULL")
      google(3, "gp-3", null, null, "35.0")
      // 詳細がどれも無い（アイコンの ID か API の ID か見分けられない）。
      google(4, "unknown-4", null, null, "NULL")
      google(5, "unknown-5", null, null, "NULL")
      google(6, "unknown-6", null, null, "NULL")
      (1..4).forEach { execSQL("INSERT INTO place_resolutions (placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate) VALUES ('${u(it)}', 1, NULL, 0)") }
      execSQL("INSERT INTO place_resolutions (placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate) VALUES ('${u(5)}', 1, 'gp-1', 1)")
      execSQL("INSERT INTO place_resolutions (placeId, resolvedAt, sameFacilityGooglePlaceId, keptSeparate) VALUES ('${u(6)}', 1, 'gp-1', 0)")
      close()
    }

    // 表・索引・外部キーの DDL が Room の生成物とずれていればここで失敗する。
    val db = helper.runMigrationsAndValidate(TEST_DB, 33, true, DatabaseMigrations.MIGRATION_32_33)

    fun rows(sql: String): List<List<String?>> {
      val out = mutableListOf<List<String?>>()
      db.query(sql).use { c ->
        while (c.moveToNext()) out += (0 until c.columnCount).map { c.getString(it) }
      }
      return out
    }
    assertEquals("確かめた施設だけが残る", listOf(listOf(u(1), "gp-1"), listOf(u(2), "gp-2"), listOf(u(3), "gp-3")), rows("SELECT placeId, googlePlaceId FROM google_places ORDER BY placeId"))
    assertEquals(
      "名前ごと移る",
      listOf(listOf("unknown-4", u(4), "施設4"), listOf("unknown-5", u(5), "施設5"), listOf("unknown-6", u(6), "施設6")),
      rows("SELECT mapPoiId, placeId, name FROM google_map_pois ORDER BY mapPoiId"),
    )
    assertEquals(
      "移した場所は確かめ直す。別のまま残すと決めた場所・確認待ちの場所の記録は消さない",
      listOf(listOf(u(1)), listOf(u(2)), listOf(u(3)), listOf(u(5)), listOf(u(6))),
      rows("SELECT placeId FROM place_resolutions ORDER BY placeId"),
    )
    assertEquals("外部キーの違反が無い", emptyList<List<String?>>(), rows("PRAGMA foreign_key_check"))
    db.close()
  }

  /** 版 31 の id [n] が写る先（→ adr/0077）。 */
  private fun u(n: Long): String = "00000000-0000-7000-8000-%012x".format(n)

  private fun u(n: Int): String = u(n.toLong())

  @Test
  fun migrate33To34_addsStopWeathers() {
    helper.createDatabase(TEST_DB, 33).close()

    // 表と外部キーの DDL が Room の生成物とずれていればここで失敗する。
    helper.runMigrationsAndValidate(TEST_DB, 34, true, DatabaseMigrations.MIGRATION_33_34)
  }

  @Test
  fun migrate34To35_addsTrackPhotos() {
    helper.createDatabase(TEST_DB, 34).close()

    // 表・索引・外部キーの DDL が Room の生成物とずれていればここで失敗する。
    helper.runMigrationsAndValidate(TEST_DB, 35, true, DatabaseMigrations.MIGRATION_34_35)
  }

  @Test
  fun migrate35To36_keepsPhotosWithoutOriginal() {
    helper.createDatabase(TEST_DB, 35).use { db ->
      db.execSQL(
        "INSERT INTO gps_tracks (id, startTime, isActive, isFavorite, createdAt, updatedAt) VALUES ('t', 0, 0, 0, 0, 0)",
      )
      db.execSQL("INSERT INTO track_photos (id, trackId, stopId, takenAt, contentHash) VALUES ('p', 't', NULL, 1, 'h')")
    }

    helper.runMigrationsAndValidate(TEST_DB, 36, true, DatabaseMigrations.MIGRATION_35_36).use { db ->
      db.query("SELECT contentHash, originalState, originalKey FROM track_photos").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals("h", cursor.getString(0))
        assertEquals("NONE", cursor.getString(1))
        assertTrue(cursor.isNull(2))
      }
    }
  }

  @Test
  fun migrate36To37_movesOriginalsAndKeepsOutbox() {
    helper.createDatabase(TEST_DB, 36).use { db ->
      db.execSQL(
        "INSERT INTO gps_tracks (id, startTime, isActive, isFavorite, createdAt, updatedAt) VALUES ('t', 0, 0, 0, 0, 0)",
      )
      db.execSQL(
        "INSERT INTO gps_tracks (id, startTime, isActive, isFavorite, createdAt, updatedAt) VALUES ('u', 0, 0, 0, 0, 0)",
      )
      val photo = "INSERT INTO track_photos (id, trackId, takenAt, contentHash, originalState, originalKey) VALUES "
      db.execSQL("$photo ('a', 't', 1, 'sent', 'SENT', 'k.jpg')")
      db.execSQL("$photo ('b', 'u', 2, 'sent', 'PENDING', NULL)")
      db.execSQL("$photo ('c', 't', 3, 'pending', 'PENDING', NULL)")
      db.execSQL("$photo ('d', 't', 4, 'none', 'NONE', NULL)")
    }

    helper.runMigrationsAndValidate(TEST_DB, 37, true, DatabaseMigrations.MIGRATION_36_37).use { db ->
      db.query("SELECT contentHash, takenAt, `key`, state FROM originals ORDER BY contentHash").use { cursor ->
        val rows = buildList {
          while (cursor.moveToNext()) add(listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)))
        }
        assertEquals(listOf(listOf("pending", "3", null, "PENDING"), listOf("sent", "1", "k.jpg", "SENT")), rows)
      }
      db.query("SELECT COUNT(*) FROM track_photos").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(4, cursor.getInt(0))
      }
    }
  }

  @Test
  fun migrate37To38_keepsPhotosAndAllowsUnknownTime() {
    helper.createDatabase(TEST_DB, 37).use { db ->
      db.execSQL("INSERT INTO gps_tracks (id, startTime, isActive, isFavorite, createdAt, updatedAt) VALUES ('t', 0, 0, 0, 0, 0)")
      db.execSQL("INSERT INTO track_photos (id, trackId, stopId, takenAt, contentHash) VALUES ('a', 't', 's', 1, 'h')")
      db.execSQL("INSERT INTO originals (contentHash, takenAt, `key`, state) VALUES ('h', 1, 'k.jpg', 'SENT')")
    }

    helper.runMigrationsAndValidate(TEST_DB, 38, true, DatabaseMigrations.MIGRATION_37_38).use { db ->
      db.query("SELECT stopId, takenAt, contentHash, area, position FROM track_photos").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(listOf("s", "1", "h", null, "0"), (0..4).map { cursor.getString(it) })
      }
      db.query("SELECT takenAt, `key`, state FROM originals").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(listOf("1", "k.jpg", "SENT"), (0..2).map { cursor.getString(it) })
      }
      db.execSQL("INSERT INTO track_photos (id, trackId, contentHash, position) VALUES ('b', 't', 'i', 0)")
      db.execSQL("INSERT INTO originals (contentHash, state) VALUES ('i', 'PENDING')")
    }
  }

  @Test
  fun migrate38To39_keepsPhotosWithoutLocation() {
    helper.createDatabase(TEST_DB, 38).use { db ->
      db.execSQL("INSERT INTO gps_tracks (id, startTime, isActive, isFavorite, createdAt, updatedAt) VALUES ('t', 0, 0, 0, 0, 0)")
      db.execSQL("INSERT INTO track_photos (id, trackId, contentHash, position) VALUES ('a', 't', 'h', 0)")
    }

    helper.runMigrationsAndValidate(TEST_DB, 39, true, DatabaseMigrations.MIGRATION_38_39).use { db ->
      db.query("SELECT contentHash, latitude, longitude FROM track_photos").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(listOf("h", null, null), (0..2).map { cursor.getString(it) })
      }
    }
  }

  companion object {
    private const val TEST_DB = "migration-test"
  }
}
