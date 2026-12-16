package com.pathly.presentation.places

import androidx.compose.runtime.Composable
import com.pathly.domain.query.PlaceView
import com.pathly.presentation.common.NameDialog

/**
 * 場所の名前を付ける・直すダイアログ。場所詳細・マーカーのシート・立ち寄りの行のどこから開いても同じ（中身は [NameDialog]）。
 * 空で保存すると自分で付けた名前が消え、Google の名前（無ければ住所など）に戻る。Google の名前があれば、それを元に書き換えられる。
 *
 * 場所の編集部（場所詳細・マーカーのシート）の中では［決める］で閉じ、編集部の［保存］で入る。立ち寄りの行など
 * 編集部の外から開くときは［保存］ですぐ入る（→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
 *
 * @param onConfirm 自分の名前。Google の名前と同じなら付けなかった扱いで空を渡す
 *   （登録のときと同じ。Google の名前が変わっても追う）。空なら名前を消す。
 * @param currentName 欄に最初に入れる名前（編集部の中では、保存していない名前があればそれ）。
 * @param confirmLabel 確定のボタンの字（すぐ入るなら「保存」、編集部の［保存］まで待つなら「決める」）。
 */
@Composable
internal fun PlaceNameDialog(
  place: PlaceView,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
  currentName: String = place.name.orEmpty(),
  confirmLabel: String = "保存",
) {
  val googleName = place.googleName
  NameDialog(
    title = "場所の名前",
    initialName = currentName,
    // 自分の名前が無いときの表示名（Google の名前・無ければ住所や座標）。
    defaultName = place.copy(name = null).displayName,
    emptyHint = if (googleName != null) "空のときは Google の名前で表示します" else "空のときは住所などで表示します",
    candidateName = googleName,
    candidateLabel = "Google の名前から書き換える",
    fieldTestTag = "placeNameField",
    confirmLabel = confirmLabel,
    onDismiss = onDismiss,
    onConfirm = { typed -> onConfirm(typed.takeUnless { it.trim() == googleName?.trim() }.orEmpty()) },
  )
}
