package com.nikonlink.app.ui.processing

import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.theme.NLinkSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PhoneFonts(selected: String, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    NLinkActionButton(onClick = { open = true }) {
        Text(if (selected.startsWith("system:")) selected.substringAfter(':').substringBeforeLast('.').take(19) else "手机字体")
    }
    if (!open) return
    var search by remember { mutableStateOf("") }
    val fonts by produceState<Map<String, String>?>(null) { value = withContext(Dispatchers.IO) { StudioFonts.names() } }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("手机字体") },
        text = {
            Column {
                OutlinedTextField(search, { search = it }, singleLine = true, label = { Text("搜索字体名称") })
                Hint("这里只列出系统开放的字体。找不到时可导入 TTF、OTF 或 TTC 文件。")
                val matches = fonts.orEmpty().filterValues { it.contains(search.trim(), true) }.toList()
                if (fonts == null) LinearProgressIndicator()
                else if (matches.isEmpty()) Text("没有匹配的字体")
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(matches, key = { it.first }) { (id, label) ->
                        TextButton(onClick = { open = false; choose(id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (selected == id) "✓ $label" else label, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }, confirmButton = { NLinkActionButton(onClick = { open = false }) { Text("关闭") } })
}

@Composable
internal fun PlateControls(l: LayoutLayer, photo: FinishPhoto?, save: (LayoutLayer) -> Unit) {
    val selected = l.fields
    val pair = listOf(PlateField.BODY, PlateField.LENS)
    val free = l.option("mode") == "free"
    val automatic = l.setOption("mode", "auto")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
        NLinkChip("自动排版", !free, { save(automatic) }, borderWidth = Dp.Hairline)
        NLinkChip("自由排版", free, { save(l.setOption("mode", "free")) }, borderWidth = Dp.Hairline)
        NLinkChip("机身 + 镜头", !free && selected == pair, { save(automatic.withFields(pair)) }, borderWidth = Dp.Hairline)
        NLinkActionButton(onClick = { save(l.copy(privateParams = l.privateParams.filterKeys { !it.startsWith(l.formatId + ".") })) }) {
            Text("恢复默认")
        }
    }
    Hint("显示参数 · 每种版式单独记忆，照片缺少的参数会自动跳过")
    PlateField.entries.chunked(5).forEach { row ->
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap)) {
            row.forEach { field ->
                val checked = field in selected
                NLinkChip(field.title, checked, {
                    save(l.withFields(if (checked) selected - field else selected + field))
                }, borderWidth = Dp.Hairline)
            }
        }
    }
    val available = selected.filter { photo == null || it.format(photo).isNotBlank() }
    if (available.isEmpty()) Hint("当前照片没有可显示的已选参数")
    else if (free) {
        val field = l.activeField ?: return
        Text("选择要拖动的参数", style = MaterialTheme.typography.labelLarge)
        Choices(selected, field, { it.title }) { save(l.setOption("active", it.name)) }
        if (field !in available) Hint("此照片缺少${field.title}，请切换到其他参数")
        else {
            Scale("单项字号", l.number("$field.size", 1f, .5f, 3f) * 100, 50f..300f) {
                save(l.setOption("$field.size", (it / 100).toString()))
            }
            NLinkActionButton(onClick = { save(l.copy(privateParams = l.privateParams.filterKeys {
                !it.startsWith("${l.formatId}.$field.")
            })) }) { Text("重置${field.title}位置和大小") }
        }
    }
}
