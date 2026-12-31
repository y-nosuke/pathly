package com.pathly.domain.query

import com.pathly.testing.newPlanDetail
import com.pathly.testing.uuid
import com.pathly.testing.withMemoAdded
import com.pathly.testing.withPlacesAdded
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

/** 計画を画面で読む形と、編集する中身（`PlanContent`）との行き来（→ adr/0094）。 */
class PlanViewTest {
  private val place = PlanPlace(uuid(7), "鶴岡八幡宮", 35.0, 139.0)
  private val detail = newPlanDetail("鎌倉", Date(0))
    .withPlacesAdded(1, listOf(place)) { uuid(1) }
    .withMemoAdded(1, "昼食", 720, null, uuid(2))

  @Test
  fun toContent_andWithContent_returnTheSameDetail() {
    assertEquals(detail, detail.plan.withContent(detail.toContent(), detail.places))
  }

  @Test
  fun withContent_dropsRowsOfUnknownPlaces() {
    assertEquals(listOf(uuid(2)), detail.plan.withContent(detail.toContent(), emptyMap()).items.map { it.id })
  }

  @Test
  fun arranged_ordersByDayAndPosition_andRenumbersPerDay() {
    val (first, second) = detail.items
    val shuffled = detail.copy(items = listOf(second.copy(position = 9), first.copy(position = 4)))

    assertEquals(detail.items, shuffled.arranged().items)
  }

  @Test
  fun label_isThePlaceNameOrTheMemo_andDepartureIsArrivalPlusStay() {
    val (placeRow, memoRow) = detail.items

    assertEquals("鶴岡八幡宮", placeRow.label)
    assertEquals("昼食", memoRow.label)
    assertEquals(690, placeRow.copy(plannedTime = 600, stayMinutes = 90).plannedDeparture)
  }
}
