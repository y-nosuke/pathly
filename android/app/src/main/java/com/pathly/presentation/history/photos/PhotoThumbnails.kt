package com.pathly.presentation.history.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pathly.R
import com.pathly.domain.photo.OriginalState
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.io.File
import java.util.Date

/** 1 か所に並べるサムネイルの数（超えるときは、最後の枠を「+N」にする）。 */
private const val MAX_THUMBNAILS = 4

/** 立ち寄りの行の下・行の間に並べるサムネイル。押すと [onOpen]（「+N」は、隠れている先頭の写真）。 */
@Composable
internal fun PhotoStrip(photos: List<PhotoItem>, onOpen: (PhotoItem) -> Unit, modifier: Modifier = Modifier) {
  val overflowing = photos.size > MAX_THUMBNAILS
  val shown = if (overflowing) photos.take(MAX_THUMBNAILS - 1) else photos
  Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs)) {
    shown.forEach { photo ->
      Box(
        modifier = Modifier
          .size(THUMBNAIL_SIZE)
          .clip(MaterialTheme.shapes.small)
          .clickable { onOpen(photo) }
          .testTag("photoThumbnail")
          .semantics { contentDescription = "${DateFormatters.shortTime(Date.from(photo.takenAt))} の写真" },
      ) {
        PhotoImage(path = photo.path, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (photo.original == OriginalState.PENDING) {
          Icon(
            painterResource(R.drawable.ic_cloud_upload),
            contentDescription = "原本は送信待ち",
            tint = Color.White,
            modifier = Modifier
              .align(Alignment.BottomEnd)
              .padding(PathlySpacing.xs)
              .background(Color.Black.copy(alpha = 0.6f), CircleShape)
              .padding(2.dp)
              .size(14.dp),
          )
        }
      }
    }
    if (overflowing) {
      val rest = photos.drop(MAX_THUMBNAILS - 1)
      Box(
        modifier = Modifier
          .size(THUMBNAIL_SIZE)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.surfaceVariant)
          .clickable { onOpen(rest.first()) }
          .testTag("photoMore"),
        contentAlignment = Alignment.Center,
      ) {
        Text("+${rest.size}", style = MaterialTheme.typography.titleMedium)
      }
    }
  }
}

/** 縮小版の画像。無ければ「画像がありません」の枠を出す（書き出しには画像が入らない）。 */
@Composable
internal fun PhotoImage(
  path: String?,
  contentScale: ContentScale,
  modifier: Modifier = Modifier,
  textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  if (path != null) {
    AsyncImage(model = File(path), contentDescription = null, contentScale = contentScale, modifier = modifier)
  } else {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
      Text("画像がありません", style = MaterialTheme.typography.labelSmall, color = textColor, textAlign = TextAlign.Center)
    }
  }
}

private val THUMBNAIL_SIZE = 64.dp
