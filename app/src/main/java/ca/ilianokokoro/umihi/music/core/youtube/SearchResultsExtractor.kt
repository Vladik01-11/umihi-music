package ca.ilianokokoro.umihi.music.core.youtube

import ca.ilianokokoro.umihi.music.core.helpers.UmihiHelper.safeArray
import ca.ilianokokoro.umihi.music.core.helpers.UmihiHelper.safeObject
import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.models.ArtistLinksCodec
import ca.ilianokokoro.umihi.music.models.SearchAlbumResult
import ca.ilianokokoro.umihi.music.models.SearchArtistResult
import ca.ilianokokoro.umihi.music.models.SearchEntry
import ca.ilianokokoro.umihi.music.models.SearchResults
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.models.VideoResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parses the unfiltered ("All") search response and the videos-filtered response.
 *
 * The "All" response is a flat list of `itemSectionRenderer` sections (mostly one row each),
 * classified by the label in the second flex column ("Song", "Video", "Album", "Single", "EP",
 * "Playlist", "Artist", "Profile", "Episode", "Podcast", "Chart"), optionally preceded by a
 * `musicCardShelfRenderer` top result.
 */
object SearchResultsExtractor {

    private val durationRegex = Regex("""^\d+:\d{2}(:\d{2})?$""")
    private val playsRegex = Regex("""^\d[\d,.]*\s*(plays|songs)$""", RegexOption.IGNORE_CASE)

    fun extractSearchResults(jsonString: String): SearchResults {
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val sections = searchSections(json) ?: return SearchResults()

        val items = mutableListOf<SearchEntry>()

        for (section in sections) {
            val sectionObj = section.safeObject() ?: continue

            val cardShelf = sectionObj["musicCardShelfRenderer"]?.safeObject()
            if (cardShelf != null) {
                parseCardShelf(cardShelf, items)
                continue
            }

            val itemSection = sectionObj["itemSectionRenderer"]?.safeObject() ?: continue
            val contents = itemSection["contents"]?.safeArray() ?: continue

            for (item in contents) {
                val renderer = item.safeObject()
                    ?.get("musicResponsiveListItemRenderer")
                    ?.safeObject()
                    ?: continue
                parseResponsiveItem(renderer, items)
            }
        }

        val seen = mutableSetOf<String>()
        val deduped = items.filter { entry -> seen.add(entry.dedupeKey) }
        return SearchResults(items = deduped)
    }

    private val SearchEntry.dedupeKey: String
        get() = when (this) {
            is SearchEntry.SongEntry -> "song:${song.youtubeId}"
            is SearchEntry.VideoEntry -> "video:${video.videoId}"
            is SearchEntry.AlbumEntry -> "album:${album.id}"
            is SearchEntry.ArtistEntry -> "artist:${artist.id}"
        }

    /** Parses the single `musicShelfRenderer` returned by the "Videos" filter. */
    fun extractVideoResults(jsonString: String): List<VideoResult> {
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val sections = searchSections(json) ?: return emptyList()

        val videos = mutableListOf<VideoResult>()
        for (section in sections) {
            val shelf = section.safeObject()?.get("musicShelfRenderer")?.safeObject() ?: continue
            val contents = shelf["contents"]?.safeArray() ?: continue
            for (item in contents) {
                val renderer = item.safeObject()
                    ?.get("musicResponsiveListItemRenderer")
                    ?.safeObject()
                    ?: continue
                parseVideoRow(renderer)?.let { videos.add(it) }
            }
        }
        return videos.distinctBy { it.videoId }
    }

    private fun searchSections(json: JsonObject): JsonArray? {
        val tabs = json["contents"]
            ?.safeObject()?.get("tabbedSearchResultsRenderer")
            ?.safeObject()?.get("tabs")
            ?.safeArray() ?: return null

        val selectedTab = tabs.firstOrNull {
            it.safeObject()?.get("tabRenderer")
                ?.safeObject()?.get("selected")
                ?.jsonPrimitive?.booleanOrNull == true
        }?.safeObject()?.get("tabRenderer")?.safeObject() ?: return null

        return selectedTab["content"]
            ?.safeObject()?.get("sectionListRenderer")
            ?.safeObject()?.get("contents")
            ?.safeArray()
    }

