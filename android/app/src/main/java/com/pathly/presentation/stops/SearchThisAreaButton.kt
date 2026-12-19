package com.pathly.presentation.stops

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing

/**
 * 場所を選ぶシートが出ている間に地図を指で動かしたとき、地図の上に浮かべる「このエリアで探す」
 * （→ docs/specs/stops.md の「場所を選ぶシート」）。押すと、地図の中心のまわりで候補を引き直す。
 */
@Composable
internal fun SearchThisAreaButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
  Surface(
    shape = PathlyShapes.pill,
    color = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.primary,
    shadowElevation = PathlyElevation.floating,
    modifier = modifier.padding(top = PathlySpacing.xs),
  ) {
    Row(
      modifier = Modifier
        .clickable(onClick = onClick)
        .padding(horizontal = PathlySpacing.lg, vertical = PathlySpacing.sm),
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.size(18.dp))
      Text(SEARCH_THIS_AREA_LABEL, style = MaterialTheme.typography.labelLarge)
    }
  }
}

internal const val SEARCH_THIS_AREA_LABEL = "このエリアで探す"
