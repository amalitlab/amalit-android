package ai.amalit.amalitkit

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** One page of the merged memory list, plus what the list knows about itself. */
data class MemoryPage(
    val items: List<Memory>,
    /** The [items] that reach the user via a MemoryShare grant. */
    val sharedIds: Set<String>,
    /** Size of the whole list, not of this page. */
    val total: Int,
    val hasMore: Boolean,
)

/**
 * Pages through everything the user can read, in name order.
 *
 * That is two server lists, not one: grants from other users are NOT part of
 * the default `memories()` surface, only of its explicit `sharedWithMe` slice.
 * Each slice arrives name-sorted, so this merges them as it goes, and what has
 * been handed out never has to be re-sorted — rows don't move under the user's
 * finger as later pages arrive.
 *
 * Get one from [AmalitClient.memoryPager]; start over with a new one. Calls to
 * [next] must not overlap. A failed or cancelled [next] loses nothing: calling
 * it again picks up at the same place.
 */
class MemoryPager internal constructor(
    private val pageSize: Int,
    private val fetch: suspend (sharedWithMe: Boolean, limit: Int, offset: Int) -> Page<Memory>,
) {
    private inner class Slice(val shared: Boolean) {
        val buffer = ArrayDeque<Memory>()
        var total = 0
        private var offset = 0
        private var exhausted = false

        val needsFetch get() = buffer.isEmpty() && !exhausted
        val hasMore get() = buffer.isNotEmpty() || !exhausted

        suspend fun fill() {
            val page = fetch(shared, pageSize, offset)
            buffer += page.items
            offset += page.items.size
            total = page.total
            exhausted = page.items.isEmpty() || offset >= page.total
        }
    }

    private val own = Slice(shared = false)
    private val shared = Slice(shared = true)
    private val seen = mutableSetOf<String>()
    private var duplicates = 0

    suspend fun next(): MemoryPage {
        val items = mutableListOf<Memory>()
        val sharedIds = mutableSetOf<String>()

        while (items.size < pageSize) {
            if (own.needsFetch || shared.needsFetch) {
                // Without the next row of both slices there is no telling which
                // comes first. Fetch only while nothing has been taken yet, so
                // that a failure here can't drop rows; otherwise hand over a
                // short page and fetch on the next call.
                if (items.isNotEmpty()) break
                coroutineScope {
                    listOf(own, shared).filter { it.needsFetch }.forEach { launch { it.fill() } }
                }
                continue
            }
            val slice = nextSlice() ?: break
            val memory = slice.buffer.removeFirst()
            // The slices are disjoint by contract, but a list that changes
            // between two reads can repeat a row.
            if (!seen.add(memory.id)) {
                duplicates++
                continue
            }
            items += memory
            if (slice.shared) sharedIds += memory.id
        }

        return MemoryPage(
            items = items,
            sharedIds = sharedIds,
            total = maxOf(own.total + shared.total - duplicates, seen.size),
            hasMore = own.hasMore || shared.hasMore,
        )
    }

    /** The slice whose next row sorts first; null when both are drained. */
    private fun nextSlice(): Slice? {
        val a = own.buffer.firstOrNull() ?: return shared.takeIf { it.buffer.isNotEmpty() }
        val b = shared.buffer.firstOrNull() ?: return own
        return if (String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) <= 0) own else shared
    }
}
