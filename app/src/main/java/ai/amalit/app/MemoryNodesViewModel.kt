package ai.amalit.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ai.amalit.amalitkit.AmalitClient
import ai.amalit.amalitkit.AmalitNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MemoryNodesUiState(
    /** The pages loaded so far; null until the first one is in. */
    val nodes: List<AmalitNode>? = null,
    val paging: Paging = Paging(),
    /** Why the first page failed. Later pages report through [paging]. */
    val loadError: String? = null,
)

/**
 * The nodes of one memory. Lives as long as its screen is on the back stack, so
 * opening a node far down the list and coming back finds the list as it was.
 */
class MemoryNodesViewModel(client: AmalitClient?, memoryId: String) : ViewModel() {

    private val pager = client?.memoryNodePager(memoryId)

    private val _state = MutableStateFlow(MemoryNodesUiState())
    val state: StateFlow<MemoryNodesUiState> = _state.asStateFlow()

    init {
        pager?.let {
            viewModelScope.launch {
                try {
                    val nodes = it.next()
                    _state.update { s -> s.copy(nodes = nodes, paging = Paging(it.hasMore)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { s -> s.copy(loadError = e.message) }
                }
            }
        }
    }

    /** Append the next page; same rules as [AppViewModel.loadMoreMemories]. */
    fun loadMore(retry: Boolean = false) {
        val pager = pager ?: return
        if (!_state.value.paging.canLoad(retry)) return
        _state.update { it.copy(paging = Paging(hasMore = true, isLoadingMore = true)) }
        viewModelScope.launch {
            try {
                val nodes = pager.next()
                _state.update {
                    it.copy(nodes = it.nodes.orEmpty() + nodes, paging = Paging(pager.hasMore))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(paging = Paging(hasMore = true, failed = true)) }
            }
        }
    }
}
