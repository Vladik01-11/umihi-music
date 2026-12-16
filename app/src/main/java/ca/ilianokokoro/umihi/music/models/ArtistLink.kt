package ca.ilianokokoro.umihi.music.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class ArtistLink(
    val name: String = "",
    val id: String = "",
)

/**
 * Serializes the per-artist list of a song. The list is stored as a JSON string in
 * [Song.artistLinks] so songs can keep a separate browseId for every artist instead of
 * a single id pointing at the first one.
 */
object ArtistLinksCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ArtistLink.serializer())

    private val separatorChars = charArrayOf(',', '&', '•', ' ', '\t', '\n', '·')

    private fun cleanName(name: String): String =
        name.trim().trimStart(*separatorChars).trimEnd(*separatorChars).trim()

    fun encode(links: List<ArtistLink>): String? {
        val filtered = links
            .map { link -> ArtistLink(name = cleanName(link.name), id = link.id.trim()) }
            .filter { it.name.isNotBlank() && it.id.isNotBlank() }
        if (filtered.isEmpty()) return null
        return runCatching { json.encodeToString(serializer, filtered) }.getOrNull()
    }

    fun decode(raw: String?): List<ArtistLink> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }
            .getOrDefault(emptyList())
            .map { link -> ArtistLink(name = cleanName(link.name), id = link.id.trim()) }
            .filter { it.name.isNotBlank() && it.id.isNotBlank() }
    }

    fun single(name: String, id: String?): String? {
        val validId = id?.takeIf { it.isNotBlank() } ?: return null
        val validName = cleanName(name)
        if (validName.isBlank()) return null
        return encode(listOf(ArtistLink(name = validName, id = validId)))
    }
}
