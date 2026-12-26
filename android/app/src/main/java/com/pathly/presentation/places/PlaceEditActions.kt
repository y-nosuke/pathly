package com.pathly.presentation.places

import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.presentation.common.NearbyRegisterPrompt
import com.pathly.presentation.common.failureMessage
import com.pathly.presentation.plans.inPlanListOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 場所の登録・編集・削除・まとめる（場所の編集シートと地図からの登録の裏側）。
 * 場所タブ・記録画面・経路詳細で共有する（入口が違っても、できること・出る文言が変わらないように）。
 *
 * 近くに既存の場所があるときの確認待ち（[nearbyRegisterPrompt]）と削除の取り消し（[deleteUndo]）はこの部品が持つ。
 * 画面ごとに違うところは持ち主の ViewModel から受ける:
 * - [shownOnMap]: 近接確認で「地図に見えている」とみなす場所（押した時点の条件で判断する）。引数は場所詳細の地図から
 *   登録するときの、その場所（主マーカーで見えている）。
 * - [placeNameOf]: 削除の取り消しのスナックバーに出す名前。
 * - [onMessage]・[onError]: 結果の一言と失敗を出す先（画面ごとに出し方が違う）。
 * - [onRegistered]: 登録（既存の場所への相乗り・近接確認での紐付けも含む）で使うことになった場所。計画の詳細は
 *   これを計画に足す（→ docs/specs/plans.md の「場所を足す」）。
 * - [onRegisterCancelled]: 近接確認を閉じて、登録しなかった。
 */
