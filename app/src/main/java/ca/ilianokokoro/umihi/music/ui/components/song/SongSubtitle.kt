package ca.ilianokokoro.umihi.music.ui.components.song

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.ui.icons.download_for_offline


private const val DOWNLOADED_ID = "downloaded"
private const val EXPLICIT_ID = "explicit"

private const val DOWNLOADED_SIZE = 16
private const val EXPLICIT_SIZE = 20

private val songInlineContent = mapOf(
    DOWNLOADED_ID to InlineTextContent(
        Placeholder(
            width = DOWNLOADED_SIZE.sp,
            height = DOWNLOADED_SIZE.sp,
            placeholderVerticalAlign = PlaceholderVerticalAlign.Center
        )
    ) {
        Icon(
            imageVector = download_for_offline,
            contentDescription = null,
            modifier = Modifier.size(DOWNLOADED_SIZE.dp)
        )
    },
    EXPLICIT_ID to InlineTextContent(
        Placeholder(
            width = EXPLICIT_SIZE.sp,
            height = EXPLICIT_SIZE.sp,
            placeholderVerticalAlign = PlaceholderVerticalAlign.Center
        )
    ) {
        ExplicitBadge(
            size = EXPLICIT_SIZE.dp,
        )
    }
)

@Composable
fun SongSubtitle(
    song: Song,
    modifier: Modifier = Modifier,
    onArtistClick: (() -> Unit)? = null,
) {
    val dot = stringResource(R.string.dot)
    val artistText = song.artists
    val durationText = song.duration
    val isDownloaded = song.downloaded
    val isExplicit = song.isExplicit
    val artistColor = if (onArtistClick != null) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val label = remember(
        artistText,
        durationText,
        isDownloaded,
        isExplicit,
        onArtistClick,
        artistColor
    ) {
        buildAnnotatedString {
            if (isDownloaded) {
                appendInlineContent(DOWNLOADED_ID)
                append(" ")
            }
            if (isExplicit) {
                appendInlineContent(EXPLICIT_ID)
                append(" ")
            }

            if (onArtistClick != null && artistText.isNotBlank()) {
                withLink(
                    LinkAnnotation.Clickable(
                        tag = "artist",
                        styles = TextLinkStyles(style = SpanStyle(color = artistColor)),
                        linkInteractionListener = { _ -> onArtistClick() }
                    )
                ) {
                    append(artistText)
                }
            } else {
                append(artistText)
            }

            append(" $dot $durationText")
        }
    }

    Text(
        text = label,
        inlineContent = songInlineContent,
        modifier = modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
