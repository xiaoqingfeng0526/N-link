package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.abs

/** A recipe snapshot holds only slider values, normalized anchors and a source binding.
 * Raster masks, decoded buffers and meshes never become undo state. */
internal object ReshapeHistory48 {
    private const val BLOCKED="R48;blocked"
    private val shaPattern=Regex("[a-f0-9]{64}")
    data class Target(val index:Int,val x:Float,val y:Float,val gap:Float) {
        init { require(index in 0..15 && x in 0f..1f && y in 0f..1f && gap in .001f..1f) }
    }
    data class State(
        val edits:List<Reshape24.Edit>,val count:Int,val targets:List<Target>,
        val anchor:Reshape24.Point?,val source:String
    ) {
        val blocked get()=source=="blocked"
        fun checkFaces(faces:List<Reshape24.Face>,sourceSha:String?) {
            require(!blocked){"多人塑形或美体仅限当前原片，请逐张选择"}
            require(faces.size==count){"人脸数量变化，请重新选择塑形人物"}
            if(source=="auto")return
            require(source==sourceSha){"塑形记录属于另一张原片，请重新选择"}
            for(t in targets) {
                val matches=faces.indices.filter { i ->
                    val z=target(i,faces[i])
                    abs(t.x-z.x)<t.gap*.32f && abs(t.y-z.y)<t.gap*.32f && abs(t.gap-z.gap)<t.gap*.25f
                }
                require(matches==listOf(t.index)){"人脸位置或顺序有变化，请重新确认人物"}
            }
        }
    }
    private fun target(i:Int,f:Reshape24.Face)=Target(i,(f.eyeL.x+f.eyeR.x)/2,(f.eyeL.y+f.eyeR.y)/2,f.eyeR.x-f.eyeL.x)

    fun capture(edits:List<Reshape24.Edit>,faces:List<Reshape24.Face>,body:Reshape24.Body?,sourceSha:String):String {
        require(shaPattern.matches(sourceSha))
        val anchor=if(edits.any{it.activeBody})requireNotNull(body).let{
            Reshape24.Point((it.left+it.right)*.5f,it.cy)
        }else null
        val targets=edits.filter{it.activeFace}.map{target(it.face,faces[it.face])}
        return encode(State(edits,faces.size,targets,anchor,sourceSha)).also{decode(it)}
    }
    private fun encode(s:State):String {
        val anchor=s.anchor?.let{"${it.x},${it.y}"}?:"-"
        val targets=s.targets.joinToString("|"){"${it.index},${it.x},${it.y},${it.gap}"}
        val edits=s.edits.joinToString("|"){listOf(it.face,it.slim,it.eyes,it.chin,it.waist,it.nose,it.mouth,it.taper).joinToString(",")}
        return "R48;${s.source};${s.count};$anchor;$targets;$edits"
    }

    fun decode(value:String):State {
        if(value==BLOCKED)return State(emptyList(),0,emptyList(),null,"blocked")
        require(value.length in 1..4096)
        val parts=value.split(';')
        require(parts.size==6 && parts[0]=="R48")
        val source=parts[1]
        require(source=="auto" || shaPattern.matches(source))
        val count=parts[2].toInt()
        require(count in 0..16)
        val anchor=parts[3].takeUnless{it=="-"}?.split(',')?.let{
            require(it.size==2)
            Reshape24.Point(it[0].toFloat(),it[1].toFloat()).also{p->require(p.x in .02f.. .98f && p.y in .05f.. .95f)}
        }
        val targets=if(parts[4].isEmpty())emptyList() else parts[4].split('|').map{
            val v=it.split(',')
            require(v.size==4)
            Target(v[0].toInt(),v[1].toFloat(),v[2].toFloat(),v[3].toFloat())
        }
        val edits=parts[5].split('|').map{
            val v=it.split(',').map(String::toInt)
            require(v.size==8)
            Reshape24.Edit(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7])
        }
        require(edits.size in 1..16 && edits.map{it.face}.distinct().size==edits.size)
        require(edits.all{(it.activeFace || it.activeBody) && it.face<maxOf(1,count) && (!it.activeFace || count>0)})
        require(edits.count{it.activeBody}==(if(anchor==null)0 else 1))
        if(source=="auto")require(count==1 && anchor==null && targets.isEmpty())
        else require(targets.map{it.index}==edits.filter{it.activeFace}.map{it.face})
        return State(edits,count,targets,anchor,source)
    }

    fun needsPerson(value:String)=decode(value).anchor!=null

    /** Safe in Compose. Preserve refusal through serialization until the actual render. */
    fun forAuto(value:String):String = try {
        val s=decode(value)
        if(s.count!=1 || s.anchor!=null)BLOCKED else encode(s.copy(source="auto",targets=emptyList()))
    } catch(_:IllegalArgumentException){BLOCKED}
}
