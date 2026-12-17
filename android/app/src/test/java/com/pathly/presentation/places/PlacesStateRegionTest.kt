package com.pathly.presentation.places

import androidx.lifecycle.SavedStateHandle
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.RegionKey
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/** 場所一覧の地域の絞り込み（→ adr/0029）。 */
class PlacesStateRegionTest {

  private fun item(id: Uuid, region: PlaceRegion, code: String? = null) = PlaceListItem(
    place = PlaceView(
      id = id,
      name = "場所${id.n}",
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = code?.let { PlaceCategory(it, it) },
      googlePlaceId = code?.let { "gp-${id.n}" },
      createdAt = Date(id.n),
      updatedAt = Date(id.n),
    ),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
    region = region,
  )

  private val shibuyaCafe = item(uuid(1), PlaceRegion.of("JP", "東京都", "渋谷区"), code = "cafe")
  private val shinjukuPark = item(uuid(2), PlaceRegion.of("JP", "東京都", "新宿区"), code = "park")
  private val kyotoCafe = item(uuid(3), PlaceRegion.of("JP", "京都府", "京都市"), code = "cafe")
  private val unknown = item(uuid(4), PlaceRegion.UNKNOWN)
  private val honolulu = item(uuid(5), PlaceRegion.of("US", "ハワイ州", "ホノルル"))
  private val items = listOf(shibuyaCafe, shinjukuPark, kyotoCafe, unknown, honolulu)

  @Test
  fun regionFilter_keepsPlacesInAnySelectedRegion() {
    val state = PlacesState(items = items, regionFilter = setOf(RegionKey("JP", "京都府"), RegionKey("JP", "東京都", "渋谷区")))

    assertEquals(setOf(uuid(1), uuid(3)), state.visibleItems.map { it.place.id }.toSet())
    assertFalse(state.noFilter)
    assertEquals(1, state.activeFilterCount)
  }

  @Test
  fun regionFilter_unknownKeepsPlacesWithoutRegion() {
    val state = PlacesState(items = items, regionFilter = setOf(RegionKey.UNKNOWN))

    assertEquals(listOf(uuid(4)), state.visibleItems.map { it.place.id })
  }

  @Test
  fun regionFilter_countryKeepsPlacesInThatCountry() {
    val state = PlacesState(items = items, regionFilter = setOf(RegionKey("US")))

    assertEquals(listOf(uuid(5)), state.visibleItems.map { it.place.id })
  }

  @Test
  fun regionCounts_followOtherAxesButNotRegion() {
    // 業種でカフェに絞ると、地域の件数はカフェだけで数える。地域の選択は件数に効かせない。
    val state = PlacesState(
      items = items,
      categoryFilter = setOf(PlaceCategoryFacet.CAFE),
      regionFilter = setOf(RegionKey("JP", "京都府")),
    )

    val counts = state.regionCounts.associate { it.key.label to it.count }
    assertEquals(mapOf("東京都" to 1, "京都府" to 1, "アメリカ合衆国" to 0, "地域不明" to 0), counts)
    assertEquals(listOf(uuid(3)), state.visibleItems.map { it.place.id })
  }

  @Test
  fun categoryCounts_followRegionFilter() {
    val state = PlacesState(items = items, regionFilter = setOf(RegionKey("JP", "東京都")))

    assertEquals(1, state.categoryCounts[PlaceCategoryFacet.CAFE])
    assertEquals(1, state.categoryCounts[PlaceCategoryFacet.PARK])
  }

  @Test
  fun regionFilter_roundTripsThroughSavedStateHandle() {
    val handle = SavedStateHandle()
    val selected = setOf(RegionKey("JP", "東京都"), RegionKey("JP", "東京都", "渋谷区"), RegionKey("US", city = "ホノルル"), RegionKey.UNKNOWN)

    PlacesState(regionFilter = selected).saveListOptionsTo(handle)

    assertEquals(selected, PlacesState().withListOptionsFrom(handle).regionFilter)
  }
}
