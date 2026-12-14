package ca.ilianokokoro.umihi.music.data.repositories

import ca.ilianokokoro.umihi.music.core.ApiResult
import ca.ilianokokoro.umihi.music.data.datasources.ArtistDataSource
import ca.ilianokokoro.umihi.music.models.ArtistPage
import ca.ilianokokoro.umihi.music.models.UmihiSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

class ArtistRepository {
    private val artistDataSource = ArtistDataSource()

    fun getArtistPage(
        artistId: String,
        settings: UmihiSettings,
    ): Flow<ApiResult<ArtistPage>> {
        return flow {
            emit(ApiResult.Loading)
            try {
                val page = artistDataSource.getArtistPage(artistId, settings)
                emit(ApiResult.Success(page))
            } catch (e: Exception) {
                emit(ApiResult.Error(e))
            }
        }.flowOn(Dispatchers.IO)
    }
}
