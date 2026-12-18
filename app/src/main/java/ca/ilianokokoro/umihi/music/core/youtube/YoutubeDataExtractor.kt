package ca.ilianokokoro.umihi.music.core.youtube

import android.content.Context
import android.widget.Toast
import androidx.core.net.toUri
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.UmihiHttpClient
import ca.ilianokokoro.umihi.music.core.helpers.LogHelper.printd
import ca.ilianokokoro.umihi.music.core.helpers.LogHelper.printe
import ca.ilianokokoro.umihi.music.core.helpers.UmihiHelper.safeArray
import ca.ilianokokoro.umihi.music.core.helpers.UmihiHelper.safeObject
import ca.ilianokokoro.umihi.music.data.database.AppDatabase
import ca.ilianokokoro.umihi.music.extensions.getClientName
import ca.ilianokokoro.umihi.music.extensions.toTimeString
import ca.ilianokokoro.umihi.music.models.AddToPlaylistOption
import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.models.ArtistLinksCodec
import ca.ilianokokoro.umihi.music.models.ArtistPage
import ca.ilianokokoro.umihi.music.models.PlaylistInfo
import ca.ilianokokoro.umihi.music.models.PlaylistType
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.models.UmihiSettings
import ca.ilianokokoro.umihi.music.models.VideoResult
import ca.ilianokokoro.umihi.music.models.youtube.MixPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import kotlin.time.Duration.Companion.milliseconds

var visitorData: String? = null

object YoutubeDataExtractor {
    /** Extract the exact “go to album” browse endpoint exposed by Music's watch-next response. */
    fun extractSongAlbumLink(response: String, videoId: String): Pair<String, String>? {
        val root = runCatching { Json.parseToJsonElement(response) }.getOrNull() ?: return null

        fun browseId(element: JsonElement): String? {
            val obj = element.safeObject() ?: return null
            // YouTube uses both navigationEndpoint and endpoint depending on renderer.
            for (key in listOf("navigationEndpoint", "endpoint")) {
                val endpoint = obj[key]?.safeObject()?.get("browseEndpoint")?.safeObject()
                val id = endpoint?.get("browseId")?.jsonPrimitive?.contentOrNull
                if (!id.isNullOrBlank() && (id.startsWith("MPREb") || id.startsWith("OLAK"))) return id
            }
            return null
        }

        fun titleIn(element: JsonElement): String? {
            val obj = element.safeObject() ?: return null
            return sequenceOf("title", "text", "label")
                .mapNotNull { key ->
                    val value = obj[key] ?: return@mapNotNull null
                    runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
                        ?: value.safeObject()?.get("runs")?.safeArray()?.joinToString("") { run ->
                            run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
                        }
                }
                .firstOrNull { it.isNotBlank() }
        }

        fun findCurrentTrackMenu(element: JsonElement): Pair<String, String>? {
            when (element) {
                is JsonObject -> {
                    val renderer = element["playlistPanelVideoRenderer"]?.safeObject()
                    if (renderer?.get("videoId")?.jsonPrimitive?.contentOrNull == videoId) {
                        val items = renderer["menu"]?.safeObject()
                            ?.get("menuRenderer")?.safeObject()?.get("items")?.safeArray().orEmpty()
                        for (item in items) {
                            val menuItem = item.safeObject()?.get("menuNavigationItemRenderer")?.safeObject() ?: continue
                            val label = menuItem["text"]?.safeObject()?.get("runs")?.safeArray()
                                ?.joinToString("") { run -> run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty() }
                                .orEmpty()
                            if (!label.contains("album", ignoreCase = true) && !label.contains("альбом", ignoreCase = true)) continue
                            val id = browseId(menuItem) ?: continue
                            val byline = renderer["longBylineText"]?.safeObject()?.get("runs")?.safeArray().orEmpty()
                            val albumTitle = byline.firstNotNullOfOrNull { run ->
                                val runObj = run.safeObject() ?: return@firstNotNullOfOrNull null
                                if (browseId(runObj) == id) runObj["text"]?.jsonPrimitive?.contentOrNull else null
                            }.orEmpty()
                            return id to albumTitle
                        }
                    }
                    element.values.forEach { child -> findCurrentTrackMenu(child)?.let { return it } }
                }
                is JsonArray -> element.forEach { child -> findCurrentTrackMenu(child)?.let { return it } }
                else -> Unit
            }
            return null
        }

        // Prefer the exact menu command the user sees (“Go to album”), tied to this video ID.
        findCurrentTrackMenu(root)?.let { return it }

        fun visit(element: JsonElement): Pair<String, String>? {
            when (element) {
                is JsonObject -> {
                    browseId(element)?.let { id -> return id to titleIn(element).orEmpty() }
                    element.values.forEach { child -> visit(child)?.let { return it } }
                }
                is JsonArray -> element.forEach { child -> visit(child)?.let { return it } }
                else -> Unit
            }
            return null
        }
        return visit(root)
    }

    fun extractYouTubeVideoId(url: String): String? {
        val uri = url.toUri()

        return when {
            uri.host?.contains("youtu.be") == true -> uri.lastPathSegment
            uri.host?.contains("youtube.com") == true || uri.host?.contains("music.youtube.com") == true -> uri.getQueryParameter(
                "v"
            )

            else -> null
        }
    }

    private val THUMBNAIL_KEYS = listOf(
        "musicThumbnailRenderer",
        "croppedSquareThumbnailRenderer",
        "thumbnailRenderer",
        "thumbnail",
        "thumbnails",
        "foregroundThumbnail",
    )

    fun getBestThumbnailUrl(element: JsonElement?): String {
        when (element) {
            is JsonArray -> element.asReversed().forEach { item ->
                getBestThumbnailUrl(item).takeIf { it.isNotBlank() }?.let { return it }
            }

            is JsonObject -> {
                THUMBNAIL_KEYS.forEach { key ->
                    getBestThumbnailUrl(element[key]).takeIf { it.isNotBlank() }?.let { return it }
                }
                element["url"]?.jsonPrimitive?.contentOrNull?.let { return it }
            }

            else -> Unit
        }
        return ""
    }

    private data class SongColumnMeta(
        val text: String = "",
        val artistId: String? = null,
        val artistLinks: List<ArtistLink> = emptyList(),
        val albumId: String? = null,
        val albumTitle: String? = null,
    )

    private data class AlbumColumnHit(
        val browseId: String,
        val title: String? = null,
    )

    fun getSongInfo(songMap: JsonElement, songInfoIndex: SongInfoType): String {
        return extractSongColumnMeta(songMap, songInfoIndex).text
    }

    private fun extractMetaFromRuns(
        runs: List<JsonElement>?,
        takeTextBeforeBullet: Boolean = true
    ): SongColumnMeta {
        if (runs.isNullOrEmpty()) return SongColumnMeta()

        val texts = runs.mapNotNull { run ->
            run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
        }

        val text = if (takeTextBeforeBullet) {
            val builder = StringBuilder()
            for (part in texts) {
                if (part.contains(" • ")) {
                    builder.append(part.substringBefore(" • "))
                    break
                }
                builder.append(part)
            }
            builder.toString()
        } else {
            texts.joinToString("")
        }

        var artistId: String? = null
        val artistLinks = mutableListOf<ArtistLink>()
        var albumId: String? = null
        var albumTitle: String? = null
        var seenBullet = false

        for (run in runs) {
            val runObj = run.safeObject() ?: continue
            val runText = runObj["text"]?.jsonPrimitive?.contentOrNull ?: continue
            val hasBullet = runText.contains(" • ")
            val beforeBullet = if (hasBullet) runText.substringBefore(" • ") else runText

            val browseEndpoint = runObj["navigationEndpoint"]
                ?.safeObject()
                ?.get("browseEndpoint")
                ?.safeObject()
            val browseId = browseEndpoint
                ?.get("browseId")
                ?.jsonPrimitive
                ?.contentOrNull

            val pageType = browseEndpoint
                ?.get("browseEndpointContextSupportedConfigs")
                ?.safeObject()
                ?.get("browseEndpointContextMusicConfig")
                ?.safeObject()
                ?.get("pageType")
                ?.jsonPrimitive
                ?.contentOrNull

            if (browseId.isNullOrBlank()) {
                if (hasBullet) seenBullet = true
                continue
            }

            if (!seenBullet) {
                val isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                    browseId.startsWith("UC") ||
                    browseId.startsWith("MPLA")
                if (isArtist) {
                    if (artistId == null) artistId = browseId
                    val linkName = beforeBullet.trim()
                    if (linkName.isNotBlank() && linkName.any { it.isLetterOrDigit() }) {
                        val existing = artistLinks.indexOfFirst { it.id == browseId }
                        if (existing == -1) {
                            artistLinks.add(ArtistLink(name = linkName, id = browseId))
                        }
                    }
                }
            } else {
                if (albumId == null && (
                            pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                            browseId.startsWith("MPREb")
                            )
                ) {
                    albumId = browseId
                    albumTitle = beforeBullet.trim()
                }
            }

            if (hasBullet) seenBullet = true
        }

        return SongColumnMeta(
            text = text,
            artistId = artistId,
            artistLinks = artistLinks,
            albumId = albumId,
            albumTitle = albumTitle,
        )
    }

