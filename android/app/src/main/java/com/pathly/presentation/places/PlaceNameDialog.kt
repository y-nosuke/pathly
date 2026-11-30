package com.pathly.presentation.places

import androidx.compose.runtime.Composable
import com.pathly.domain.model.Place
import com.pathly.presentation.common.NameDialog

/**
 * 場所の名前を付ける・直すダイアログ。場所詳細・マーカーのシート・立ち寄りの行のどこから開いても同じ（中身は [NameDialog]）。
 * 空で保存すると自分で付けた名前が消え、Google の名前（無ければ住所など）に戻る。Google の名前があれば、それを元に書き換えられる。
 *
 * @param onConfirm 保存する自分の名前。Google の名前と同じなら付けなかった扱いで空を渡す
 *   （登録のときと同じ。Google の名前が変わっても追う）。空なら名前を消す。
 */
@Composable
internal fun PlaceNameDialog(
  place: Place,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  val googleName = place.googleName
  NameDialog(
    title = "場所の名前",
    initialName = place.name.orEmpty(),
    // 自分の名前が無いときの表示名（Google の名前・無ければ住所や座標）。
    defaultName = place.copy(name = null).displayName,
    emptyHint = if (googleName != null) "空のときは Google の名前で表示します" else "空のときは住所などで表示します",
    candidateName = googleName,
    candidateLabel = "Google の名前から書き換える",
    fieldTestTag = "placeNameField",
    onDismiss = onDismiss,
    onConfirm = { typed -> onConfirm(typed.takeUnless { it.trim() == googleName?.trim() }.orEmpty()) },
  )
}
