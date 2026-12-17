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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.extensions.resolvedArtistLinks
import ca.ilianokokoro.umihi.music.models.ArtistLink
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
    onArtistLinkClick: ((ArtistLink) -> Unit)? = null,
    artistLinksOverride: List<ArtistLink>? = null,
    onAlbumClick: (() -> Unit)? = null,
) {
    val dot = stringResource(R.string.dot)
    val artistText = song.artists
    val artistLinks = remember(song.artistLinks, song.artistId, artistText, artistLinksOverride) {
        artistLinksOverride ?: song.resolvedArtistLinks()
    }
    val durationText = song.duration
    val albumTitle = song.albumTitle?.takeIf { it.isNotBlank() }
    val isDownloaded = song.downloaded
    val isExplicit = song.isExplicit
    val clickable = onArtistLinkClick != null && artistLinks.isNotEmpty()
    val artistColor = if (clickable || onArtistClick != null) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val albumColor = MaterialTheme.colorScheme.primary

    val label = remember(
        artistText,
        artistLinks,
        durationText,
        albumTitle,
        onAlbumClick,
        isDownloaded,
        isExplicit,
        onArtistClick,
        onArtistLinkClick,
        onAlbumClick,
        albumColor,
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

            when {
                clickable && onArtistLinkClick != null -> {
                    appendArtistsWithLinks(
                        artistText = artistText,
                        links = artistLinks,
                        color = artistColor,
                        tagPrefix = "artist",
                        onClick = onArtistLinkClick,
                    )
                }

                onArtistClick != null && artistText.isNotBlank() -> {
                    appendArtistsWithLinks(
                        artistText = artistText,
                        links = listOf(ArtistLink(name = artistText, id = "artist")),
                        color = artistColor,
                        tagPrefix = "artist",
                        onClick = { _ -> onArtistClick() },
                    )
                }

                else -> append(artistText)
            }

            if (durationText.isNotBlank()) {
                append(" $dot $durationText")
            }
            if (albumTitle != null) {
                append(" $dot ")
                if (onAlbumClick != null && !song.albumId.isNullOrBlank()) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "song_album:${song.albumId}",
                            styles = TextLinkStyles(
                                style = SpanStyle(color = albumColor)
                            ),
                            linkInteractionListener = { onAlbumClick() }
                        )
                    ) {
                        append(albumTitle)
                    }
                } else {
                    append(albumTitle)
                }
            }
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