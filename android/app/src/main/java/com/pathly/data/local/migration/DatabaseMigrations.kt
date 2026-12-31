package com.pathly.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pathly.domain.place.JAPANESE_PREFECTURES
import com.pathly.util.Logger

/**
 * Roomデータベースのマイグレーション定義
 * 将来のスキーマ変更に対応するためのマイグレーション機能
 */
object DatabaseMigrations {

  private val logger = Logger("DatabaseMigrations")

  /**
   * 版ごとの移行を、開始・完了・失敗のログで包んで [Migration] にする。
   * 失敗したときはログを出して例外をそのまま投げ直す（Room に失敗を知らせる）。
   */
  private fun loggedMigration(from: Int, to: Int, body: (SupportSQLiteDatabase) -> Unit): Migration = object : Migration(from, to) {
    override fun migrate(db: SupportSQLiteDatabase) {
      try {
        logger.i("Starting migration from version $from to $to")
        body(db)
        logger.i("Migration from version $from to $to completed successfully")
      } catch (e: Exception) {
        logger.e("Migration from version $from to $to failed", e)
        throw e
      }
    }
  }

  /**
   * バージョン1から2へのマイグレーション。
   * 立ち寄り場所の永続化のため places / stops テーブルを追加する
   * （docs/designs/places-and-stops.md）。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_1_2 = loggedMigration(1, 2) { db ->
    // places（場所そのもの・経路と独立）
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `places` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`name` TEXT, " +
        "`latitude` REAL NOT NULL, " +
        "`longitude` REAL NOT NULL, " +
        "`address` TEXT, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL)",
    )

    // stops（立ち寄り＝places と gps_tracks の関連）
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `stops` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`trackId` INTEGER NOT NULL, " +
        "`arrivalTime` INTEGER NOT NULL, " +
        "`departureTime` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_placeId` ON `stops` (`placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_trackId` ON `stops` (`trackId`)")
  }

  /**
   * バージョン2から3へのマイグレーション。
   * 補正後（スムージング済み）の点列を保存する smoothed_points テーブルを追加する
   * （docs/designs/gps-smoothing.md）。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_2_3 = loggedMigration(2, 3) { db ->
    // smoothed_points（補正後の点列・gps_tracks に従属）
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `smoothed_points` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`trackId` INTEGER NOT NULL, " +
        "`seq` INTEGER NOT NULL, " +
        "`latitude` REAL NOT NULL, " +
        "`longitude` REAL NOT NULL, " +
        "`timestamp` INTEGER NOT NULL, " +
        "`sourcePointId` INTEGER, " +
        "`createdAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_smoothed_points_trackId` ON `smoothed_points` (`trackId`)",
    )
  }

  /**
   * バージョン3から4へのマイグレーション。
   * Google Places の解決ログ place_resolutions テーブルを追加する
   * （docs/designs/places-and-stops.md）。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_3_4 = loggedMigration(3, 4) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `place_resolutions` (" +
        "`placeId` INTEGER NOT NULL, " +
        "`resolvedAt` INTEGER NOT NULL, " +
        "`googlePlaceId` TEXT, " +
        "PRIMARY KEY(`placeId`), " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
  }

  /**
   * バージョン4から5へのマイグレーション。
   * 行きたい場所（計画）を保存する wishlist テーブルを追加する
   * （docs/designs/wishlist.md）。1 place につき最大1件（placeId は UNIQUE）。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_4_5 = loggedMigration(4, 5) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `wishlist` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, " +
        "`memo` TEXT, " +
        "`visitedAt` INTEGER, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS `index_wishlist_placeId` ON `wishlist` (`placeId`)",
    )
  }

  /**
   * バージョン5から6へのマイグレーション。
   * 立ち寄り（訪問）ごとのメモを保存する stops.note 列を追加する
   * （docs/designs/places-and-stops.md）。メモは stop 単位で、場所名（place 単位）とは別。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_5_6 = loggedMigration(5, 6) { db ->
    db.execSQL("ALTER TABLE `stops` ADD COLUMN `note` TEXT")
  }

  /**
   * バージョン6から7へのマイグレーション。場所データを Google 由来とユーザー入力に分離する
   * （docs/designs/place-info-enrichment.md / adr/0001）。
   *
   * - places に note を追加（wishlist.memo を移送）
   * - google_places を新設（解決済みの googlePlaceId と places.address を移送）
   * - 不要列を削除: places.address / wishlist.memo / place_resolutions.googlePlaceId
   *
   * minSdk 34（SQLite 3.35+）の `ALTER TABLE ... DROP COLUMN` を使い、列を落とす前に中身を移送する。
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_6_7 = loggedMigration(6, 7) { db ->
    // 1. places に note を追加し、wishlist.memo を移送する（落とす前に読む）。
    db.execSQL("ALTER TABLE `places` ADD COLUMN `note` TEXT")
    db.execSQL(
      "UPDATE `places` SET `note` = " +
        "(SELECT w.`memo` FROM `wishlist` w WHERE w.`placeId` = `places`.`id`) " +
        "WHERE EXISTS " +
        "(SELECT 1 FROM `wishlist` w WHERE w.`placeId` = `places`.`id` AND w.`memo` IS NOT NULL)",
    )

    // 2. google_places を作り、解決済み（googlePlaceId 非 null）＋places.address を移送する。
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `google_places` (" +
        "`placeId` INTEGER NOT NULL, " +
        "`googlePlaceId` TEXT NOT NULL, " +
        "`name` TEXT, " +
        "`address` TEXT, " +
        "`category` TEXT, " +
        "PRIMARY KEY(`placeId`), " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "INSERT INTO `google_places` (`placeId`, `googlePlaceId`, `name`, `address`, `category`) " +
        "SELECT r.`placeId`, r.`googlePlaceId`, NULL, p.`address`, NULL " +
        "FROM `place_resolutions` r JOIN `places` p ON p.`id` = r.`placeId` " +
        "WHERE r.`googlePlaceId` IS NOT NULL",
    )

    // 3. 移送し終えた不要列を落とす。
    db.execSQL("ALTER TABLE `places` DROP COLUMN `address`")
    db.execSQL("ALTER TABLE `wishlist` DROP COLUMN `memo`")
    db.execSQL("ALTER TABLE `place_resolutions` DROP COLUMN `googlePlaceId`")
  }

  /**
   * バージョン7から8へのマイグレーション。経路（お出掛け）に名前とお気に入りを持たせる
   * （docs/designs/track-list.md / adr/0003）。
   *
   * - gps_tracks.name を追加（null=未命名。一覧の見出しは名前が無ければ日付）
   * - gps_tracks.isFavorite を追加（0=非お気に入り）
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_7_8 = loggedMigration(7, 8) { db ->
    db.execSQL("ALTER TABLE `gps_tracks` ADD COLUMN `name` TEXT")
    db.execSQL("ALTER TABLE `gps_tracks` ADD COLUMN `isFavorite` INTEGER NOT NULL DEFAULT 0")
  }

  /**
   * バージョン8から9へのマイグレーション。GPS 点に Location 由来の付随情報を保存する列を追加する
   * （docs/designs/gps-capture.md / adr/0004）。記録時にしか取れない情報を取り逃さないため。
   *
   * すべて追加列（既存行は NULL / 0）。DDL は Room がエンティティから生成するものと一致させること。
   */
  val MIGRATION_8_9 = loggedMigration(8, 9) { db ->
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `provider` TEXT")
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `verticalAccuracyMeters` REAL")
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `speedAccuracyMetersPerSecond` REAL")
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `bearingAccuracyDegrees` REAL")
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `mslAltitudeMeters` REAL")
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `mslAltitudeAccuracyMeters` REAL")
    db.execSQL(
      "ALTER TABLE `gps_points` ADD COLUMN `elapsedRealtimeNanos` INTEGER NOT NULL DEFAULT 0",
    )
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `isMock` INTEGER NOT NULL DEFAULT 0")
    // extras（Bundle）を JSON 文字列化して保存する列（バイナリではなくテキスト）。
    db.execSQL("ALTER TABLE `gps_points` ADD COLUMN `extrasJson` TEXT")
  }