    private fun extractSongColumnMeta(
        songMap: JsonElement,
        songInfoIndex: SongInfoType
    ): SongColumnMeta {
        val runs = songMap.safeObject()
            ?.get("flexColumns")
            ?.safeArray()
            ?.getOrNull(songInfoIndex.index)
            ?.safeObject()
            ?.get("musicResponsiveListItemFlexColumnRenderer")
            ?.safeObject()
            ?.get("text")
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()

        val base = extractMetaFromRuns(
            runs = runs,
            takeTextBeforeBullet = songInfoIndex == SongInfoType.ARTISTS
        )

        if (songInfoIndex == SongInfoType.TITLE) {
            val titleText = runs?.mapNotNull { run ->
                run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            }?.joinToString("").orEmpty()
            return base.copy(text = titleText)
        }

        if (songInfoIndex != SongInfoType.ARTISTS || base.albumId != null) {
            return base
        }

        // Fallback: rows from an artist page keep the album in its own column (the 4th one) with
        // no bullet separator, so scan every column after the artist one for an album browse id.
        val flexColumns = songMap.safeObject()?.get("flexColumns")?.safeArray() ?: return base
        for (index in 2 until flexColumns.size) {
            val runs = flexColumns.getOrNull(index)?.safeObject()
                ?.get("musicResponsiveListItemFlexColumnRenderer")?.safeObject()
                ?.get("text")?.safeObject()
                ?.get("runs")?.safeArray()
                ?: continue
            val albumRun = runs.firstNotNullOfOrNull { run ->
                val runObj = run.safeObject() ?: return@firstNotNullOfOrNull null
                val browse = runObj["navigationEndpoint"]?.safeObject()
                    ?.get("browseEndpoint")?.safeObject()
                val browseId = browse?.get("browseId")?.jsonPrimitive?.contentOrNull
                val pageType = browse
                    ?.get("browseEndpointContextSupportedConfigs")?.safeObject()
                    ?.get("browseEndpointContextMusicConfig")?.safeObject()
                    ?.get("pageType")?.jsonPrimitive?.contentOrNull
                val isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                    (browseId != null && browseId.startsWith("MPREb"))
                if (!isAlbum || browseId == null) return@firstNotNullOfOrNull null
                val title = runObj["text"]?.jsonPrimitive?.contentOrNull?.trim()
                AlbumColumnHit(browseId = browseId, title = title)
            } ?: continue
            return base.copy(
                albumId = albumRun.browseId,
                albumTitle = albumRun.title?.takeIf { it.isNotBlank() },
            )
        }
        return base
    }

    suspend fun extractPlaylists(
        jsonString: String,
        settings: UmihiSettings
    ): List<PlaylistInfo> {
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val playlistInfos = mutableListOf<PlaylistInfo>()

        suspend fun parseGridRenderer(renderer: JsonObject) {
            renderer["items"]
                ?.safeArray()
                ?.forEach { item ->
                    parsePlaylistItem(item)?.let { playlist ->
                        playlistInfos.add(playlist)
                    }
                }

            val continuationToken = renderer["continuations"]
                ?.safeArray()
                ?.firstOrNull()
                ?.safeObject()
                ?.get("nextContinuationData")
                ?.safeObject()
                ?.get("continuation")
                ?.jsonPrimitive
                ?.contentOrNull

            if (continuationToken != null) {
                val continuationJson = YoutubeApiClient.requestContinuation(
                    continuationToken = continuationToken,
                    settings = settings,
                    //   fields = Constants.YoutubeApi.Browse.Fields.PLAYLISTS_CONTINUATION,
                )
                playlistInfos.addAll(
                    extractPlaylists(
                        jsonString = continuationJson,
                        settings = settings
                    )
                )
            }
        }

        suspend fun parseMusicLibraryRenderer(renderer: JsonObject) {
            renderer["contents"]
                ?.safeArray()
                ?.forEach { item ->
                    parseMusicLibraryItem(item)?.let { playlist ->
                        playlistInfos.add(playlist)
                    }
                }

            val continuationToken = renderer["continuations"]
                ?.safeArray()
                ?.firstOrNull()
                ?.safeObject()
                ?.get("nextContinuationData")
                ?.safeObject()
                ?.get("continuation")
                ?.jsonPrimitive
                ?.contentOrNull

            if (continuationToken != null) {
                val continuationJson = YoutubeApiClient.requestContinuation(
                    continuationToken = continuationToken,
                    settings = settings,
                    //  fields = Constants.YoutubeApi.Browse.Fields.PLAYLISTS_CONTINUATION,
                )
                playlistInfos.addAll(
                    extractPlaylists(
                        jsonString = continuationJson,
                        settings = settings
                    )
                )
            }
        }

        val tabs = json["contents"]
            ?.safeObject()
            ?.get("singleColumnBrowseResultsRenderer")
            ?.safeObject()
            ?.get("tabs")
            ?.safeArray()
            ?: json["contents"]
                ?.safeObject()
                ?.get("twoColumnBrowseResultsRenderer")
                ?.safeObject()
                ?.get("tabs")
                ?.safeArray()

        if (tabs != null) {
            val selectedTab = tabs
                .firstOrNull {
                    it.safeObject()?.get("tabRenderer")
                        ?.safeObject()
                        ?.get("selected")
                        ?.jsonPrimitive
                        ?.booleanOrNull == true
                }
                ?.safeObject()?.get("tabRenderer")?.safeObject()

            val sectionList = selectedTab
                ?.get("content")
                ?.safeObject()
                ?.get("sectionListRenderer")
                ?.safeObject()
                ?.get("contents")
                ?.safeArray()

            if (sectionList != null) {
                for (section in sectionList) {
                    val musicLibrary =
                        section.safeObject()?.get("musicLibraryRenderer")?.safeObject()
                    if (musicLibrary != null) {
                        parseMusicLibraryRenderer(musicLibrary)
                        continue
                    }

                    val gridRenderer = section.safeObject()?.get("gridRenderer")?.safeObject()
                    if (gridRenderer != null) {
                        parseGridRenderer(gridRenderer)
                        continue
                    }

                    val nestedSectionList = section.safeObject()
                        ?.get("sectionListRenderer")?.safeObject()
                        ?.get("contents")?.safeArray()
                    if (nestedSectionList != null) {
                        for (nested in nestedSectionList) {
                            val nestedMusicLibrary =
                                nested.safeObject()?.get("musicLibraryRenderer")?.safeObject()
                            if (nestedMusicLibrary != null) {
                                parseMusicLibraryRenderer(nestedMusicLibrary)
                                continue
                            }
                            val nestedGrid =
                                nested.safeObject()?.get("gridRenderer")?.safeObject()
                            if (nestedGrid != null) {
                                parseGridRenderer(nestedGrid)
                                continue
                            }
                        }
                    }
                }
            } else if (selectedTab != null) {
                val tabContent = selectedTab["content"]?.safeObject()
                val directMusicLibrary = tabContent?.get("musicLibraryRenderer")?.safeObject()
                if (directMusicLibrary != null) {
                    parseMusicLibraryRenderer(directMusicLibrary)
                }
                val directGrid = tabContent?.get("gridRenderer")?.safeObject()
                if (directGrid != null) {
                    parseGridRenderer(directGrid)
                }
                if (directMusicLibrary == null && directGrid == null) {
                    printd("extractPlaylists: tab content has no recognizable renderer. Keys: ${tabContent?.keys}")
                }
            }
        } else {
            printd("extractPlaylists: no tabbed browse result found (may be continuation response)")
        }

        val gridContinuation = json["continuationContents"]
            ?.safeObject()
            ?.get("gridContinuation")
            ?.safeObject()
        if (gridContinuation != null) {
            parseGridRenderer(gridContinuation)
        }

        val musicLibraryContinuation = json["continuationContents"]
            ?.safeObject()
            ?.get("musicLibraryContinuation")
            ?.safeObject()
        if (musicLibraryContinuation != null) {
            parseMusicLibraryRenderer(musicLibraryContinuation)
        }

        if (playlistInfos.isEmpty() && tabs == null && gridContinuation == null && musicLibraryContinuation == null) {
            printd("extractPlaylists: no playlists found in any recognizable structure. Root keys: ${json.keys}")
        }

        return playlistInfos.distinctBy {
            it.id.removePrefix("VL")
        }
    }

    private fun parsePlaylistItem(item: JsonElement): PlaylistInfo? {
        val playlistRenderer = item.safeObject()?.get("musicTwoRowItemRenderer")
            ?.safeObject()
            ?: return null

        val navigationEndpoint = playlistRenderer["navigationEndpoint"]
            ?.safeObject()
            ?: return null

        val isCreatePlaylistTile =
            navigationEndpoint["createPlaylistEndpoint"] != null

        if (isCreatePlaylistTile) {
            return null
        }

        val browseId = navigationEndpoint["browseEndpoint"]
            ?.safeObject()
            ?.get("browseId")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val title = playlistRenderer["title"]
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
            ?.getOrNull(0)
            ?.safeObject()
            ?.get("text")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val subtitle = playlistRenderer["subtitle"]
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()

        val thumbnailRenderer = playlistRenderer["thumbnailRenderer"]
            ?: return null

        val thumbnailUrl = getBestThumbnailUrl(thumbnailRenderer)

        val playlistInfo = PlaylistInfo(
            id = browseId,
            title = title,
            coverHref = thumbnailUrl,
            type = detectPlaylistType(playlistRenderer)
        )
        playlistInfo.songCount = extractTrackCount(subtitle)
        return playlistInfo
    }

