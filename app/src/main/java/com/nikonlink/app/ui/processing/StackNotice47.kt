package com.nikonlink.app.ui.processing

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*

// A photographic lookup table and an AI base have separate positions in ColorPipeline.
// Picking a filter never replaces another photo's portrait, skin or development settings.
internal fun ColorLayer.withLook47(look:ColorLayer)=copy(source=look.source,filter=look.filter,
    filterIntensity=look.filterIntensity,np3=look.np3,cubePath=look.cubePath,
    cubeSha256=look.cubeSha256,crossModel=look.crossModel)
internal fun ColorLayer.onlyLook47()=ColorLayer().withLook47(this)
internal fun ColorLayer.stacked47()=source==ColorSource.CUBE && !cubePath.isNullOrBlank() && aes?.active==true

@Composable
internal fun StackNotice47(color:ColorLayer,scope:String=""){
    if(!color.stacked47())return
    Text((if(scope.isEmpty())"" else scope+" · ")+"先应用 AI 自动调色，再套用固定 LUT。叠加可能偏色或丢失高光，可降低 AI 强度或关闭一项。",
        Modifier.padding(horizontal=12.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium,
        color=MaterialTheme.colorScheme.tertiary)
}
