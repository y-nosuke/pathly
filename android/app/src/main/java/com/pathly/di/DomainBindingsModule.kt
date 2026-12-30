package com.pathly.di

import com.pathly.data.crash.AndroidExitReasonSource
import com.pathly.data.crash.ExitReasonSource
import com.pathly.data.originals.S3OriginalStorage
import com.pathly.data.originals.StoredOriginalImages
import com.pathly.data.photos.MediaStorePhotoGallery
import com.pathly.data.places.GeocoderPlaceRegionLookup
import com.pathly.data.places.PlacesPlaceNameLookup
import com.pathly.data.places.PlacesTextSearcher
import com.pathly.data.repository.RoomPhotoStore
import com.pathly.data.repository.RoomPlaceQueries
import com.pathly.data.repository.RoomPlanLinkQueries
import com.pathly.data.repository.RoomPlanQueries
import com.pathly.data.repository.RoomStopQueries
import com.pathly.data.repository.RoomStopWeatherStore
import com.pathly.data.repository.RoomTrackQueries
import com.pathly.data.settings.PrefsAppSettings
import com.pathly.data.settings.PrefsOriginalStorageSettings
import com.pathly.data.weather.OpenMeteoForecasts
import com.pathly.data.weather.OpenMeteoHistory
import com.pathly.data.work.WorkManagerOriginalUploads
import com.pathly.domain.gateway.OriginalImages
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.gateway.WeatherHistory
import com.pathly.domain.photo.OriginalLedger
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.domain.weather.StopWeatherStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * domain の interface に data の実装を差す: 画面の読み出し（クエリ）・通信の窓口（`domain/gateway`）・設定・端末の情報。
 * 書き込みの側（Unit of Work・集約の Repository・ポリシーと、その中で使うクエリ）は [UnitOfWorkModule]。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DomainBindingsModule {

  @Binds
  @Singleton
  abstract fun bindPhotoGallery(gallery: MediaStorePhotoGallery): PhotoGallery

  // ---- クエリ ----

  @Binds
  @Singleton
  abstract fun bindTrackQueries(queries: RoomTrackQueries): TrackQueries

  @Binds
  @Singleton
  abstract fun bindStopQueries(queries: RoomStopQueries): StopQueries

  @Binds
  @Singleton
  abstract fun bindPlaceQueries(queries: RoomPlaceQueries): PlaceQueries

  @Binds
  @Singleton
  abstract fun bindPlanQueries(queries: RoomPlanQueries): PlanQueries

  @Binds
  @Singleton
  abstract fun bindPlanLinkQueries(queries: RoomPlanLinkQueries): PlanLinkQueries

  // ---- 通信の窓口 ----

  @Binds
  @Singleton
  abstract fun bindPlaceSearch(searcher: PlacesTextSearcher): PlaceSearch

  @Binds
  @Singleton
  abstract fun bindPlaceNameLookup(lookup: PlacesPlaceNameLookup): PlaceNameLookup

  @Binds
  @Singleton
  abstract fun bindPlaceRegionLookup(lookup: GeocoderPlaceRegionLookup): PlaceRegionLookup

  @Binds
  @Singleton
  abstract fun bindWeatherForecasts(forecasts: OpenMeteoForecasts): WeatherForecasts

  @Binds
  @Singleton
  abstract fun bindWeatherHistory(history: OpenMeteoHistory): WeatherHistory

  @Binds
  @Singleton
  abstract fun bindStopWeatherStore(store: RoomStopWeatherStore): StopWeatherStore

  @Binds
  @Singleton
  abstract fun bindPhotoStore(store: RoomPhotoStore): PhotoStore

  @Binds
  abstract fun bindOriginalLedger(store: RoomPhotoStore): OriginalLedger

  @Binds
  @Singleton
  abstract fun bindOriginalStorage(storage: S3OriginalStorage): OriginalStorage

  @Binds
  @Singleton
  abstract fun bindOriginalUploads(uploads: WorkManagerOriginalUploads): OriginalUploads

  @Binds
  abstract fun bindOriginalImages(images: StoredOriginalImages): OriginalImages

  // ---- 設定・端末の情報 ----

  @Binds
  @Singleton
  abstract fun bindOriginalStorageSettings(settings: PrefsOriginalStorageSettings): OriginalStorageSettings

  @Binds
  @Singleton
  abstract fun bindAppSettings(settings: PrefsAppSettings): AppSettings

  @Binds
  @Singleton
  abstract fun bindExitReasonSource(source: AndroidExitReasonSource): ExitReasonSource
}
