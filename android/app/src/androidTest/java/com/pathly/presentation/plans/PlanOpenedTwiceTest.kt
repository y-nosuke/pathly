package com.pathly.presentation.plans

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.repository.PlaceAggregateTestKit
import com.pathly.data.repository.RoomStopQueries
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.toContent
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.testing.newPlanDetail
import com.pathly.testing.uuid
import com.pathly.testing.withMemoAdded
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.uuid.Uuid

/**
 * 同じ計画の詳細を 2 つ開いて変える（→ docs/specs/plans.md の「保存と下書き」）。
 *
 * 計画タブで編集したままタブを移ると、その画面（ViewModel）は裏に残る。その間に記録画面の地図などから同じ計画を開いて変え、
 * 計画タブに戻る。下書きを開くと行の id が振り直されるので、模擬の DB では見えない。本物の Room で通す。
 */
@RunWith(AndroidJUnit4::class)
class PlanOpenedTwiceTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit
  private val opened = mutableListOf<PlanDetailViewModel>()

  @Before
  fun setup() {
    database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), PathlyDatabase::class.java).build()
    kit = PlaceAggregateTestKit(database)
  }

  @After
  fun tearDown() {
    runBlocking { opened.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
    database.close()
  }

  @Test
  fun savedInTheSecond_returningToTheFirst_doesNotDoubleTheRows() = runBlocking(Dispatchers.Main) {
    val planId = savedPlan()
    val first = editedAndHidden(planId)

    val second = open(planId)
    second.save()
    second.await("保存した") { it.draftId == null && !it.isSaving }
    // 裏に残った画面にも、保存した中身が届いてから戻る（届く前に戻ると、行が二重になる場面を通らない）。
    val saved = kit.planQueries.loadPlan(planId)!!
    first.await("保存した中身が届いた") { it.saved == saved }

    first.shown()
    first.await("読み直した") { it.draftId == null }
    assertEquals(listOf("朝食", "昼食"), first.edit.detail.labels)
    assertFalse(first.edit.hasUnsavedChanges)

    // もう一度離れても、二重の行の下書きを作らない。
    first.leaveByBack().let { assertEquals(PlanDetailEvent.Leave, it) }
    assertNull(kit.planQueries.loadDraft(planId, null))
    assertEquals(listOf("朝食", "昼食"), kit.planQueries.loadPlan(planId)!!.labels)
  }

  @Test
  fun draftChangedInTheSecond_leavingTheFirstUnchanged_keepsIt() = runBlocking(Dispatchers.Main) {
    val planId = savedPlan()
    val first = editedAndHidden(planId)
    changeDraftInSecond(planId)

    first.shown()
    first.await("読み直した") { it.detail.labels == listOf("朝食", "昼食", "夕食") }

    assertEquals("後の画面の変更を捨てる入口も出さない", PlanDetailEvent.Leave, first.leaveByBack())
    assertEquals(listOf("朝食", "昼食", "夕食"), kit.planQueries.loadDraft(planId, null)!!.detail.labels)
  }

  @Test
  fun draftChangedInTheSecond_thenEditedInTheFirst_keepsBoth() = runBlocking(Dispatchers.Main) {
    val planId = savedPlan()
    val first = editedAndHidden(planId)
    changeDraftInSecond(planId)

    first.shown()
    first.await("読み直した") { it.detail.labels == listOf("朝食", "昼食", "夕食") }
    first.addMemo(1, "夜食", null, null)
    first.hide()

    assertEquals(listOf("朝食", "昼食", "夕食", "夜食"), kit.planQueries.loadDraft(planId, null)!!.detail.labels)
  }

  /** 「朝食」だけの、保存済みの計画。 */
  private suspend fun savedPlan(): Uuid = kit.planEdit.savePlan(planId = null, newPlanDetail("鎌倉").withMemoAdded(1, "朝食", null, null, uuid(1)).toContent(), draftId = null)

  /** 計画タブで「昼食」を足してからタブを移った画面。 */
  private suspend fun editedAndHidden(planId: Uuid): PlanDetailViewModel = open(planId).also {
    it.addMemo(1, "昼食", null, null)
    it.hide()
  }

  /** 後から開いた画面で、下書きの続きに「夕食」を足して戻る。 */
  private suspend fun changeDraftInSecond(planId: Uuid) {
    val second = open(planId)
    assertEquals("下書きの続きから始まる", listOf("朝食", "昼食"), second.edit.detail.labels)
    second.addMemo(1, "夕食", null, null)
    second.leaveByBack()
  }

  private suspend fun open(planId: Uuid): PlanDetailViewModel {
    val viewModel = PlanDetailViewModel(
      planQueries = kit.planQueries,
      planEdit = kit.planEdit,
      savedStateHandle = SavedStateHandle(mapOf(PlanDetailViewModel.ARG_PLAN_ID to planId.toString())),
      placeEditUseCase = mockk(relaxed = true),
      placeQueries = kit.placeQueries,
      placeSearch = mockk(relaxed = true),
      trackQueries = kit.trackQueries,
      stopQueries = RoomStopQueries(database.stopDao()),
      recordingQueries = kit.recordingQueries,
      computeDispatcher = Dispatchers.Default,
      completion = PlanCompletionUseCase(kit.planQueries, kit.planEdit),
      weatherForecasts = mockk(relaxed = true),
    )
    opened += viewModel
    viewModel.await("開いた") { true }
    return viewModel
  }

  /** 画面が見えなくなり、変えた中身を下書きに書き終えた。 */
  private suspend fun PlanDetailViewModel.hide() {
    keepDraftWhenHidden()
    await("下書きに残した") { !it.hasUnsavedChanges }
  }

  /** 戻るで離れ、画面を離れる合図を返す。 */
  private suspend fun PlanDetailViewModel.leaveByBack(): PlanDetailEvent = withContext(Dispatchers.Main) {
    val event = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(TIMEOUT_MS) { events.first() } }
    back()
    checkNotNull(event.await()) { "戻るで離れなかった" }
  }

  private suspend fun PlanDetailViewModel.await(what: String, condition: (PlanEditState) -> Boolean) {
    val met = withTimeoutOrNull(TIMEOUT_MS) { state.filterIsInstance<PlanDetailState.Loaded>().map { it.edit }.first(condition) }
    if (met == null) throw AssertionError("「$what」にならない。今の行: ${(state.value as? PlanDetailState.Loaded)?.edit?.detail?.labels}")
  }

  private val PlanDetailViewModel.edit: PlanEditState get() = (state.value as PlanDetailState.Loaded).edit

  private val PlanDetail.labels: List<String> get() = items.map { it.label }

  private companion object {
    const val TIMEOUT_MS = 10_000L
  }
}
