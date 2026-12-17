package com.pathly.presentation.tracking

import com.pathly.data.tracking.TrackingController
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.RecordingUseCase
import com.pathly.presentation.common.failureMessage
import com.pathly.util.DateFormatters
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.uuid.Uuid

/** 記録の開始・停止・復帰の状態（[RecordingControl] が持つ）。 */
data class RecordingControlState(
  val isTracking: Boolean = false,
  /** 停止を押してから保存（確定）が終わるまで。ローディングを出してバックを塞ぐ。 */
  val isFinalizing: Boolean = false,
  val hasLocationPermission: Boolean = false,
  val currentTrackId: Uuid? = null,
  // 端末の位置情報が OFF で開始できなかった。「位置情報の設定を開く」付きの案内を出し、
  // 設定から戻って ON になっていれば下ろす（エラーのメッセージとは別に持つ）。
  val isLocationDisabled: Boolean = false,
  val currentLocation: LocationInfo? = null,
  val locationCount: Int = 0,
  val currentTrack: TrackView? = null,
  // アプリ更新やクラッシュで中断され、再開/完了の確認待ちになっているトラック
  val interruptedTrack: TrackView? = null,
  // 電池の最適化を無効化済みか（バックグラウンド記録の安定性に影響）。既定はtrueで案内を出さない
  val isIgnoringBatteryOptimizations: Boolean = true,
)

data class LocationInfo(
  val latitude: Double,
  val longitude: Double,
  val accuracy: Float,
  val timestamp: String,
)

/**
 * 記録画面の記録の開始・停止・中断からの再開と、端末の状態（権限・位置情報・電池の最適化）の確かめ直し。
 * サービスとのやり取りは [TrackingController] を通す。
 *
 * @param setError 画面の下に出すエラー（null で下ろす）。ViewModel の状態に書く。
 */
