package ca.ilianokokoro.umihi.music.extensions

import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.models.ArtistLinksCodec
import ca.ilianokokoro.umihi.music.models.Song

/**
 * Returns the per-artist links for this song.
 *
 * Prefers the structured list extracted from the YouTube Music runs (name + browseId per
 * artist). Falls back to a single link pointing at [Song.artistId] covering the whole
 * [Song.artists] string for songs that were stored before the structured list existed.
 */
fun Song.resolvedArtistLinks(): List<ArtistLink> {
    val decoded = ArtistLinksCodec.decode(artistLinks)
    if (decoded.isNotEmpty()) return decoded

    val fallbackId = artistId?.takeIf { it.isNotBlank() } ?: return emptyList()
    val artistsText = artists.trim()
    if (artistsText.isBlank()) return emptyList()
    return listOf(ArtistLink(name = artistsText, id = fallbackId))
}
