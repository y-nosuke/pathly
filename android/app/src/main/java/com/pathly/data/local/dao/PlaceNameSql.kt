package com.pathly.data.local.dao

/**
 * 場所 `p` の施設を、地図のアイコンに出ていた名前（`google_map_pois`）で呼ぶときの名前。アイコンの ID は 1 つの場所に複数ありうるので、
 * 結合（行が増える）ではなく副問い合わせで 1 つだけ取る。
 */
internal const val MAP_POI_NAME = "(SELECT m.name FROM google_map_pois m WHERE m.placeId = p.id AND m.name IS NOT NULL ORDER BY m.mapPoiId LIMIT 1)"

/**
 * 場所 `p`（施設は `g`）の施設名。API で確かめた名前 → まだ確かめていない施設なら、アイコンに出ていた名前（→ adr/0083）。
 * **施設名を読む問い合わせは `g.name` を直に使わず、これを使う**（使わないと、確かめるまで名前が出ない）。
 */
internal const val GOOGLE_NAME = "COALESCE(g.name, $MAP_POI_NAME)"
