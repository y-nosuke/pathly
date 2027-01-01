package com.pathly.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlanDraftEntity
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.data.local.entity.PlanTrackEntity
import com.pathly.data.local.entity.PlanVersionEntity
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.local.migration.DatabaseMigrations
import com.pathly.testing.uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date

/**
 * 書き出し → 検証 → 次の起動での差し替え、の往復と、読み込めないファイルの拒否を確かめる。
 * 本物の DB 名・設定ファイルは使わず、テスト用の名前に差し替える。
 */
@RunWith(AndroidJUnit4::class)
class BackupArchiveTest {

  private lateinit var context: Context
  private lateinit var workDir: File
  private var database: PathlyDatabase? = null

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    workDir = File(context.cacheDir, "backup-archive-test").apply {
      deleteRecursively()
      mkdirs()
    }
    context.deleteDatabase(DB_NAME)
    PREFS.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit(commit = true) { clear() } }
  }

  @After
  fun tearDown() {
    database?.close()
    context.deleteDatabase(DB_NAME)
    workDir.deleteRecursively()
  }

  private fun openDatabase(): PathlyDatabase = Room.databaseBuilder(context, PathlyDatabase::class.java, DB_NAME)
    .addMigrations(*DatabaseMigrations.ALL_MIGRATIONS)
    .allowMainThreadQueries()
    .build()
    .also { database = it }

  /** いまの DB と設定を zip に書き出して、そのバイト列を返す。 */
  private fun exportBytes(db: PathlyDatabase): ByteArray {
    val snapshot = File(workDir, "snapshot.db")
    BackupArchive.snapshot(db.openHelper.writableDatabase, snapshot)
    val out = ByteArrayOutputStream()
    BackupArchive.write(
      out,
      BackupArchive.manifest("com.pathly.test", "0.0.0", 1, PathlyDatabase.VERSION, 1_700_000_000_000),
      snapshot,
      BackupArchive.settingsToJson(context, PREFS),
    )
    return out.toByteArray()
  }

  private fun extract(bytes: ByteArray, name: String): File = File(workDir, name).also {
    BackupArchive.extract(ByteArrayInputStream(bytes), it)
  }

  @Test
  fun exportThenApplyRestoresDatabaseAndSettings() = runBlocking {
    val db = openDatabase()
    db.gpsTrackDao().insertTrack(GpsTrackEntity(startTime = Date(), isActive = false))
    db.gpsTrackDao().insertTrack(GpsTrackEntity(startTime = Date(), isActive = false))
    context.getSharedPreferences(PREFS[0], Context.MODE_PRIVATE).edit(commit = true) {
      putInt("interval", 30)
      putString("accuracy", "high")
      putBoolean("show", true)
      putLong("big", 1L shl 40)
      putFloat("ratio", 0.5f)
    }
    context.getSharedPreferences(PREFS[1], Context.MODE_PRIVATE).edit(commit = true) { putInt("generation", 2) }

    val bytes = exportBytes(db)

    // 書き出したあとにデータと設定を変える（読み込めば書き出した時点に戻るはず）。
    db.gpsTrackDao().insertTrack(GpsTrackEntity(startTime = Date(), isActive = false))
    context.getSharedPreferences(PREFS[0], Context.MODE_PRIVATE).edit(commit = true) {
      putInt("interval", 5)
      putString("added_later", "x")
    }
    assertEquals(3, db.gpsTrackDao().getTrackListRows().first().size)

    val candidate = extract(bytes, "candidate")
    val summary = BackupArchive.inspect(candidate, PathlyDatabase.VERSION)
    // 書き出した時点（経路 2 件）の件数。今の版にある表はすべて数えられる。
    assertEquals(BackupCounts(tracks = 2, points = 0, stops = 0, places = 0, wishlist = 0, visited = 0, fulfilledWishes = 0, plans = 0, photos = 0), summary.counts)
    assertEquals(PathlyDatabase.VERSION, summary.databaseVersion)
    assertEquals(1_700_000_000_000, summary.exportedAtMillis)

    // 差し替えは DB を閉じた状態（＝次の起動の最初）で行う。
    db.close()
    database = null
    val pending = File(workDir, "pending")
    assertTrue(candidate.renameTo(pending))
    assertTrue(BackupArchive.applyPending(context, pending, DB_NAME, PREFS))
    assertFalse("予約は消える", pending.exists())

    val reopened = openDatabase()
    assertEquals(2, reopened.gpsTrackDao().getTrackListRows().first().size)
    val settings = context.getSharedPreferences(PREFS[0], Context.MODE_PRIVATE)
    assertEquals(30, settings.getInt("interval", 0))
    assertEquals("high", settings.getString("accuracy", null))
    assertEquals(true, settings.getBoolean("show", false))
    assertEquals(1L shl 40, settings.getLong("big", 0))
    assertEquals(0.5f, settings.getFloat("ratio", 0f))
    assertFalse("書き出しに無いキーは消える", settings.contains("added_later"))
    assertEquals(2, context.getSharedPreferences(PREFS[1], Context.MODE_PRIVATE).getInt("generation", 0))
  }

  @Test
  fun exportThenApplyRestoresPhotoRecords() = runBlocking {
    val db = openDatabase()
    val track = GpsTrackEntity(startTime = Date(), isActive = false)
    db.gpsTrackDao().insertTrack(track)
    val photo = TrackPhotoEntity(id = uuid(2), trackId = track.id, stopId = uuid(1), takenAt = Date(1_700_000_000_000), contentHash = "hash")
    db.trackPhotoDao().insert(listOf(photo))

    val bytes = exportBytes(db)
    db.trackPhotoDao().delete(listOf(photo.id))

    val candidate = extract(bytes, "candidate")
    assertEquals(1, BackupArchive.inspect(candidate, PathlyDatabase.VERSION).counts.photos)
    db.close()
    database = null
    val pending = File(workDir, "pending")
    assertTrue(candidate.renameTo(pending))
    assertTrue(BackupArchive.applyPending(context, pending, DB_NAME, PREFS))

    assertEquals(photo, openDatabase().trackPhotoDao().ofTracks(listOf(track.id)).single())
  }

  @Test
  fun exportThenApplyRestoresPlansWithTheirRowsDraftsLinkedTracksAndHistory() = runBlocking {
    val db = openDatabase()
    val placeId = PlaceEntity(name = "店", latitude = 35.0, longitude = 135.0).also { db.placeAggregateDao().insertPlace(it) }.id
    val planDao = db.planDao()
    val planId = PlanEntity(title = "旅行", note = "メモ", startDate = 20_000, dayCount = 2).also { planDao.insertPlan(it) }.id
    val items = listOf(
      PlanItemEntity(planId = planId, dayIndex = 1, position = 0, placeId = placeId, plannedTime = 10 * 60, stayMinutes = 90),
      PlanItemEntity(planId = planId, dayIndex = 2, position = 0, title = "昼ごはん", note = "駅前"),
    )
    planDao.insertItems(items)
    val draftOfPlan = PlanDraftEntity(planId = planId, json = "{\"draft\":1}").also { planDao.insertDraft(it) }.id
    planDao.insertDraft(PlanDraftEntity(json = "{\"draft\":2}"))
    // 結び付いた経路（v23）。
    val trackId = GpsTrackEntity(startTime = Date(0), endTime = Date(1), isActive = false).also { db.gpsTrackDao().insertTrack(it) }.id
    planDao.insertPlanTracks(listOf(PlanTrackEntity(trackId = trackId, planId = planId, source = "START")))
    // 状態と変更の履歴（v24）。
    planDao.updatePlan(planDao.getPlan(planId)!!.copy(status = "CANCELLED", statusChangedAt = Date(5)))
    val versionId = PlanVersionEntity(planId = planId, createdAt = Date(3), json = "{\"v\":1}").also { planDao.insertVersion(it) }.id
    val change = PlanStatusChangeEntity(planId = planId, changedAt = Date(5), status = "CANCELLED", reason = "MANUAL", versionId = versionId)
    planDao.insertStatusChange(change)

    val bytes = exportBytes(db)

    // 書き出したあとに計画を消す（読み込めば書き出した時点に戻るはず）。
    // 下書きは別の集約なので、計画より先に消す（v28 の外部キーはコミットのときに確かめる）。
    planDao.deleteDraft(draftOfPlan)
    planDao.deletePlan(planId)
    assertEquals(null, planDao.getPlan(planId))

    val candidate = extract(bytes, "candidate")
    assertEquals(1, BackupArchive.inspect(candidate, PathlyDatabase.VERSION).counts.plans)

    db.close()
    database = null
    val pending = File(workDir, "pending")
    assertTrue(candidate.renameTo(pending))
    assertTrue(BackupArchive.applyPending(context, pending, DB_NAME, PREFS))

    val restored = openDatabase().planDao()
    val plan = restored.getPlan(planId)!!
    assertEquals("旅行", plan.title)
    assertEquals("メモ", plan.note)
    assertEquals(20_000L, plan.startDate)
    assertEquals(2, plan.dayCount)
    assertEquals(items.sortedBy { it.dayIndex }, restored.getItems(planId).sortedBy { it.dayIndex })
    assertEquals("場所の行は場所に結び付いたまま", "店", restored.getItemsWithPlace(planId).first().placeName)
    assertEquals("{\"draft\":1}", restored.getDraftOfPlan(planId)?.json)
    assertEquals(listOf("{\"draft\":2}"), restored.observeDrafts().first().filter { it.planId == null }.map { it.json })
    assertEquals("結び付いた経路も戻る", listOf(PlanTrackEntity(trackId = trackId, planId = planId, source = "START")), restored.getPlanTracks(planId))
    assertEquals("状態も戻る", "CANCELLED", plan.status)
    assertEquals(listOf("{\"v\":1}"), restored.getVersions(planId).map { it.json })
    assertEquals("状態の変化も戻る", listOf("CANCELLED" to versionId), restored.getStatusChanges(planId).map { it.status to it.versionId })
  }

  @Test
  fun applyWithoutPendingDoesNothing() {
    assertFalse(BackupArchive.applyPending(context, File(workDir, "none"), DB_NAME, PREFS))
  }

  @Test
  fun newerDatabaseVersionIsRejected() {
    val db = openDatabase()
    val bytes = exportBytes(db)
    val candidate = extract(bytes, "candidate")
    // 今のアプリより新しい版で書き出されたことにする。
    SQLiteDatabase.openDatabase(File(candidate, BackupArchive.ENTRY_DATABASE).path, null, SQLiteDatabase.OPEN_READWRITE)
      .use { it.version = PathlyDatabase.VERSION + 1 }

    assertRejected(BackupException.Reason.NEWER_VERSION) { BackupArchive.inspect(candidate, PathlyDatabase.VERSION) }
  }

  @Test
  fun fileThatIsNotABackupIsRejected() {
    val candidate = extract("not a zip".toByteArray(), "candidate")
    assertRejected(BackupException.Reason.NOT_A_BACKUP) { BackupArchive.inspect(candidate, PathlyDatabase.VERSION) }
  }

  @Test
  fun unknownFormatVersionIsRejected() {
    val db = openDatabase()
    val candidate = extract(exportBytes(db), "candidate")
    File(candidate, BackupArchive.ENTRY_MANIFEST).writeText("""{"formatVersion": 999}""")
    assertRejected(BackupException.Reason.UNSUPPORTED_FORMAT) { BackupArchive.inspect(candidate, PathlyDatabase.VERSION) }
  }

  private fun assertRejected(expected: BackupException.Reason, block: () -> Unit) {
    try {
      block()
      fail("Expected $expected")
    } catch (e: BackupException) {
      assertEquals(expected, e.reason)
    }
  }

  private companion object {
    const val DB_NAME = "backup_archive_test_db"
    val PREFS = listOf("backup_archive_test_settings", "backup_archive_test_maintenance")
  }
}
