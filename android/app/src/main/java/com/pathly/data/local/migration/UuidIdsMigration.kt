package com.pathly.data.local.migration

import androidx.sqlite.db.SupportSQLiteDatabase

// このファイルは 32.json から生成した（#415）。マイグレーションは後から変えないので、エンティティから組み立てずに SQL を書き写して持つ。

/**
 * v31 → v32（→ adr/0077・#415）: id を INTEGER から UUID の文字列（TEXT）にする。
 *
 * - 今の id は `00000000-0000-7000-8000-<16 進 12 桁>` に写す（[UuidIdsMigration.legacyUuid]。同じ id からいつも同じ UUID ができるので、外部キーも同じ式で書き換えられる）。
 * - 点（`gps_points`・`smoothed_points`）とアウトボックス（`outbox_events`）の主キーは INTEGER の連番のまま（親を指す列だけ写す）。
 * - 古い表を `_old` に改名してから、新しい表を本来の名前で作り、親から順に写して、古い表を子から消す。
 *   新しい表の外部キーは初めから本来の表を指す（`_new` で作って改名する形は、Android の SQLite が `legacy_alter_table` を
 *   有効にしていて改名で外部キーが付け替わらないので使わない）。外部キーの確認が効いていても効いていなくても通る
 *   （新しい子は写し終えた新しい親を指し、古い表は子から消すので、消すときに違反が出ない）。
 * - 計画の下書き・版の JSON の中の id も同じ式で書き換える（[UuidIdsMigration.rewriteJson]）。
 */
internal object UuidIdsMigration {

  /** 今の INTEGER の id から決まる UUID（時刻の部分が 0 の v7 の形）。 */
  fun legacyUuid(id: Long): String = "00000000-0000-7000-8000-%012x".format(id)

  /** SQL の中で [legacyUuid] と同じ文字列を作る式（NULL は NULL のまま）。 */
  private fun uuidOf(column: String): String = "CASE WHEN `$column` IS NULL THEN NULL ELSE printf('00000000-0000-7000-8000-%012x', `$column`) END"

  /** 親が先の順。 */
  val TABLES = listOf(
    "gps_tracks",
    "gps_points",
    "places",
    "stops",
    "smoothed_points",
    "place_resolutions",
    "google_place_categories",
    "google_places",
    "wishlist",
    "visited_places",
    "wishlist_fulfillments",
    "plans",
    "plan_items",
    "plan_drafts",
    "plan_tracks",
    "plan_versions",
    "plan_status_changes",
    "recordings",
    "outbox_events",
  )

