package com.pathly.testing

import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.WishVisit
import com.pathly.presentation.places.PlaceEdits
import kotlin.uuid.Uuid

/**
 * 場所の編集で、[item] を見せていて全項目をこの値にして［保存］を押したときの書き込み。画面と同じ差分の取り方
 * （[PlaceEdits.changesFrom]）を通すので、触っていない項目を書かないことも一緒に確かめられる。
 */
suspend fun PlaceEditUseCase.saveEdits(
  item: PlaceListItem,
  name: String,
  note: String,
  wishlist: Boolean,
  priority: Priority,
  visited: Boolean,
  link: PlaceSearchResult? = null,
  wishVisit: WishVisit? = null,
  undoFulfillmentId: Uuid? = null,
): PlaceEditUseCase.SaveResult = saveEdits(item.place.id, PlaceEdits(name, note, wishlist, priority, visited, link, wishVisit, undoFulfillmentId).changesFrom(item))
