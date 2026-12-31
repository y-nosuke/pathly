package com.pathly.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pathly.data.local.converter.DateConverter
import com.pathly.data.local.converter.UuidConverter
import com.pathly.data.local.dao.GooglePlaceCategoryDao
import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.GpsPointDao
import com.pathly.data.local.dao.GpsTrackDao
import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.dao.PlaceAggregateDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.dao.RecordingDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.StopWeatherDao
import com.pathly.data.local.dao.TrackAggregateDao
import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.dao.VisitedPlaceDao
import com.pathly.data.local.dao.WishlistDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.GoogleMapPoiEntity
import com.pathly.data.local.entity.GooglePlaceCategoryEntity
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.OriginalEntity
import com.pathly.data.local.entity.OutboxEventEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.PlanDraftEntity
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.data.local.entity.PlanTrackEntity
import com.pathly.data.local.entity.PlanVersionEntity
import com.pathly.data.local.entity.RecordingEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.local.entity.StopWeatherEntity
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import com.pathly.data.local.migration.DatabaseMigrations
import com.pathly.util.Logger

@Database(
  entities = [
    GpsTrackEntity::class,
    GpsPointEntity::class,
    PlaceEntity::class,
    StopEntity::class,
    StopWeatherEntity::class,
    SmoothedPointEntity::class,
    PlaceResolutionEntity::class,
    GooglePlaceEntity::class,
    GooglePlaceCategoryEntity::class,
    GoogleMapPoiEntity::class,
    WishlistEntity::class,
    VisitedPlaceEntity::class,
    WishlistFulfillmentEntity::class,
    PlanEntity::class,
    PlanItemEntity::class,
    PlanDraftEntity::class,
    PlanTrackEntity::class,
    PlanVersionEntity::class,
    PlanStatusChangeEntity::class,
    RecordingEntity::class,
    OutboxEventEntity::class,
    TrackPhotoEntity::class,
    OriginalEntity::class,
  ],
  version = PathlyDatabase.VERSION,
  exportSchema = true,
)
@TypeConverters(DateConverter::class, UuidConverter::class)
abstract class PathlyDatabase : RoomDatabase() {

  abstract fun gpsTrackDao(): GpsTrackDao
  abstract fun gpsPointDao(): GpsPointDao
  abstract fun placeDao(): PlaceDao
  abstract fun placeAggregateDao(): PlaceAggregateDao
  abstract fun stopDao(): StopDao
  abstract fun stopWeatherDao(): StopWeatherDao
  abstract fun trackAggregateDao(): TrackAggregateDao
  abstract fun smoothedPointDao(): SmoothedPointDao
  abstract fun placeResolutionDao(): PlaceResolutionDao
  abstract fun googlePlaceDao(): GooglePlaceDao
  abstract fun googlePlaceCategoryDao(): GooglePlaceCategoryDao
  abstract fun wishlistDao(): WishlistDao
  abstract fun visitedPlaceDao(): VisitedPlaceDao
  abstract fun wishlistFulfillmentDao(): WishlistFulfillmentDao
  abstract fun planDao(): PlanDao
  abstract fun recordingDao(): RecordingDao
  abstract fun outboxDao(): OutboxDao
  abstract fun trackPhotoDao(): TrackPhotoDao
  abstract fun originalDao(): OriginalDao

  companion object {
    const val DATABASE_NAME = "pathly_database"

    /** スキーマのバージョン。上げるときは DatabaseMigrations にマイグレーションを足す。 */
    const val VERSION = 39
    private val logger = Logger("PathlyDatabase")

    @Volatile
    @Suppress("ktlint:standard:property-naming")
    private var INSTANCE: PathlyDatabase? = null

    fun getInstance(context: Context): PathlyDatabase = INSTANCE ?: synchronized(this) {
      val instance = createDatabase(context)
      INSTANCE = instance
      instance
    }

    private fun createDatabase(context: Context): PathlyDatabase {
      logger.i("Creating PathlyDatabase instance")

      return Room.databaseBuilder(
        context.applicationContext,
        PathlyDatabase::class.java,
        DATABASE_NAME,
      )
        // マイグレーション設定（破壊的フォールバックは行わない。
        // スキーマ変更時は DatabaseMigrations に正式なマイグレーションを追加すること）
        .addMigrations(*DatabaseMigrations.ALL_MIGRATIONS)
        // データベースコールバック設定
        .addCallback(object : RoomDatabase.Callback() {
          override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            logger.i("Database created successfully")
          }

          override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            logger.d("Database opened, version: ${db.version}")

            try {
              // WALモードを有効化（パフォーマンス向上）
              val walCursor = db.query("PRAGMA journal_mode = WAL")
              walCursor.close()

              // 外部キー制約を有効化
              val fkCursor = db.query("PRAGMA foreign_keys = ON")
              fkCursor.close()

              logger.d("Database pragmas configured successfully")
            } catch (e: Exception) {
              logger.w("Failed to configure database pragmas, continuing without them", e)
            }

            // データベース統計を取得
            logDatabaseStats(db)
          }
        })
        .build()
    }

    /**
     * データベース統計情報をログ出力
     */
    private fun logDatabaseStats(db: SupportSQLiteDatabase) {
      try {
        val cursor = db.query("SELECT COUNT(*) FROM gps_tracks")
        if (cursor.moveToFirst()) {
          val trackCount = cursor.getInt(0)
          logger.i("Database stats: $trackCount tracks")
        }
        cursor.close()
      } catch (e: Exception) {
        logger.e("Failed to log database stats", e)
      }
    }
  }
}