    private fun parseMusicLibraryItem(item: JsonElement): PlaylistInfo? {
        val renderer = item.safeObject()?.get("musicLibraryItemRenderer")
            ?.safeObject()
            ?: return null

        val navigationEndpoint = renderer["navigationEndpoint"]
            ?.safeObject()
            ?: return null

        val browseId = navigationEndpoint["browseEndpoint"]
            ?.safeObject()
            ?.get("browseId")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val title = renderer["title"]
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
            ?.getOrNull(0)
            ?.safeObject()
            ?.get("text")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val thumbnailRenderer = renderer["thumbnailRenderer"]
            ?: return null

        val thumbnailUrl = getBestThumbnailUrl(thumbnailRenderer)

        val playlistInfo = PlaylistInfo(
            id = browseId,
            title = title,
            coverHref = thumbnailUrl,
            type = detectPlaylistType(renderer)
        )

        val subtitle = renderer["subtitle"]
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()

        playlistInfo.songCount = extractTrackCount(subtitle)
        return playlistInfo
    }


    private fun detectPlaylistType(renderer: JsonObject): PlaylistType {
        val menuItems = renderer["menu"]
            ?.safeObject()
            ?.get("menuRenderer")
            ?.safeObject()
            ?.get("items")
            ?.safeArray()
            ?: return PlaylistType.AUTOGENERATED

        var saved = false
        for (item in menuItems) {
            val itemObject = item.safeObject() ?: continue

            val navigationRenderer = itemObject["menuNavigationItemRenderer"]?.safeObject()
            val navigationEndpoint = navigationRenderer?.get("navigationEndpoint")?.safeObject()

            if (navigationEndpoint?.get("playlistEditorEndpoint") != null ||
                navigationEndpoint?.get("playlistDeleteEndpoint") != null
            ) {
                return PlaylistType.CREATED_BY_USER
            }

            if (isLibrarySaveToggle(itemObject["toggleMenuServiceItemRenderer"]?.safeObject())) {
                saved = true
            }

            val serviceEndpoint = itemObject["menuServiceItemRenderer"]
                ?.safeObject()
                ?.get("serviceEndpoint")
                ?.safeObject()

            val confirmEndpoint = navigationEndpoint
                ?.get("confirmDialogEndpoint")?.safeObject()
                ?.get("confirmEndpoint")?.safeObject()

            if (isLibraryRemoveEndpoint(serviceEndpoint) ||
                isLibraryRemoveEndpoint(navigationEndpoint) ||
                isLibraryRemoveEndpoint(confirmEndpoint)
            ) {
                saved = true
            }

            val iconType =
                (navigationRenderer ?: itemObject["menuServiceItemRenderer"]?.safeObject())
                    ?.get("icon")?.safeObject()
                    ?.get("iconType")?.jsonPrimitive?.contentOrNull
            if (iconType == "LIBRARY_REMOVE") {
                saved = true
            }
        }

        return if (saved) PlaylistType.SAVED else PlaylistType.AUTOGENERATED
    }

    private fun isLibraryRemoveEndpoint(endpoint: JsonObject?): Boolean =
        endpoint?.keys?.any { key ->
            key.contains("Library", ignoreCase = true) && key.contains("Remove", ignoreCase = true)
        } == true

    private fun isLibrarySaveToggle(toggleRenderer: JsonObject?): Boolean {
        if (toggleRenderer?.get("isToggled")?.jsonPrimitive?.booleanOrNull != true) {
            return false
        }

        val hasLikeEndpoint = toggleRenderer["toggledServiceEndpoint"]
            ?.safeObject()?.get("likeEndpoint") != null
        return hasLikeEndpoint || toggleRenderer["toggledText"]
            ?.safeObject()?.get("runs")?.safeArray()
            ?.any { run ->
                run.safeObject()?.get("text")?.jsonPrimitive
                    ?.contentOrNull?.contains("library", ignoreCase = true) == true
            } == true
    }


    private val ADD_TO_PLAYLIST_RENDERER_KEYS: Set<String> = setOf(
        "playlistAddToOptionRenderer",
        "addToPlaylistItemRenderer",
        "musicResponsiveListItemRenderer",
        "musicTwoRowItemRenderer",
    )

    fun extractAddToPlaylistOptions(jsonString: String): List<AddToPlaylistOption> {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val root = json["contents"]
            ?.safeArray()
            ?.firstNotNullOfOrNull { it.safeObject()?.get("addToPlaylistRenderer") }
            ?: return emptyList()

        val collected = mutableListOf<AddToPlaylistOption>()
        collectAddToPlaylistOptions(root, collected)

        val seen = mutableSetOf<String>()
        return collected
            .filter { !isLikedMusicPlaylist(it.playlistId) }
            .filter { seen.add(it.playlistId) }
    }

    private fun isLikedMusicPlaylist(playlistId: String): Boolean {
        return playlistId.removePrefix("VL") == "LM"
    }

    private fun collectAddToPlaylistOptions(
        value: JsonElement?,
        sink: MutableList<AddToPlaylistOption>
    ) {
        when (value) {
            is JsonObject -> {
                ADD_TO_PLAYLIST_RENDERER_KEYS.forEach { key ->
                    value[key]?.safeObject()?.let { renderer ->
                        parseAddToPlaylistOption(renderer)?.let { sink.add(it) }
                    }
                }
                value.forEach { (_, child) -> collectAddToPlaylistOptions(child, sink) }
            }

            is JsonArray -> value.forEach { collectAddToPlaylistOptions(it, sink) }

            else -> Unit
        }
    }

    private fun parseAddToPlaylistOption(renderer: JsonObject): AddToPlaylistOption? {
        val playlistId = findAddToPlaylistPlaylistId(renderer) ?: return null
        val title = extractOptionText(
            renderer,
            "title",
            "text",
            "label",
            "primaryText",
            "header",
            "flexColumns",
        ) ?: return null
        if (title == "Create new playlist" || title == "New playlist") {
            return null
        }

        val thumbnailUrl = getBestThumbnailUrl(renderer).takeIf { it.isNotBlank() }

        return AddToPlaylistOption(
            playlistId = playlistId,
            title = title,
            subtitle = extractOptionText(renderer, "subtitle", "secondaryText"),
            thumbnailUrl = thumbnailUrl,
        )
    }

    private fun findAddToPlaylistPlaylistId(value: JsonElement?): String? {
        when (value) {
            is JsonObject -> {
                value["playlistId"]?.jsonPrimitive?.contentOrNull?.let { id ->
                    if (id.isNotBlank()) return id
                }
                value["browseId"]?.jsonPrimitive?.contentOrNull?.let { id ->
                    if (id.startsWith("VL") || id.startsWith("PL")) return id
                }
                value.forEach { (_, child) ->
                    findAddToPlaylistPlaylistId(child)?.let { return it }
                }
            }

            is JsonArray -> value.forEach {
                findAddToPlaylistPlaylistId(it)?.let { id -> return id }
            }

            else -> Unit
        }
        return null
    }

