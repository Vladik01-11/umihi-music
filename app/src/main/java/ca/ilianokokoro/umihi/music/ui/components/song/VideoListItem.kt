package ca.ilianokokoro.umihi.music.ui.components.song

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.cache.CoilImageLoader
import ca.ilianokokoro.umihi.music.models.VideoResult
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

@Composable
fun VideoListItem(
    video: VideoResult,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    onChannelClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val dot = stringResource(R.string.dot)
    val hasMeta = video.channelName.isNotBlank() || video.viewsText.isNotBlank()
    val metaText = remember(video.channelName, video.viewsText, video.duration, dot) {
        buildList {
            if (video.channelName.isNotBlank()) add(video.channelName)
            if (video.viewsText.isNotBlank()) add(video.viewsText)
            if (video.duration.isNotBlank()) add(video.duration)
        }.joinToString(" $dot ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onPress)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(140.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(video.thumbnailHref)
                    .crossfade(Constants.Animation.IMAGE_FADE_DURATION)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
                imageLoader = CoilImageLoader.get(context),
                error = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest),
                placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = video.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (hasMeta) {
                Text(
                    text = metaText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (onChannelClick != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = if (onChannelClick != null) {
                        Modifier.clickable(onClick = onChannelClick)
                    } else {
                        Modifier
                    },
                )
            }
        }
    }
}
