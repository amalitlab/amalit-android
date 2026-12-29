package ai.amalit.amalitkit

/**
 * Pages through a list of nodes: search hits ([AmalitClient.searchPager]) or a
 * memory's contents ([AmalitClient.memoryNodePager]).
 *
 * Start over with a new one. Calls to [next] must not overlap. A failed or
 * cancelled [next] loses nothing: calling it again picks up at the same place.
 */
class NodePager internal constructor(
    private val fetch: suspend (offset: Int) -> NodePage,
) {
    private var nextOffset: Int? = 0
    private val seen = mutableSetOf<String>()

    val hasMore: Boolean get() = nextOffset != null

    /**
     * The next nodes, never one that was already handed out; empty only when
     * there are no more.
     *
     * Pages can overlap — equally good matches from different memories have no
     * fixed order on the server, and a list can change between two reads — so
     * this skips repeats, and reads on if a page held nothing else.
     */
    suspend fun next(): List<AmalitNode> {
        while (true) {
            val page = fetch(nextOffset ?: return emptyList())
            nextOffset = page.nextOffset
            val fresh = page.nodes.filter { seen.add(it.id) }
            if (fresh.isNotEmpty()) return fresh
        }
    }
}
