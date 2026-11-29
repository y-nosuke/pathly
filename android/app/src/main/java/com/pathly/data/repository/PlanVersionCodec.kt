package com.pathly.data.repository

import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.normalized
import org.json.JSONArray
import org.json.JSONObject

/**
 * 計画の版の中身（`plan_versions.json` → adr/0054）。下書き（[PlanDraftCodec]）と違い、行の場所は id に加えて
 * **その時の名前と座標**も写す（後で場所を消した・まとめた・名前を直しても、前の版を地図ごと読めるように）。
 *
 * 同じ中身からは同じ文字列ができる（最新の版と比べて、同じなら版を作らないため）。
 */
internal object PlanVersionCodec {

  data class Content(
    val title: String,
    val note: String?,
    val startDate: Long?,
    val dayCount: Int,
    val items: List<Item>,
  )

  data class Item(
    val dayIndex: Int,
    val placeId: Long?,
    /** 場所の行のその時の名前（予定の行は null）。 */
    val placeName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val title: String?,
    val note: String?,
    val plannedTime: Int?,
    val stayMinutes: Int?,
  )

  private const val VERSION = 1

  fun contentOf(detail: PlanDetail): Content {
    val plan = detail.plan
    return Content(
      title = plan.title,
      note = plan.note,
      startDate = plan.startDate?.toEpochDay(),
      dayCount = plan.dayCount.coerceAtLeast(1),
      items = detail.normalized().items.map {
        Item(it.dayIndex, it.place?.placeId, it.place?.name, it.place?.latitude, it.place?.longitude, it.title, it.note, it.plannedTime, it.stayMinutes)
      },
    )
  }

  fun encode(detail: PlanDetail): String = encode(contentOf(detail))

  fun encode(content: Content): String = JSONObject().apply {
    put("v", VERSION)
    put("title", content.title)
    putOpt("note", content.note)
    putOpt("startDate", content.startDate)
    put("dayCount", content.dayCount)
    put(
      "items",
      JSONArray().apply {
        content.items.forEach { item ->
          put(
            JSONObject().apply {
              put("day", item.dayIndex)
              putOpt("placeId", item.placeId)
              putOpt("placeName", item.placeName)
              putOpt("lat", item.latitude)
              putOpt("lng", item.longitude)
              putOpt("title", item.title)
              putOpt("note", item.note)
              putOpt("time", item.plannedTime)
              putOpt("stay", item.stayMinutes)
            },
          )
        }
      },
    )
  }.toString()

  /**
   * [json] が [latest] と同じ計画の中身か（場所の名前・座標は比べない。場所の名前を直しただけでは計画の中身は変わらないので）。
   */
  fun sameContent(json: String, latest: String?): Boolean {
    if (latest == null) return false
    if (json == latest) return true
    val a = decode(json) ?: return false
    val b = decode(latest) ?: return false
    fun Content.key() = copy(items = items.map { it.copy(placeName = null, latitude = null, longitude = null) })
    return a.key() == b.key()
  }

  /** 最新の版 [latest] と中身が違えば [json]、同じなら null（`PlanDao.addVersion` に渡す）。 */
  fun ifChanged(json: String): (String?) -> String? = { latest -> json.takeUnless { sameContent(it, latest) } }

  /** 読めなければ null。 */
  fun decode(json: String): Content? = runCatching {
    val o = JSONObject(json)
    val items = o.optJSONArray("items") ?: JSONArray()
    Content(
      title = o.getString("title"),
      note = o.optStringOrNull("note"),
      startDate = if (o.isNull("startDate")) null else o.getLong("startDate"),
      dayCount = o.getInt("dayCount").coerceAtLeast(1),
      items = (0 until items.length()).map { i ->
        val it = items.getJSONObject(i)
        Item(
          dayIndex = it.getInt("day"),
          placeId = if (it.isNull("placeId")) null else it.getLong("placeId"),
          placeName = it.optStringOrNull("placeName"),
          latitude = if (it.isNull("lat")) null else it.getDouble("lat"),
          longitude = if (it.isNull("lng")) null else it.getDouble("lng"),
          title = it.optStringOrNull("title"),
          note = it.optStringOrNull("note"),
          plannedTime = if (it.isNull("time")) null else it.getInt("time"),
          stayMinutes = if (it.isNull("stay")) null else it.getInt("stay"),
        )
      },
    )
  }.getOrNull()

  private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else getString(key)
}
