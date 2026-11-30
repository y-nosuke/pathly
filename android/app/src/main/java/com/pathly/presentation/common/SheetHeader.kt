package com.pathly.presentation.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.ui.theme.PathlySpacing

/**
 * シートの見出しの行（つまみの行のすぐ下。本文の外に置き、スクロールしない → docs/designs/ui.md の「シートの中身の型」）。
 *
 * 見出しは titleMedium の太（2 行まで）、[subtitle] はその下の薄字。[onTitleClick] があれば見出しを押せるようにし（名前を変える）、
 * 右に小さな鉛筆を添える。[actions] は右端に置く補助の操作（すべて外す・すべて見る・閉じる・⋮）。アイコンのボタンは端から 4dp まで
 * 寄せ、文字だけの見出しは本文と同じ 20dp でそろえる。上のバーに見出しがある画面（詳細）のシートには置かない。
 */
@Composable
fun SheetHeader(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  onTitleClick: (() -> Unit)? = null,
  titleClickLabel: String? = null,
  /** 見出しの色。未命名の「名前を付ける」のような、押して埋めるものだけ primary にする。 */
  titleColor: Color = Color.Unspecified,
  /** 右端の操作があるか。あれば右の余白をアイコンのボタンに合わせて詰める。 */
  hasActions: Boolean = false,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      // 下は本文との間を少し空ける（副題が 2 行でも本文に詰まらないように）。
      .padding(start = SheetContentHorizontalPadding, end = if (hasActions) PathlySpacing.xs else SheetContentHorizontalPadding, bottom = PathlySpacing.sm)
      .testTag("sheetHeader"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(
      modifier = Modifier
        .weight(1f)
        .then(
          if (onTitleClick != null) {
            Modifier
              .clip(MaterialTheme.shapes.small)
              .clickable(onClickLabel = titleClickLabel, role = Role.Button, onClick = onTitleClick)
          } else {
            Modifier
          },
        )
        // 押せる見出しは、1 行でも 48dp 以上を押せるようにする。
        .heightIn(min = 48.dp)
        .padding(vertical = PathlySpacing.xxs),
      verticalArrangement = Arrangement.Center,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs)) {
        Text(
          // 地図の施設の名前は改行を含む（「英語名\n日本語名」）。2 行に収めるため、見出しでは空白にする。
          text = title.replace('\n', ' '),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = titleColor,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (onTitleClick != null) {
          Icon(
            painter = painterResource(R.drawable.ic_edit),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      subtitle?.let {
        Text(
          text = it,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    actions()
  }
}

/**
 * シートの中の「やること」の帯。出ているときだけ出し、押すとその操作を始める（右端に ›）。
 * 置く側で左右の余白（[SheetContentHorizontalPadding]）を付ける（本文の中なら本文の余白のまま）。
 */
@Composable
fun SheetTodoBanner(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 44.dp),
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = PathlySpacing.md, vertical = PathlySpacing.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Icon(painter = painterResource(R.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.size(20.dp))
    }
  }
}
