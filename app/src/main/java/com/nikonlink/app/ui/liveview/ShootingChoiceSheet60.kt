package com.nikonlink.app.ui.liveview

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.component.FieldSegments
import com.nikonlink.app.ui.component.FieldSettingsForm
import com.nikonlink.app.ui.component.NLinkPrimaryButton
import com.nikonlink.app.ui.component.NLinkTonalButton

@Composable
internal fun ShootingChoiceSheet60(intake: Boolean, close: () -> Unit, submit: (Boolean) -> Unit) {
    var selected by remember(intake) { mutableStateOf(intake) }
    FieldSettingsForm(
        onDismissRequest = close,
        title = { Text("联机方式") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (intake) "当前方式 · 仅收片" else "当前方式 · 手机监看")
                FieldSegments(listOf("手机监看", "仅收片"), if (selected) 1 else 0, Modifier.fillMaxWidth()) {
                    selected = it == 1
                }
                Text(if (selected) "通过 USB 接收新照片。手机停止取景和遥控，请在相机上拍摄。"
                    else "相机连接后，可在手机上取景和遥控拍摄。")
                Text("切换方式会保留自动出片设置。")
            }
        },
        confirmButton = {
            val target = selected
            NLinkPrimaryButton(onClick = { finish { submit(target) } }, enabled = target != intake) {
                Text(if (target == intake) "已选用" else if (target) "切换为仅收片" else "切换为手机监看")
            }
        },
        dismissButton = { NLinkTonalButton(onClick = { finish(close) }) { Text("取消") } }
    )
}
