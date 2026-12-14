package ca.ilianokokoro.umihi.music.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

object ExternalNavigation {
    private val _events = Channel<NavKey>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events = _events.receiveAsFlow()

    fun navigate(key: NavKey) {
        _events.trySend(key)
    }
}