    private fun parseCardShelf(cardShelf: JsonObject, items: MutableList<SearchEntry>) {
        val titleRuns = cardShelf["title"]?.safeObject()?.get("runs")?.safeArray()
        val title = runsText(titleRuns).trim()
        val subtitleParts = runsTexts(cardShelf["subtitle"]?.safeObject()?.get("runs")?.safeArray())
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "•" }
        val firstSubtitle = subtitleParts.firstOrNull().orEmpty()
        val thumbnail = YoutubeDataExtractor.getBestThumbnailUrl(cardShelf["thumbnail"])

        val onTap = cardShelf["onTap"]?.safeObject()
        val watchVideoId = onTap?.get("watchEndpoint")?.safeObject()?.get("videoId")
            ?.jsonPrimitive?.contentOrNull
        val browseId = onTap?.get("browseEndpoint")?.safeObject()?.get("browseId")
            ?.jsonPrimitive?.contentOrNull

        when {
            watchVideoId != null -> {
                val duration = subtitleParts.lastOrNull { durationRegex.matches(it) }.orEmpty()
                val isVideo = firstSubtitle.equals("Video", ignoreCase = true)
                val cardSubtitleRuns = cardShelf["subtitle"]?.safeObject()
                    ?.get("runs")?.safeArray()?.toList().orEmpty()
                val artistMeta = extractArtistMeta(
                    runs = cardSubtitleRuns,
                    skipLabel = firstSubtitle.equals("Song", ignoreCase = true) ||
                        isVideo,
                )
                val albumMeta = extractAlbumMeta(cardSubtitleRuns)
                val viewsText = subtitleParts
                    .firstOrNull { it.contains("views", ignoreCase = true) }.orEmpty()

                if (isVideo) {
                    items.add(
                        SearchEntry.VideoEntry(
                            VideoResult(
                                videoId = watchVideoId,
                                title = title,
                                channelName = artistMeta.text,
                                channelId = artistMeta.artistId,
                                thumbnailHref = thumbnail,
                                duration = duration,
                                viewsText = viewsText,
                            )
                        )
                    )
                } else {
                    items.add(
                        SearchEntry.SongEntry(
                            Song(
                                youtubeId = watchVideoId,
                                title = title,
                                artists = artistMeta.text,
                                duration = duration,
                                thumbnailHref = thumbnail,
                                artistId = artistMeta.artistId,
                                artistLinks = ArtistLinksCodec.encode(artistMeta.links),
                                albumId = albumMeta?.id,
                                albumTitle = albumMeta?.title,
                            )
                        )
                    )
                }
            }

            browseId != null && browseId.startsWith("MPREb") -> {
                items.add(
                    SearchEntry.AlbumEntry(
                        SearchAlbumResult(
                            id = browseId,
                            title = title,
                            subtitle = subtitleParts.joinToString(" • "),
                            thumbnailHref = thumbnail,
                            isSingle = firstSubtitle.equals("Single", ignoreCase = true),
                        )
                    )
                )
            }

            browseId != null && browseId.startsWith("UC") -> {
                items.add(
                    SearchEntry.ArtistEntry(
                        SearchArtistResult(
                            id = browseId,
                            name = title,
                            subtitle = subtitleParts.joinToString(" • "),
                            thumbnailHref = thumbnail,
                            isProfile = firstSubtitle.equals("Profile", ignoreCase = true),
                        )
                    )
                )
            }
        }

