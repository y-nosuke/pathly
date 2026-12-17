package com.pathly.presentation.places

import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

class PlacesStatisticsTest {

  @Test
  fun countsPlacesVisitedAndWishes() {
    val stats = PlacesStatistics.of(
      listOf(
        // 立ち寄りの記録で訪問済み。
        item(id = uuid(1), visitCount = 2),
        // 手で訪問済みにした。
        item(id = uuid(2), markedVisited = true),
        // いま行きたい（まだ行っていない）。
        item(id = uuid(3), wishlisted = true),
        // 行きたいで行った（行きたいは外れている）。
        item(id = uuid(4), visitCount = 1, fulfilledWishCount = 1),
        // 行きたいで行った後に入れ直した。分母にも分子にも 1 つとして入る。
        item(id = uuid(5), visitCount = 3, fulfilledWishCount = 2, wishlisted = true),
        // 何もない。
        item(id = uuid(6)),
      ),
    )

    assertEquals(PlacesStatistics(placeCount = 6, visitedCount = 4, wishedCount = 3, fulfilledCount = 2), stats)
    assertEquals(66, stats.fulfilledPercent)
  }

  // まだ残っているのに 100% と出さないよう切り捨てる。
  @Test
  fun percent_isFloored() {
    assertEquals(99, PlacesStatistics(placeCount = 200, visitedCount = 0, wishedCount = 200, fulfilledCount = 199).fulfilledPercent)
    assertEquals(100, PlacesStatistics(placeCount = 3, visitedCount = 3, wishedCount = 3, fulfilledCount = 3).fulfilledPercent)
  }

  // 行きたいにした場所が無ければ、割合は出さない（0 で割らない）。
  @Test
  fun noWishes_hasNoPercent() {
    val stats = PlacesStatistics.of(listOf(item(id = uuid(1), visitCount = 1)))

    assertNull(stats.fulfilledPercent)
  }

  @Test
  fun empty_isAllZero() {
    assertEquals(PlacesStatistics(0, 0, 0, 0), PlacesStatistics.of(emptyList()))
  }

  // 数える範囲は一覧と同じ（絞り込み・名前の検索の後に残った場所）。
  @Test
  fun stateStatistics_countsOnlyVisibleItems() {
    val state = PlacesState(
      items = listOf(item(id = uuid(1), visitCount = 1), item(id = uuid(2), wishlisted = true), item(id = uuid(3))),
      visitedFilter = VisitedFilter.UNVISITED,
    )

    assertEquals(PlacesStatistics(placeCount = 2, visitedCount = 0, wishedCount = 1, fulfilledCount = 0), state.statistics)
  }

  @Test
  fun statsBar_addsTotalOnlyWhenFiltered() {
    val stats = PlacesStatistics(placeCount = 4, visitedCount = 3, wishedCount = 7, fulfilledCount = 2)
    assertEquals(
      listOf("場所" to "4か所", "訪問済み" to "3", "行けた" to "2 / 7"),
      placesStatsBarItems(stats, totalCount = 4, isFiltered = false).map { it.label to it.value },
    )
    assertEquals("4 / 12か所", placesStatsBarItems(stats, totalCount = 12, isFiltered = true).first().value)
  }

  private fun item(
    id: Uuid,
    visitCount: Int = 0,
    markedVisited: Boolean = false,
    wishlisted: Boolean = false,
    fulfilledWishCount: Int = 0,
  ) = PlaceListItem(
    place = PlaceView(
      id = id,
      name = "場所${id.n}",
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(id.n),
      updatedAt = Date(id.n),
    ),
    wishlistId = if (wishlisted) id else null,
    priority = null,
    markedVisitedAt = if (markedVisited) Date(id.n) else null,
    visitCount = visitCount,
    fulfilledWishCount = fulfilledWishCount,
  )
}
