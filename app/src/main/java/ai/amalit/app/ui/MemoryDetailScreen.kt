package ai.amalit.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ai.amalit.app.AppViewModel
import ai.amalit.app.MemoryNodesViewModel
import ai.amalit.app.R
import ai.amalit.amalitkit.AmalitNode
import ai.amalit.amalitkit.Memory
import kotlinx.coroutines.CancellationException

/** One memory: its metadata plus a browse list of its nodes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryDetailScreen(
    viewModel: AppViewModel,
    memoryId: String,
    onBack: () -> Unit,
    onOpenNode: (AmalitNode) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The home list holds only the pages loaded so far. After a process death it
    // restarts at the first one, and this memory may be further down.
    val listed = state.memories.firstOrNull { it.id == memoryId }
    var fetched by remember { mutableStateOf<Memory?>(null) }
    val memory = listed ?: fetched
    val uriHandler = LocalUriHandler.current

    val nodesViewModel = viewModel { MemoryNodesViewModel(viewModel.client(), memoryId) }
    val nodesState by nodesViewModel.state.collectAsStateWithLifecycle()
    val nodes = nodesState.nodes

    LaunchedEffect(memoryId) {
        if (listed != null) return@LaunchedEffect
        try {
            fetched = viewModel.client()?.memory(memoryId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The node list below reports the failure; this is just the header.
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = memory?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    memory?.let {
                        IconButton(onClick = {
                            uriHandler.openUri(AppViewModel.config.portalUrl(it.urn))
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_open_in_new),
                                contentDescription = stringResource(R.string.open_in_portal),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        EndlessList(
            paging = nodesState.paging,
            onLoadMore = nodesViewModel::loadMore,
            modifier = Modifier.padding(padding),
        ) {
            memory?.let { m ->
                item {
                    Column(modifier = Modifier.padding(16.dp)) {
                        m.shortDescription?.takeIf { it.isNotEmpty() }?.let {
                            Text(text = it, style = MaterialTheme.typography.bodyMedium)
                        }
                        m.memoryClass?.let {
                            LabeledValue(stringResource(R.string.label_class), it)
                        }
                        LabeledValue(
                            label = stringResource(R.string.label_urn),
                            value = m.urn,
                            monospace = true,
                        )
                    }
                    HorizontalDivider()
                }
            }

            when {
                nodesState.loadError != null -> item {
                    LoadErrorRow(nodesState.loadError.orEmpty())
                }

                nodes == null -> item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                nodes.isEmpty() -> item {
                    Text(
                        text = stringResource(R.string.nodes_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                else -> {
                    item {
                        Text(
                            text = stringResource(
                                if (nodesState.paging.hasMore) R.string.section_nodes_more
                                else R.string.section_nodes,
                                nodes.size,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(nodes, key = { it.id }) { node ->
                        NodeRow(node = node, onClick = { onOpenNode(node) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
