package ca.ilianokokoro.umihi.music.ui.components.song

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import ca.ilianokokoro.umihi.music.extensions.resolvedArtistLinks
import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.models.Song

/**
 * Appends [artistText] to this [AnnotatedString.Builder], turning every artist from [links]
 * into its own clickable [LinkAnnotation.Clickable]. Artist names are matched in order inside
 * [artistText] so separators (", ", " & ", " • " etc.) stay exactly as provided by YouTube.
 *
 * If none of the link names can be located in [artistText], the whole text becomes a single
 * link to the first artist as a graceful fallback.
 */
internal fun AnnotatedString.Builder.appendArtistsWithLinks(
    artistText: String,
    links: List<ArtistLink>,
    color: Color,
    tagPrefix: String,
    onClick: (ArtistLink) -> Unit,
) {
    if (artistText.isBlank() || links.isEmpty()) {
        append(artistText)
        return
    }

    fun link(link: ArtistLink, index: Int, text: String) {
        withLink(
            LinkAnnotation.Clickable(
                tag = "$tagPrefix:${link.id}:$index",
                styles = TextLinkStyles(style = SpanStyle(color = color)),
                linkInteractionListener = { onClick(link) }
            )
        ) {
            append(text)
        }
    }

    var cursor = 0
    var linkIndex = 0
    var appliedLinks = 0

    while (cursor < artistText.length && linkIndex < links.size) {
        val link = links[linkIndex]
        val name = link.name
        val matchIndex = if (name.isBlank()) -1 else artistText.indexOf(name, cursor)
        if (matchIndex < 0) {
            linkIndex++
            continue
        }
        if (matchIndex > cursor) {
            append(artistText.substring(cursor, matchIndex))
        }
        link(link, linkIndex, name)
        appliedLinks++
        cursor = matchIndex + name.length
        linkIndex++
    }

    if (appliedLinks == 0) {
        link(links.first(), 0, artistText)
        return
    }

    if (cursor < artistText.length) {
        append(artistText.substring(cursor))
    }
}

internal fun buildArtistsAnnotatedString(
    artistText: String,
    links: List<ArtistLink>,
    color: Color,
    tagPrefix: String,
    onClick: ((ArtistLink) -> Unit)?,
): AnnotatedString = buildAnnotatedString {
    if (onClick != null && links.isNotEmpty()) {
        appendArtistsWithLinks(
            artistText = artistText,
            links = links,
            color = color,
            tagPrefix = tagPrefix,
            onClick = onClick,
        )
    } else {
        append(artistText)
    }
}

@Composable
fun rememberArtistLinks(song: Song): List<ArtistLink> =
    remember(song.artistLinks, song.artistId, song.artists) {
        song.resolvedArtistLinks()
    }