        // Rows previewed inside the card (e.g. top songs of an artist card).
        val cardIsArtist = browseId != null && browseId.startsWith("UC")
        cardShelf["contents"]?.safeArray()?.forEach { item ->
            val renderer = item.safeObject()
                ?.get("musicResponsiveListItemRenderer")
                ?.safeObject()
                ?: return@forEach
            parseResponsiveItem(
                renderer = renderer,
                items = items,
                fallbackArtistName = if (cardIsArtist) title else null,
                fallbackArtistId = if (cardIsArtist) browseId else null,
            )
        }
    }

    private fun parseResponsiveItem(
        renderer: JsonObject,
        items: MutableList<SearchEntry>,
        fallbackArtistName: String? = null,
        fallbackArtistId: String? = null,
    ) {
        val columns = flexColumnRuns(renderer)
        val titleRuns = columns.getOrNull(0).orEmpty()
        val subtitleRuns = columns.getOrNull(1).orEmpty()

        val title = runsText(titleRuns).trim()
        val subtitleParts = runsTexts(subtitleRuns)
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "•" }
        val label = subtitleParts.firstOrNull().orEmpty()

        val videoId = renderer["playlistItemData"]?.safeObject()?.get("videoId")
            ?.jsonPrimitive?.contentOrNull
            ?: titleRuns.firstNotNullOfOrNull { run ->
                run.safeObject()?.get("navigationEndpoint")?.safeObject()
                    ?.get("watchEndpoint")?.safeObject()?.get("videoId")
                    ?.jsonPrimitive?.contentOrNull
            }
            ?: overlayWatchVideoId(renderer)

        val navigationBrowse = renderer["navigationEndpoint"]?.safeObject()
            ?.get("browseEndpoint")?.safeObject()
        val browseId = navigationBrowse?.get("browseId")?.jsonPrimitive?.contentOrNull
        val pageType = navigationBrowse
            ?.get("browseEndpointContextSupportedConfigs")?.safeObject()
            ?.get("browseEndpointContextMusicConfig")?.safeObject()
            ?.get("pageType")?.jsonPrimitive?.contentOrNull
        val thumbnail = YoutubeDataExtractor.getBestThumbnailUrl(renderer["thumbnail"])

        val musicVideoType = titleRuns.firstNotNullOfOrNull { run ->
            run.safeObject()?.get("navigationEndpoint")?.safeObject()
                ?.get("watchEndpoint")?.safeObject()
                ?.get("watchEndpointMusicSupportedConfigs")?.safeObject()
                ?.get("watchEndpointMusicConfig")?.safeObject()
                ?.get("musicVideoType")?.jsonPrimitive?.contentOrNull
        }

        when {
            label.equals("Song", ignoreCase = true) || musicVideoType == "MUSIC_VIDEO_TYPE_ATV" -> {
                if (videoId == null) return
                val artistMeta = extractArtistMeta(subtitleRuns, skipLabel = true)
                val albumMeta = extractAlbumMeta(subtitleRuns)
                val artistName = artistMeta.text.ifBlank { fallbackArtistName.orEmpty() }
                val artistId = artistMeta.artistId ?: fallbackArtistId
                val links = artistMeta.links.ifEmpty {
                    if (artistName.isNotBlank() && artistId != null) {
                        listOf(ArtistLink(name = artistName, id = artistId))
                    } else {
                        emptyList()
                    }
                }
                items.add(
                    SearchEntry.SongEntry(
                        Song(
                            youtubeId = videoId,
                            title = title,
                            artists = artistName,
                            duration = subtitleParts.lastOrNull { durationRegex.matches(it) }.orEmpty(),
                            thumbnailHref = thumbnail,
                            artistId = artistId,
                            artistLinks = ArtistLinksCodec.encode(links),
                            albumId = albumMeta?.id,
                            albumTitle = albumMeta?.title,
                        )
                    )
                )
            }

            label.equals("Video", ignoreCase = true) ||
                musicVideoType == "MUSIC_VIDEO_TYPE_UGC" ||
                musicVideoType == "MUSIC_VIDEO_TYPE_OMV" -> {
                parseVideoRow(renderer)?.let { items.add(SearchEntry.VideoEntry(it)) }
            }

            label.equals("Episode", ignoreCase = true) -> {
                if (videoId == null) return
                val duration = subtitleParts.lastOrNull { durationRegex.matches(it) }.orEmpty()
                val ownerRun = subtitleRuns.lastOrNull { run ->
                    val text = run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
                        ?.trim() ?: return@lastOrNull false
                    text != "•" && !text.equals(label, ignoreCase = true) &&
                        !durationRegex.matches(text) && text != duration &&
                        run.safeObject()?.get("navigationEndpoint") != null
                }
                val owner = ownerRun?.safeObject()?.get("text")?.jsonPrimitive
                    ?.contentOrNull?.trim()
                    ?: subtitleParts
                        .drop(1)
                        .lastOrNull { part ->
                            part != "•" && part != duration && !durationRegex.matches(part) &&
                                !part.contains("views", ignoreCase = true)
                        }.orEmpty()
                items.add(
                    SearchEntry.VideoEntry(
                        VideoResult(
                            videoId = videoId,
                            title = title,
                            channelName = owner,
                            thumbnailHref = thumbnail,
                            duration = duration,
                        )
                    )
                )
            }

            browseId != null && (browseId.startsWith("MPREb") ||
                pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                label.equals("Album", ignoreCase = true) ||
                label.equals("Single", ignoreCase = true) ||
                label.equals("EP", ignoreCase = true)) -> {
                if (browseId == null) return
                items.add(
                    SearchEntry.AlbumEntry(
                        SearchAlbumResult(
                            id = browseId,
                            title = title,
                            subtitle = subtitleParts.joinToString(" • "),
                            thumbnailHref = thumbnail,
                            isSingle = label.equals("Single", ignoreCase = true),
                        )
                    )
                )
            }

            browseId != null && (browseId.startsWith("UC") ||
                pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                label.equals("Artist", ignoreCase = true) ||
                label.equals("Profile", ignoreCase = true)) -> {
                items.add(
                    SearchEntry.ArtistEntry(
                        SearchArtistResult(
                            id = browseId,
                            name = title,
                            subtitle = subtitleParts.joinToString(" • "),
                            thumbnailHref = thumbnail,
                            isProfile = label.equals("Profile", ignoreCase = true) ||
                                pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL",
                        )
                    )
                )
            }

            // Playlists / Charts / Podcasts are not shown in this app.
            else -> Unit
        }
    }

    private fun parseVideoRow(renderer: JsonObject): VideoResult? {
        val columns = flexColumnRuns(renderer)
        val titleRuns = columns.getOrNull(0).orEmpty()
        val subtitleRuns = columns.getOrNull(1).orEmpty()

        val videoId = renderer["playlistItemData"]?.safeObject()?.get("videoId")
            ?.jsonPrimitive?.contentOrNull
            ?: titleRuns.firstNotNullOfOrNull { run ->
                run.safeObject()?.get("navigationEndpoint")?.safeObject()
                    ?.get("watchEndpoint")?.safeObject()?.get("videoId")
                    ?.jsonPrimitive?.contentOrNull
            }
            ?: overlayWatchVideoId(renderer)
            ?: return null

        val title = runsText(titleRuns).trim()
        val subtitleParts = runsTexts(subtitleRuns).map { it.trim() }
        val parts = subtitleParts.filter { it != "•" && !it.equals("Video", ignoreCase = true) }

        val channelRun = subtitleRuns.firstOrNull { run ->
            run.safeObject()?.get("navigationEndpoint")?.safeObject()
                ?.get("browseEndpoint") != null
        }
        val channelName = channelRun?.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            ?.trim()
            ?: parts.firstOrNull { part ->
                !part.contains("views", ignoreCase = true) && !durationRegex.matches(part)
            }.orEmpty()
        val channelId = channelRun?.safeObject()?.get("navigationEndpoint")?.safeObject()
            ?.get("browseEndpoint")?.safeObject()?.get("browseId")?.jsonPrimitive?.contentOrNull

        return VideoResult(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailHref = YoutubeDataExtractor.getBestThumbnailUrl(renderer["thumbnail"]),
            duration = subtitleParts.lastOrNull { durationRegex.matches(it) }.orEmpty(),
            viewsText = subtitleParts.firstOrNull { it.contains("views", ignoreCase = true) }.orEmpty(),
        )
    }

    private fun overlayWatchVideoId(renderer: JsonObject): String? =
        renderer["overlay"]?.safeObject()
            ?.get("musicItemThumbnailOverlayRenderer")?.safeObject()
            ?.get("content")?.safeObject()
            ?.get("musicPlayButtonRenderer")?.safeObject()
            ?.get("playNavigationEndpoint")?.safeObject()
            ?.get("watchEndpoint")?.safeObject()
            ?.get("videoId")?.jsonPrimitive?.contentOrNull

    /**
     * Extracts artist name/links from a subtitle column. When [skipLabel] is true a leading
     * "Song"/"Video" label and the following bullet are skipped.
     */
    private fun extractArtistMeta(
        runs: List<JsonElement>,
        skipLabel: Boolean,
    ): ParsedArtistMeta {
        var startIndex = 0
        if (skipLabel) {
            val first = runs.firstOrNull()?.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            if (first != null && (
                    first.trim().equals("Song", ignoreCase = true) ||
                        first.trim().equals("Video", ignoreCase = true)
                    )
            ) {
                startIndex = 1
                val next = runs.getOrNull(1)?.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
                if (next?.trim() == "•") startIndex = 2
            }
        }

        val names = mutableListOf<String>()
        val links = mutableListOf<ArtistLink>()
        var artistId: String? = null

        for (run in runs.drop(startIndex)) {
            val runObj = run.safeObject() ?: continue
            val text = runObj["text"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
            if (text == "•" || text.contains("•") || isMetaNoise(text)) break

            val browse = runObj["navigationEndpoint"]?.safeObject()
                ?.get("browseEndpoint")?.safeObject()
            val browseId = browse?.get("browseId")?.jsonPrimitive?.contentOrNull
            val pageType = browse
                ?.get("browseEndpointContextSupportedConfigs")?.safeObject()
                ?.get("browseEndpointContextMusicConfig")?.safeObject()
                ?.get("pageType")?.jsonPrimitive?.contentOrNull

            val isArtist = browseId != null && (
                pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                    browseId.startsWith("UC") ||
                    browseId.startsWith("MPLA")
                )
            if (isArtist) {
                if (artistId == null) artistId = browseId
                val cleanName = text.substringBefore("•").trim()
                if (cleanName.isNotBlank() && links.none { it.id == browseId }) {
                    links.add(ArtistLink(name = cleanName, id = browseId))
                }
            }
            names.add(text)
        }

        return ParsedArtistMeta(
            text = names.joinToString("").trim(),
            artistId = artistId,
            links = links,
        )
    }

    /** Read the source album link directly from the search result's own subtitle runs. */
    private fun extractAlbumMeta(runs: List<JsonElement>): ParsedAlbumMeta? =
        runs.firstNotNullOfOrNull { run ->
            val obj = run.safeObject() ?: return@firstNotNullOfOrNull null
            val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val browse = obj["navigationEndpoint"]?.safeObject()
                ?.get("browseEndpoint")?.safeObject()
            val id = browse?.get("browseId")?.jsonPrimitive?.contentOrNull
            val pageType = browse
                ?.get("browseEndpointContextSupportedConfigs")?.safeObject()
                ?.get("browseEndpointContextMusicConfig")?.safeObject()
                ?.get("pageType")?.jsonPrimitive?.contentOrNull
            if (id.isNullOrBlank() || !(pageType == "MUSIC_PAGE_TYPE_ALBUM" || id.startsWith("MPREb"))) {
                null
            } else {
                ParsedAlbumMeta(id = id, title = text)
            }
        }

    private fun isMetaNoise(text: String): Boolean =
        durationRegex.matches(text) ||
            text.contains("views", ignoreCase = true) ||
            playsRegex.matches(text)

    private fun flexColumnRuns(renderer: JsonObject): List<List<JsonElement>> =
        renderer["flexColumns"]?.safeArray()?.map { column ->
            column.safeObject()
                ?.get("musicResponsiveListItemFlexColumnRenderer")?.safeObject()
                ?.get("text")?.safeObject()
                ?.get("runs")?.safeArray()
                ?.toList()
                .orEmpty()
        }.orEmpty()

    private fun runsTexts(runs: List<JsonElement>?): List<String> =
        runs.orEmpty().mapNotNull { run ->
            run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
        }

    private fun runsText(runs: List<JsonElement>?): String = runsTexts(runs).joinToString("")

    private data class ParsedAlbumMeta(
        val id: String,
        val title: String,
    )

    private data class ParsedArtistMeta(
        val text: String = "",
        val artistId: String? = null,
        val links: List<ArtistLink> = emptyList(),
    )
}
