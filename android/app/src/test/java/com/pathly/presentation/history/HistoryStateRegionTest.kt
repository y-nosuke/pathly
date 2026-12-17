package com.pathly.presentation.history

import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.RegionKey
import com.pathly.domain.query.TrackView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/** 経路一覧の地域の絞り込み（立ち寄った場所の地域で見る → adr/0029）。 */
class HistoryStateRegionTest {

  private fun track(id: Uuid, regions: Set<PlaceRegion>, favorite: Boolean = false) = TrackView(
    id = id,
    startTime = Date(id.n * 1000),
    endTime = Date(id.n * 1000 + 60_000),
    isActive = false,
    isFavorite = favorite,
    stopCount = regions.size,
    createdAt = Date(id.n),
    updatedAt = Date(id.n),
    stopRegions = regions,
  )

  private val tokyoKyoto = track(uuid(1), setOf(PlaceRegion.of("JP", "東京都", "渋谷区"), PlaceRegion.of("JP", "京都府", "京都市")))
  private val tokyo = track(uuid(2), setOf(PlaceRegion.of("JP", "東京都", "新宿区")), favorite = true)
  private val noStops = track(uuid(3), emptySet())
  private val tracks = listOf(tokyoKyoto, tokyo, noStops)

  @Test
  fun regionFilter_keepsTracksThatStoppedInAnySelectedRegion() {
    val state = HistoryState(tracks = tracks, regionFilter = setOf(RegionKey("JP", "京都府")))

    assertEquals(listOf(uuid(1)), state.visibleTracks.map { it.id })
  }

  @Test
  fun tracksWithoutStops_areInUnknownRegion() {
    val state = HistoryState(tracks = tracks, regionFilter = setOf(RegionKey.UNKNOWN))

    assertEquals(listOf(uuid(3)), state.visibleTracks.map { it.id })
  }

  @Test
  fun regionCounts_followOtherAxes() {
    val state = HistoryState(tracks = tracks, favoriteFilter = TrackFavoriteFilter.FAVORITE)

    val counts = state.regionCounts.associate { it.key.label to it.count }
    assertEquals(mapOf("東京都" to 1, "京都府" to 0, "地域不明" to 0), counts)
  }
}
