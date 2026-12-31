package com.pathly.presentation.history

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.pathly.BuildConfig
import com.pathly.R
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.MapBackTitle
import com.pathly.presentation.common.MapLayerSwitchItem
import com.pathly.presentation.common.MapOverflowMenuButton
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.MapTopBar
import com.pathly.presentation.common.RegisteredPlacesLayerButton
import com.pathly.presentation.tracking.RecordingStatusPill
import com.pathly.util.DateFormatters

/**
 * 経路詳細の上の区画（地図の画面の型 → docs/designs/ui-direction.md）。
 * 左は戻る＋見出し（名前と日付。未命名なら色を付けた「名前を付ける」と日付。押すと名前を編集）、右端はお気に入りのハート・
 * レイヤー［≋］（登録済みの場所の表示・絞り込み）・⋮（再解析・この記録を削除、開発版の補正の調整・GPS 詳細）。
 * 名前とお気に入りは見えている入口があるので ⋮ に重ねない（→ docs/adr/0078）。記録中の経路は、その下に記録中のピルを出す。
 *
 * @param canReanalyze 再解析を始められるか（各モードや選択の途中は、そちらを終えてから）。
 * @param canTune 補正の調整を始め・やめられるか（ほかのモードの途中は、パネルが重なるので押せない）。
 */
@Composable
internal fun TrackDetailTopBar(
  track: TrackView,
  mapPlaces: MapRegisteredPlaces,
  tuningMode: Boolean,
  canReanalyze: Boolean,
  canTune: Boolean,
  onBack: () -> Unit,
  onRename: () -> Unit,
  onToggleFavorite: () -> Unit,
  onDelete: () -> Unit,
  onReanalyze: () -> Unit,
  onToggleTuning: () -> Unit,
  onOpenDebugInfo: () -> Unit,
  modifier: Modifier = Modifier,
  onAddPhoto: () -> Unit = {},
  showPhotos: Boolean = true,
  onToggleShowPhotos: () -> Unit = {},
) {
  MapTopBar(
    modifier = modifier,
    leading = {
      // 見出しは名前（下に日付）。未命名なら「名前を付ける」を色付きで出し、押せば名前を付けられると分かるようにする。
      MapBackTitle(
        title = if (track.hasName) track.name.orEmpty() else "名前を付ける",
        subtitle = DateFormatters.date(track.startTime),
        onBack = onBack,
        onTitleClick = onRename,
        titleClickLabel = if (track.hasName) "名前を編集" else "名前を付ける",
        titleIsPlaceholder = !track.hasName,
        modifier = Modifier.weight(1f),
      )
    },
    actions = {
      // お気に入りはその場で切り替えるものなので、⋮ にしまわず見えている所に置く（一覧の行のハートと同じ）。
      MapRoundButton(
        icon = if (track.isFavorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite,
        contentDescription = if (track.isFavorite) "お気に入りから外す" else "お気に入りに入れる",
        onClick = onToggleFavorite,
        active = track.isFavorite,
        modifier = Modifier.testTag("trackFavoriteButton"),
      )
      RegisteredPlacesLayerButton(mapPlaces) {
        MapLayerSwitchItem(icon = R.drawable.ic_photo, title = "写真", checked = showPhotos, onToggle = onToggleShowPhotos)
      }
      // 中身が 1 つも無いとき（記録中で点が 2 つ未満のリリース版）は ⋮ を出さない（空のメニューを開かせない）。
      if (track.hasMenuItems()) {
        MapOverflowMenuButton { close ->
          TrackDetailMenuItems(
            track = track,
            tuningMode = tuningMode,
            canReanalyze = canReanalyze,
            canTune = canTune,
            onAddPhoto = onAddPhoto,
            onDelete = onDelete,
            onReanalyze = onReanalyze,
            onToggleTuning = onToggleTuning,
            onOpenDebugInfo = onOpenDebugInfo,
            close = close,
          )
        }
      }
    },
    status = {
      if (track.isActive) {
        Row { RecordingStatusPill(startTime = track.startTime) }
      }
    },
  )
}

/**
 * ⋮ の中身（並びの基準 → docs/designs/ui-direction.md の「⋮ に入れるもの」）。直すもの（再解析）→ 区切り線 → 削除
 * （確かめずに消し、スナックバーで取り消せる）→ 区切り線 → 開発版だけのもの。出ていない段の区切り線は引かない。
 */
@Composable
private fun ColumnScope.TrackDetailMenuItems(
  track: TrackView,
  tuningMode: Boolean,
  canReanalyze: Boolean,
  canTune: Boolean,
  onAddPhoto: () -> Unit,
  onDelete: () -> Unit,
  onReanalyze: () -> Unit,
  onToggleTuning: () -> Unit,
  onOpenDebugInfo: () -> Unit,
  close: () -> Unit,
) {
  val showReanalyze = track.showsReanalyze()
  val showDelete = track.showsDelete()
  val showDebug = track.showsDebug()
  // 写真の追加。記録中の経路には出さない（停止すると出る）。
  if (!track.isActive) {
    DropdownMenuItem(
      text = { Text("写真を追加") },
      onClick = {
        close()
        onAddPhoto()
      },
    )
  }
  // 再解析: 一覧に無い立ち寄りを検出して、選択式で追加する（非破壊）。記録中も出す（誤って消した立ち寄りの復旧用）。
  // 候補は境界以前＝「確定済みの過去」だけに絞られ、滞在中・末尾はライブ検出に任せる。
  if (showReanalyze) {
    DropdownMenuItem(
      text = { Text("再解析") },
      enabled = canReanalyze,
      onClick = {
        close()
        onReanalyze()
      },
    )
  }
  // 記録中の経路は消さない（記録サービスが書き続けている）。止めてから消す。
  if (showDelete) {
    if (showReanalyze) HorizontalDivider()
    DropdownMenuItem(
      text = { Text("この記録を削除", color = MaterialTheme.colorScheme.error) },
      onClick = {
        close()
        onDelete()
      },
    )
  }
  if (showDebug) {
    if (showReanalyze || showDelete) HorizontalDivider()
    DropdownMenuItem(
      text = { Text(if (tuningMode) "補正の調整をやめる" else "補正を調整") },
      enabled = canTune,
      onClick = {
        close()
        onToggleTuning()
      },
    )
    DropdownMenuItem(
      text = { Text("GPS詳細（デバッグ）") },
      onClick = {
        close()
        onOpenDebugInfo()
      },
    )
  }
}

/** 再解析を出すか（点が 2 つ以上）。 */
private fun TrackView.showsReanalyze(): Boolean = points.size >= 2

/** 削除を出すか（記録中の経路は消さない。記録サービスが書き続けている）。 */
private fun TrackView.showsDelete(): Boolean = !isActive

/** 開発版だけの補正の調整・GPS 詳細を出すか。 */
private fun TrackView.showsDebug(): Boolean = BuildConfig.DEBUG && points.isNotEmpty()

/** ⋮ に出す項目が 1 つでもあるか。 */
private fun TrackView.hasMenuItems(): Boolean = !isActive || showsReanalyze() || showsDelete() || showsDebug()