class PlaceEditActions internal constructor(
  private val scope: CoroutineScope,
  private val placeEditUseCase: PlaceEditUseCase,
  private val placeQueries: PlaceQueries,
  private val planQueries: PlanQueries,
  private val placeSearch: PlaceSearch,
  private val shownOnMap: (mainPlaceId: Uuid?) -> (RegisteredPlace) -> Boolean,
  private val placeNameOf: (placeId: Uuid) -> String?,
  private val onMessage: (String) -> Unit,
  private val onError: (String) -> Unit,
  private val onRegistered: (placeId: Uuid) -> Unit = {},
  private val onRegisterCancelled: () -> Unit = {},
) : PlaceEditUi {
  private val _nearbyRegisterPrompt = MutableStateFlow<NearbyRegisterPrompt?>(null)

  /** 空き地点の登録で近くに既存の場所が見つかったときの確認待ち（紐付け/新規をユーザーが選ぶ）。 */
  override val nearbyRegisterPrompt: StateFlow<NearbyRegisterPrompt?> = _nearbyRegisterPrompt.asStateFlow()

  private val _deleteUndo = MutableStateFlow(PlaceDeleteUndo())

  /** 場所を削除した（まとめた）直後の取り消し待ち（スナックバーで「取り消す」を出す）。 */
  override val deleteUndo: StateFlow<PlaceDeleteUndo> = _deleteUndo.asStateFlow()

  /** 失敗を [onError] に出す。成功したかどうかは呼び出し側で [onMessage] などに出す。 */
  private fun launchCatching(failure: String, block: suspend () -> Unit) {
    scope.launch {
      try {
        block()
      } catch (e: Exception) {
        onError(failureMessage(failure, e))
      }
    }
  }

  // ---- 登録 ----

  /**
   * 地図タップ・検索からの場所登録。近くに既存の場所があれば登録せず確認待ちにする。
   * 「登録済みの場所」を地図に表示中なら、ユーザーは既存を見たうえでの操作なので確認しない。
   * [knownDetails] は検索結果のように施設情報を取得済みのとき（Google を引き直さない）。
   */
  override fun registerPlaceWithNearbyCheck(
    latitude: Double,
    longitude: Double,
    name: String?,
    wishlist: Boolean,
    priority: Priority,
    visited: Boolean,
    memo: String?,
    facility: PickedFacility?,
    knownDetails: PlaceSearchResult?,
    mainPlaceId: Uuid?,
  ) {
    // 押した時点の条件で判断する。
    val isShownOnMap = shownOnMap(mainPlaceId)
    launchCatching(REGISTER_FAILED) {
      val result = placeEditUseCase.registerWithNearbyCheck(
        latitude,
        longitude,
        name,
        wishlist,
        priority,
        visited,
        memo,
        facility,
        isShownOnMap = isShownOnMap,
        knownDetails = knownDetails,
      )
      when (result) {
        is PlaceEditUseCase.RegisterResult.NearbyFound ->
          _nearbyRegisterPrompt.value = NearbyRegisterPrompt(result.nearby, latitude, longitude, name, wishlist, priority, visited, memo)

        is PlaceEditUseCase.RegisterResult.Registered -> {
          // 名前を付けていなければ施設名で知らせる（どこを登録したか分かるように）。
          onMessage(registeredMessage(result.alreadyExisted, name?.ifBlank { null } ?: facility?.name))
          onRegistered(result.placeId)
        }
      }
    }
  }

  /** 近接確認で「この場所に紐付け」を選んだとき: 既存 place に行きたい/メモを反映する（新規は作らない）。 */
  override fun confirmNearbyLink() {
    val prompt = _nearbyRegisterPrompt.value ?: return
    _nearbyRegisterPrompt.value = null
    launchCatching("紐付けられませんでした") {
      placeEditUseCase.linkToExisting(prompt.nearby.placeId, prompt.wishlist, prompt.priority, prompt.visited, prompt.memo)
      onMessage("この場所に紐付けました")
      onRegistered(prompt.nearby.placeId)
    }
  }

  /** 近接確認で「新規で登録」を選んだとき。座標同定せず必ず新しい場所を作る。 */
  override fun confirmNearbyNew() {
    val prompt = _nearbyRegisterPrompt.value ?: return
    _nearbyRegisterPrompt.value = null
    launchCatching(REGISTER_FAILED) {
      val reg = placeEditUseCase.register(
        prompt.latitude,
        prompt.longitude,
        prompt.name,
        prompt.wishlist,
        prompt.priority,
        prompt.visited,
        prompt.memo,
        facility = null,
        forceNewPlace = true,
      )
      onMessage(registeredMessage(reg.alreadyExisted, prompt.name))
      onRegistered(reg.placeId)
    }
  }

  override fun dismissNearbyPrompt() {
    if (_nearbyRegisterPrompt.value == null) return
    _nearbyRegisterPrompt.value = null
    onRegisterCancelled()
  }

  // ---- 編集 ----

  /** 編集シートで既存 place を購読する（保存しても値が古くならない）。 */
  override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = placeQueries.observePlace(placeId)

  /** その場所を含むお出掛けの一覧（編集シートの訪問履歴）。 */
  override fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>> = placeQueries.observeVisits(placeId)
  override fun wishHistoryFor(placeId: Uuid): Flow<List<WishHistoryEntry>> = placeQueries.observeWishHistory(placeId)
  override fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>> = planQueries.observePlansUsingPlace(placeId).map { it.inPlanListOrder(LocalDate.now()) }

  /**
   * 編集を一括で保存する（名前・メモ・行きたい・優先度・訪問済み・Google 施設の紐付けを差分適用。1 つのトランザクション → adr/0066）。
   * 書き終えたら（失敗も）[onDone] に結果を渡す。同じ施設の場所が既にあって紐付けを断られたときは、編集部が選択肢のダイアログを出す（→ adr/0037）。
   */
  override fun savePlaceEdits(item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) {
    scope.launch {
      val outcome = try {
        val result = placeEditUseCase.saveEdits(
          item,
          edits.name,
          edits.note,
          edits.wishlist,
          edits.priority,
          edits.visited,
          edits.link,
          edits.wishVisit,
          edits.undoFulfillmentId,
        )
        when {
          // 選んだ立ち寄りが無くなっていた。ほかの編集は入ったが、溜めた「行った」は残して選び直してもらう（→ adr/0082）。
          result.visitRefused -> {
            onError(VISIT_STOP_GONE)
            PlaceSaveOutcome.Failed
          }

          // 行きたいに戻す回が、その間にもう戻せなくなっていた（ほかで行きたいに入れ直した など → adr/0082）。
          result.undoRefused -> {
            onError(UNDO_FULFILLMENT_REFUSED)
            PlaceSaveOutcome.Failed
          }

          else -> {
            onMessage(if (result.fulfilledAgain) FULFILLED_AGAIN else "保存しました")
            when {
              result.linkRefused -> PlaceSaveOutcome.LinkRefused
              result.fulfilledAgain -> PlaceSaveOutcome.FulfilledAgain
              else -> PlaceSaveOutcome.Saved
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        onError(failureMessage(SAVE_FAILED, e))
        PlaceSaveOutcome.Failed
      }
      onDone(outcome)
    }
  }

  override suspend fun loadPlaceHoldingFacility(googlePlaceId: String, exceptPlaceId: Uuid): SameFacilityPlace? = placeQueries.loadPlaceHoldingFacility(googlePlaceId, exceptPlaceId)

  override suspend fun registeredPlaceFor(facility: PickedFacility): SameFacilityPlace? = placeEditUseCase.findRegistered(facility)

  /** 場所シートのプレビュー用: 施設の ID から施設情報（カテゴリ等）を取得する。 */
  override suspend fun fetchPoiDetails(lookupId: String): PlaceSearchResult? = placeSearch.fetch(lookupId)

  /** 「Googleで情報を取得」・選び直し: 座標の近くの POI 候補を取得する。 */
  override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = placeSearch.nearbyPois(latitude, longitude)

  /** 「Googleで情報を取得」の名前検索フォールバック: キーワード候補を返す（座標がずれて周辺に出ない施設用）。 */
  override suspend fun predictPlaces(query: String): List<PlacePrediction> = placeSearch.predict(query)

  /** 名前検索で選んだ候補を、座標つきの施設情報に確定する。 */
  override suspend fun fetchPlaceResult(placeId: String): PlaceSearchResult? = placeSearch.fetch(placeId)

  // ---- 削除・まとめる ----

  /**
   * 場所そのものを削除する（行きたい登録・解決ログも一緒に消える）。確認ダイアログは出さず即時削除し、
   * スナックバーの「取り消す」（[undoDelete]）で戻せる。
   */
  override fun deletePlace(placeId: Uuid) {
    val name = placeNameOf(placeId)
    launchCatching("削除できませんでした") {
      when (val result = placeEditUseCase.deletePlace(placeId)) {
        is DeletePlaceUseCase.Result.Deleted -> _deleteUndo.update { it.deleted(name, result.undoToken) }

        // 立ち寄りのある場所は消すボタンを出さないので、ふつうは起きない（画面が古いまま押された など）。
        DeletePlaceUseCase.Result.HasStops -> onError("立ち寄りのある場所は削除できません")

        DeletePlaceUseCase.Result.NotFound -> Unit
      }
    }
  }

  /** 削除の通知を出し終えた（画面に戻るたび再表示しないよう消化する）。 */
  override fun consumeDeleteUndo() {
    _deleteUndo.update { it.shown() }
  }

  /** 直近の削除・まとめを取り消して元に戻す（スナックバーの「取り消す」）。もっと新しい控えがあれば何もしない。 */
  override fun undoDelete(undoToken: UndoToken) {
    launchCatching("取り消せませんでした") {
      if (!placeEditUseCase.undo(undoToken)) onError("元に戻せませんでした（その後に変更がありました）")
    }
  }

  /** 同じ施設と分かった場所を相手にまとめる（→ adr/0037）。削除と同じスナックバーの「取り消す」で戻せる。 */
  fun mergeIntoSameFacility(item: PlaceListItem, other: SameFacilityPlace) {
    mergeIntoSameFacility(item.place.id, item.displayName, other)
  }

  /** [placeId] を相手 [other] にまとめる（場所シートの編集部・同じ施設の確認待ちのダイアログの両方から）。 */
  override fun mergeIntoSameFacility(placeId: Uuid, placeName: String?, other: SameFacilityPlace) {
    launchCatching("まとめられませんでした") {
      placeEditUseCase.mergeIntoSameFacility(placeId, other.placeId)?.let { undoToken ->
        _deleteUndo.update { it.merged(placeName, other.name, undoToken) }
      }
    }
  }

  /** 手でまとめる相手の候補（場所の編集の「ほかの場所とまとめる」）。近くのほかの場所を近い順に返す。 */
  override suspend fun mergeCandidates(item: PlaceListItem): List<PlaceWithDistance> = placeEditUseCase.findMergeCandidates(item)

  /** 同じ施設の相手がいても、施設情報なしで別の場所として残す（→ adr/0037）。二度と聞かない。 */
  override fun keepAsSeparatePlace(placeId: Uuid) {
    launchCatching(SAVE_FAILED) {
      placeEditUseCase.keepAsSeparatePlace(placeId)
      onMessage("別の場所として残しました")
    }
  }

  private fun registeredMessage(alreadyExisted: Boolean, name: String?): String = if (alreadyExisted) {
    "この場所は登録済みです"
  } else {
    "「${name?.ifBlank { null } ?: "場所"}」を登録しました"
  }

  private companion object {
    const val REGISTER_FAILED = "場所を登録できませんでした"
    const val SAVE_FAILED = "保存できませんでした"
    const val FULFILLED_AGAIN = "保存しました。行きたいに入れた後の立ち寄りがあるので、「行った」になりました"
    const val UNDO_FULFILLMENT_REFUSED = "行きたいに戻せませんでした（その間にほかで変わりました）"
    const val VISIT_STOP_GONE = "選んだ立ち寄りが無くなっていたので、行ったにしていません。選び直してください"
  }
}
