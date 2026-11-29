package com.pathly

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.OnMapsSdkInitializedCallback
import com.google.android.libraries.places.api.Places
import com.pathly.data.backup.DataBackupManager
import com.pathly.data.crash.CrashHandler
import com.pathly.data.crash.CrashReportStore
import com.pathly.data.local.dao.PlaceRegionDao
import com.pathly.data.settings.MaintenanceStore
import com.pathly.data.work.PlaceNameCatchUpWorker
import com.pathly.data.work.PlaceRegionCatchUpWorker
import com.pathly.domain.model.TrackSmoother
import com.pathly.domain.repository.GpsTrackRepository
import com.pathly.domain.repository.PlanRepository
import com.pathly.util.Logger
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PathlyApplication :
  Application(),
  OnMapsSdkInitializedCallback,
  Configuration.Provider {

  private val logger = Logger("PathlyApplication")

  // オフライン記録などで未解決のまま残った立ち寄り場所を、起動時にまとめて名前解決する（キャッチアップ）ためのスコープ。
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Inject
  lateinit var gpsTrackRepository: GpsTrackRepository

  @Inject
  lateinit var maintenanceStore: MaintenanceStore

  @Inject
  lateinit var workerFactory: HiltWorkerFactory

  @Inject
  lateinit var placeRegionDao: PlaceRegionDao

  @Inject
  lateinit var crashReportStore: CrashReportStore

  @Inject
  lateinit var planRepository: PlanRepository

  /** WorkManager から Hilt でワーカーを組み立てるための設定。 */
  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder()
      .setWorkerFactory(workerFactory)
      .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.DEBUG else Log.INFO)
      .build()

  override fun onCreate() {
    // 落ちた原因を端末の中に残す（→ docs/specs/crash-reports.md）。この後で落ちたものを拾えるよう、いちばん最初に。
    CrashHandler.install(this)
    // 予約された読み込み（データの入れ替え）を、DB を誰かが開く前に済ませる。
    // super.onCreate() で Hilt が注入を始めるので、それより前でなければならない。
    DataBackupManager.applyPendingImport(this)
    super.onCreate()
    MapsInitializer.initialize(applicationContext, MapsInitializer.Renderer.LATEST, this)

    // OS に止められたときの記録に版を付けられるよう預け、前回までの異常な終わり方を取り込む。
    crashReportStore.recordVersion()
    appScope.launch { crashReportStore.refresh() }

    // Places SDK（New）。立ち寄り場所の命名に使う。キーが空なら初期化しない。
    val placesKey = BuildConfig.GOOGLE_MAPS_API_KEY
    if (placesKey.isNotBlank()) {
      Places.initializeWithNewPlacesApiEnabled(applicationContext, placesKey)
    } else {
      logger.w("GOOGLE_MAPS_API_KEY is blank; Places naming disabled")
    }

    // オフライン記録で未解決のまま残った立ち寄り場所の名前解決を予約する。
    // ネットワーク接続を制約にしているので、いま繋がっていなくても復帰した時点で走る。
    PlaceNameCatchUpWorker.enqueue(this)

    // 地域（都道府県・市区町村）をまだ引いていない場所が出てきたら、引くのを予約する（→ adr/0029）。
    // 場所は記録中にも増えるので、起動時だけでなく数を見続ける。0 → 1 以上に変わったときだけ予約する。
    appScope.launch {
      placeRegionDao.observeUnresolvedCount()
        .map { it > 0 }
        .distinctUntilChanged()
        .collect { hasUnresolved -> if (hasUnresolved) PlaceRegionCatchUpWorker.enqueue(this@PathlyApplication) }
    }

    // 計画の最後の日が過ぎたかを確かめる（最後の日が終わっても何も操作は起きないので、開いたときに → adr/0054）。
    appScope.launch {
      runCatching { planRepository.refreshStatuses() }.onFailure { logger.e("Failed to refresh plan statuses", it) }
    }

    // 保存済みのデータに対する一度きりの修復。距離を埋めてから補正点を作り直す順にする
    // （作り直しは距離も焼き直すので、逆だと二度手間になる）。
    appScope.launch {
      // v11 より前に記録した経路の総移動距離を埋める（対象が無ければ即終了する）。
      gpsTrackRepository.backfillMissingDistances()
      // 欠落をまたいで平均された補正点を作り直す（→ adr/0022）。やり切れたときだけ世代を
      // 進めるので、途中で落ちても記録中でも、次の起動でやり直される。
      if (maintenanceStore.smoothingGeneration < TrackSmoother.GENERATION &&
        gpsTrackRepository.resmoothGappedTracks()
      ) {
        maintenanceStore.smoothingGeneration = TrackSmoother.GENERATION
      }
    }
  }

  override fun onMapsSdkInitialized(renderer: MapsInitializer.Renderer) {
    // Maps SDK initialized successfully
  }
}
