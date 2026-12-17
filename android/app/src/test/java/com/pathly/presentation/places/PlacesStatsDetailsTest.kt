package com.pathly.presentation.places

import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

class PlacesStatsDetailsTest {

  @Test
  fun countsWishlistedNow() {
    val details = PlacesStatsDetails.of(
      listOf(
        item(id = uuid(1), wishlisted = true),
        // 行きたいで行って外れたものは、いま行きたいに入れない。
        item(id = uuid(2), fulfilledWishCount = 1),
        item(id = uuid(3)),
      ),
    )

    assertEquals(1, details.wishlistedCount)
  }

  // 多い順（同じなら絞り込みの欄の並び）。4 業種までは全部を出す。
  @Test
  fun categories_upTo4_areAllShown() {
    val details = PlacesStatsDetails.of(
      listOf(
        item(uuid(1), "park"),
        item(uuid(2), "cafe"),
        item(uuid(3), "cafe"),
        item(uuid(4), "restaurant"),
        // Google の施設情報が無い場所は未分類。
        item(uuid(5), null),
      ),
    )

    assertEquals(
      listOf(
        CategoryShare(PlaceCategoryFacet.CAFE, 2),
        CategoryShare(PlaceCategoryFacet.FOOD, 1),
        CategoryShare(PlaceCategoryFacet.PARK, 1),
        CategoryShare(PlaceCategoryFacet.UNCATEGORIZED, 1),
      ),
      details.categories,
    )
  }

  // 5 業種以上なら、上位 3 業種と「ほかの業種」にまとめる。
  @Test
  fun categories_over4_groupRestAsOthers() {
    val details = PlacesStatsDetails.of(
      listOf(
        item(uuid(1), "cafe"),
        item(uuid(2), "cafe"),
        item(uuid(3), "cafe"),
        item(uuid(4), "park"),
        item(uuid(5), "park"),
        item(uuid(6), "restaurant"),
        item(uuid(7), "lodging"),
        item(uuid(8), null),
      ),
    )

    assertEquals(
      listOf(
        CategoryShare(PlaceCategoryFacet.CAFE, 3),
        CategoryShare(PlaceCategoryFacet.PARK, 2),
        CategoryShare(PlaceCategoryFacet.FOOD, 1),
        CategoryShare(null, 2),
      ),
      details.categories,
    )
    assertEquals("ほかの業種", details.categories.last().label)
  }

  @Test
  fun empty_hasNoCategories() {
    assertEquals(PlacesStatsDetails(wishlistedCount = 0, categories = emptyList()), PlacesStatsDetails.of(emptyList()))
  }

  private fun item(
    id: Uuid,
    categoryCode: String? = null,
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
      category = categoryCode?.let { PlaceCategory(it) },
      googlePlaceId = categoryCode?.let { "g${id.n}" },
      createdAt = Date(id.n),
      updatedAt = Date(id.n),
    ),
    wishlistId = if (wishlisted) id else null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
    fulfilledWishCount = fulfilledWishCount,
  )
}