class RecordingControl(
  private val scope: CoroutineScope,
  private val trackingController: TrackingController,
  private val trackQueries: TrackQueries,
  private val recordingUseCase: RecordingUseCase,
  private val setError: (String?) -> Unit,
) {
  private val logger = Logger("RecordingControl")

  private val _state = MutableStateFlow(RecordingControlState())
  val state: StateFlow<RecordingControlState> = _state.asStateFlow()

  init {
    scope.launch { reconcileTrackingState() }
    checkLocationPermission()
    observeActiveTrack()
    observeLocationUpdates()
    observeUnexpectedDisconnect()
    observeFinalizing()
  }

  /**
   * サービスが予期せず切れたとき（サービスだけが落ちてプロセスは生きている状況）の後始末。
   *
   * **記録中のトラックは閉じない。** 以前はここで finishTrack していたが、それだと
   * START_STICKY による自己回復を自分で壊していた。サービスが再起動すると
   * restoreTrackingIfNeeded() が「アクティブなトラックがあれば続きを記録する」判断を
   * するのに、その手前でトラックを完了にしてしまうと対象が無くなり、再起動した
   * サービスはそのまま止まってしまう。
   *
   * 代わりに、OS がサービスを作り直す余地を与えてから実際の状態と突き合わせる。
   * 復帰していれば記録中に戻し、していなければ「中断された記録」としてユーザーに
   * 再開／完了を選ばせる（起動時と同じ導線）。
   */
  private fun observeUnexpectedDisconnect() {
    scope.launch {
      trackingController.unexpectedDisconnect.collect {
        logger.w("Service disconnected unexpectedly; leaving the track open for recovery")
        // 記録中表示だけ一旦下ろす。currentTrackId は残す（トラックはまだ生きており、
        // 地図の軌跡や立ち寄りの購読を切らないため）。
        _state.update { it.copy(isTracking = false) }
        delay(SERVICE_RESTART_GRACE_MS)
        reconcileTrackingState()
      }
    }
  }

  /**
   * 保存（確定）中かをサービスから受け取る。停止を押してから確定が終わるまでの間、
   * 画面はローディングを出してバックを塞ぐ（→ adr/0021）。
   */
  private fun observeFinalizing() {
    scope.launch {
      trackingController.isFinalizing.collect { finalizing ->
        _state.update { it.copy(isFinalizing = finalizing) }
      }
    }
  }

  /**
   * DB のアクティブトラックとサービスの生死を突き合わせて、記録状態を決め直す。
   * 画面の初期化時と、予期せぬ切断からの復帰判定で共用する。
   */
  private suspend fun reconcileTrackingState() {
    val activeTrack = trackQueries.loadActiveTrack()
    // サービスの実際の状態を読み直す（記録中なら接続も張り直す）。
    val serviceTracking = trackingController.reattach()

    when {
      // アクティブなトラックがない場合
      activeTrack == null -> _state.update { it.copy(isTracking = false, currentTrackId = null) }

      // 記録中プロセスが生存している → サービスに再接続して継続
      serviceTracking -> _state.update { it.copy(isTracking = true, currentTrackId = activeTrack.id) }

      // サービスが動いていないのにアクティブなトラックが残っている。
      // 前回の記録がアプリ更新やクラッシュで中断されたもの。
      // 再開するか完了にするかをユーザーに確認する。
      else -> _state.update { it.copy(isTracking = false, interruptedTrack = activeTrack) }
    }
  }

  fun start() {
    logger.d("start() called")
    // 開始できない理由があればサービスは起動せず、そのままエラーを出す
    // （起動してから失敗すると「記録中なのに何も記録されない」状態になるため）。
    trackingController.start()?.let { failure ->
      reportStartFailure(failure)
      return
    }
    setError(null)
    _state.update { it.copy(isTracking = true, isLocationDisabled = false) }
  }

  fun stop() {
    trackingController.stop()
    _state.update {
      it.copy(
        isTracking = false,
        currentTrackId = null,
        // 停止後に古い現在地が残って地図がそこへ寄るのを防ぐ
        currentLocation = null,
        locationCount = 0,
      )
    }
  }

  /** 中断されたトラックに続けて記録を再開する */
  fun resume() {
    val interrupted = _state.value.interruptedTrack ?: return
    trackingController.resume(interrupted.id)?.let { failure ->
      reportStartFailure(failure)
      return
    }
    setError(null)
    _state.update {
      it.copy(
        isTracking = true,
        currentTrackId = interrupted.id,
        interruptedTrack = null,
        isLocationDisabled = false,
      )
    }
  }

  /**
   * 開始できなかった理由を出す。位置情報 OFF は設定への導線を添えた専用の案内にするため
   * エラーのメッセージには載せない（他のエラーに上書きされてボタンだけ残るのを避ける）。
   */
  private fun reportStartFailure(failure: TrackingController.StartFailure) {
    when (failure) {
      TrackingController.StartFailure.MISSING_PERMISSION -> {
        setError("位置情報の権限が必要です")
        _state.update { it.copy(isLocationDisabled = false) }
      }

      // 前の失敗のメッセージ（権限が無い等）が残って案内と食い違わないよう下ろす。
      TrackingController.StartFailure.LOCATION_DISABLED -> {
        setError(null)
        _state.update { it.copy(isLocationDisabled = true) }
      }
    }
  }

  /** 端末の位置情報の設定画面を開く（位置情報 OFF で開始できなかったときの導線）。 */
  fun openLocationSettings() {
    trackingController.openLocationSettings()
  }

  /**
   * 位置情報 OFF のエラーを出しているとき、設定から戻って ON になっていればエラーを下ろす。
   * 記録は自動では始めない（開始は本人が押す）。
   */
  fun checkLocationEnabled() {
    if (!_state.value.isLocationDisabled || !trackingController.isLocationEnabled()) return
    _state.update { it.copy(isLocationDisabled = false) }
  }

  /**
   * 中断されたトラックを完了として履歴に保存する。
   *
   * 停止時と**同じ確定**（全点の再平滑化・立ち寄り検出）を通してから閉じる。ここを素通しで
   * 閉じると、確定できずに中断した経路が確定済みの顔で履歴に並んでしまう（→ adr/0021）。
   * サービスは動いていないので、確定中の表示はここで立てる。
   *
   * @param onFinished 終えたら、結び付いた計画を完了にするか聞く中身（聞かないなら null）を渡す。
   */
  fun finishInterrupted(onFinished: (PlanCompletePrompt?) -> Unit = {}) {
    val interrupted = _state.value.interruptedTrack ?: return
    scope.launch {
      _state.update { it.copy(isFinalizing = true, interruptedTrack = null) }
      try {
        val endTime = interrupted.points.lastOrNull()?.timestamp?.toInstant() ?: Instant.now()
        val finished = recordingUseCase.finish(TrackId(interrupted.id), endTime)
        onFinished(finished?.planCompletePrompt)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // 確定できなければ経路は記録中のまま残り、次に開いたときまた「再開する／完了にする」に出る。
        setError(failureMessage("記録を保存できませんでした", e))
      } finally {
        _state.update { it.copy(isTracking = false, currentTrackId = null, isFinalizing = false) }
      }
    }
  }

  fun updateLocationPermission(hasPermission: Boolean) {
    _state.update { it.copy(hasLocationPermission = hasPermission) }
  }

  fun checkLocationPermission() {
    updateLocationPermission(trackingController.hasRequiredPermissions())
  }

  /** 電池の最適化が無効化されているか（=バックグラウンドで制限されないか）を確認する */
  fun checkBatteryOptimization() {
    _state.update { it.copy(isIgnoringBatteryOptimizations = trackingController.isIgnoringBatteryOptimizations()) }
  }

  /**
   * 現在地と受信点数を購読して表示用に整える。以前はサービスへ接続できたときだけ購読を
   * 張っていたが、[TrackingController] が接続をまたいで値を保持するので、生成時に一度
   * 張れば足りる（接続前は null / 0 が流れるだけ）。
   */
  private fun observeLocationUpdates() {
    scope.launch {
      combine(trackingController.currentLocation, trackingController.locationCount) { location, count -> location to count }
        .collect { (location, count) ->
          _state.update {
            it.copy(
              currentLocation = location?.let { loc ->
                LocationInfo(
                  latitude = loc.latitude,
                  longitude = loc.longitude,
                  accuracy = loc.accuracy,
                  timestamp = DateFormatters.timeWithSeconds(java.util.Date(loc.time)),
                )
              },
              locationCount = count,
            )
          }
        }
    }
  }

  private fun observeActiveTrack() {
    scope.launch {
      trackQueries.observeActiveTrack().collect { activeTrack ->
        _state.update { it.copy(currentTrack = activeTrack, currentTrackId = activeTrack?.id) }
      }
    }
  }

  private companion object {
    /**
     * 予期せぬ切断のあと、状態を突き合わせるまでの待ち時間。
     * OS が START_STICKY でサービスを作り直す猶予を与えるため。短すぎると復帰前に
     * 「中断されました」を出してしまい、長すぎると記録中表示の復帰が遅れる。
     */
    const val SERVICE_RESTART_GRACE_MS = 5_000L
  }
}
