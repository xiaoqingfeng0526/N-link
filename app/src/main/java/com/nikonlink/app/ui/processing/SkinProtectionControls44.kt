package com.nikonlink.app.ui.processing

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.Target
import kotlin.math.roundToInt

/** Changes one color-layer field. Never overwrite the current automatic preset from a face tap. */
@Composable
internal fun SkinProtectionControls44(recipe:FinishRecipe, decoded:FinishIo.Decoded?, info:Pair<String,List<Face>>?,
    gesture:(Boolean)->Unit, editable:Boolean, apply:(SkinProtection?)->Unit) {
    val color=recipe.color
    val problem=SkinProtection.reason(recipe) ?: when {
        decoded==null || decoded.editorOffline || decoded.sourceUri==null ||
            decoded.photo.filename.substringAfterLast('.',"").lowercase() !in setOf("jpg","jpeg") ||
            decoded.bitmap.colorSpace?.isSrgb!=true ||
            (android.os.Build.VERSION.SDK_INT>=34 && decoded.bitmap.hasGainmap()) ->
            "肤色保护需要可读取的 SDR JPEG 原片"
        else -> null
    }
    var draft by remember { mutableStateOf<SkinProtection?>(null) }
    val update by rememberUpdatedState(apply)
    val move by rememberUpdatedState(gesture)
    val guard=draft ?: color.skinGuard?.takeIf { it.active }
    DisposableEffect(Unit) {
        onDispose { if(draft!=null)move(false) }
    }
    val ready=editable && problem==null
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        FilterChip(guard==null,{apply(null)},{Text("关闭肤色保护")},enabled=editable && draft==null && guard!=null)
        for(mode in SkinProtectionMode.entries){
            FilterChip(guard?.mode==mode,{apply((guard?:SkinProtection(.5f)).copy(mode=mode))},
                {Text(if(mode==SkinProtectionMode.CHROMA)"只护肤色" else "保留原色")},enabled=ready && draft==null)
        }
    }
    if(problem!=null) Text(problem)
    if(guard==null || problem!=null)return
    if (color.reshape != null)
        Text("先保护精修后、调色前的肤色，再随照片一起塑形。这里的选脸仅用于肤色保护。")
    else if (color.portrait?.let { it.active && it.nativeTexture } == true)
        Text("预览按编辑尺寸磨皮。导出时以原尺度磨皮后、智能底色与摄影调色前的肤色为参照。")
    else Text("以美颜后、智能底色与摄影调色前的肤色为参照。")
    Text("面部保护 "+(guard.strength*100).roundToInt()+"%")
    Slider(guard.strength,{ value->
        if(draft==null)move(true)
        val next=guard.copy(strength=value)
        draft=next
        update(next)
    },enabled=ready,onValueChangeFinished={
        if(draft!=null){
            if(draft?.active==false) update(null)
            draft=null
            move(false)
        }
    },modifier=Modifier.semantics{ contentDescription="肤色保护强度" })
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        fun target(t:Target)=apply(guard.copy(target=t,selectedSource="",selected=emptyList(),anchor180=null))
        FilterChip(guard.target==Target.MAIN_FACE,{target(Target.MAIN_FACE)},{Text("仅主脸")},enabled=ready && draft==null)
        FilterChip(guard.target==Target.ALL_RELIABLE,{target(Target.ALL_RELIABLE)},{Text("所有检测脸")},enabled=ready && draft==null)
        info?.takeIf { (hash,_) -> decoded?.editorSourceSha?.let { it == hash } != false }
            ?.let { (hash,faces)->
            val ids=remember(guard,hash,faces) {
                try {
                    guard.checkFaces180(hash,faces)
                    guard.selected.takeIf { guard.selectedSource==hash &&
                        it.all { id -> faces.any { f -> f.id==id } } }.orEmpty()
                } catch(_:IllegalArgumentException) { emptyList() }
            }
            faces.take(16).forEachIndexed { i,face->
                val next=remember(guard,hash,faces,ids,face.id) {
                    val selected=if(face.id in ids)ids-face.id else ids+face.id
                    try {
                        if(selected.isEmpty())guard.forAuto() else guard.select180(hash,faces,selected)
                    } catch(_:IllegalArgumentException) { null }
                }
                FilterChip(face.id in ids,{ next?.let(apply) },{Text("人脸 "+(i+1))},enabled=ready && draft==null && next!=null && hash.matches(Regex("[0-9a-f]{64}")))
            }
        }
    }
    if(guard.target==Target.SELECTED_THIS_IMAGE && guard.anchor180==null)
        Text("旧记录只保存了人脸编号，建议核对人物并重新点选。")
    if(guard.target==Target.SELECTED_THIS_IMAGE)Text("点选只用于本图，预设和自动出片将保护每张照片的主脸。")
}
