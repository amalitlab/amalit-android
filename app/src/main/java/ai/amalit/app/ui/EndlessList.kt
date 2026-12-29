package ai.amalit.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ai.amalit.app.Paging
import ai.amalit.app.R

/** How many rows before the end the next page is asked for. */
private const val PREFETCH_ROWS = 10

/**
 * A list that asks for its next page as the user nears the end, with a footer
 * for the page on its way or the one that failed.
 */
@Composable
fun EndlessList(
    paging: Paging,
    onLoadMore: (retry: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val loadMore by rememberUpdatedState(onLoadMore)

    if (paging.hasMore) {
        // Row count and position are both read from the same layout pass.
        // Mixing in the size of the new data would compare it with the old
        // position, look like the end again, and pull in every page at once.
        LaunchedEffect(listState) {
            snapshotFlow {
                val layout = listState.layoutInfo
                layout.totalItemsCount to (layout.visibleItemsInfo.lastOrNull()?.index ?: 0)
            }.collect { (count, last) ->
                if (count > 0 && last >= count - 1 - PREFETCH_ROWS) loadMore(false)
            }
        }
    }

    LazyColumn(state = listState, modifier = modifier.fillMaxSize()) {
        content()
        if (paging.hasMore) {
            item(key = "endless-list-footer") {
                Footer(failed = paging.failed, onRetry = { loadMore(true) })
            }
        }
    }
}

@Composable
private fun Footer(failed: Boolean, onRetry: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp),
    ) {
        if (failed) {
            Text(
                text = stringResource(R.string.load_more_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        } else {
            val label = stringResource(R.string.loading_more)
            CircularProgressIndicator(
                modifier = Modifier
                    .size(24.dp)
                    .semantics { contentDescription = label },
            )
        }
    }
}
