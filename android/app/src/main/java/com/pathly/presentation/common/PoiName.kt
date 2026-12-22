package com.pathly.presentation.common

import com.google.android.gms.maps.model.PointOfInterest

/**
 * 地図の施設（POI）をタップしたときの名前。地図はラベルを改行して描くため、[PointOfInterest.name] には
 * 改行が入る（「ROAR COFFEEHOUSE\n& ROASTERY\n…」）。場所の名前・候補の行に使うときは 1 行にする
 * （→ docs/specs/map.md の「基本の考え方」）。
 */
val PointOfInterest.displayName: String
  get() = poiLabelToName(name)

/** 地図のラベル [label] を 1 行の名前にする（改行を空白にし、行の前後の空白と空の行を除く）。 */
internal fun poiLabelToName(label: String): String = label.lines().map(String::trim).filter(String::isNotEmpty).joinToString(" ")