  /**
   * バージョン9から10へのマイグレーション。場所（places）に由来（source）列を追加する
   * （docs/designs/places-and-stops.md / adr/0005）。自動回収の対象判定に使う。
   *
   * 既存行は安全側の 'USER'（自動では消さない）でバックフィルする。以後、自動検出が作る場所は
   * 'DETECTED'、ユーザーが作る場所は 'USER' を明示的に入れる。DDL は Room の生成物と一致させること。
   */
  val MIGRATION_9_10 = loggedMigration(9, 10) { db ->
    db.execSQL("ALTER TABLE `places` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'USER'")
  }

  /**
   * v10 → v11: gps_tracks に総移動距離（メートル）を持たせる。
   *
   * 一覧の距離表示・距離順の並べ替えのために、毎回全経路の全GPS点を読み込んで
   * 平滑化し直していたのをやめ、確定時に計算した値を持つ。既存の経路は NULL
   * （未計算）で入り、初回起動時のバックフィルで埋める。
   */
  val MIGRATION_10_11 = loggedMigration(10, 11) { db ->
    db.execSQL("ALTER TABLE `gps_tracks` ADD COLUMN `totalDistanceMeters` REAL")
  }

  /**
   * v11 → v12: places の座標に索引を張る。
   *
   * 同一場所の判定（30m）と近接確認（50m）が全表走査になっていた。記録中は位置バッチごと、
   * 滞在中は毎回引かれるため、場所が増えるほど重くなる。索引名は Room が生成する規約
   * （index_<テーブル>_<列>...）に合わせること。ずれるとスキーマ検証で落ちる。
   */
  val MIGRATION_11_12 = loggedMigration(11, 12) { db ->
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_places_latitude_longitude` ON `places` (`latitude`, `longitude`)")
  }

  /**
   * v12 → v13: Google のカテゴリ（業種）をマスタに正規化する。
   *
   * これまでは表示名（「カフェ」）を `google_places.category` に直接持っていた。同じ業種の場所の数だけ
   * 同じ文字列が重複するうえ、表示名はロケール依存なので、これを手掛かりに地図のアイコンを出し分けると
   * 言語設定で壊れる。**機械可読な primaryType（`cafe`）** を正とする `google_place_categories` を
   * 新設し、`google_places` はその id を参照する形にする。
   *
   * 既存行の `category` は表示名しか無く、対応する code を後から復元できない（「カフェ」から `cafe` を
   * 引き当てるのは推測になる）。そのため列ごと落とし、**業種は Google から引き直して埋めた**
   * （一度きりのバックフィルを流したうえで、その処理は削除済み。以後この経路で埋まる場所は無い）。
   *
   * 外部キーを増やすので `google_places` は作り直す。DDL は Room がエンティティから生成するものと
   * 一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_12_13 = loggedMigration(12, 13) { db ->
    // 1. 業種のマスタ。id はサロゲートで、業種の同一性は code の UNIQUE 索引が担保する。
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `google_place_categories` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`code` TEXT NOT NULL, " +
        "`displayName` TEXT)",
    )
    db.execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS `index_google_place_categories_code` " +
        "ON `google_place_categories` (`code`)",
    )

    // 2. google_places を作り直す（category を落とし、categoryId の外部キーを足す）。
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `google_places_new` (" +
        "`placeId` INTEGER NOT NULL, " +
        "`googlePlaceId` TEXT NOT NULL, " +
        "`name` TEXT, " +
        "`address` TEXT, " +
        "`categoryId` INTEGER, " +
        "PRIMARY KEY(`placeId`), " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`categoryId`) REFERENCES `google_place_categories`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE NO ACTION )",
    )
    // 業種は引き直すので categoryId は NULL で入れる（旧 category は捨てる）。
    db.execSQL(
      "INSERT INTO `google_places_new` (`placeId`, `googlePlaceId`, `name`, `address`, `categoryId`) " +
        "SELECT `placeId`, `googlePlaceId`, `name`, `address`, NULL FROM `google_places`",
    )
    db.execSQL("DROP TABLE `google_places`")
    db.execSQL("ALTER TABLE `google_places_new` RENAME TO `google_places`")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_google_places_categoryId` ON `google_places` (`categoryId`)")
  }

