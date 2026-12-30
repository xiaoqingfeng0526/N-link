package com.nikonlink.app.ui.processing

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.FinishProgress47

@Composable
internal fun EditorStage47(label:String) {
    Row(Modifier.fillMaxWidth().heightIn(min=28.dp),verticalAlignment=Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=2.dp)
        Spacer(Modifier.width(8.dp))
        Text(label,style=MaterialTheme.typography.labelMedium)
    }
}

// Read state here, not in the editor containing large preview objects.
@Composable
internal fun PortraitStage47(image:StudioImage,portrait:Boolean=true) {
    if(image.rendering)EditorStage47(if(portrait)"生成人像预览" else "更新智能底色预览")
}

@Composable
internal fun ExportButtonStatus47(source:String?,ready:Boolean) {
    val state by FinishProgress47.state.collectAsStateWithLifecycle()
    val active=state.items.firstOrNull{it.source==source&&it.state=="running"}
        ?:state.items.firstOrNull{it.source==source&&it.state=="queued"}
    Box(Modifier.size(36.dp).semantics { active?.let{stateDescription=it.progressLabel} },
        contentAlignment=Alignment.Center) {
        if(active!=null){
            val fraction=active.fraction
            if(fraction==null)CircularProgressIndicator(Modifier.fillMaxSize(),strokeWidth=2.dp)
            else CircularProgressIndicator(progress={fraction},modifier=Modifier.fillMaxSize(),strokeWidth=2.dp)
        }
        Icon(painterResource(R.drawable.ic_share),"分享与导出",
            tint=Color.White.copy(alpha=if(ready)1f else .45f))
    }
}
