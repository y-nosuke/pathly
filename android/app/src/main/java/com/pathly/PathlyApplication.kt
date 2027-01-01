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
import com.pathly.data.originals.OriginalCleanup
import com.pathly.data.outbox.RoomOutbox
import com.pathly.data.settings.MaintenanceStore
import com.pathly.data.work.OutboxWorker
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.shared.TrackSmoother
import com.pathly.domain.usecase.TrackMaintenanceUseCase
import com.pathly.util.Logger
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PathlyApplication :
  Application(),
  OnMapsSdkInitializedCallback,
  Configuration.Provider {

  private val logger = Logger("PathlyApplication")

  // 起動時にアウトボックスを状態と突き合わせる（まだ引いていない名前・地域を積み直す → adr/0074）ためのスコープ。
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Inject
  lateinit var trackMaintenance: TrackMaintenanceUseCase

  @Inject
  lateinit var maintenanceStore: MaintenanceStore

  @Inject
  lateinit var workerFactory: HiltWorkerFactory

  @Inject
  lateinit var outbox: RoomOutbox

  @Inject
  lateinit var crashReportStore: CrashReportStore

  @Inject
  lateinit var originalUploads: OriginalUploads

  @Inject
  lateinit var originalCleanup: OriginalCleanup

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

    // 名前・地域をまだ引いていない場所の仕事をアウトボックスに積み直し、残っていれば処理を予約する（→ adr/0074）。
    // 取り消しで戻した場所・読み込んだファイルの場所のように、イベントを通らずに残ったものを拾う。
    // ネットワーク接続を制約にしているので、いま繋がっていなくても復帰した時点で走る。
    OutboxWorker.cancelLegacyWork(this)
    appScope.launch {
      originalCleanup.deleteOrphanCopies()
      outbox.reconcile()
    }

    // 送り残した写真の原本があれば、送られるようにする（読み込んだファイルの写真など）。
    originalUploads.ensureScheduled()

    // 保存済みのデータに対する一度きりの修復。距離を埋めてから補正点を作り直す順にする
    // （作り直しは距離も焼き直すので、逆だと二度手間になる）。
    appScope.launch {
      // v11 より前に記録した経路の総移動距離を埋める（対象が無ければ即終了する）。
      trackMaintenance.backfillMissingDistances()
      // 古い世代の補正で作った点を作り直す（→ adr/0022・adr/0096）。やり切れたときだけ世代を
      // 進めるので、途中で落ちたら、次の起動でやり直される。
      if (maintenanceStore.smoothingGeneration < TrackSmoother.GENERATION &&
        trackMaintenance.resmoothFinishedTracks()
      ) {
        maintenanceStore.smoothingGeneration = TrackSmoother.GENERATION
      }
    }
  }

  override fun onMapsSdkInitialized(renderer: MapsInitializer.Renderer) {
    // Maps SDK initialized successfully
  }
}
