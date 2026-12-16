package ca.ilianokokoro.umihi.music.models

import androidx.compose.runtime.Immutable

/**
 * A channel (artist channel or user profile) returned by search.
 * [isProfile] is true for user channels (@handles) that have no artist page.
 */
@Immutable
data class SearchArtistResult(
    val id: String,
    val name: String = "",
    val subtitle: String = "",
    val thumbnailHref: String = "",
    val isProfile: Boolean = false,
)
