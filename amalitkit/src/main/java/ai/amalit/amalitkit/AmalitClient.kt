package ai.amalit.amalitkit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Thin GraphQL client for the Amalit API. Stateless apart from the config and
 * bearer token it is constructed with.
 */
class AmalitClient(
    val config: AmalitClientConfig,
    private val token: String,
) {

    // MARK: Typed operations

    suspend fun me(): MeUser? {
        val query = "query { me { id name email handle avatarUrl } }"
        return execute(query, MePayload.serializer()).me
    }

    /**
     * The user's memories, own and shared, a page at a time in name order.
     * [pageSize] is capped at 200 by the server.
     */
    fun memoryPager(pageSize: Int = 50): MemoryPager = MemoryPager(pageSize, ::memoriesPage)

    private suspend fun memoriesPage(sharedWithMe: Boolean, limit: Int, offset: Int): Page<Memory> {
        // Uniform read surface (amalit-server #473): an { items, total } page,
        // sorted by name with an id tiebreak.
        val query = """
            query(${'$'}filter: MemoryFilter, ${'$'}limit: Int, ${'$'}offset: Int) {
              memories(filter: ${'$'}filter, limit: ${'$'}limit, offset: ${'$'}offset) {
                total
                items { $MEMORY_FIELDS }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("limit", limit)
            put("offset", offset)
            // Omitted (not null/false) when unset — the default surface.
            if (sharedWithMe) {
                put("filter", buildJsonObject { put("sharedWithMe", true) })
            }
        }
        return execute(query, MemoriesPayload.serializer(), variables).memories
    }

    /** One memory by PK or fully-qualified URN; null when denied or missing. */
    suspend fun memory(ref: String): Memory? {
        val query = """
            query(${'$'}ref: ID!) {
              memory(ref: ${'$'}ref) { $MEMORY_FIELDS }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("ref", ref) }
        return execute(query, MemoryPayload.serializer(), variables).memory
    }

    /**
     * Browse a single memory's nodes (no search query — a deterministic
     * filtered list, sorted by loc so the tree order is stable). [pageSize] is
     * capped at 200 by the server, which gives no total for this list.
     */
    fun memoryNodePager(memoryId: String, pageSize: Int = 50): NodePager =
        NodePager { offset -> memoryNodes(memoryId, pageSize, offset) }

    private suspend fun memoryNodes(memoryId: String, limit: Int, offset: Int): NodePage {
        val query = """
            query(${'$'}filter: NodeFilter, ${'$'}limit: Int, ${'$'}offset: Int) {
              findNodes(filter: ${'$'}filter, sort: loc, limit: ${'$'}limit, offset: ${'$'}offset) {
                hasMore
                hits { node { $NODE_FIELDS } }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("filter", buildJsonObject {
                put("memoryRefs", buildJsonArray { add(memoryId) })
            })
            put("limit", limit)
            put("offset", offset)
        }
        return execute(query, FindNodesPayload.serializer(), variables)
            .findNodes.toPage(limit, offset)
    }

    /**
     * Fetch one node's full detail. [ref] accepts a node PK or a
     * fully-qualified URN; denied and missing both come back null (the server
     * deliberately doesn't distinguish them on this surface).
     */
    suspend fun node(ref: String): AmalitNodeDetail? {
        val query = """
            query(${'$'}ref: ID!) {
              node(ref: ${'$'}ref) {
                id loc name description abstract content nodeType tags updatedAt urn
                memory { urn name }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("ref", ref) }
        return execute(query, NodePayload.serializer(), variables).node
    }

    /** Keyword search, best match first. [pageSize] is capped at 200 by the server. */
    fun searchPager(search: String, pageSize: Int = 50): NodePager =
        NodePager { offset -> findNodes(search, pageSize, offset) }

    private suspend fun findNodes(search: String, limit: Int, offset: Int): NodePage {
        // The search box is free-form text, but findNodes' keyword mode parses
        // a boolean query grammar — send a literal-safe form so no user input
        // is rejected as malformed syntax.
        val safe = literalSafeQuery(search)
        return try {
            keywordSearch(safe, limit, offset)
        } catch (e: AmalitException.BadUserInput) {
            // Defensive backstop: if the sanitizer missed a parser edge case,
            // retry once with the whole input as a quoted phrase (the
            // grammar's literal form) so user input never surfaces as an
            // error dialog.
            val quoted = quotedPhrase(search)
            if (quoted == safe) throw e
            keywordSearch(quoted, limit, offset)
        }
    }

    private suspend fun keywordSearch(search: String, limit: Int, offset: Int): NodePage {
        // mode:keyword keeps the old substring-search intent (now stemmed,
        // relevance-ranked Postgres FTS) without pulling in the vector index.
        val query = """
            query(${'$'}query: String, ${'$'}limit: Int, ${'$'}offset: Int) {
              findNodes(query: ${'$'}query, mode: keyword, limit: ${'$'}limit, offset: ${'$'}offset) {
                hasMore
                hits { node { $NODE_FIELDS } }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("query", search)
            put("limit", limit)
            put("offset", offset)
        }
        return execute(query, FindNodesPayload.serializer(), variables)
            .findNodes.toPage(limit, offset)
    }

    // MARK: Transport

    private suspend fun <T> execute(
        query: String,
        serializer: KSerializer<T>,
        variables: JsonObject? = null,
    ): T = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("query", query)
            // Optional GraphQL variables must be OMITTED, not null — an
            // ID-typed optional sent as null is a type error server-side. The
            // JsonObject builders make that structural: a variable that isn't
            // put simply isn't in the map.
            if (variables != null && variables.isNotEmpty()) put("variables", variables)
        }

        val request = Request.Builder()
            .url(config.graphQLUrl)
            .header("Authorization", "Bearer $token")
            .post(
                AmalitHttp.json.encodeToString(JsonObject.serializer(), body)
                    .toRequestBody(AmalitHttp.jsonMediaType)
            )
            .build()

        val (status, text) = try {
            AmalitHttp.client.newCall(request).execute().use { response ->
                response.code to response.body.string()
            }
        } catch (e: IOException) {
            throw AmalitException.Transport(e.message ?: "Couldn't reach the Amalit server.")
        }

        if (status == 401 || status == 403) throw AmalitException.Unauthorized
        if (status !in 200..299) throw AmalitException.Transport("HTTP $status")

        val decoded = try {
            AmalitHttp.json.decodeFromString(GraphQLResponse.serializer(serializer), text)
        } catch (e: Exception) {
            throw AmalitException.GraphQL("Couldn't parse the server response.")
        }

        val errors = decoded.errors
        if (!errors.isNullOrEmpty()) {
            val message = errors.joinToString("; ") { it.message }
            val lowered = message.lowercase()
            if (lowered.contains("unauth") || lowered.contains("forbidden")) {
                throw AmalitException.Unauthorized
            }
            if (errors.any { it.extensions?.code == "BAD_USER_INPUT" }) {
                throw AmalitException.BadUserInput(message)
            }
            throw AmalitException.GraphQL(message)
        }

        decoded.data ?: throw AmalitException.GraphQL("The server returned no data.")
    }

    // MARK: Payload envelopes

    @Serializable
    private data class MePayload(val me: MeUser? = null)

    @Serializable
    private data class MemoriesPayload(val memories: Page<Memory>)

    @Serializable
    private data class MemoryPayload(val memory: Memory? = null)

    @Serializable
    private data class NodePayload(val node: AmalitNodeDetail? = null)

    @Serializable
    private data class FindNodesPayload(val findNodes: FindNodesResult)

    companion object {
        private const val MEMORY_FIELDS = "id urn name shortDescription class"
        private const val NODE_FIELDS = "id loc name description nodeType urn memory { urn name }"

        /**
         * findNodes' keyword mode parses a boolean grammar (amalit-server
         * src/lib/retrieval/tsquery.ts): parentheses group, double quotes
         * delimit phrases, bare AND / OR / NOT words are operators (matched
         * case-insensitively), and a leading `-` negates. Malformed input — an
         * unmatched parenthesis or quote, a dangling operator — is rejected
         * with BAD_USER_INPUT. The old `nodes(search:)` did literal substring
         * matching, so when free-form input contains any of that syntax, send
         * the whole thing as one quoted phrase instead — the parser's literal
         * form, closest to the old semantics. Plain input passes through
         * unchanged (implicit AND of stemmed terms).
         */
        fun literalSafeQuery(raw: String): String =
            if (hasBooleanSyntax(raw)) quotedPhrase(raw) else raw

        private fun hasBooleanSyntax(s: String): Boolean {
            if (s.contains('(') || s.contains(')') || s.contains('"')) return true
            // The server tokenizer splits bare runs on whitespace (parens and
            // quotes are handled above) and uppercases words before operator
            // matching.
            return s.split(Regex("\\s+")).any { word ->
                when (word.uppercase()) {
                    "AND", "OR", "NOT" -> true
                    else -> word.length > 1 && word.first() == '-'
                }
            }
        }

        /**
         * Wrap the input in double quotes, dropping embedded quotes (replaced
         * with spaces — the grammar has no escape sequence for them).
         */
        private fun quotedPhrase(raw: String): String = "\"" + raw.replace('"', ' ') + "\""
    }
}
