package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.nlink.portrait.Faces
import org.nlink.portrait.OrtOps

/** No identity assignment by detector order. Keep uncertain, repeated and unknown people untouched. */
internal object PeopleMatch282 {
    const val THRESHOLD=.50f
    private const val GAP=.10f
    fun checkVector(v:FloatArray){
        require(v.size==128 && v.sumOf{it.toDouble()*it} in .999..1.001){"无效的人物特征"}
    }
    fun score(x:FloatArray,y:FloatArray):Float {
        require(x.size==128 && y.size==128)
        var dot=0.0
        for(i in x.indices)dot+=x[i].toDouble()*y[i]
        return dot.toFloat()
    }
    // A disabled neighbor can still veto an ambiguous match, but never wins a preset.
    fun assignments(query:List<FloatArray>,all:List<FloatArray>):Map<Int,Int>{
        if(all.isEmpty() || query.isEmpty())return emptyMap()
        all.forEach(::checkVector);query.forEach(::checkVector)
        val matrix=query.map{v->all.map{score(v,it)}}
        fun winner(row:List<Float>):Int? {
            val i=row.indices.maxByOrNull{row[it]}?:return null
            return i.takeIf{row[i]>=THRESHOLD && row.indices.none{it!=i && row[i]-row[it]<GAP}}
        }
        return buildMap {
            for(i in query.indices){
                val j=winner(matrix[i])?:continue
                if(winner(matrix.map{it[j]})==i)put(i,j)
            }
        }
    }
    private fun iou(a:RectPx,b:RectPx):Double {
        val x=(minOf(a.right,b.right)-maxOf(a.left,b.left)).coerceAtLeast(0)
        val y=(minOf(a.bottom,b.bottom)-maxOf(a.top,b.top)).coerceAtLeast(0)
        return (x*y).toDouble()/(a.width.toLong()*a.height+b.width.toLong()*b.height-x*y)
    }
    // Both rectangles are in the upright proxy. Confirm unique correspondence in both directions.
    fun link(input:List<RectPx>,output:List<RectPx>):Map<Int,Int> = buildMap {
        for(i in input.indices){
            val j=output.indices.singleOrNull{ iou(input[i],output[it])>=.65 }?:continue
            if(input.indices.singleOrNull{ iou(input[it],output[j])>=.65 }==i)put(i,j)
        }
    }
    fun freeze(recipe:FinishRecipe,source:StudioSource,revision:String?):FinishRecipe {
        if(source==StudioSource.ORIGINAL || revision==null)return recipe.copy(peopleRevision282=null)
        return recipe.copy(peopleRevision282=revision,color=recipe.color.copy(portrait=null))
    }
    fun current(context:Context,revision:String){
        check(People282.revision(context)==revision){"人物档案已变更。已保留原片，请按当前设置重新出片。"}
    }
    fun resolve(context:Context,io:FinishIo,photo:StudioPhoto,request:FinishRecipe,
                warn:(String)->Unit,checkpoint:()->Unit):FinishRecipe{
        val revision=request.peopleRevision282?:return request
        require(!request.export.ultraHdr){"按人物美颜暂不支持 HDR，请选择 SDR 后重试"}
        require(request.color.portrait==null){"请重新选择按人物自动出片配置"}
        val clean=request.copy(peopleRevision282=null)
        current(context,revision)
        if(People282.book(context).use{b->check(b.token==revision);b.records.none{it.info.enabled}}){
            warn("未启用任何人物，跳过专属美颜")
            return clean
        }
        val generation=PortraitHost.exportModelGeneration12()
        val sha=PortraitHost.digest(context,photo.uri,checkpoint)
        val d=io.previewSource(photo.uri,photo.name,FinishRecipe())
        val b=d.bitmap
        try{
            require(!photo.name.endsWith(".nef",true)||d.rawPreview!=null){"人物匹配需要可读取的 RAW 原片"}
            val rows=FaceEncoder282.encode(context,b,checkpoint)
            val selected=try{
                People282.book(context).use{book->
                    check(book.token==revision){"人物档案已变更，请重新出片"}
                    val hits=assignments(rows.map{it.second},book.records.map{it.vector})
                    hits.mapNotNull{(i,j)->book.records[j].info.takeIf{it.enabled}?.let{i to it.portrait}}.toMap()
                }
            }finally{rows.forEach{it.second.fill(0f)}}
            val people=mutableMapOf<Int,PortraitLayer>()
            val layer=if(selected.isEmpty())null else {
                checkpoint()
                val regions=OrtOps(PortraitHost.root(context)).use{ops->
                    Faces.detect(ops,b,Faces.Stop{checkpoint();false})
                }
                require(regions.size<=16){"画面中人物过多，无法安全分配美颜预设"}
                val match=link(rows.map{it.first.bounds},regions.map{it.rect.run{RectPx(left,top,width(),height())}})
                val catalog=PixelMasterEngine.project209(d.sourceWidth,d.sourceHeight,b.width,b.height,regions)
                for((i,preset) in selected){
                    val j=match[i]?:continue
                    if(!regions[j].permits208(d.sourceWidth,d.sourceHeight,preset.minFacePercent))continue
                    people[catalog[j].id]=preset.copy(minFacePercent=0)
                }
                PortraitLayer.bindPeople282(sha,catalog,people)
            }
            checkpoint()
            current(context,revision)
            check(generation==PortraitHost.exportModelGeneration12()&&PortraitHost.digest(context,photo.uri,checkpoint)==sha){
                "原片或模型已更换，请重试"}
            if(layer==null)warn("没有可靠匹配的已录入人物，跳过专属美颜")
            else if(people.size<rows.size)warn("已为 "+people.size+" 位匹配人物应用专属美颜，其余未处理")
            return clean.copy(color=clean.color.copy(portrait=layer))
        }finally{b.recycle()}
    }
}
