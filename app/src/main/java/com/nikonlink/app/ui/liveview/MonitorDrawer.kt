package com.nikonlink.app.ui.liveview

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.component.NLinkListRow
import com.nikonlink.app.ui.component.buttons.TextButton

/** The outer drawer handles back, scrim, drag and a single post-exit callback. */
@Composable
internal fun MonitorDrawerBody(
    panel: MonitorPanel,
    finish: (() -> Unit) -> Unit,
    onCancel: () -> Unit,
    onAction: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(panel.title, modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { finish(onCancel) }, modifier = Modifier.testTag("monitor-cancel")) {
                Text("取消")
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(bottom = 14.dp)) {
            panel.detail?.let { detail ->
                item("summary") {
                    Text(detail, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(panel.items, key = { it.id }) { item ->
                NLinkListRow(
                    title = item.title, subtitle = item.summary, enabled = item.enabled,
                    modifier = Modifier.testTag("monitor-action-" + item.id),
                    showChevron = item.next,
                    onClick = { if (item.enabled) finish { onAction(item.id) } }
                )
            }
        }
    }
}
