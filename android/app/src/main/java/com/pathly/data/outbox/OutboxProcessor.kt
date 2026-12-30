package com.pathly.data.outbox

import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.entity.OutboxEventEntity
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.ResolvePlaceRegionUseCase
import com.pathly.util.Logger
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * アウトボックスの仕事を古い順に処理する（→ adr/0074）。結果を書くのも、済んだ仕事を消すのも、名前・地域のアプリケーションサービス
 * （[ResolvePlaceNameUseCase]・[ResolvePlaceRegionUseCase]）が同じトランザクションで行う。ここは順に渡すだけ。
 *
 * 途中でプロセスが止まっても、済んでいない仕事は表に残り、次に動いたときに拾う。
 */
@Singleton
class OutboxProcessor @Inject constructor(
  private val dao: OutboxDao,
  private val names: ResolvePlaceNameUseCase,
  private val regions: ResolvePlaceRegionUseCase,
) {

  /**
   * 無くなるまで処理する（処理している間に積まれた仕事も拾う）。
   *
   * @return 残した仕事が無ければ true。オフライン・通信の失敗で残したものがあれば false（呼び出し側が再試行する）。
   * この端末で地域を引けない（Geocoder が無い）仕事は、残すが再試行はしない（次の起動で予約し直す）。
   */
  suspend fun processAll(): Boolean {
    var afterId = 0L
    var retry = false
    var regionFailuresInARow = 0
    var regionsStopped = false
    var done = 0
    while (true) {
      val batch = dao.oldest(afterId, BATCH_SIZE)
      if (batch.isEmpty()) break
      for (event in batch) {
        afterId = event.id
        val placeId = PlaceId(checkNotNull(event.placeId))
        // 1 件が落ちても残りは続ける（落ちた仕事は残り、次の回に引き直す。毎回落ちる 1 件が後ろを止めないように）。
        try {
          when (event.type) {
            OutboxEventEntity.TYPE_RESOLVE_PLACE_NAME -> when (names.resolveDeferred(placeId)) {
              ResolvePlaceNameUseCase.Outcome.NOT_ATTEMPTED -> retry = true
              else -> done++
            }

            OutboxEventEntity.TYPE_RESOLVE_PLACE_REGION -> {
              // やめた後の地域の仕事は残す（再試行するかは、やめた理由のところで決めてある）。
              if (regionsStopped) continue
              when (regions.resolveDeferred(placeId)) {
                ResolvePlaceRegionUseCase.Outcome.DONE -> {
                  regionFailuresInARow = 0
                  done++
                }

                ResolvePlaceRegionUseCase.Outcome.FAILED -> {
                  retry = true
                  // 続けて失敗したら通信断などとみて、この回は地域を引くのをやめる（1 件のせいで残りが止まらないよう、それまでは続ける）。
                  if (++regionFailuresInARow >= MAX_REGION_FAILURES_IN_A_ROW) regionsStopped = true
                }

                ResolvePlaceRegionUseCase.Outcome.UNAVAILABLE -> regionsStopped = true
              }
              // 短い間に問い合わせを詰め込まない（Geocoder は回数の上限が公開されていない）。
              delay(REGION_LOOKUP_INTERVAL_MS)
            }

            else -> {
              // 知らない種類（新しい版で積んで、古い版に戻した など）は残して飛ばす。
              logger.w("Unknown outbox event type: ${event.type}")
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          logger.w("Outbox event ${event.id} (${event.type}) failed; will retry", e)
          retry = true
        }
      }
    }
    logger.i("Processed $done outbox events${if (retry) "; some are left to retry" else ""}")
    return !retry
  }

  internal companion object {
    const val BATCH_SIZE = 20
    const val REGION_LOOKUP_INTERVAL_MS = 200L
    const val MAX_REGION_FAILURES_IN_A_ROW = 3

    private val logger = Logger("OutboxProcessor")
  }
}
