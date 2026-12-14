package ca.ilianokokoro.umihi.music.data.datasources

import ca.ilianokokoro.umihi.music.core.youtube.YoutubeApiClient
import ca.ilianokokoro.umihi.music.core.youtube.YoutubeDataExtractor
import ca.ilianokokoro.umihi.music.models.ArtistPage
import ca.ilianokokoro.umihi.music.models.UmihiSettings

class ArtistDataSource {
    suspend fun getArtistPage(
        artistId: String,
        settings: UmihiSettings,
    ): ArtistPage {
        return YoutubeDataExtractor.extractArtistPage(
            jsonString = YoutubeApiClient.browse(artistId, settings),
            artistId = artistId
        )
    }
}
