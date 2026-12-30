package com.pathly.di

import android.content.Context
import com.pathly.data.local.PathlyDatabase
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
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

  @Provides
  @Singleton
  fun providePathlyDatabase(@ApplicationContext context: Context): PathlyDatabase = PathlyDatabase.getInstance(context)

  @Provides
  fun provideGpsTrackDao(database: PathlyDatabase): GpsTrackDao = database.gpsTrackDao()

  @Provides
  fun provideGpsPointDao(database: PathlyDatabase): GpsPointDao = database.gpsPointDao()

  @Provides
  fun providePlaceDao(database: PathlyDatabase): PlaceDao = database.placeDao()

  @Provides
  fun providePlaceAggregateDao(database: PathlyDatabase): PlaceAggregateDao = database.placeAggregateDao()

  @Provides
  fun provideStopDao(database: PathlyDatabase): StopDao = database.stopDao()

  @Provides
  fun provideStopWeatherDao(database: PathlyDatabase): StopWeatherDao = database.stopWeatherDao()

  @Provides
  fun provideTrackAggregateDao(database: PathlyDatabase): TrackAggregateDao = database.trackAggregateDao()

  @Provides
  fun provideSmoothedPointDao(database: PathlyDatabase): SmoothedPointDao = database.smoothedPointDao()

  @Provides
  fun providePlaceResolutionDao(database: PathlyDatabase): PlaceResolutionDao = database.placeResolutionDao()

  @Provides
  fun provideOutboxDao(database: PathlyDatabase): OutboxDao = database.outboxDao()

  @Provides
  fun provideGooglePlaceDao(database: PathlyDatabase): GooglePlaceDao = database.googlePlaceDao()

  @Provides
  fun provideGooglePlaceCategoryDao(database: PathlyDatabase): GooglePlaceCategoryDao = database.googlePlaceCategoryDao()

  @Provides
  fun provideWishlistDao(database: PathlyDatabase): WishlistDao = database.wishlistDao()

  @Provides
  fun provideVisitedPlaceDao(database: PathlyDatabase): VisitedPlaceDao = database.visitedPlaceDao()

  @Provides
  fun provideWishlistFulfillmentDao(database: PathlyDatabase): WishlistFulfillmentDao = database.wishlistFulfillmentDao()

  @Provides
  fun providePlanDao(database: PathlyDatabase): PlanDao = database.planDao()

  @Provides
  fun provideTrackPhotoDao(database: PathlyDatabase): TrackPhotoDao = database.trackPhotoDao()

  @Provides
  fun provideOriginalDao(database: PathlyDatabase): OriginalDao = database.originalDao()

  @Provides
  fun provideRecordingDao(database: PathlyDatabase): RecordingDao = database.recordingDao()
}
