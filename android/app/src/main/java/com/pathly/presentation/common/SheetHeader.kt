package com.pathly.presentation.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing

/**
 * シートの見出しの行（つまみの行のすぐ下。本文の外に置き、スクロールしない → docs/designs/ui.md の「シートの中身の型」）。
 *
 * 見出しは titleMedium の太（2 行まで）、[subtitle] はその下の薄字。[onTitleClick] があれば見出しを押せるようにし（名前を変える）、
 * 右に小さな鉛筆を添える。[badge] は見出しのすぐ右に添える印。[actions] は右端に置く補助の操作（すべて外す・すべて見る・閉じる・⋮）。アイコンのボタンは端から 4dp まで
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
  /** 見出しのすぐ右に添える小さな印（場所のシートの「登録済み」「未登録」）。 */
  badge: (@Composable () -> Unit)? = null,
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
        // 名前が長くても見えるよう、見出しの字が先に省略される（字の weight は fill = false）。
        badge?.invoke()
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

/** [SheetTabs] の 1 つのタブ。[count] が 1 以上なら名前の後ろに添える（「履歴 2」。いま地図に重ねている数など）。 */
data class SheetTab(val label: String, val count: Int = 0, val testTag: String? = null)

/** [SheetTabs] の行の高さ（シートの高さを決めるときに足す）。 */
val SheetTabsHeight: Dp = 48.dp

/**
 * タブを持つシートの見出しの行（docs/designs/ui.md の「シートの中身の型」）。見出しの行の位置に、左寄せで字だけのタブを並べる。
 * 選んでいるタブは primary の太字と下線、ほかは薄字。[actions] は右端の補助の操作（見出しの行と同じ置き方）。
 */
@Composable
fun SheetTabs(
  tabs: List<SheetTab>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .height(SheetTabsHeight)
      // タブの字の左端を本文の 20dp にそろえる（押せる範囲はタブの左右に広げてある）。
      .padding(start = SheetContentHorizontalPadding - PathlySpacing.sm, end = PathlySpacing.xs)
      .testTag("sheetTabs"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(modifier = Modifier.weight(1f).fillMaxHeight().selectableGroup()) {
      tabs.forEachIndexed { index, tab ->
        val selected = index == selectedIndex
        val fullLabel = if (tab.count > 0) "${tab.label} ${tab.count}" else tab.label
        val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        Row(
          modifier = Modifier
            .fillMaxHeight()
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
            // 読み上げとテストでは「履歴 2」の 1 つの名前にする（幅を取るための見えない字は読ませない）。
            .semantics { text = AnnotatedString(fullLabel) }
            .padding(horizontal = PathlySpacing.sm)
            .then(tab.testTag?.let { Modifier.testTag(it) } ?: Modifier),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          // 字の幅で隣のタブが動かないよう、名前は太字の幅、数はどのタブも 1 桁分の場所をはじめから取る
          // （選ぶと太字になる・数が付くたびに右のタブがずれないように。3 つのタブの間隔もそろう）。
          Column(modifier = Modifier.width(IntrinsicSize.Max).clearAndSetSemantics {}) {
            Spacer(modifier = Modifier.height(TAB_INDICATOR_HEIGHT))
            Box {
              TabText(tab.label, FontWeight.Bold, Color.Transparent)
              TabText(tab.label, if (selected) FontWeight.Bold else FontWeight.Medium, color)
            }
            Spacer(modifier = Modifier.height(PathlySpacing.xxs))
            // 下線はタブの名前の幅にそろえる。
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(TAB_INDICATOR_HEIGHT)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, PathlyShapes.pill),
            )
          }
          Box(modifier = Modifier.clearAndSetSemantics {}) {
            TabText(" 8", FontWeight.Bold, Color.Transparent)
            if (tab.count > 0) TabText(" ${tab.count}", if (selected) FontWeight.Bold else FontWeight.Medium, color)
          }
        }
      }
    }
    actions()
  }
}

private val TAB_INDICATOR_HEIGHT = 3.dp

@Composable
private fun TabText(text: String, fontWeight: FontWeight, color: Color) {
  Text(text = text, style = MaterialTheme.typography.titleSmall, fontWeight = fontWeight, color = color, maxLines = 1)
}
