package com.pathly.testing

import kotlin.uuid.Uuid

// テストで使う決まった id（→ adr/0077）。数を書けば同じ UUID になるので、テストの中で「1 番の場所」のように読める。
// uuid(0) は Uuid.NIL（一度も保存していない計画などの印）と同じ。

/** [n] から決まる UUID（上位 64 ビットは 0）。 */
fun uuid(n: Long): Uuid = Uuid.fromLongs(0L, n)

/** [n] から決まる UUID（[uuid] の Int 版）。 */
fun uuid(n: Int): Uuid = uuid(n.toLong())

/** [uuid] で作った id の数（下位 64 ビット）。並びを数で見比べるテストのため。 */
val Uuid.n: Long get() = toLongs { _, low -> low }

/** UUID の版（作るときに振る id は 7 → adr/0077）。 */
val Uuid.version: Int get() = toString()[14].digitToInt(16)
