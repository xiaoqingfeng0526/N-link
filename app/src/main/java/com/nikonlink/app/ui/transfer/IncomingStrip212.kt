package com.nikonlink.app.ui.transfer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.ui.processing.ProgressRing212
import kotlinx.coroutines.flow.StateFlow

// These rows have no local URI yet. Never read an in-flight file or request a PTP thumbnail.
internal fun arriving212(rows:List<TransferTask>,scope:ManualEpoch186?,
    processing:(String)->Boolean={false}):List<TransferTask> {
    if(scope?.wire?.channel!=IntakeChannel.USB)return emptyList()
    return rows.filter { it.waiting212() && it.file.isPhoto && it.outputPath?.let(processing)!=true &&
        it.automatic?.usbSession45!=null && it.current212(scope) }
        .distinctBy { it.rowKey212() }
}

internal fun incomingStrip212(rows:List<TransferTask>,progress:StateFlow<TransferState>,
                             select:((TransferTask)->Unit)?=null):
        (LazyListScope.(Boolean,()->Unit)->Unit)? {
    if(rows.isEmpty())return null
    return {compact,queue->
        items(rows,key={it.rowKey212()}) { task ->
            val signal by progress.collectAsStateWithLifecycle()
            val status=task.download212(signal)
            if(status!=null) Box(Modifier.size(110.dp,if(compact) 54.dp else 94.dp)
                .clip(MaterialTheme.shapes.small).background(Color.Gray)
                .testTag("intake-file212").semantics { contentDescription=task.file.fileName }
                .clickable(role=Role.Button,onClickLabel=if(select==null)"查看下载队列" else "优先下载") {
                    if(select==null)queue() else select(task)
                }){
                ProgressRing212(status.text,status.percent,status.spinning,Modifier.matchParentSize(),status.stage)
            }
        }
    }
}
