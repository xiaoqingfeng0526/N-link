package com.nikonlink.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card

@Composable
fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier.fillMaxWidth().semantics { paneTitle = title },
        color=MaterialTheme.colorScheme.surfaceContainerLow,
        cornerRadius=21.dp,insideMargin=PaddingValues(vertical=6.dp,horizontal=4.dp),
        content=content)
}