    private fun extractOptionText(renderer: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            if (key == "flexColumns") {
                val text = renderer["flexColumns"]
                    ?.safeArray()
                    ?.firstOrNull()
                    ?.safeObject()
                    ?.get("musicResponsiveListItemFlexColumnRenderer")
                    ?.safeObject()
                    ?.get("text")
                extractTextValue(text)?.let { return it }
                continue
            }

            extractTextValue(renderer[key])?.let { return it }
        }
        extractTextValue(renderer["runs"])?.let { return it }
        return null
    }

    private fun extractTextValue(element: JsonElement?): String? {
        if (element is JsonArray) {
            return element.mapNotNull { run ->
                run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            }
                .joinToString("")
                .takeIf { it.isNotBlank() }
        }

        val obj = element?.safeObject() ?: return null
        return obj["runs"]
            ?.safeArray()
            ?.mapNotNull { run ->
                run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            }
            ?.joinToString("")
            ?.takeIf { it.isNotBlank() }
            ?: obj["simpleText"]?.jsonPrimitive?.contentOrNull
    }


    fun extractTrackCount(runs: JsonArray?): Int? {
        val regex = Regex("""^(\d[\d,.\p{Zs}]*)\p{Zs}""")
        return runs?.firstNotNullOfOrNull { run ->
            run.safeObject()
                ?.takeIf { it.keys == setOf("text") }
                ?.get("text")?.jsonPrimitive?.contentOrNull
                ?.let(regex::find)
                ?.groupValues?.get(1)
                ?.filter(Char::isDigit)
                ?.toIntOrNull()
        }
    }

    fun extractCreatedPlaylist(jsonString: String): PlaylistInfo? {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val renderer = json["actions"]
            ?.safeArray()
            ?.firstNotNullOfOrNull { action ->
                action.safeObject()?.get("handlePlaylistCreationCommand")
                    ?.safeObject()
                    ?.get("createdPlaylist")
                    ?.safeObject()
                    ?.get("musicTwoRowItemRenderer")
                    ?.safeObject()
            }
            ?: return null

        val title = renderer["title"]
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
            ?.getOrNull(0)
            ?.safeObject()
            ?.get("text")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val browseId = renderer["navigationEndpoint"]
            ?.safeObject()
            ?.get("browseEndpoint")
            ?.safeObject()
            ?.get("browseId")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val thumbnailUrl = getBestThumbnailUrl(
            renderer["thumbnailRenderer"] ?: return null
        )

        val playlistInfo = PlaylistInfo(
            id = browseId,
            title = title,
            coverHref = thumbnailUrl,
            type = PlaylistType.CREATED_BY_USER
        )
        playlistInfo.songCount = 0
        return playlistInfo
    }

    fun extractSearchAutocompleteResults(jsonString: String): List<String> {
        val json = Json.parseToJsonElement(jsonString)

        return json.safeObject()
            ?.get("contents")
            ?.safeArray()
            ?.flatMap { section ->
                section.safeObject()
                    ?.get("searchSuggestionsSectionRenderer")
                    ?.safeObject()
                    ?.get("contents")
                    ?.safeArray()
                    ?.mapNotNull { item ->
                        item.safeObject()
                            ?.get("searchSuggestionRenderer")
                            ?.safeObject()
                            ?.get("suggestion")
                            ?.safeObject()
                            ?.get("runs")
                            ?.safeArray()
                            ?.mapNotNull { run ->
                                run.safeObject()
                                    ?.get("text")
                                    ?.jsonPrimitive
                                    ?.contentOrNull
                            }
                            ?.joinToString("")
                    }
                    ?: emptyList()
            }
            ?: emptyList()
    }

    fun extractSearchResults(jsonString: String): List<Song> {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val tabs = json["contents"]
            ?.safeObject()?.get("tabbedSearchResultsRenderer")
            ?.safeObject()?.get("tabs")
            ?.safeArray() ?: return emptyList()


        val selectedTab = tabs.firstOrNull {
            it.safeObject()?.get("tabRenderer")
                ?.safeObject()?.get("selected")
                ?.jsonPrimitive?.booleanOrNull == true
        }?.safeObject()?.get("tabRenderer")?.safeObject() ?: return emptyList()

        val contents = selectedTab["content"]
            ?.safeObject()?.get("sectionListRenderer")
            ?.safeObject()?.get("contents")
            ?.safeArray() ?: return emptyList()

        val songRendererList =
            contents
                .firstNotNullOfOrNull {
                    it.safeObject()?.get("musicShelfRenderer")
                        ?.safeObject()?.get("contents")
                        ?.safeArray()
                }
                ?: return emptyList()

        return songRendererList.mapNotNull { extractSong(it) }
    }

    fun extractMixPage(jsonString: String): MixPage {
        val root = Json.parseToJsonElement(jsonString).safeObject() ?: return MixPage()
        val panel = findMixPanel(root) ?: return MixPage()

        return MixPage(
            songs = parseMixPanelContents(panel["contents"]?.safeArray()),
            continuation = extractNextMixContinuation(panel)
        )
    }

    private fun findMixPanel(root: JsonObject): JsonObject? {
        val continuationPanel = root["continuationContents"]?.safeObject()
            ?.get("playlistPanelContinuation")?.safeObject()

        if (continuationPanel != null) {
            return continuationPanel
        }

        return root["contents"]?.safeObject()
            ?.get("singleColumnMusicWatchNextResultsRenderer")?.safeObject()
            ?.get("tabbedRenderer")?.safeObject()
            ?.get("watchNextTabbedResultsRenderer")?.safeObject()
            ?.get("tabs")?.safeArray()
            ?.firstNotNullOfOrNull { tab ->
                tab.safeObject()?.get("tabRenderer")?.safeObject()
                    ?.get("content")?.safeObject()
                    ?.get("musicQueueRenderer")?.safeObject()
                    ?.get("content")?.safeObject()
                    ?.get("playlistPanelRenderer")?.safeObject()
            }
    }

    private fun parseMixPanelContents(contents: JsonArray?): List<Song> {
        if (contents == null) {
            return emptyList()
        }

        return contents.mapNotNull { item ->
            val itemObject = item.safeObject() ?: return@mapNotNull null
            val renderer = itemObject["playlistPanelVideoRenderer"]?.safeObject()
                ?: itemObject["playlistPanelVideoWrapperRenderer"]
                    ?.safeObject()
                    ?.get("primaryRenderer")
                    ?.safeObject()
                    ?.get("playlistPanelVideoRenderer")
                    ?.safeObject()
                ?: return@mapNotNull null

            val videoId = renderer["videoId"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val title = renderer["title"]?.safeObject()
                ?.get("runs")?.safeArray()
                ?.mapNotNull { run ->
                    run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
                }
                ?.joinToString("")
                .orEmpty()

            val bylineRuns = renderer["longBylineText"]?.safeObject()
                ?.get("runs")?.safeArray()
                ?: renderer["shortBylineText"]?.safeObject()
                    ?.get("runs")?.safeArray()
            val artistMeta = extractMetaFromRuns(bylineRuns)
            val artistLinks = artistMeta.artistLinks
            val artists = artistMeta.text.ifBlank {
                bylineRuns
                    ?.mapNotNull { run ->
                        run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
                    }
                    ?.joinToString("")
                    ?.substringBefore(" • ")
                    .orEmpty()
            }

            val duration = renderer["lengthText"]?.safeObject()
                ?.get("runs")?.safeArray()
                ?.firstOrNull()
                ?.safeObject()
                ?.get("text")
                ?.jsonPrimitive
                ?.contentOrNull
                .orEmpty()

            Song(
                youtubeId = videoId,
                title = title,
                artists = artists,
                duration = duration,
                thumbnailHref = getBestThumbnailUrl(renderer["thumbnail"]),
                isAvailable = renderer["unplayableText"] == null,
                artistId = artistMeta.artistId,
                artistLinks = ArtistLinksCodec.encode(artistLinks),
                albumId = artistMeta.albumId,
                albumTitle = artistMeta.albumTitle,
            )
        }
    }

    private fun extractNextMixContinuation(panel: JsonObject): String? {
        return panel["continuations"]?.safeArray()
            ?.firstNotNullOfOrNull { continuation ->
                continuation.safeObject()
                    ?.get("nextRadioContinuationData")?.safeObject()
                    ?.get("continuation")?.jsonPrimitive?.contentOrNull
            }
    }


    fun extractArtistPage(jsonString: String, artistId: String): ArtistPage {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val header = json["header"]?.safeObject()
        val immersive = header?.get("musicImmersiveHeaderRenderer")?.safeObject()
        val visual = header?.get("musicVisualHeaderRenderer")?.safeObject()
        val headerRenderer = immersive ?: visual
        val isProfilePage = immersive == null && visual != null

        val name = headerRenderer?.get("title")?.safeObject()
            ?.get("runs")?.safeArray()
            ?.firstOrNull()?.safeObject()
            ?.get("text")?.jsonPrimitive?.contentOrNull
            ?.trim()
            ?: ""

        val thumbnailHref = getBestThumbnailUrl(
            headerRenderer?.get("thumbnail")
                ?: headerRenderer?.get("foregroundThumbnail")
        )

        val artistTabs = json["contents"]?.safeObject()
            ?.get("singleColumnBrowseResultsRenderer")?.safeObject()
            ?.get("tabs")?.safeArray()
            ?: emptyList()
        val sectionList = artistTabs.mapNotNull { tab ->
            tab.safeObject()
                ?.get("tabRenderer")?.safeObject()
                ?.get("content")?.safeObject()
                ?.get("sectionListRenderer")?.safeObject()
                ?.get("contents")?.safeArray()
        }.flatten().takeIf { it.isNotEmpty() }
            ?: return ArtistPage(
                id = artistId,
                name = name,
                thumbnailHref = thumbnailHref,
                isProfile = isProfilePage,
            )

        val songs = mutableListOf<Song>()
        val albums = mutableListOf<PlaylistInfo>()
        val singles = mutableListOf<PlaylistInfo>()
        val channelPlaylists = mutableListOf<PlaylistInfo>()
        val videos = mutableListOf<VideoResult>()

        for (section in sectionList) {
            val sectionObj = section.safeObject() ?: continue

            val shelf = sectionObj["musicShelfRenderer"]?.safeObject()
            if (shelf != null) {
                val shelfContents = shelf["contents"]?.safeArray()
                if (shelfContents != null) {
                    for (item in shelfContents) {
                        val song = extractSong(item) ?: continue
                        val needsArtistId = song.artistId.isNullOrBlank()
                        val needsArtistLinks = song.artistLinks.isNullOrBlank() && name.isNotBlank()
                        val enriched = if (needsArtistId || needsArtistLinks) {
                            song.copy(
                                artistId = if (needsArtistId) artistId else song.artistId,
                                artistLinks = if (needsArtistLinks) {
                                    ArtistLinksCodec.single(name, artistId)
                                } else {
                                    song.artistLinks
                                },
                            )
                        } else {
                            song
                        }
                        songs.add(enriched)
                    }
                }
                continue
            }

            val carousel = sectionObj["musicCarouselShelfRenderer"]?.safeObject()
            if (carousel != null) {
                val sectionTitle = carousel["header"]
                    ?.safeObject()?.get("musicCarouselShelfBasicHeaderRenderer")
                    ?.safeObject()?.get("title")
                    ?.safeObject()?.get("runs")
                    ?.safeArray()?.firstOrNull()
                    ?.safeObject()?.get("text")
                    ?.jsonPrimitive?.contentOrNull
                    ?.lowercase()
                    ?: ""

                val items = carousel["contents"]?.safeArray() ?: continue

                // Skip related-artist carousels.
                val firstRenderer = items.firstOrNull()?.safeObject()
                    ?.get("musicTwoRowItemRenderer")?.safeObject()
                val firstPageType = firstRenderer?.get("navigationEndpoint")
                    ?.safeObject()?.get("browseEndpoint")
                    ?.safeObject()?.get("browseEndpointContextSupportedConfigs")
                    ?.safeObject()?.get("browseEndpointContextMusicConfig")
                    ?.safeObject()
                    ?.get("pageType")
                    ?.jsonPrimitive
                    ?.contentOrNull
                val isArtistCarousel = firstPageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    firstPageType == "MUSIC_PAGE_TYPE_USER_CHANNEL"
                if (isArtistCarousel) {
                    continue
                }

                val firstHasWatchEndpoint = firstRenderer?.get("navigationEndpoint")
                    ?.safeObject()?.get("watchEndpoint") != null
                if (firstHasWatchEndpoint) {
                    val carouselVideos = items.mapNotNull { item ->
                        parseTwoRowVideoItem(item)
                    }
                    videos.addAll(carouselVideos)
                    continue
                }

                val playlists = items.mapNotNull { item ->
                    parsePlaylistItem(item)
                }
                if (playlists.isEmpty()) {
                    continue
                }

                val isSingleSection = sectionTitle.contains("single") ||
                    sectionTitle.contains("ep") ||
                    sectionTitle.contains("сингл") ||
                    sectionTitle.contains("мини-альбом")
                val isAlbumSection = sectionTitle.contains("album") ||
                    sectionTitle.contains("альбом")
                val isChannelPlaylistSection = sectionTitle.contains("playlist") ||
                    sectionTitle.contains("плейлист")
                val isOtherPlaylistSection = sectionTitle.contains("mix") ||
                    sectionTitle.contains("микс") ||
                    sectionTitle.contains("подборк") ||
                    sectionTitle.contains("featured") ||
                    sectionTitle.contains("appears on") ||
                    sectionTitle.contains("появляется") ||
                    sectionTitle.contains("встречается")

                when {
                    isChannelPlaylistSection -> channelPlaylists.addAll(playlists)

                    isOtherPlaylistSection -> {
                        // Skip generated mixes and "featured on" sections, but keep channel playlists.
                    }

                    isSingleSection -> singles.addAll(playlists)

                    isAlbumSection -> albums.addAll(playlists)

                    firstPageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                        firstPageType == "MUSIC_PAGE_TYPE_SINGLE" -> {
                        albums.addAll(playlists)
                    }

                    else -> {
                        // Unknown non-album section (often localized playlist/mix titles): skip.
                    }
                }
            }
        }

        return ArtistPage(
            id = artistId,
            name = name,
            thumbnailHref = thumbnailHref,
            songs = songs.distinctBy { it.youtubeId },
            albums = albums.distinctBy { it.id },
            singles = singles.distinctBy { it.id },
            playlists = channelPlaylists.distinctBy { it.id },
            videos = videos.distinctBy { it.videoId },
            isProfile = isProfilePage,
        )
    }

    private fun parseTwoRowVideoItem(item: JsonElement): VideoResult? {
        val renderer = item.safeObject()?.get("musicTwoRowItemRenderer")?.safeObject()
            ?: return null
        val watchEndpoint = renderer["navigationEndpoint"]?.safeObject()
            ?.get("watchEndpoint")?.safeObject() ?: return null
        val videoId = watchEndpoint["videoId"]?.jsonPrimitive?.contentOrNull ?: return null

        val title = renderer["title"]?.safeObject()?.get("runs")?.safeArray()
            ?.mapNotNull { run ->
                run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
            }?.joinToString("")?.trim().orEmpty()

        val subtitleRuns = renderer["subtitle"]?.safeObject()?.get("runs")?.safeArray()
        val subtitleTexts = subtitleRuns?.mapNotNull { run ->
            run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
        }.orEmpty()

        val channelRun = subtitleRuns?.firstOrNull { run ->
            run.safeObject()?.get("navigationEndpoint")?.safeObject()
                ?.get("browseEndpoint") != null
        }
        val channelName = channelRun?.safeObject()?.get("text")?.jsonPrimitive
            ?.contentOrNull?.trim()
            ?: subtitleTexts.firstOrNull()?.trim().orEmpty()
        val channelId = channelRun?.safeObject()?.get("navigationEndpoint")?.safeObject()
            ?.get("browseEndpoint")?.safeObject()?.get("browseId")?.jsonPrimitive?.contentOrNull

        val duration = subtitleTexts.lastOrNull { text ->
            text.trim().matches(Regex("""^\d+:\d{2}(:\d{2})?$"""))
        }.orEmpty()
        val viewsText = subtitleTexts.firstOrNull { text ->
            text.contains("views", ignoreCase = true)
        }.orEmpty()

        return VideoResult(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailHref = getBestThumbnailUrl(renderer["thumbnailRenderer"]),
            duration = duration,
            viewsText = viewsText,
        )
    }

    fun extractSongInfo(jsonString: String): Song {
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val details = json["videoDetails"]?.safeObject()

        val videoId = details?.get("videoId")?.jsonPrimitive?.contentOrNull ?: ""
        val title = details?.get("title")?.jsonPrimitive?.contentOrNull ?: ""

        val artists = details?.get("author")?.jsonPrimitive?.contentOrNull ?: ""
        val channelId = details?.get("channelId")?.jsonPrimitive?.contentOrNull
        val lengthSeconds: Int =
            details?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toInt()
                ?: 0

        val isExplicit = json["microformat"]
            ?.safeObject()?.get("microformatDataRenderer")
            ?.safeObject()?.get("familySafe")
            ?.jsonPrimitive?.booleanOrNull
            ?.let { !it }
            ?: false

        return Song(
            youtubeId = videoId,
            title = title,
            artists = artists,
            duration = lengthSeconds.toTimeString(),
            thumbnailHref = getBestThumbnailUrl(details?.get("thumbnail")),
            isExplicit = isExplicit,
            artistId = channelId,
            artistLinks = ArtistLinksCodec.single(artists, channelId),
        )
    }


    private data class BrowseHeaderArtist(
        val name: String = "",
        val artistId: String? = null,
        val links: List<ArtistLink> = emptyList(),
    )

    private fun extractArtistFromRuns(runs: List<JsonElement>?): BrowseHeaderArtist {
        if (runs.isNullOrEmpty()) return BrowseHeaderArtist()

        // Pass 1: look for explicit artist links.
        val names = mutableListOf<String>()
        val links = mutableListOf<ArtistLink>()
        var firstId: String? = null
        for (run in runs) {
            val runObj = run.safeObject() ?: continue
            val textVal = runObj["text"]?.jsonPrimitive?.contentOrNull ?: continue
            val browseEndpoint = runObj["navigationEndpoint"]
                ?.safeObject()?.get("browseEndpoint")
                ?.safeObject()
            val browseId = browseEndpoint?.get("browseId")?.jsonPrimitive?.contentOrNull
            val pageType = browseEndpoint
                ?.get("browseEndpointContextSupportedConfigs")
                ?.safeObject()
                ?.get("browseEndpointContextMusicConfig")
                ?.safeObject()
                ?.get("pageType")
                ?.jsonPrimitive
                ?.contentOrNull

            val isArtist = browseId != null && (
                pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                    browseId.startsWith("UC") ||
                    browseId.startsWith("MPLA") ||
                    (
                        pageType == null &&
                            !browseId.startsWith("MPRE") &&
                            !browseId.startsWith("VL") &&
                            !browseId.startsWith("OLAK") &&
                            !browseId.startsWith("RD")
                        )
                )

            if (isArtist) {
                val cleanName = textVal.substringBefore(" • ").trim()
                names.add(cleanName)
                if (firstId == null) firstId = browseId
                if (cleanName.isNotBlank() && browseId != null) {
                    val existing = links.indexOfFirst { it.id == browseId }
                    if (existing == -1) {
                        links.add(ArtistLink(name = cleanName, id = browseId))
                    } else if (links[existing].name.isBlank()) {
                        links[existing] = ArtistLink(name = cleanName, id = browseId)
                    }
                }
                if (textVal.contains(" • ")) break
            } else if (names.isNotEmpty() && (textVal == " & " || textVal == ", " || textVal.trim() == "&")) {
                names.add(textVal)
            } else if (names.isNotEmpty()) {
                break
            }
        }
        if (names.isNotEmpty()) {
            return BrowseHeaderArtist(
                name = names.joinToString("").trim(),
                artistId = firstId,
                links = links,
            )
        }

        // Pass 2: positional fallback for headers like
        // "Album • Artist Name • 2024" where artist has no browseEndpoint.
        val typeLabels = setOf(
            "album", "single", "ep", "song", "video", "playlist",
            "альбом", "сингл", "мини-альбом", "песня", "видео", "плейлист"
        )
        val texts = runs.mapNotNull { run ->
            run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
        }
        var i = 0
        if (i < texts.size && texts[i].trim().lowercase() in typeLabels) {
            i++
            if (i < texts.size && texts[i].trim() == "•") i++
        }
        val fallbackParts = mutableListOf<String>()
        while (i < texts.size) {
            val t = texts[i]
            val trimmed = t.trim()
            if (trimmed == "•") break
            if (trimmed.matches(Regex("[0-9]{4}"))) break
            if (trimmed.isBlank()) {
                i++
                continue
            }
            fallbackParts.add(t)
            i++
        }
        val fallbackName = fallbackParts.joinToString("").trim()
        if (fallbackName.isNotBlank() && fallbackName.lowercase() !in typeLabels) {
            val anyBrowseId = runs.firstNotNullOfOrNull { run ->
                val runObj = run.safeObject() ?: return@firstNotNullOfOrNull null
                val runText = runObj["text"]?.jsonPrimitive?.contentOrNull ?: return@firstNotNullOfOrNull null
                val runTrimmed = runText.trim()
                if (runTrimmed == "•" || runTrimmed.lowercase() in typeLabels) return@firstNotNullOfOrNull null
                if (runTrimmed.matches(Regex("[0-9]{4}"))) return@firstNotNullOfOrNull null
                val browseId = runObj["navigationEndpoint"]
                    ?.safeObject()
                    ?.get("browseEndpoint")
                    ?.safeObject()
                    ?.get("browseId")
                    ?.jsonPrimitive
                    ?.contentOrNull
                browseId?.takeIf { id ->
                    !id.startsWith("MPRE") &&
                        !id.startsWith("VL") &&
                        !id.startsWith("OLAK") &&
                        !id.startsWith("RD")
                }
            }
            return BrowseHeaderArtist(
                name = fallbackName,
                artistId = anyBrowseId,
                links = anyBrowseId?.let { listOf(ArtistLink(name = fallbackName, id = it)) }
                    .orEmpty(),
            )
        }

        return BrowseHeaderArtist()
    }

    private val headerRendererKeys = listOf(
        "musicDetailHeaderRenderer",
        "musicResponsiveHeaderRenderer",
        "musicEditablePlaylistDetailHeaderRenderer",
        "musicImmersiveHeaderRenderer",
        "musicVisualHeaderRenderer",
    )

    /**
     * Returns containers holding the page header renderer. Artist pages keep it at the top level
     * (`json["header"]`), while album and playlist pages put it inside the first tab:
     * `contents.twoColumnBrowseResultsRenderer.tabs[0]...sectionListRenderer.contents[]`.
     */
    private fun browseHeaderContainers(json: JsonObject): List<JsonObject> {
        val containers = mutableListOf<JsonObject>()
        json["header"]?.safeObject()?.let { containers.add(it) }

        val contents = json["contents"]?.safeObject() ?: return containers
        val browse = contents["twoColumnBrowseResultsRenderer"]?.safeObject()
            ?: contents["singleColumnBrowseResultsRenderer"]?.safeObject()
            ?: return containers
        val tabs = browse["tabs"]?.safeArray() ?: return containers

        tabs.forEach { tab ->
            val sections = tab.safeObject()
                ?.get("tabRenderer")?.safeObject()
                ?.get("content")?.safeObject()
                ?.get("sectionListRenderer")?.safeObject()
                ?.get("contents")?.safeArray()
                ?: return@forEach
            val headerSection = sections.firstNotNullOfOrNull { section ->
                val sectionObj = section.safeObject() ?: return@firstNotNullOfOrNull null
                if (headerRendererKeys.any { key -> sectionObj[key] != null }) sectionObj else null
            }
            if (headerSection != null) containers.add(headerSection)
        }
        return containers
    }

    /** Browse id of the page itself (only album pages: `MPREb...`), from GFEEDBACK service params. */
    private fun extractBrowsePageId(json: JsonObject): String? {
        val services = json["responseContext"]?.safeObject()
            ?.get("serviceTrackingParams")?.safeArray() ?: return null

        for (service in services) {
            val serviceObj = service.safeObject() ?: continue
            if (serviceObj["service"]?.jsonPrimitive?.contentOrNull != "GFEEDBACK") {
                continue
            }
            val params = serviceObj["params"]?.safeArray() ?: continue
            for (param in params) {
                val paramObj = param.safeObject() ?: continue
                if (paramObj["key"]?.jsonPrimitive?.contentOrNull != "browse_id") {
                    continue
                }
                val value = paramObj["value"]?.jsonPrimitive?.contentOrNull ?: continue
                if (value.startsWith("MPREb")) {
                    return value
                }
            }
        }
        return null
    }

    private fun extractBrowsePageArtist(json: JsonObject): BrowseHeaderArtist {
        for (header in browseHeaderContainers(json)) {
            val detailHeader = header["musicDetailHeaderRenderer"]?.safeObject()
            if (detailHeader != null) {
                val subtitleRuns = detailHeader["subtitle"]?.safeObject()?.get("runs")?.safeArray()
                val artist = extractArtistFromRuns(subtitleRuns)
                if (artist.name.isNotBlank()) return artist

                val secondSubtitleRuns = detailHeader["secondSubtitle"]?.safeObject()?.get("runs")?.safeArray()
                val artist2 = extractArtistFromRuns(secondSubtitleRuns)
                if (artist2.name.isNotBlank()) return artist2
            }

            val responsiveHeader = header["musicResponsiveHeaderRenderer"]?.safeObject()
                ?: header["musicImmersiveHeaderRenderer"]?.safeObject()
                ?: header["musicVisualHeaderRenderer"]?.safeObject()
            if (responsiveHeader != null) {
                val straplineRuns = responsiveHeader["straplineTextOne"]?.safeObject()?.get("runs")?.safeArray()
                val artist = extractArtistFromRuns(straplineRuns)
                if (artist.name.isNotBlank()) return artist

                val subtitleRuns = responsiveHeader["subtitle"]?.safeObject()?.get("runs")?.safeArray()
                val artist2 = extractArtistFromRuns(subtitleRuns)
                if (artist2.name.isNotBlank()) return artist2
            }
        }

        return BrowseHeaderArtist()
    }

    private fun enrichSongsWithBrowseHeader(json: JsonObject, songs: List<Song>): List<Song> {
        if (songs.isEmpty()) return songs

        val headerContainers = browseHeaderContainers(json)
        val detailHeader = headerContainers.firstNotNullOfOrNull {
            it["musicDetailHeaderRenderer"]?.safeObject()
        }
        val responsiveHeader = headerContainers.firstNotNullOfOrNull {
            it["musicResponsiveHeaderRenderer"]?.safeObject()
        }
        val editableHeader = headerContainers.firstNotNullOfOrNull {
            it["musicEditablePlaylistDetailHeaderRenderer"]?.safeObject()
                ?.get("header")?.safeObject()
                ?.get("musicResponsiveHeaderRenderer")?.safeObject()
        }

        val headerRenderer = detailHeader ?: responsiveHeader ?: editableHeader

        val subtitleRuns = headerRenderer?.get("subtitle")
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
        val subtitleTexts = subtitleRuns?.mapNotNull {
            it.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
        } ?: emptyList()
        val firstSubtitle = subtitleTexts.firstOrNull()
            ?.substringBefore("•")
            ?.trim()
            ?.lowercase()
            .orEmpty()

        // Only the leading label ("Album", "Single", "EP") identifies an album page. Matching the
        // whole subtitle is unsafe: a playlist's subtitle contains the owner name and the song
        // count, so words like "ep" or "album" could occur there by accident.
        val isAlbumLabel = firstSubtitle == "ep" ||
            firstSubtitle.contains("album") ||
            firstSubtitle.contains("single") ||
            firstSubtitle.contains("альбом") ||
            firstSubtitle.contains("сингл")
        val isAlbumHeader = when {
            detailHeader != null -> true
            responsiveHeader != null -> isAlbumLabel
            else -> false
        }

        // The header of a playlist page names the playlist owner (a user channel), not the
        // artist of every song, so only album/single/EP pages may fill in track artists.
        val headerArtist = if (isAlbumHeader) {
            extractBrowsePageArtist(json)
        } else {
            BrowseHeaderArtist()
        }
        val pageAlbumId = if (isAlbumHeader) extractBrowsePageId(json) else null

        val thumbSource = headerRenderer?.get("thumbnail")
            ?: headerRenderer?.get("foregroundThumbnail")
        val headerThumb = getBestThumbnailUrl(thumbSource).takeIf { it.isNotBlank() }

        val titleRuns = headerRenderer?.get("title")
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
        val headerAlbumTitle = if (isAlbumHeader) {
            titleRuns
                ?.mapNotNull { run ->
                    run.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull
                }
                ?.joinToString("")
                ?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        val hasAnyUsefulData = headerArtist.name.isNotBlank() ||
            headerArtist.artistId != null ||
            headerThumb != null ||
            headerAlbumTitle != null ||
            pageAlbumId != null
        if (!hasAnyUsefulData) return songs

        val encodedHeaderLinks = ArtistLinksCodec.encode(headerArtist.links)

        return songs.map { song ->
            val needsArtistName = song.artists.isBlank() && headerArtist.name.isNotBlank()
            val needsArtistId = song.artistId.isNullOrBlank() && !headerArtist.artistId.isNullOrBlank()
            val needsArtistLinks = song.artistLinks.isNullOrBlank() && encodedHeaderLinks != null
            // For albums, use header cover as fallback for missing per-track thumbnails.
            // For non-albums, also fill missing thumbnails (better than empty) but don't set albumTitle.
            val needsThumb = song.thumbnailHref.isBlank() && headerThumb != null
            val needsAlbumTitle = isAlbumHeader && song.albumTitle.isNullOrBlank() && headerAlbumTitle != null
            val needsAlbumId = isAlbumHeader && song.albumId.isNullOrBlank() && pageAlbumId != null

            if (needsArtistName || needsArtistId || needsArtistLinks || needsThumb || needsAlbumTitle || needsAlbumId) {
                song.copy(
                    artists = if (needsArtistName) headerArtist.name else song.artists,
                    artistId = if (needsArtistId) headerArtist.artistId else song.artistId,
                    artistLinks = if (needsArtistLinks) encodedHeaderLinks else song.artistLinks,
                    thumbnailHref = if (needsThumb) headerThumb else song.thumbnailHref,
                    albumTitle = if (needsAlbumTitle) headerAlbumTitle else song.albumTitle,
                    albumId = if (needsAlbumId) pageAlbumId else song.albumId,
                )
            } else {
                song
            }
        }
    }

    fun extractPlaylistInfo(jsonString: String, fallback: PlaylistInfo): PlaylistInfo {
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val header = browseHeaderContainers(json).firstNotNullOfOrNull { container ->
            container["musicResponsiveHeaderRenderer"]?.safeObject()
                ?: container["musicDetailHeaderRenderer"]?.safeObject()
                ?: container["musicEditablePlaylistDetailHeaderRenderer"]?.safeObject()
                    ?.get("header")?.safeObject()
                    ?.get("musicResponsiveHeaderRenderer")?.safeObject()
        } ?: return fallback

        val title = header["title"]?.safeObject()?.get("runs")?.safeArray()
            ?.mapNotNull { it.safeObject()?.get("text")?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")?.trim().orEmpty()
        val thumbnail = getBestThumbnailUrl(header["thumbnail"] ?: header["foregroundThumbnail"])
        val canonicalAlbumBrowseId = extractBrowsePageId(json)
            ?.takeIf { it.startsWith("MPREb") }

        return fallback.copy(
            id = canonicalAlbumBrowseId ?: fallback.id,
            title = title.ifBlank { fallback.title },
            coverHref = thumbnail.ifBlank { fallback.coverHref },
        )
    }

    suspend fun extractSongList(
        jsonString: String,
        settings: UmihiSettings,
        onProgress: (Int) -> Unit = {}
    ): List<Song> {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val sectionList = json["contents"]
            ?.safeObject()?.get("twoColumnBrowseResultsRenderer")
            ?.safeObject()?.get("secondaryContents")
            ?.safeObject()?.get("sectionListRenderer")
            ?.safeObject()

        val shelfContents = sectionList
            ?.get("contents")
            ?.safeArray()
            ?.firstNotNullOfOrNull { section ->
                val obj = section.safeObject() ?: return@firstNotNullOfOrNull null
                obj["musicPlaylistShelfRenderer"]?.safeObject()
                    ?: obj["musicShelfRenderer"]?.safeObject()
            }
            ?.get("contents")
            ?.safeArray()

        val songs = if (shelfContents != null) {
            parseSongsFromContents(shelfContents, settings, onProgress)
        } else {
            val altContents = json["contents"]
                ?.safeObject()?.get("singleColumnBrowseResultsRenderer")
                ?.safeObject()?.get("tabs")
                ?.safeArray()?.firstOrNull()
                ?.safeObject()?.get("tabRenderer")
                ?.safeObject()?.get("content")
                ?.safeObject()?.get("sectionListRenderer")
                ?.safeObject()?.get("contents")
                ?.safeArray()
                ?.firstNotNullOfOrNull { section ->
                    val obj = section.safeObject() ?: return@firstNotNullOfOrNull null
                    obj["musicPlaylistShelfRenderer"]?.safeObject()
                        ?: obj["musicShelfRenderer"]?.safeObject()
                }
                ?.get("contents")
                ?.safeArray()

            if (altContents != null) {
                parseSongsFromContents(altContents, settings, onProgress)
            } else {
                printd("extractSongList: could not find playlist contents. Root keys: ${json.keys}")
                emptyList()
            }
        }

        return enrichSongsWithBrowseHeader(json, songs)
    }

    private fun extractContinuationContents(jsonString: String): JsonArray? {
        val json = Json.parseToJsonElement(jsonString).jsonObject

        val appendItems = json["onResponseReceivedActions"]
            ?.safeArray()?.getOrNull(0)
            ?.safeObject()?.get("appendContinuationItemsAction")
            ?.safeObject()?.get("continuationItems")
            ?.safeArray()

        if (appendItems != null) {
            return appendItems
        }

        val continuationContents = json["continuationContents"]?.safeObject()

        val playlistShelfContents = continuationContents
            ?.get("musicPlaylistShelfContinuation")
            ?.safeObject()
            ?.get("contents")
            ?.safeArray()

        if (playlistShelfContents != null) {
            return playlistShelfContents
        }

        val sectionListContents = continuationContents
            ?.get("sectionListContinuation")
            ?.safeObject()
            ?.get("contents")
            ?.safeArray()

        if (sectionListContents != null) {
            val shelfContentsInSection = sectionListContents
                .firstNotNullOfOrNull {
                    it.safeObject()?.get("musicPlaylistShelfRenderer")?.safeObject()
                }
                ?.get("contents")
                ?.safeArray()
            if (shelfContentsInSection != null) {
                return shelfContentsInSection
            }
        }

        printd(
            "extractContinuationSongs: no continuationItems found. " +
                    "Keys: ${json.keys} | continuationContents keys: ${continuationContents?.keys}"
        )

        return null
    }


    private suspend fun parseSongsFromContents(
        contents: JsonArray?,
        settings: UmihiSettings,
        onProgress: (Int) -> Unit,
        songs: MutableList<Song> = mutableListOf()
    ): List<Song> {
        var currentContents = contents

        while (true) {
            val page = currentContents ?: break
            var continuationToken: String? = null

            for (shelf in page) {
                val continuationContent = shelf.safeObject()?.get("continuationItemRenderer")

                if (continuationContent != null) {
                    val continuationObject =
                        continuationContent.safeObject()?.get("continuationEndpoint")
                            ?.safeObject()
                    continuationToken = continuationObject
                        ?.get("continuationCommand")
                        ?.safeObject()
                        ?.get("token")
                        ?.jsonPrimitive?.contentOrNull
                        ?: continuationObject
                            ?.get("commandExecutorCommand")
                            ?.safeObject()
                            ?.get("commands")
                            ?.safeArray()
                            ?.firstOrNull { it.safeObject()?.get("continuationCommand") != null }
                            ?.safeObject()
                            ?.get("continuationCommand")
                            ?.safeObject()
                            ?.get("token")
                            ?.jsonPrimitive?.contentOrNull

                    continue
                }


                val song = extractSong(shelf) ?: continue
                songs.add(
                    song
                )
                onProgress(songs.size)
            }

            currentContents = if (continuationToken != null) {
                extractContinuationContents(
                    YoutubeApiClient.requestContinuation(
                        continuationToken = continuationToken,
                        settings = settings,
                    )
                )
            } else {
                null
            }
        }

        return songs
    }

    fun extractSong(
        json: JsonElement,
    ): Song? {
        val songContent =
            json.safeObject()?.get("musicResponsiveListItemRenderer")?.safeObject() ?: return null
        val thumbnailUrl = getBestThumbnailUrl(songContent["thumbnail"])

        val unavailable =
            songContent["musicItemRendererDisplayPolicy"]?.jsonPrimitive?.contentOrNull == "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT"
        val title = getSongInfo(songContent, SongInfoType.TITLE)
        val artistMeta = extractSongColumnMeta(songContent, SongInfoType.ARTISTS)
        val artists = artistMeta.text
        val videoId = songContent["playlistItemData"]
            ?.safeObject()?.get("videoId")
            ?.jsonPrimitive?.contentOrNull
            ?: songContent["overlay"]
                ?.safeObject()?.get("musicItemThumbnailOverlayRenderer")
                ?.safeObject()?.get("content")
                ?.safeObject()?.get("musicPlayButtonRenderer")
                ?.safeObject()?.get("playNavigationEndpoint")
                ?.safeObject()?.get("watchEndpoint")
                ?.safeObject()?.get("videoId")
                ?.jsonPrimitive?.contentOrNull
            ?: songContent["navigationEndpoint"]
                ?.safeObject()?.get("watchEndpoint")
                ?.safeObject()?.get("videoId")
                ?.jsonPrimitive?.contentOrNull
            ?: songContent["playNavigationEndpoint"]
                ?.safeObject()?.get("watchEndpoint")
                ?.safeObject()?.get("videoId")
                ?.jsonPrimitive?.contentOrNull
            ?: songContent["flexColumns"]
                ?.safeArray()
                ?.firstNotNullOfOrNull { col ->
                    col.safeObject()?.get("musicResponsiveListItemFlexColumnRenderer")
                        ?.safeObject()?.get("text")
                        ?.safeObject()?.get("runs")
                        ?.safeArray()
                        ?.firstNotNullOfOrNull { run ->
                            run.safeObject()?.get("navigationEndpoint")
                                ?.safeObject()?.get("watchEndpoint")
                                ?.safeObject()?.get("videoId")
                                ?.jsonPrimitive?.contentOrNull
                        }
                }
            ?: return null

        val setVideoId = songContent["playlistItemData"]
            ?.safeObject()?.get("playlistSetVideoId")
            ?.jsonPrimitive?.contentOrNull
            ?: songContent["playlistItemData"]
                ?.safeObject()?.get("setVideoId")
                ?.jsonPrimitive?.contentOrNull
            ?: extractRemovalSetVideoId(json)


        val duration = extractDuration(songContent)

        val isExplicit = songContent["badges"]
            ?.safeArray()
            ?.any { badge ->
                badge.safeObject()
                    ?.get("musicInlineBadgeRenderer")
                    ?.safeObject()
                    ?.get("icon")
                    ?.safeObject()
                    ?.get("iconType")
                    ?.jsonPrimitive
                    ?.contentOrNull == "MUSIC_EXPLICIT_BADGE"
            } ?: false

        val isLiked = songContent["menu"]
            ?.safeObject()?.get("menuRenderer")
            ?.safeObject()?.get("topLevelButtons")
            ?.safeArray()
            ?.firstOrNull { item ->
                item.safeObject()?.get("likeButtonRenderer") != null
            }
            ?.safeObject()?.get("likeButtonRenderer")
            ?.safeObject()?.get("likeStatus")
            ?.jsonPrimitive?.contentOrNull == "LIKE"

        return Song(
            youtubeId = videoId,
            title = title,
            artists = artists,
            duration = duration,
            thumbnailHref = thumbnailUrl,
            isExplicit = isExplicit,
            isLiked = isLiked,
            isAvailable = !unavailable,
            artistId = artistMeta.artistId,
            artistLinks = ArtistLinksCodec.encode(artistMeta.artistLinks),
            albumId = artistMeta.albumId,
            albumTitle = artistMeta.albumTitle,
        ).also { song ->
            song.setVideoId = setVideoId
        }

    }

    private fun extractRemovalSetVideoId(element: JsonElement): String? {
        val jsonObject = element.safeObject() ?: return null
        val actions = jsonObject["playlistEditEndpoint"]
            ?.safeObject()?.get("actions")
            ?.safeArray()
        if (actions != null) {
            for (action in actions) {
                val actionObject = action.safeObject() ?: continue
                if (actionObject["action"]?.jsonPrimitive?.contentOrNull == "ACTION_REMOVE_VIDEO") {
                    actionObject["setVideoId"]
                        ?.jsonPrimitive?.contentOrNull?.let { return it }
                }
            }
        }
        for (value in jsonObject.values) {
            extractRemovalSetVideoId(value)?.let { return it }
        }
        return null
    }


    suspend fun getSongPlayerUrl(
        context: Context,
        song: Song,
        allowLocal: Boolean = false
    ): String {
        val localSongRepository = AppDatabase.getInstance(context).songRepository()
        var savedSong: Song? = null
        try {
            savedSong = localSongRepository.getSong(song.youtubeId)
        } catch (ex: Exception) {
            Toast.makeText(
                context,
                context.getString(R.string.failed_get_local_song),
                Toast.LENGTH_LONG
            )
                .show()
            printe(ex.toString())
        }

        if (savedSong != null) {
            if (allowLocal && savedSong.audioFilePath != null) {
                printd("[${song.youtubeId}] Was downloaded")
                return savedSong.audioFilePath
            }

            if (savedSong.streamUrl != null) {
                if (isYoutubeUrlValid(savedSong.streamUrl)) {
                    printd("[${song.youtubeId}] Got url from saved")
                    return savedSong.streamUrl
                }
                printd("[${song.youtubeId}] Saved url was invalid")
            }
        }

        val newUri = getSongUrlFromYoutube(song)
        localSongRepository.setStreamUrl(songId = song.youtubeId, streamUrl = newUri)
        printd("[${song.youtubeId}] Got url from YouTube and saved song")
        return newUri
    }


    private fun extractDuration(songContent: JsonObject): String {
        val durationRegex = Regex("""\d+:\d{2}(:\d{2})?""")

        val fixedDuration = songContent["fixedColumns"]
            ?.safeArray()
            ?.firstOrNull()
            ?.safeObject()
            ?.get("musicResponsiveListItemFixedColumnRenderer")
            ?.safeObject()
            ?.get("text")
            ?.safeObject()
            ?.get("runs")
            ?.safeArray()
            ?.firstOrNull()
            ?.safeObject()
            ?.get("text")
            ?.jsonPrimitive
            ?.contentOrNull

        if (fixedDuration != null) {
            return fixedDuration
        }

        val flexColumns = songContent["flexColumns"]
            ?.safeArray()
            ?: return ""

        for (column in flexColumns) {
            val runs = column.safeObject()?.get("musicResponsiveListItemFlexColumnRenderer")
                ?.safeObject()
                ?.get("text")
                ?.safeObject()
                ?.get("runs")
                ?.safeArray()
                ?: continue

            for (run in runs) {
                val text = run.safeObject()?.get("text")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?: continue

                if (durationRegex.matches(text)) {
                    return text
                }
            }
        }

        return ""
    }

    private suspend fun getSongUrlFromYoutube(
        song: Song,
        retries: Int = Constants.YoutubeApi.RETRY_COUNT
    ): String {
        var lastError: Throwable? = null

        val fastUrl = resolveAnonymousStreamUrl(song.youtubeId)

        if (fastUrl != null) {
            return fastUrl
        }

        printd("${song.youtubeId} : Falling back to NewPipe")
        repeat(retries) { attempt ->
            try {
                return withContext(Dispatchers.IO) {
                    resolveNewPipeStreamUrl(song)
                }
            } catch (e: Throwable) {
                lastError = e

                printe(
                    "${song.youtubeId} : Failed attempt ${attempt + 1}/$retries with NewPipe: " +
                            "${e::class.simpleName}: ${e.message ?: "no message"}"
                )

                if (attempt < retries - 1) {
                    delay((Constants.YoutubeApi.RETRY_DELAY * (attempt + 1)).milliseconds)
                }
            }
        }

        throw Exception(
            "${song.youtubeId} : Fatal fail. Could not get it after $retries attempts",
            lastError
        )
    }

    private suspend fun resolveAnonymousStreamUrl(
        videoId: String,
    ): String? = withContext(Dispatchers.IO) {
        suspend fun executeRequest(client: JsonObject): String {
            val response = YoutubeApiClient.getPlayerInfo(
                videoId = videoId,
                client = client,
                visitorData = visitorData,
            )

            return extractStreamFromRawResponse(response)
        }

        val softCap = Constants.YoutubeApi.SOFT_TRIES_PER_CLIENT
        val hardCap = Constants.YoutubeApi.HARD_TRIES_PER_CLIENT

        var totalRequests = 0

        for (client in Constants.YoutubeApi.Client.FALLBACK_ORDER) {
            val clientName = client.getClientName()
            var hardTries = 0
            var softTries = 0

            while (hardTries < hardCap && softTries < softCap) {
                val previousVisitorData = visitorData

                totalRequests++
                val errorMessage = try {
                    val stream = executeRequest(client)
                    printd(
                        "[$clientName] Resolved stream in $totalRequests total request(s)"
                    )
                    return@withContext stream

                } catch (ex: Exception) {
                    ex.message
                }

                val visitorDataUpdated = previousVisitorData != visitorData
                hardTries++

                if (visitorDataUpdated) {
                    printd(
                        "[$clientName] Updating visitor data"
                    )
                    continue
                }

                softTries++

                printe(
                    "[${clientName}] $errorMessage"
                )
            }
        }

        null
    }

    private fun resolveNewPipeStreamUrl(song: Song): String {
        val service = ServiceList.YouTube
        val extractor = service.getStreamExtractor(song.youtubeUrl)

        extractor.fetchPage()

        val bestAudioStream = extractor.audioStreams
            .filter { it.content.isNotBlank() }
            .maxByOrNull { it.averageBitrate }
            ?: error("No valid audio streams found")

        return bestAudioStream.content
    }

    private suspend fun extractStreamFromRawResponse(
        text: String,
    ): String {
        val root = Json.parseToJsonElement(text).jsonObject

        val newVisitorData = root["responseContext"]
            ?.safeObject()
            ?.get("visitorData")
            ?.jsonPrimitive
            ?.contentOrNull

        if (newVisitorData != null && newVisitorData != visitorData) {
            visitorData = newVisitorData
        }

        val status = root["playabilityStatus"]
            ?.safeObject()
            ?.get("status")
            ?.jsonPrimitive
            ?.contentOrNull

        val reason = root["playabilityStatus"]
            ?.safeObject()
            ?.get("reason")
            ?.jsonPrimitive
            ?.contentOrNull

        val directUrl = root["streamingData"]
            ?.safeObject()
            ?.get("adaptiveFormats")
            ?.safeArray()
            ?.asSequence()
            ?.mapNotNull { it.safeObject() }
            ?.filter {
                it["url"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
            }
            ?.filter {
                it["mimeType"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.startsWith("audio/", ignoreCase = true) == true
            }
            ?.maxByOrNull {
                it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
            }
            ?.get("url")
            ?.jsonPrimitive
            ?.contentOrNull

        if (directUrl == null) {
            throw Exception("($status) $reason")
        }

        if (!isYoutubeUrlValid(directUrl)) {
            throw Exception("($status) Url was invalid")
        }

        return directUrl
    }

    private suspend fun isYoutubeUrlValid(url: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .head()
                .build()

            UmihiHttpClient.client
                .newCall(request)
                .execute()
                .use { response ->
                    response.code in 200..399
                }
        } catch (_: Exception) {
            false
        }
    }
}


enum class SongInfoType(val index: Int) {
    TITLE(0),
    ARTISTS(1),
}
