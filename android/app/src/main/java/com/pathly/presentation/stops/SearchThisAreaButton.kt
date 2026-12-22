package com.pathly.presentation.stops

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.ui.theme.PathlySpacing

/**
 * 場所を選ぶシートの「このエリアで探す」（→ docs/specs/stops.md の「場所を選ぶシート」）。一覧の見出しの右に、いつも出す
 * （説明と一覧のそばにあるので見つけやすい）。押すと、地図に映っている範囲・地図の中心のまわりで候補を引き直す。
 */
@Composable
internal fun SearchThisAreaButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  TextButton(onClick = onClick, modifier = modifier, enabled = enabled) {
    Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(modifier = Modifier.width(PathlySpacing.xs))
    Text(SEARCH_THIS_AREA_LABEL)
  }
}

internal const val SEARCH_THIS_AREA_LABEL = "このエリアで探す"
