package com.pathly.presentation.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceListOptionsHubTest {

  // 画面を閉じたら（記録タブで戻る・タスクから消す）共有の並べ替え・絞り込みを忘れ、開き直した一覧は初期状態で始まる。
  @Test
  fun `clear_共有の並べ替えと絞り込みを忘れる`() {
    val hub = PlaceListOptionsHub()
    val options = PlaceListOptions(
      wishlistFilter = WishlistFilter.WISHLISTED,
      visitedFilter = VisitedFilter.VISITED,
      categoryFilter = emptySet(),
      regionFilter = emptySet(),
      sort = PlaceSort.entries.last(),
      sortDescending = true,
    )
    hub.publish(options)
    assertEquals(options, hub.options.value)

    hub.clear()

    assertNull(hub.options.value)
  }
}
