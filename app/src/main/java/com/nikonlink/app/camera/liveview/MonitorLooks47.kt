package com.nikonlink.app.camera.liveview

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.liveview.video.MonitorLut47

/** Only the selected photographic layer. No changes to capture, export or the editor recipe. */
internal object MonitorLooks47 {
    fun photographic(c:ColorLayer,video:Boolean):ColorLayer? = when(c.source){
        ColorSource.CUBE -> ColorLayer(source=c.source,cubePath=c.cubePath,cubeSha256=c.cubeSha256)
        ColorSource.NP3 -> if(!video&&c.np3?.hasCurve==true)ColorLayer(source=c.source,np3=c.np3) else null
        ColorSource.BUILTIN -> if(!video&&c.filter!=BuiltinFilter.NONE)
            ColorLayer(source=c.source,filter=c.filter,filterIntensity=c.filterIntensity) else null
        ColorSource.NONE -> null
    }
    /** Read the current automatic recipe at commit time. Never copy its AI layer to monitor pixels. */
    fun notice95(store:FinishStore, shown:ColorLayer?):String {
        val config=store.autoStudio.value
        val recipe=when(config.source){
            StudioSource.FIXED -> config.fixed
            StudioSource.CURRENT -> store.recipe.value
            StudioSource.PREVIOUS,StudioSource.ORIGINAL -> null
        }
        return notice95(config.enabled,config.source,recipe?.color,shown)
    }
    fun notice95(enabled:Boolean,source:StudioSource,auto:ColorLayer?,shown:ColorLayer?):String {
        val base="监看滤镜不写入照片，RAW 以显影为准。"
        if(!enabled||source==StudioSource.ORIGINAL)return base
        if(source==StudioSource.PREVIOUS)return "自动出片沿用上一张。"+base
        if(auto==null)return base
        val lut=auto.source==ColorSource.CUBE&&!auto.cubePath.isNullOrBlank()
        val same=lut&&shown?.source==ColorSource.CUBE&&auto.cubeSha256.isNotBlank()&&
            auto.cubeSha256==shown.cubeSha256
        return when {
            auto.aes?.active==true&&lut ->
                "监看不含 AI。自动出片先 AI 调色，再套"+(if(same)"同一" else "预设")+" LUT，叠加可能偏色。RAW 以显影为准。"
            auto.aes?.active==true -> "自动出片另有 AI 调色，监看不含 AI。"+base
            same -> "自动出片只套一次该 LUT。"+base
            else -> base
        }
    }

    fun available(store:FinishStore,video:Boolean):List<StudioLook>{
        val result=linkedMapOf<ColorLayer,StudioLook>()
        fun add(name:String,c:ColorLayer){
            val clean=photographic(c,video)?:return
            val label=if(c.aes?.active==true)name+"\n仅预览滤镜，不含 AI 调色" else name
            if(clean !in result)result[clean]=StudioLook(label,clean)
        }
        val config=store.autoStudio.value
        if(config.source==StudioSource.FIXED)config.fixed?.let{add("固定预设 · "+it.meta.displayName,it.color)}
        add("当前滤镜",store.recipe.value.color)
        store.looks.value.forEach{add(it.name,it.color)}
        for(folder in store.library.folders.value)for((group,items) in folder.groups){
            for(item in items)add(item.name+"\n"+listOf(folder.name,group).filter{it.isNotBlank()}.joinToString(" · "),item.color)
        }
        return result.values.toList()
    }
    fun cube(c:ColorLayer):MonitorLut47 {
        require(c.source==ColorSource.CUBE&&c.cubeSha256.isNotBlank()){"请重新导入并校验 LUT"}
        val lut=ColorPipeline.readCube(c)
        require(lut.domainMax==1f){"监看仅支持标准 SDR 色表"}
        return MonitorLut47.prepare(lut.size,lut.gpuEntries())
    }
    fun jpeg(c:ColorLayer):(Bitmap)->Bitmap = ColorPipeline.monitorTransform(c)
}
