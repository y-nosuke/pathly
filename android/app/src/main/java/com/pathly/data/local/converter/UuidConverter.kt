package com.pathly.data.local.converter

import androidx.room.TypeConverter
import kotlin.uuid.Uuid

/**
 * id（UUID）を TEXT で持つ（小文字のハイフン区切り 36 文字 → adr/0077）。v7 なら文字の順と作った順がそろう。
 * 移し替えた行の id（`00000000-0000-7000-8000-…`）も同じ形（→ `DatabaseMigrations` の 31→32）。
 */
class UuidConverter {
  @TypeConverter
  fun fromText(value: String?): Uuid? = value?.let(Uuid::parse)

  @TypeConverter
  fun toText(uuid: Uuid?): String? = uuid?.toString()
}
