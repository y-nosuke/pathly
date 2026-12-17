package com.pathly.data.repository

import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.normalized
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.uuid.Uuid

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
    val placeId: Uuid?,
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
              putOpt("placeId", item.placeId?.toString())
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

  /**
   * 版の中身を、画面で読む計画の中身にする（名前・メモ・日付・日数は版のもの、id・作った日時・状態は [plan] のもの）。
   * 行の id は版の中だけの通し番号（1 から。`Uuid.fromLongs(0, 番号)`）。場所の行は、その時の名前と座標を持つ（座標の無い行は名前だけの予定の行にする）。
   */
  fun toDetail(content: Content, plan: PlanView): PlanDetail = PlanDetail(
    plan = plan.copy(title = content.title, note = content.note, startDate = content.startDate?.let { LocalDate.ofEpochDay(it) }, dayCount = content.dayCount),
    items = content.items.mapIndexed { index, item ->
      val place = if (item.placeId != null && item.latitude != null && item.longitude != null) {
        PlanPlace(item.placeId, item.placeName.orEmpty(), item.latitude, item.longitude)
      } else {
        null
      }
      PlanItemView(
        id = Uuid.fromLongs(0L, index + 1L),
        planId = plan.id,
        dayIndex = item.dayIndex,
        position = index,
        place = place,
        title = if (place == null) item.title ?: item.placeName else null,
        note = item.note,
        plannedTime = item.plannedTime,
        stayMinutes = if (place != null) item.stayMinutes else null,
      )
    },
  ).normalized()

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
          placeId = if (it.isNull("placeId")) null else Uuid.parse(it.getString("placeId")),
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