  /**
   * バージョン13から14へのマイグレーション。
   * 手動の「訪問済み」を wishlist から visited_places に切り出す（adr/0020）。
   *
   * 訪問済みは行きたいとは別の軸なのに、wishlist の行に `visitedAt` として乗っていたため、
   * 行きたいに入れないと訪問済みにできず、行きたいを外すと訪問済みも消えていた。
   * 行の存在＝訪問済みにし、列名も `markedAt`（＝印を付けた日時。実際に訪れた日時ではない）に改める。
   *
   * 既存の印は移送する。wishlist からは列を落とすだけなので、優先度・登録日時はそのまま残る。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_13_14 = loggedMigration(13, 14) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `visited_places` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`markedAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS `index_visited_places_placeId` ON `visited_places` (`placeId`)",
    )
    // 既にある手動の印だけを移す（visitedAt が NULL の行は未訪問なので作らない）。
    db.execSQL(
      "INSERT INTO `visited_places` (`placeId`, `markedAt`) " +
        "SELECT `placeId`, `visitedAt` FROM `wishlist` WHERE `visitedAt` IS NOT NULL",
    )

    // wishlist から visitedAt を落とす（SQLite は列削除ができないので作り直す）。
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `wishlist_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "INSERT INTO `wishlist_new` (`id`, `placeId`, `priority`, `createdAt`, `updatedAt`) " +
        "SELECT `id`, `placeId`, `priority`, `createdAt`, `updatedAt` FROM `wishlist`",
    )
    db.execSQL("DROP TABLE `wishlist`")
    db.execSQL("ALTER TABLE `wishlist_new` RENAME TO `wishlist`")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_wishlist_placeId` ON `wishlist` (`placeId`)")
  }

  /**
   * バージョン14から15へのマイグレーション。
   * Google 由来の座標を `google_places` に分離する（adr/0023）。
   *
   * `places` の座標は同定に使うアンカーなのに、自動命名が施設の座標で上書きしていた。
   * 鍵が動くため、施設の代表点が重心から 30m 超離れると自分で作った place を見失い、
   * 確保のたびに新しい place ができていた（同じ場所の大量重複）。
   *
   * 既存行の埋め戻しは `places` の座標から行う。上書き済みの行はそこに Google の座標が
   * 入っており、**いま画面に出ている位置がそのまま表示座標になる**（見え方を変えない）。
   * 元の観測座標は復元できないが、以後アンカーは動かないので同定は安定する。
   *
   * DDL は Room がエンティティから生成するものと一致させること（起動時のスキーマ検証を通すため）。
   */
  val MIGRATION_14_15 = loggedMigration(14, 15) { db ->
    db.execSQL("ALTER TABLE `google_places` ADD COLUMN `latitude` REAL")
    db.execSQL("ALTER TABLE `google_places` ADD COLUMN `longitude` REAL")

    // 表示位置を変えないため、いまの places の座標を表示座標として引き継ぐ。
    db.execSQL(
      "UPDATE `google_places` SET " +
        "`latitude` = (SELECT `latitude` FROM `places` WHERE `places`.`id` = `google_places`.`placeId`), " +
        "`longitude` = (SELECT `longitude` FROM `places` WHERE `places`.`id` = `google_places`.`placeId`)",
    )

    mergeDuplicatePlaces(db)
  }

  /**
   * 既にできてしまった重複を、施設の同一性（`googlePlaceId`）で 1 件にまとめる（adr/0023）。
   *
   * 寄せてよいのは**まだ誰も触っていない検出由来**だけ（コード側の統合と同じ条件）。
   * 自分で名前・メモを入れた place、行きたい・訪問済みの印が付いた place、`USER` 由来は残す。
   * **触られた place が 2 つ以上ある施設は、どれが正か決められないので何もしない。**
   *
   * 生き残りは「触られた 1 件」があればそれ、無ければ最も古い（id が最小の）行。
   * 立ち寄りの参照を寄せ先へ移してから、余った行を消す。
   *
   * **子テーブルは CASCADE に頼らず明示的に消す。** `PRAGMA foreign_keys` はトランザクション内では
   * 黙って無視されるため、外部キーが効いていない状態でこの migration が走ると
   * `google_places` / `place_resolutions` が孤児として残る（実際に SQLite で再現した）。
   */
  private fun mergeDuplicatePlaces(db: SupportSQLiteDatabase) {
    // 施設ごとの place と「触られているか」を作業表に出す。
    db.execSQL(
      "CREATE TEMPORARY TABLE `place_identity` AS " +
        "SELECT p.`id` AS `placeId`, g.`googlePlaceId` AS `gid`, " +
        "CASE WHEN p.`source` <> 'DETECTED' OR p.`name` IS NOT NULL OR p.`note` IS NOT NULL " +
        "OR EXISTS (SELECT 1 FROM `wishlist` w WHERE w.`placeId` = p.`id`) " +
        "OR EXISTS (SELECT 1 FROM `visited_places` v WHERE v.`placeId` = p.`id`) " +
        "THEN 1 ELSE 0 END AS `touched` " +
        "FROM `places` p INNER JOIN `google_places` g ON g.`placeId` = p.`id`",
    )
    // 重複していて、かつ触られた place が高々1つの施設だけを対象にする。
    db.execSQL(
      "CREATE TEMPORARY TABLE `place_survivor` AS " +
        "SELECT i.`gid` AS `gid`, COALESCE(" +
        "(SELECT i2.`placeId` FROM `place_identity` i2 WHERE i2.`gid` = i.`gid` AND i2.`touched` = 1), " +
        "(SELECT MIN(i3.`placeId`) FROM `place_identity` i3 WHERE i3.`gid` = i.`gid`)" +
        ") AS `survivorId` " +
        "FROM `place_identity` i GROUP BY i.`gid` " +
        "HAVING COUNT(*) > 1 AND SUM(i.`touched`) <= 1",
    )

    val losers = "SELECT i.`placeId` FROM `place_identity` i " +
      "INNER JOIN `place_survivor` s ON s.`gid` = i.`gid` " +
      "WHERE i.`touched` = 0 AND i.`placeId` <> s.`survivorId`"

    // 参照を寄せ先へ移してから消す（順序を守る）。
    db.execSQL(
      "UPDATE `stops` SET `placeId` = (" +
        "SELECT s.`survivorId` FROM `place_survivor` s " +
        "INNER JOIN `place_identity` i ON i.`gid` = s.`gid` " +
        "WHERE i.`placeId` = `stops`.`placeId`) " +
        "WHERE `placeId` IN ($losers)",
    )
    db.execSQL("DELETE FROM `google_places` WHERE `placeId` IN ($losers)")
    db.execSQL("DELETE FROM `place_resolutions` WHERE `placeId` IN ($losers)")
    db.execSQL("DELETE FROM `places` WHERE `id` IN ($losers)")

    db.execSQL("DROP TABLE `place_identity`")
    db.execSQL("DROP TABLE `place_survivor`")
  }

