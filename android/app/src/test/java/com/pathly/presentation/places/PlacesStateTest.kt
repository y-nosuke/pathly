package com.pathly.presentation.places

import androidx.lifecycle.SavedStateHandle
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.presentation.common.ListMapMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class PlacesStateTest {

  private val cafe = item(id = 1, googlePlaceId = "gp-1", code = "cafe")
  private val park = item(id = 2, googlePlaceId = "gp-2", code = "park", wishlisted = true)
  private val cafe2 = item(id = 3, googlePlaceId = "gp-3", code = "coffee_shop", wishlisted = true)
  private val uncategorized = item(id = 4, googlePlaceId = null, code = null)
  private val items = listOf(cafe, park, cafe2, uncategorized)

  // 行きたいで行った回数の多い順。同じ回数なら登録の新しい順（元の並び）を保つ。
  @Test
  fun sortByFulfilledWishCount_descending_keepsRegisteredOrderOnTies() {
    val list = listOf(
      item(id = 4, googlePlaceId = null, code = null).copy(fulfilledWishCount = 1),
      item(id = 3, googlePlaceId = null, code = null).copy(fulfilledWishCount = 3),
      item(id = 2, googlePlaceId = null, code = null),
      item(id = 1, googlePlaceId = null, code = null).copy(fulfilledWishCount = 1),
    )
    val state = PlacesState(items = list, sort = PlaceSort.FULFILLED_WISH_COUNT, sortDescending = true)

    assertEquals(listOf(3L, 4L, 1L, 2L), state.visibleItems.map { it.place.id })
  }

  @Test
  fun categoryFilter_keepsPlacesInAnySelectedCategory() {
    val state = PlacesState(items = items, categoryFilter = setOf(PlaceCategoryFacet.CAFE, PlaceCategoryFacet.UNCATEGORIZED))

    assertEquals(setOf(1L, 3L, 4L), state.visibleItems.map { it.place.id }.toSet())
    assertFalse(state.noFilter)
  }

  @Test
  fun categoryFilter_isAndWithOtherAxes() {
    val state = PlacesState(
      items = items,
      wishlistFilter = WishlistFilter.WISHLISTED,
      categoryFilter = setOf(PlaceCategoryFacet.CAFE),
    )

    assertEquals(listOf(3L), state.visibleItems.map { it.place.id })
  }

  @Test
  fun emptyCategoryFilter_keepsEverything() {
    val state = PlacesState(items = items)

    assertEquals(4, state.visibleItems.size)
    assertTrue(state.noFilter)
  }

  @Test
  fun categoryCounts_countAllPlacesWithoutFilters() {
    assertEquals(
      mapOf(PlaceCategoryFacet.CAFE to 2, PlaceCategoryFacet.PARK to 1, PlaceCategoryFacet.UNCATEGORIZED to 1),
      PlacesState(items = items).categoryCounts,
    )
  }

  // 行きたい・訪問・名前で絞ると、件数もその条件での数になる。全体にある業種は 0 件でも残す。
  @Test
  fun categoryCounts_followOtherFiltersAndKeepZero() {
    assertEquals(
      mapOf(PlaceCategoryFacet.CAFE to 1, PlaceCategoryFacet.PARK to 1, PlaceCategoryFacet.UNCATEGORIZED to 0),
      PlacesState(items = items, wishlistFilter = WishlistFilter.WISHLISTED).categoryCounts,
    )
    assertEquals(
      mapOf(PlaceCategoryFacet.CAFE to 1, PlaceCategoryFacet.PARK to 0, PlaceCategoryFacet.UNCATEGORIZED to 0),
      PlacesState(items = items, nameQuery = "場所1").categoryCounts,
    )
  }

  // 業種そのものの選択は件数に効かせない（選んでいない業種が 0 にならないように）。
  @Test
  fun categoryCounts_ignoreCategoryFilterItself() {
    assertEquals(
      PlacesState(items = items).categoryCounts,
      PlacesState(items = items, categoryFilter = setOf(PlaceCategoryFacet.CAFE)).categoryCounts,
    )
  }

  @Test
  fun listOptions_roundTripThroughSavedStateHandle() {
    val handle = SavedStateHandle()
    PlacesState(
      wishlistFilter = WishlistFilter.WISHLISTED,
      visitedFilter = VisitedFilter.UNVISITED,
      categoryFilter = setOf(PlaceCategoryFacet.PARK),
      sort = PlaceSort.NAME,
      sortDescending = true,
    ).saveListOptionsTo(handle)

    val restored = PlacesState().withListOptionsFrom(handle)

    assertEquals(WishlistFilter.WISHLISTED, restored.wishlistFilter)
    assertEquals(VisitedFilter.UNVISITED, restored.visitedFilter)
    assertEquals(setOf(PlaceCategoryFacet.PARK), restored.categoryFilter)
    assertEquals(PlaceSort.NAME, restored.sort)
    assertTrue(restored.sortDescending)
  }

  // 詳細から戻っただけ（条件が同じ）なら先頭へ戻さない。条件か先頭の場所が変わったら戻す。
  @Test
  fun scrollResetKey_changesOnlyWithConditionsOrTopItem() {
    val base = PlacesState(items = items)

    assertEquals(base.scrollResetKey, base.copy(isLoading = false, errorMessage = "x").scrollResetKey)
    assertNotEquals(base.scrollResetKey, base.copy(categoryFilter = setOf(PlaceCategoryFacet.CAFE)).scrollResetKey)
    assertNotEquals(base.scrollResetKey, base.copy(sortDescending = !base.sortDescending).scrollResetKey)
    assertNotEquals("先頭（登録が新しい id 4）が消えた", base.scrollResetKey, base.copy(items = items.filter { it.place.id != 4L }).scrollResetKey)
  }

  @Test
  fun nameQuery_keepsPlacesWhoseDisplayNameContainsIt() {
    val state = PlacesState(items = items, nameQuery = "場所3")

    assertEquals(listOf(3L), state.visibleItems.map { it.place.id })
    assertFalse(state.noFilter)
  }

  @Test
  fun nameQuery_isAndWithOtherAxes() {
    // 「場所」は全部に当たるが、行きたいで絞ると行きたいのものだけ残る。
    val state = PlacesState(items = items, nameQuery = "場所", wishlistFilter = WishlistFilter.WISHLISTED)

    assertEquals(setOf(2L, 3L), state.visibleItems.map { it.place.id }.toSet())
  }

  // 一覧／地図の切り替えも絞り込みと同じく残り、絞り込みの結果は見せ方に依らない。
  @Test
  fun viewMode_roundTripsAndKeepsFilters() {
    val handle = SavedStateHandle()
    PlacesState(viewMode = ListMapMode.MAP, wishlistFilter = WishlistFilter.WISHLISTED).saveListOptionsTo(handle)
    val restored = PlacesState().withListOptionsFrom(handle)
    assertEquals(ListMapMode.MAP, restored.viewMode)
    assertEquals(ListMapMode.LIST, PlacesState().withListOptionsFrom(SavedStateHandle()).viewMode)

    val list = PlacesState(items = items, wishlistFilter = WishlistFilter.WISHLISTED)
    assertEquals(list.visibleItems, list.copy(viewMode = ListMapMode.MAP).visibleItems)
  }

  @Test
  fun controlsCollapsed_roundTrips() {
    val handle = SavedStateHandle()
    PlacesState(controlsCollapsed = true).saveListOptionsTo(handle)
    assertTrue(PlacesState().withListOptionsFrom(handle).controlsCollapsed)
    assertFalse(PlacesState().withListOptionsFrom(SavedStateHandle()).controlsCollapsed)
  }

  @Test
  fun activeFilterCount_countsEachAxisOnce() {
    assertEquals(0, PlacesState().activeFilterCount)
    assertEquals(
      4,
      PlacesState(
        nameQuery = "カフェ",
        wishlistFilter = WishlistFilter.WISHLISTED,
        visitedFilter = VisitedFilter.UNVISITED,
        categoryFilter = setOf(PlaceCategoryFacet.CAFE, PlaceCategoryFacet.PARK),
      ).activeFilterCount,
    )
    // 空白だけの検索語は条件にならない（noFilter と同じ扱い）。
    assertEquals(0, PlacesState(nameQuery = "  ").activeFilterCount)
  }

  @Test
  fun nameQuery_roundTripsAndResetsScroll() {
    val handle = SavedStateHandle()
    PlacesState(nameQuery = "カフェ").saveListOptionsTo(handle)
    assertEquals("カフェ", PlacesState().withListOptionsFrom(handle).nameQuery)

    val base = PlacesState(items = items)
    assertNotEquals(base.scrollResetKey, base.copy(nameQuery = "場所").scrollResetKey)
  }

  private fun item(id: Long, googlePlaceId: String?, code: String?, wishlisted: Boolean = false) = PlaceListItem(
    place = PlaceView(
      id = id,
      name = "場所$id",
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = code?.let { PlaceCategory(it, it) },
      googlePlaceId = googlePlaceId,
      createdAt = Date(id),
      updatedAt = Date(id),
    ),
    wishlistId = if (wishlisted) id else null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