  fun migrate(db: SupportSQLiteDatabase) {
    // 1. 古い表を _old に改名する（索引も一緒に移り、4 で表と一緒に消える）。
    for (table in TABLES) db.execSQL("ALTER TABLE `$table` RENAME TO `${table}_old`")
    // 2. 新しい表を本来の名前で作る。
    db.execSQL("CREATE TABLE IF NOT EXISTS `gps_tracks` (`id` TEXT NOT NULL, `startTime` INTEGER NOT NULL, `endTime` INTEGER, `isActive` INTEGER NOT NULL, `name` TEXT, `isFavorite` INTEGER NOT NULL, `totalDistanceMeters` REAL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    db.execSQL("CREATE TABLE IF NOT EXISTS `gps_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `altitude` REAL, `accuracy` REAL NOT NULL, `speed` REAL, `bearing` REAL, `provider` TEXT, `verticalAccuracyMeters` REAL, `speedAccuracyMetersPerSecond` REAL, `bearingAccuracyDegrees` REAL, `mslAltitudeMeters` REAL, `mslAltitudeAccuracyMeters` REAL, `elapsedRealtimeNanos` INTEGER NOT NULL, `isMock` INTEGER NOT NULL, `extrasJson` TEXT, `timestamp` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `places` (`id` TEXT NOT NULL, `name` TEXT, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `note` TEXT, `source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `prefecture` TEXT, `city` TEXT, `regionResolvedAt` INTEGER, `countryCode` TEXT, PRIMARY KEY(`id`))")
    db.execSQL("CREATE TABLE IF NOT EXISTS `stops` (`id` TEXT NOT NULL, `placeId` TEXT NOT NULL, `trackId` TEXT NOT NULL, `arrivalTime` INTEGER NOT NULL, `departureTime` INTEGER NOT NULL, `note` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
    db.execSQL("CREATE TABLE IF NOT EXISTS `smoothed_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` TEXT NOT NULL, `seq` INTEGER NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `sourcePointId` INTEGER, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `place_resolutions` (`placeId` TEXT NOT NULL, `resolvedAt` INTEGER NOT NULL, `sameFacilityGooglePlaceId` TEXT, `keptSeparate` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`placeId`), FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `google_place_categories` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `displayName` TEXT, PRIMARY KEY(`id`))")
    db.execSQL("CREATE TABLE IF NOT EXISTS `google_places` (`placeId` TEXT NOT NULL, `googlePlaceId` TEXT NOT NULL, `name` TEXT, `address` TEXT, `categoryId` TEXT, `latitude` REAL, `longitude` REAL, PRIMARY KEY(`placeId`), FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`categoryId`) REFERENCES `google_place_categories`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `wishlist` (`id` TEXT NOT NULL, `placeId` TEXT NOT NULL, `priority` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `visited_places` (`id` TEXT NOT NULL, `placeId` TEXT NOT NULL, `markedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `wishlist_fulfillments` (`id` TEXT NOT NULL, `placeId` TEXT NOT NULL, `priority` INTEGER NOT NULL, `wishedAt` INTEGER NOT NULL, `fulfilledAt` INTEGER, `source` TEXT NOT NULL, `stopId` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`stopId`) REFERENCES `stops`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plans` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `note` TEXT, `startDate` INTEGER, `dayCount` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `status` TEXT NOT NULL DEFAULT 'PLANNING', `statusChangedAt` INTEGER NOT NULL DEFAULT 0, `completionPromptOff` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plan_items` (`id` TEXT NOT NULL, `planId` TEXT NOT NULL, `dayIndex` INTEGER NOT NULL, `position` INTEGER NOT NULL, `placeId` TEXT, `title` TEXT, `note` TEXT, `plannedTime` INTEGER, `stayMinutes` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plan_drafts` (`id` TEXT NOT NULL, `planId` TEXT, `json` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plan_tracks` (`trackId` TEXT NOT NULL, `planId` TEXT NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`trackId`), FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plan_versions` (`id` TEXT NOT NULL, `planId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `reason` TEXT, `json` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `plan_status_changes` (`id` TEXT NOT NULL, `planId` TEXT NOT NULL, `changedAt` INTEGER NOT NULL, `status` TEXT NOT NULL, `reason` TEXT NOT NULL, `versionId` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`versionId`) REFERENCES `plan_versions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )")
    db.execSQL("CREATE TABLE IF NOT EXISTS `recordings` (`trackId` TEXT NOT NULL, `detectionBoundary` INTEGER, `detectedArrival` INTEGER, `detectedDeparture` INTEGER, `detectedLatitude` REAL, `detectedLongitude` REAL, `detectedPlaceId` TEXT, `detectedVisible` INTEGER NOT NULL, `manualPlaceId` TEXT, `manualArrival` INTEGER, `manualAnchorLatitude` REAL, `manualAnchorLongitude` REAL, `manualLastInside` INTEGER, `manualCreatedPlace` INTEGER NOT NULL, `manualOutsideSince` INTEGER, `manualNote` TEXT, `manualDismissed` INTEGER NOT NULL, PRIMARY KEY(`trackId`), FOREIGN KEY(`trackId`) REFERENCES `gps_tracks`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, FOREIGN KEY(`detectedPlaceId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED, FOREIGN KEY(`manualPlaceId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
    db.execSQL("CREATE TABLE IF NOT EXISTS `outbox_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `placeId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`placeId`) REFERENCES `places`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    // 3. 親から順に写す（id の列は UUID に）。
    db.execSQL("INSERT INTO `gps_tracks` (`id`, `startTime`, `endTime`, `isActive`, `name`, `isFavorite`, `totalDistanceMeters`, `createdAt`, `updatedAt`) SELECT ${uuidOf("id")}, `startTime`, `endTime`, `isActive`, `name`, `isFavorite`, `totalDistanceMeters`, `createdAt`, `updatedAt` FROM `gps_tracks_old`")
    db.execSQL("INSERT INTO `gps_points` (`id`, `trackId`, `latitude`, `longitude`, `altitude`, `accuracy`, `speed`, `bearing`, `provider`, `verticalAccuracyMeters`, `speedAccuracyMetersPerSecond`, `bearingAccuracyDegrees`, `mslAltitudeMeters`, `mslAltitudeAccuracyMeters`, `elapsedRealtimeNanos`, `isMock`, `extrasJson`, `timestamp`, `createdAt`) SELECT `id`, ${uuidOf("trackId")}, `latitude`, `longitude`, `altitude`, `accuracy`, `speed`, `bearing`, `provider`, `verticalAccuracyMeters`, `speedAccuracyMetersPerSecond`, `bearingAccuracyDegrees`, `mslAltitudeMeters`, `mslAltitudeAccuracyMeters`, `elapsedRealtimeNanos`, `isMock`, `extrasJson`, `timestamp`, `createdAt` FROM `gps_points_old`")
    db.execSQL("INSERT INTO `places` (`id`, `name`, `latitude`, `longitude`, `note`, `source`, `createdAt`, `updatedAt`, `prefecture`, `city`, `regionResolvedAt`, `countryCode`) SELECT ${uuidOf("id")}, `name`, `latitude`, `longitude`, `note`, `source`, `createdAt`, `updatedAt`, `prefecture`, `city`, `regionResolvedAt`, `countryCode` FROM `places_old`")
    db.execSQL("INSERT INTO `stops` (`id`, `placeId`, `trackId`, `arrivalTime`, `departureTime`, `note`, `createdAt`) SELECT ${uuidOf("id")}, ${uuidOf("placeId")}, ${uuidOf("trackId")}, `arrivalTime`, `departureTime`, `note`, `createdAt` FROM `stops_old`")
    db.execSQL("INSERT INTO `smoothed_points` (`id`, `trackId`, `seq`, `latitude`, `longitude`, `timestamp`, `sourcePointId`, `createdAt`) SELECT `id`, ${uuidOf("trackId")}, `seq`, `latitude`, `longitude`, `timestamp`, `sourcePointId`, `createdAt` FROM `smoothed_points_old`")
    db.execSQL("INSERT INTO `place_resolutions` (`placeId`, `resolvedAt`, `sameFacilityGooglePlaceId`, `keptSeparate`) SELECT ${uuidOf("placeId")}, `resolvedAt`, `sameFacilityGooglePlaceId`, `keptSeparate` FROM `place_resolutions_old`")
    db.execSQL("INSERT INTO `google_place_categories` (`id`, `code`, `displayName`) SELECT ${uuidOf("id")}, `code`, `displayName` FROM `google_place_categories_old`")
    db.execSQL("INSERT INTO `google_places` (`placeId`, `googlePlaceId`, `name`, `address`, `categoryId`, `latitude`, `longitude`) SELECT ${uuidOf("placeId")}, `googlePlaceId`, `name`, `address`, ${uuidOf("categoryId")}, `latitude`, `longitude` FROM `google_places_old`")
    db.execSQL("INSERT INTO `wishlist` (`id`, `placeId`, `priority`, `createdAt`, `updatedAt`) SELECT ${uuidOf("id")}, ${uuidOf("placeId")}, `priority`, `createdAt`, `updatedAt` FROM `wishlist_old`")
    db.execSQL("INSERT INTO `visited_places` (`id`, `placeId`, `markedAt`) SELECT ${uuidOf("id")}, ${uuidOf("placeId")}, `markedAt` FROM `visited_places_old`")
    db.execSQL("INSERT INTO `wishlist_fulfillments` (`id`, `placeId`, `priority`, `wishedAt`, `fulfilledAt`, `source`, `stopId`) SELECT ${uuidOf("id")}, ${uuidOf("placeId")}, `priority`, `wishedAt`, `fulfilledAt`, `source`, ${uuidOf("stopId")} FROM `wishlist_fulfillments_old`")
    db.execSQL("INSERT INTO `plans` (`id`, `title`, `note`, `startDate`, `dayCount`, `createdAt`, `updatedAt`, `status`, `statusChangedAt`, `completionPromptOff`) SELECT ${uuidOf("id")}, `title`, `note`, `startDate`, `dayCount`, `createdAt`, `updatedAt`, `status`, `statusChangedAt`, `completionPromptOff` FROM `plans_old`")
    db.execSQL("INSERT INTO `plan_items` (`id`, `planId`, `dayIndex`, `position`, `placeId`, `title`, `note`, `plannedTime`, `stayMinutes`) SELECT ${uuidOf("id")}, ${uuidOf("planId")}, `dayIndex`, `position`, ${uuidOf("placeId")}, `title`, `note`, `plannedTime`, `stayMinutes` FROM `plan_items_old`")
    db.execSQL("INSERT INTO `plan_drafts` (`id`, `planId`, `json`, `updatedAt`) SELECT ${uuidOf("id")}, ${uuidOf("planId")}, `json`, `updatedAt` FROM `plan_drafts_old`")
    db.execSQL("INSERT INTO `plan_tracks` (`trackId`, `planId`, `source`) SELECT ${uuidOf("trackId")}, ${uuidOf("planId")}, `source` FROM `plan_tracks_old`")
    db.execSQL("INSERT INTO `plan_versions` (`id`, `planId`, `createdAt`, `reason`, `json`) SELECT ${uuidOf("id")}, ${uuidOf("planId")}, `createdAt`, `reason`, `json` FROM `plan_versions_old`")
    db.execSQL("INSERT INTO `plan_status_changes` (`id`, `planId`, `changedAt`, `status`, `reason`, `versionId`) SELECT ${uuidOf("id")}, ${uuidOf("planId")}, `changedAt`, `status`, `reason`, ${uuidOf("versionId")} FROM `plan_status_changes_old`")
    db.execSQL("INSERT INTO `recordings` (`trackId`, `detectionBoundary`, `detectedArrival`, `detectedDeparture`, `detectedLatitude`, `detectedLongitude`, `detectedPlaceId`, `detectedVisible`, `manualPlaceId`, `manualArrival`, `manualAnchorLatitude`, `manualAnchorLongitude`, `manualLastInside`, `manualCreatedPlace`, `manualOutsideSince`, `manualNote`, `manualDismissed`) SELECT ${uuidOf("trackId")}, `detectionBoundary`, `detectedArrival`, `detectedDeparture`, `detectedLatitude`, `detectedLongitude`, ${uuidOf("detectedPlaceId")}, `detectedVisible`, ${uuidOf("manualPlaceId")}, `manualArrival`, `manualAnchorLatitude`, `manualAnchorLongitude`, `manualLastInside`, `manualCreatedPlace`, `manualOutsideSince`, `manualNote`, `manualDismissed` FROM `recordings_old`")
    db.execSQL("INSERT INTO `outbox_events` (`id`, `type`, `placeId`, `createdAt`) SELECT `id`, `type`, ${uuidOf("placeId")}, `createdAt` FROM `outbox_events_old`")
    // 4. 古い表を子から消す（古い親を消すときに古い子が残っていないように）。
    for (table in TABLES.asReversed()) db.execSQL("DROP TABLE `${table}_old`")
    // 5. 索引を作る（古い表の索引は 4 で消えたので、同じ名前で作れる）。
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_gps_points_trackId` ON `gps_points` (`trackId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_gps_points_latitude_longitude` ON `gps_points` (`latitude`, `longitude`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_places_latitude_longitude` ON `places` (`latitude`, `longitude`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_placeId` ON `stops` (`placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_stops_trackId` ON `stops` (`trackId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_smoothed_points_trackId` ON `smoothed_points` (`trackId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_google_place_categories_code` ON `google_place_categories` (`code`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_google_places_categoryId` ON `google_places` (`categoryId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_google_places_googlePlaceId` ON `google_places` (`googlePlaceId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_wishlist_placeId` ON `wishlist` (`placeId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_visited_places_placeId` ON `visited_places` (`placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_placeId` ON `wishlist_fulfillments` (`placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_wishlist_fulfillments_stopId` ON `wishlist_fulfillments` (`stopId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_planId` ON `plan_items` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_items_placeId` ON `plan_items` (`placeId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_plan_drafts_planId` ON `plan_drafts` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_tracks_planId` ON `plan_tracks` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_versions_planId` ON `plan_versions` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_status_changes_planId` ON `plan_status_changes` (`planId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_status_changes_versionId` ON `plan_status_changes` (`versionId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_detectedPlaceId` ON `recordings` (`detectedPlaceId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_manualPlaceId` ON `recordings` (`manualPlaceId`)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_outbox_events_type_placeId` ON `outbox_events` (`type`, `placeId`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_events_placeId` ON `outbox_events` (`placeId`)")
    // 6. JSON の中の id を書き換える。
    rewriteJson(db, "plan_drafts")
    rewriteJson(db, "plan_versions")
  }

  /**
   * [table] の `json` の中の id（行の `placeId`・下書きの `unlink`・`link`）を [legacyUuid] にする。数でないもの（もう文字列）は触らない。
   * 読めない JSON はそのまま残す（読むときに無いものとして扱われる → `PlanDraftCodec.decode`）。
   */
  private fun rewriteJson(db: SupportSQLiteDatabase, table: String) {
    val rows = mutableListOf<Pair<String, String>>()
    db.query("SELECT `id`, `json` FROM `$table`").use { c ->
      while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
    }
    for ((id, json) in rows) {
      val rewritten = rewriteJsonIds(json) ?: continue
      db.execSQL("UPDATE `$table` SET `json` = ? WHERE `id` = ?", arrayOf(rewritten, id))
    }
  }

  /** JSON の中の id を書き換えた文字列。読めなければ null。 */
  fun rewriteJsonIds(json: String): String? = runCatching {
    val o = org.json.JSONObject(json)
    o.optJSONArray("items")?.let { items ->
      for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        val placeId = item.opt("placeId")
        if (placeId is Number) item.put("placeId", legacyUuid(placeId.toLong()))
      }
    }
    for (key in listOf("unlink", "link")) {
      val ids = o.optJSONArray(key) ?: continue
      for (i in 0 until ids.length()) {
        val v = ids.opt(i)
        if (v is Number) ids.put(i, legacyUuid(v.toLong()))
      }
    }
    o.toString()
  }.getOrNull()
}