  /**
   * 現在利用可能な全てのマイグレーション
   */
  val MIGRATION_15_16 = loggedMigration(15, 16) { db ->
    // 同じ施設の行が 2 つ以上あれば、**最も古い 1 件だけ**を残して他は消す。
    // v15 で「触られていない検出由来」は place ごと寄せたので、ここに残っているのは
    // 触られた place が 2 つ以上ある施設。place そのものは消さない（名前・メモ・行きたいを
    // 守る）。施設情報だけ落とし、以後は先にある場所が施設を持ち続ける（→ adr/0025）。
    db.execSQL(
      "DELETE FROM `google_places` WHERE `placeId` NOT IN (" +
        "SELECT MIN(`placeId`) FROM `google_places` GROUP BY `googlePlaceId`)",
    )
    // 解決記録は消さない。消すと自動命名がまた同じ施設を引いて、また断られるだけになる。

    db.execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS `index_google_places_googlePlaceId` " +
        "ON `google_places` (`googlePlaceId`)",
    )
  }

  val MIGRATION_16_17 = loggedMigration(16, 17) { db ->
    // 地図に映っている範囲に入る経路を探す（記録画面の「経路」）ため、記録の点に緯度・経度の索引を張る。
    // 表の中身は変えない。
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_gps_points_latitude_longitude` " +
        "ON `gps_points` (`latitude`, `longitude`)",
    )
  }

  val MIGRATION_17_18 = loggedMigration(17, 18) { db ->
    // 場所の地域（都道府県・市区町村）。場所の座標から Geocoder で引いて書き足す（→ adr/0029）。
    // 既存の場所は regionResolvedAt が null ＝まだ引いていない扱いで、裏のキャッチアップが埋める。
    db.execSQL("ALTER TABLE `places` ADD COLUMN `prefecture` TEXT")
    db.execSQL("ALTER TABLE `places` ADD COLUMN `city` TEXT")
    db.execSQL("ALTER TABLE `places` ADD COLUMN `regionResolvedAt` INTEGER")
  }

  val MIGRATION_18_19 = loggedMigration(18, 19) { db ->
    // 場所の地域に国を足す（海外は国 → 都市で絞る → adr/0029）。
    db.execSQL("ALTER TABLE `places` ADD COLUMN `countryCode` TEXT")
    // 日本の都道府県が入っている場所は日本。
    val placeholders = JAPANESE_PREFECTURES.joinToString(",") { "?" }
    db.execSQL(
      "UPDATE `places` SET `countryCode` = 'JP' WHERE `prefecture` IN ($placeholders)",
      JAPANESE_PREFECTURES.toTypedArray(),
    )
    // それ以外で引き済みの場所（海外の州が都道府県に入った・分からなかった）は、国を取るために引き直す。
    db.execSQL(
      "UPDATE `places` SET `prefecture` = NULL, `city` = NULL, `regionResolvedAt` = NULL " +
        "WHERE `regionResolvedAt` IS NOT NULL AND `countryCode` IS NULL",
    )
  }

  /**
   * 行きたいの履歴（行きたいに入れて実際に行った記録）を足す（→ adr/0036）。
   * 既存の行きたいはさかのぼって終わらせず、そのまま残す。
   */
  val MIGRATION_19_20 = loggedMigration(19, 20) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `wishlist_fulfillments` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, " +
        "`wishedAt` INTEGER NOT NULL, " +
        "`fulfilledAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_placeId` ON `wishlist_fulfillments` (`placeId`)",
    )
    // 入れた後にすでに行っていた行きたいは、ここで終わらせて履歴に 1 回として移す（→ adr/0036）。
    // 判定と移し方は WishlistFulfillmentDao.fulfillReachedWishes と同じ（fulfilledAt は入れた後の最初の到着）。
    // また行きたい場所は、旗を押して入れ直す。
    val reached = "EXISTS (SELECT 1 FROM `stops` s WHERE s.`placeId` = w.`placeId` " +
      "AND s.`arrivalTime` >= w.`createdAt`)"
    db.execSQL(
      "INSERT INTO `wishlist_fulfillments` (`placeId`, `priority`, `wishedAt`, `fulfilledAt`) " +
        "SELECT w.`placeId`, w.`priority`, w.`createdAt`, " +
        "(SELECT MIN(s.`arrivalTime`) FROM `stops` s WHERE s.`placeId` = w.`placeId` " +
        "AND s.`arrivalTime` >= w.`createdAt`) " +
        "FROM `wishlist` w WHERE $reached",
    )
    db.execSQL("DELETE FROM `wishlist` WHERE `id` IN (SELECT w.`id` FROM `wishlist` w WHERE $reached)")
  }

  /**
   * v20 → v21: 同じ施設と分かったときに、ユーザーに選んでもらうための記録を `place_resolutions` に足す（→ adr/0037）。
   *
   * - `sameFacilityGooglePlaceId`: 問い合わせで分かった施設を既に別の place が持っていたときの、その施設の ID。
   * - `keptSeparate`: 施設情報なしで別の場所として残すと決めた（二度と聞かず、「未取得」に数えない）。
   *
   * 既存の行はどちらも空（相手なし・未決定）。これまでに同じ施設で施設情報を付けなかった場所は、
   * どの施設とぶつかったかを持っていないので埋められない。「未取得」に数えられたままなので、
   * 経路詳細の「場所を取得」を押すと問い合わせ直し、そこで選択肢が出る。
   */
  val MIGRATION_20_21 = loggedMigration(20, 21) { db ->
    db.execSQL("ALTER TABLE `place_resolutions` ADD COLUMN `sameFacilityGooglePlaceId` TEXT")
    db.execSQL("ALTER TABLE `place_resolutions` ADD COLUMN `keptSeparate` INTEGER NOT NULL DEFAULT 0")
  }

  /**
   * v21 → v22: 計画（`plans`）・計画の行（`plan_items`）・計画の下書き（`plan_drafts`）を足す（→ adr/0050）。既存のデータは変えない。
   */
  val MIGRATION_21_22 = loggedMigration(21, 22) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plans` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`title` TEXT NOT NULL, " +
        "`note` TEXT, " +
        "`startDate` INTEGER, " +
        "`dayCount` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_items` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`dayIndex` INTEGER NOT NULL, " +
        "`position` INTEGER NOT NULL, " +
        "`placeId` INTEGER, " +
        "`title` TEXT, " +
        "`note` TEXT, " +
        "`plannedTime` INTEGER, " +
        "`stayMinutes` INTEGER, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_planId` ON `plan_items` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_placeId` ON `plan_items` (`placeId`)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_drafts` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER, " +
        "`json` TEXT NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_plan_drafts_planId` ON `plan_drafts` (`planId`)")
  }

  /**
   * v22 → v23: 計画に結び付いた経路（`plan_tracks`）を足す（→ adr/0050）。1 つの経路は 1 つの計画だけ（経路が主キー）。
   * 計画はまだリリースしていないので、今ある計画と経路の結び付きは書かない。既存のデータは変えない。
   */
  val MIGRATION_22_23 = loggedMigration(22, 23) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_tracks` (" +
        "`trackId` INTEGER NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`source` TEXT NOT NULL, " +
        "PRIMARY KEY(`trackId`), " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_tracks_planId` ON `plan_tracks` (`planId`)")
  }

  /**
   * v23 → v24: 計画の状態（`plans` の status・statusSetManually・statusChangedAt）と、変更の履歴（`plan_versions`・
   * `plan_status_changes`）を足す（→ adr/0054）。計画はまだリリースしていないので、今ある計画の版や状態の変化は作らない
   * （状態は次に開いたときに求め直され、最初の版は次の保存でできる）。状態が変わった時刻は、ひとまず計画を直した時刻にする。
   */
  val MIGRATION_23_24 = loggedMigration(23, 24) { db ->
    db.execSQL("ALTER TABLE `plans` ADD COLUMN `status` TEXT NOT NULL DEFAULT 'PLANNING'")
    db.execSQL("ALTER TABLE `plans` ADD COLUMN `statusSetManually` INTEGER NOT NULL DEFAULT 0")
    db.execSQL("ALTER TABLE `plans` ADD COLUMN `statusChangedAt` INTEGER NOT NULL DEFAULT 0")
    db.execSQL("UPDATE `plans` SET `statusChangedAt` = `updatedAt`")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_versions` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`reason` TEXT, " +
        "`json` TEXT NOT NULL, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_versions_planId` ON `plan_versions` (`planId`)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_status_changes` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`changedAt` INTEGER NOT NULL, " +
        "`status` TEXT NOT NULL, " +
        "`reason` TEXT NOT NULL, " +
        "`versionId` INTEGER, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`versionId`) REFERENCES `plan_versions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_status_changes_planId` ON `plan_status_changes` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_status_changes_versionId` ON `plan_status_changes` (`versionId`)")
  }

  /**
   * v24 → v25（→ adr/0060・#310）:
   * - 「完了にしますか？」を聞くのをやめた計画の印（`plans` の completionPromptOff）を足す。今ある計画は聞く（0）。
   * - 完了を自動では付けなくなり、完了・中止はどれも手で付けたものになるので、手で付けたかの列（statusSetManually）を消す。
   *   今まで自動で付いた完了は、そのまま完了として残す（手で付けた完了と同じになり、取り消せる）。
   *   SQLite 3.35 から `DROP COLUMN` が使える（minSdk 34 は 3.39 以上）。この列には索引も制約も無い。
   */
  val MIGRATION_24_25 = loggedMigration(24, 25) { db ->
    db.execSQL("ALTER TABLE `plans` ADD COLUMN `completionPromptOff` INTEGER NOT NULL DEFAULT 0")
    db.execSQL("ALTER TABLE `plans` DROP COLUMN `statusSetManually`")
  }

  /**
   * v25 → v26（→ adr/0064・adr/0065・#345・#353）: 行きたいの履歴（`wishlist_fulfillments`）を作り直す。
   * - 行った日時（fulfilledAt）を NULL 可にする。記録の無い訪問で行きたいを終えるとき、行った日が分からないことがあるため。
   * - どこから生まれたか（source）と、終わらせた立ち寄り（stopId。立ち寄りを消すと NULL）を足す。今ある行はどれも
   *   立ち寄りで終わったもの（'STOP'）。指す立ち寄りは、その回で終わり得たもの（入れた後で、同じ場所の次の回を
   *   入れるより前の到着）のうち、到着が行った日時と同じものを選び、無ければ最初の到着を選ぶ。
   * - そのうえで、終わらせた立ち寄りがもう無い行（立ち寄りを消した・付け替えた後に残っていた履歴 = #353）を消し、
   *   その場所の最後の回を行きたいに戻す（いま行きたいなら履歴を消すだけ）。WishlistFulfillmentDao.reconcileWithStops の
   *   1 と同じ手順。DAO の SQL は版とともに変わりうるので、ここには v26 の時点の SQL を書き写しておく。
   * SQLite は列の NOT NULL を外せないので、表を作り直して行を移す（id もそのまま）。
   */
  val MIGRATION_25_26 = loggedMigration(25, 26) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `wishlist_fulfillments_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, " +
        "`wishedAt` INTEGER NOT NULL, " +
        "`fulfilledAt` INTEGER, " +
        "`source` TEXT NOT NULL, " +
        "`stopId` INTEGER, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`stopId`) REFERENCES `stops`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
    )
    // その回で終わり得た立ち寄り: 入れた後で、同じ場所の次の回を入れるより前に着いたもの（次の回の立ち寄りを取らない）。
    val inRound = "s.placeId = f.placeId AND s.arrivalTime >= f.wishedAt AND NOT EXISTS (" +
      "SELECT 1 FROM wishlist_fulfillments g WHERE g.placeId = f.placeId AND g.wishedAt > f.wishedAt " +
      "AND g.wishedAt <= s.arrivalTime)"
    db.execSQL(
      "INSERT INTO `wishlist_fulfillments_new` (`id`, `placeId`, `priority`, `wishedAt`, `fulfilledAt`, `source`, `stopId`) " +
        "SELECT f.`id`, f.`placeId`, f.`priority`, f.`wishedAt`, f.`fulfilledAt`, 'STOP', COALESCE(" +
        "(SELECT s.id FROM stops s WHERE $inRound AND s.arrivalTime = f.fulfilledAt ORDER BY s.id LIMIT 1), " +
        "(SELECT s.id FROM stops s WHERE $inRound ORDER BY s.arrivalTime, s.id LIMIT 1)) " +
        "FROM `wishlist_fulfillments` f",
    )
    db.execSQL("DROP TABLE `wishlist_fulfillments`")
    db.execSQL("ALTER TABLE `wishlist_fulfillments_new` RENAME TO `wishlist_fulfillments`")
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_placeId` ON `wishlist_fulfillments` (`placeId`)",
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_stopId` ON `wishlist_fulfillments` (`stopId`)",
    )
    // 終わらせた立ち寄りがもう無い行（どの立ち寄りも指せなかった行）。
    val lost = "f.source = 'STOP' AND f.stopId IS NULL"
    val hasLater =
      "EXISTS (SELECT 1 FROM wishlist_fulfillments g WHERE g.placeId = f.placeId AND g.wishedAt > f.wishedAt)"
    val now = System.currentTimeMillis()
    db.execSQL(
      "INSERT OR IGNORE INTO wishlist (placeId, priority, createdAt, updatedAt) " +
        "SELECT f.placeId, f.priority, f.wishedAt, $now FROM wishlist_fulfillments f WHERE $lost AND NOT $hasLater",
    )
    db.execSQL("DELETE FROM wishlist_fulfillments WHERE id IN (SELECT f.id FROM wishlist_fulfillments f WHERE $lost)")
  }

  /**
   * v26 → v27（→ adr/0070・#365）: 行きたいの履歴が指す立ち寄り（`wishlist_fulfillments.stopId`）の外部キーを、
   * SET NULL から確認を遅らせた NO ACTION（`DEFERRABLE INITIALLY DEFERRED`）にする。
   * 立ち寄りを消しても DB は履歴を書き換えず、行きたいの見直しのポリシーが同じトランザクションで履歴を直す。
   * 直し忘れた道があれば、コミットのときに外部キーの違反になって全部戻る。
   * SQLite は外部キーを ALTER で変えられないので、表を作り直して行を移す（id も中身もそのまま）。
   */
  val MIGRATION_26_27 = loggedMigration(26, 27) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `wishlist_fulfillments_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`priority` INTEGER NOT NULL, " +
        "`wishedAt` INTEGER NOT NULL, " +
        "`fulfilledAt` INTEGER, " +
        "`source` TEXT NOT NULL, " +
        "`stopId` INTEGER, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`stopId`) REFERENCES `stops`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    )
    db.execSQL(
      "INSERT INTO `wishlist_fulfillments_new` (`id`, `placeId`, `priority`, `wishedAt`, `fulfilledAt`, `source`, `stopId`) " +
        "SELECT `id`, `placeId`, `priority`, `wishedAt`, `fulfilledAt`, `source`, `stopId` FROM `wishlist_fulfillments`",
    )
    db.execSQL("DROP TABLE `wishlist_fulfillments`")
    db.execSQL("ALTER TABLE `wishlist_fulfillments_new` RENAME TO `wishlist_fulfillments`")
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_placeId` ON `wishlist_fulfillments` (`placeId`)",
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_stopId` ON `wishlist_fulfillments` (`stopId`)",
    )
  }

  /**
   * v27 → v28（→ adr/0070・#366）: 計画をまたぐ 2 本の外部キーを、CASCADE から確認を遅らせた NO ACTION（`DEFERRABLE INITIALLY DEFERRED`）にする。
   * - `plan_tracks.trackId` → `gps_tracks`: 経路を消しても DB は結び付きを消さず、結び付きを外すポリシーが同じトランザクションで外す。
   * - `plan_drafts.planId` → `plans`: 計画を消しても DB は下書きを消さず、計画を消すアプリケーションサービスが下書きも消す。
   * 外し忘れ・消し忘れた道があれば、コミットのときに外部キーの違反になって全部戻る。
   * SQLite は外部キーを ALTER で変えられないので、表を作り直して行を移す（id も中身もそのまま）。
   */
  val MIGRATION_27_28 = loggedMigration(27, 28) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_tracks_new` (" +
        "`trackId` INTEGER NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`source` TEXT NOT NULL, " +
        "PRIMARY KEY(`trackId`), " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("INSERT INTO `plan_tracks_new` (`trackId`, `planId`, `source`) SELECT `trackId`, `planId`, `source` FROM `plan_tracks`")
    db.execSQL("DROP TABLE `plan_tracks`")
    db.execSQL("ALTER TABLE `plan_tracks_new` RENAME TO `plan_tracks`")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_tracks_planId` ON `plan_tracks` (`planId`)")

    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_drafts_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER, " +
        "`json` TEXT NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    )
    db.execSQL("INSERT INTO `plan_drafts_new` (`id`, `planId`, `json`, `updatedAt`) SELECT `id`, `planId`, `json`, `updatedAt` FROM `plan_drafts`")
    db.execSQL("DROP TABLE `plan_drafts`")
    db.execSQL("ALTER TABLE `plan_drafts_new` RENAME TO `plan_drafts`")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_plan_drafts_planId` ON `plan_drafts` (`planId`)")
  }

  /**
   * v28 → v29（→ adr/0070・#367）: 場所をまたぐ 2 本の外部キーを、確認を遅らせた NO ACTION（`DEFERRABLE INITIALLY DEFERRED`）にする。
   * - `stops.placeId` → `places`: NO ACTION（すぐ確かめる）から。場所をまとめると、立ち寄りを付け替えるポリシーが同じトランザクションで直す。
   * - `plan_items.placeId` → `places`: CASCADE から。場所をまとめる・消すと、計画の行を付け替える・消すポリシーが同じトランザクションで直す。
   * 直し忘れた道があれば、コミットのときに外部キーの違反になって全部戻る。
   * SQLite は外部キーを ALTER で変えられないので、表を作り直して行を移す（id も中身もそのまま）。
   * マイグレーションの間は外部キーの確認が切れている（Room が有効にするのは開いた後）ので、`wishlist_fulfillments` が指す `stops` を作り直してよい。
   */
  val MIGRATION_28_29 = loggedMigration(28, 29) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `stops_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`trackId` INTEGER NOT NULL, " +
        "`arrivalTime` INTEGER NOT NULL, " +
        "`departureTime` INTEGER NOT NULL, " +
        "`note` TEXT, " +
        "`createdAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    )
    db.execSQL(
      "INSERT INTO `stops_new` (`id`, `placeId`, `trackId`, `arrivalTime`, `departureTime`, `note`, `createdAt`) " +
        "SELECT `id`, `placeId`, `trackId`, `arrivalTime`, `departureTime`, `note`, `createdAt` FROM `stops`",
    )
    db.execSQL("DROP TABLE `stops`")
    db.execSQL("ALTER TABLE `stops_new` RENAME TO `stops`")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_placeId` ON `stops` (`placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_trackId` ON `stops` (`trackId`)")

    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plan_items_new` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`planId` INTEGER NOT NULL, " +
        "`dayIndex` INTEGER NOT NULL, " +
        "`position` INTEGER NOT NULL, " +
        "`placeId` INTEGER, " +
        "`title` TEXT, " +
        "`note` TEXT, " +
        "`plannedTime` INTEGER, " +
        "`stayMinutes` INTEGER, " +
        "FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    )
    db.execSQL(
      "INSERT INTO `plan_items_new` (`id`, `planId`, `dayIndex`, `position`, `placeId`, `title`, `note`, `plannedTime`, `stayMinutes`) " +
        "SELECT `id`, `planId`, `dayIndex`, `position`, `placeId`, `title`, `note`, `plannedTime`, `stayMinutes` FROM `plan_items`",
    )
    db.execSQL("DROP TABLE `plan_items`")
    db.execSQL("ALTER TABLE `plan_items_new` RENAME TO `plan_items`")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_planId` ON `plan_items` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_placeId` ON `plan_items` (`placeId`)")
  }

  /**
   * v29 → v30（→ adr/0072・#368）: 記録中の集約の表 `recordings` を足す（記録中の経路 1 本に 1 行。記録を終えたら消す）。
   * 外部キーはどれも集約をまたぐので、確認を遅らせた NO ACTION（→ adr/0070）。
   * 記録中のまま残っている経路（中断した経路を含む）には行を作り、検出の到達点を確定した立ち寄りの最後の出発で埋める
   * （今までは再開したときにメモリで同じ値を求めていた）。立ち寄り中は持たない（再開すると点から検出し直す）。
   */
  val MIGRATION_29_30 = loggedMigration(29, 30) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `recordings` (" +
        "`trackId` INTEGER NOT NULL, " +
        "`detectionBoundary` INTEGER, " +
        "`detectedArrival` INTEGER, " +
        "`detectedDeparture` INTEGER, " +
        "`detectedLatitude` REAL, " +
        "`detectedLongitude` REAL, " +
        "`detectedPlaceId` INTEGER, " +
        "`detectedVisible` INTEGER NOT NULL, " +
        "`manualPlaceId` INTEGER, " +
        "`manualArrival` INTEGER, " +
        "`manualAnchorLatitude` REAL, " +
        "`manualAnchorLongitude` REAL, " +
        "`manualLastInside` INTEGER, " +
        "`manualCreatedPlace` INTEGER NOT NULL, " +
        "`manualOutsideSince` INTEGER, " +
        "`manualNote` TEXT, " +
        "`manualDismissed` INTEGER NOT NULL, " +
        "PRIMARY KEY(`trackId`), " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, " +
        "FOREIGN KEY(`detectedPlaceId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, " +
        "FOREIGN KEY(`manualPlaceId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_detectedPlaceId` ON `recordings` (`detectedPlaceId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_manualPlaceId` ON `recordings` (`manualPlaceId`)")
    db.execSQL(
      "INSERT INTO `recordings` (`trackId`, `detectionBoundary`, `detectedVisible`, `manualCreatedPlace`, `manualDismissed`) " +
        "SELECT `id`, (SELECT MAX(`departureTime`) FROM `stops` WHERE `stops`.`trackId` = `gps_tracks`.`id`), 0, 0, 0 " +
        "FROM `gps_tracks` WHERE `isActive` = 1",
    )
  }

  /**
   * v30 → v31（→ adr/0074・#369）: アウトボックスの表 `outbox_events` を足す（名前・地域の解決を後で処理するイベントにする）。
   * 場所が消えたら仕事も要らないので CASCADE。今まだ引いていない場所から仕事を積む（起動時の突き合わせ `OutboxDao.seedNames`・`seedRegions` と同じ条件）。
   */
  val MIGRATION_30_31 = loggedMigration(30, 31) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `outbox_events` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`type` TEXT NOT NULL, " +
        "`placeId` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_outbox_events_type_placeId` ON `outbox_events` (`type`, `placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_events_placeId` ON `outbox_events` (`placeId`)")
    // マイグレーションは後から変えないので、DAO の定数を使わず SQL をここに書く（同じ条件を書き写したもの）。
    val now = System.currentTimeMillis()
    db.execSQL(
      "INSERT OR IGNORE INTO `outbox_events` (`type`, `placeId`, `createdAt`) " +
        "SELECT 'RESOLVE_PLACE_NAME', p.`id`, $now FROM `places` p " +
        "WHERE NOT EXISTS (SELECT 1 FROM `place_resolutions` r WHERE r.`placeId` = p.`id`) " +
        "AND (EXISTS (SELECT 1 FROM `stops` s WHERE s.`placeId` = p.`id`) " +
        "OR EXISTS (SELECT 1 FROM `recordings` c WHERE c.`detectedPlaceId` = p.`id` OR c.`manualPlaceId` = p.`id`)) " +
        "ORDER BY p.`id`",
    )
    db.execSQL(
      "INSERT OR IGNORE INTO `outbox_events` (`type`, `placeId`, `createdAt`) " +
        "SELECT 'RESOLVE_PLACE_REGION', `id`, $now FROM `places` WHERE `regionResolvedAt` IS NULL ORDER BY `id`",
    )
  }

  /** v31 → v32（→ adr/0077・#415）: id を UUID の文字列にする（→ [UuidIdsMigration]）。 */
  val MIGRATION_31_32 = loggedMigration(31, 32) { db -> UuidIdsMigration.migrate(db) }

  /**
   * v32 → v33（→ adr/0083・#442）: 地図のアイコンの ID の表 `google_map_pois` を足し、`google_places` を API で確かめた施設だけにする。
   *
   * 住所・業種・座標がどれも無い行は、詳細を取らずに保存したもので、アイコンの ID か API の ID か見分けられない。新しい表へ移し、
   * 解決の記録を消して、起動時の突き合わせ（`OutboxDao.seedNames`）が確かめ直すようにする。別のまま残すと決めた場所（`keptSeparate`）と
   * 確認待ちの場所（`sameFacilityGooglePlaceId`）の記録は、ユーザーの決定とその待ちなので残す（確かめ直さない）。
   */
  val MIGRATION_32_33 = loggedMigration(32, 33) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `google_map_pois` (" +
        "`mapPoiId` TEXT NOT NULL, " +
        "`placeId` TEXT NOT NULL, " +
        "`name` TEXT, " +
        "PRIMARY KEY(`mapPoiId`), " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_google_map_pois_placeId` ON `google_map_pois` (`placeId`)")
    db.execSQL(
      "INSERT INTO `google_map_pois` (`mapPoiId`, `placeId`, `name`) SELECT `googlePlaceId`, `placeId`, `name` FROM `google_places` " +
        "WHERE `address` IS NULL AND `categoryId` IS NULL AND `latitude` IS NULL AND `longitude` IS NULL",
    )
    db.execSQL("DELETE FROM `google_places` WHERE `placeId` IN (SELECT `placeId` FROM `google_map_pois`)")
    db.execSQL("DELETE FROM `place_resolutions` WHERE `keptSeparate` = 0 AND `sameFacilityGooglePlaceId` IS NULL AND `placeId` IN (SELECT `placeId` FROM `google_map_pois`)")
  }

  /** v33 → v34（→ adr/0086・#468）: 立ち寄りの天気の表 `stop_weathers` を足す。 */
  val MIGRATION_33_34 = loggedMigration(33, 34) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `stop_weathers` (" +
        "`stopId` TEXT NOT NULL, " +
        "`hour` INTEGER NOT NULL, " +
        "`latitude` REAL NOT NULL, " +
        "`longitude` REAL NOT NULL, " +
        "`condition` TEXT NOT NULL, " +
        "`celsius` INTEGER NOT NULL, " +
        "`precipitationMm` REAL NOT NULL, " +
        "PRIMARY KEY(`stopId`), " +
        "FOREIGN KEY(`stopId`) REFERENCES `stops`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
  }

  /** v34 → v35（→ adr/0088・#90）: 経路の写真の情報の表 `track_photos` を足す（画像は DB の外に持つ）。 */
  val MIGRATION_34_35 = loggedMigration(34, 35) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `track_photos` (" +
        "`id` TEXT NOT NULL, " +
        "`trackId` TEXT NOT NULL, " +
        "`stopId` TEXT, " +
        "`takenAt` INTEGER NOT NULL, " +
        "`contentHash` TEXT NOT NULL, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_track_photos_trackId_contentHash` ON `track_photos` (`trackId`, `contentHash`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_photos_stopId` ON `track_photos` (`stopId`)")
  }

  /** 写真の原本を R2 に送ったか（→ docs/specs/photos.md の「送る」）。前の版で足した写真は、原本の写しを持たない。 */
  val MIGRATION_35_36 = loggedMigration(35, 36) { db ->
    db.execSQL("ALTER TABLE `track_photos` ADD COLUMN `originalState` TEXT NOT NULL DEFAULT 'NONE'")
    db.execSQL("ALTER TABLE `track_photos` ADD COLUMN `originalKey` TEXT")
  }

  /**
   * 原本の名前と状態を `originals` の表に移し、アウトボックスに原本の仕事を積めるようにする（→ docs/adr/0091）。
   * 原本の仕事は積まない（起動時の突き合わせが積む）。
   */
  val MIGRATION_36_37 = loggedMigration(36, 37) { db ->
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `originals` (`contentHash` TEXT NOT NULL, `takenAt` INTEGER NOT NULL, `key` TEXT, " +
        "`state` TEXT NOT NULL, PRIMARY KEY(`contentHash`))",
    )
    db.execSQL(
      "INSERT INTO originals (contentHash, takenAt, `key`, state) " +
        "SELECT contentHash, MIN(takenAt), MAX(originalKey), CASE WHEN MAX(originalState = 'SENT') = 1 THEN 'SENT' ELSE 'PENDING' END " +
        "FROM track_photos WHERE originalState != 'NONE' GROUP BY contentHash",
    )
    db.execSQL("ALTER TABLE `track_photos` DROP COLUMN `originalState`")
    db.execSQL("ALTER TABLE `track_photos` DROP COLUMN `originalKey`")

    // NOT NULL を外すには、表を作り直す。
    db.execSQL(
      "CREATE TABLE `outbox_events_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `placeId` TEXT, " +
        "`createdAt` INTEGER NOT NULL, `contentHash` TEXT, " +
        "FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL("INSERT INTO outbox_events_new (id, type, placeId, createdAt) SELECT id, type, placeId, createdAt FROM outbox_events")
    db.execSQL("DROP TABLE `outbox_events`")
    db.execSQL("ALTER TABLE `outbox_events_new` RENAME TO `outbox_events`")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_outbox_events_type_placeId` ON `outbox_events` (`type`, `placeId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_outbox_events_type_contentHash` ON `outbox_events` (`type`, `contentHash`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_events_placeId` ON `outbox_events` (`placeId`)")
  }

  /**
   * 撮影日時の分からない写真を持てるようにする（→ docs/adr/0092・#480）。`track_photos` と `originals` の撮影日時を
   * null でもよくし、撮影日時のない写真を置いた所と順番の列を足す。
   */
  val MIGRATION_37_38 = loggedMigration(37, 38) { db ->
    // NOT NULL を外すには、表を作り直す。
    db.execSQL(
      "CREATE TABLE `track_photos_new` (`id` TEXT NOT NULL, `trackId` TEXT NOT NULL, `stopId` TEXT, `takenAt` INTEGER, " +
        "`contentHash` TEXT NOT NULL, `area` TEXT, `beforePhotoId` TEXT, `position` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
    db.execSQL(
      "INSERT INTO track_photos_new (id, trackId, stopId, takenAt, contentHash, position) " +
        "SELECT id, trackId, stopId, takenAt, contentHash, 0 FROM track_photos",
    )
    db.execSQL("DROP TABLE `track_photos`")
    db.execSQL("ALTER TABLE `track_photos_new` RENAME TO `track_photos`")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_track_photos_trackId_contentHash` ON `track_photos` (`trackId`, `contentHash`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_photos_stopId` ON `track_photos` (`stopId`)")

    db.execSQL("CREATE TABLE `originals_new` (`contentHash` TEXT NOT NULL, `takenAt` INTEGER, `key` TEXT, `state` TEXT NOT NULL, PRIMARY KEY(`contentHash`))")
    db.execSQL("INSERT INTO originals_new (contentHash, takenAt, `key`, state) SELECT contentHash, takenAt, `key`, state FROM originals")
    db.execSQL("DROP TABLE `originals`")
    db.execSQL("ALTER TABLE `originals_new` RENAME TO `originals`")
  }

  /** 写真を地図に出すため、撮った場所の列を足す（→ #481）。前に足した写真は null のまま（撮影日時で経路の上に出す）。 */
  val MIGRATION_38_39 = loggedMigration(38, 39) { db ->
    db.execSQL("ALTER TABLE `track_photos` ADD COLUMN `latitude` REAL")
    db.execSQL("ALTER TABLE `track_photos` ADD COLUMN `longitude` REAL")
  }

  val ALL_MIGRATIONS = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
    MIGRATION_11_12,
    MIGRATION_12_13,
    MIGRATION_13_14,
    MIGRATION_14_15,
    MIGRATION_15_16,
    MIGRATION_16_17,
    MIGRATION_17_18,
    MIGRATION_18_19,
    MIGRATION_19_20,
    MIGRATION_20_21,
    MIGRATION_21_22,
    MIGRATION_22_23,
    MIGRATION_23_24,
    MIGRATION_24_25,
    MIGRATION_25_26,
    MIGRATION_26_27,
    MIGRATION_27_28,
    MIGRATION_28_29,
    MIGRATION_29_30,
    MIGRATION_30_31,
    MIGRATION_31_32,
    MIGRATION_32_33,
    MIGRATION_33_34,
    MIGRATION_34_35,
    MIGRATION_35_36,
    MIGRATION_36_37,
    MIGRATION_37_38,
    MIGRATION_38_39,
    // 将来のマイグレーションをここに追加
  )
}
