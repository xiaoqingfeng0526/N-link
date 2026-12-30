package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Algorithm
import com.nikonlink.portrait.api.Target

/** An explicit fourth-color-layer opt-in, not an automatic or painted mask slot. */
data class PortraitLayer(
    val algorithm:String, val revision:String, val models:String, val strength:Float,
    val target:Target=Target.ALL_RELIABLE, val selectedSource:String="", val selected:List<Int> = emptyList(),
    val nativeTexture:Boolean=false,
    // The first effect keeps the v1 fields. Remaining effects are flat, ordered
    // steps so old single-effect jobs and their fingerprints do not change.
    val additional:List<PortraitLayer> = emptyList(),
    val anchor183:String?=null,
    /** One threshold for this whole stack. Zero retains the original detector policy. */
    val minFacePercent:Int=0,
    // Only steps explicitly enabled in the new editor use the projected main face at 0%.
    // Legacy stored selections keep their original native export and fingerprint.
    val projectedMain243:Boolean=false,
) {
    init {
        require(minFacePercent in 0..30){"人脸最小占比必须在 0% 至 30% 之间"}
        require(additional.none { it.minFacePercent != 0 }){"人像组合只能设置一个人脸最小占比"}
        require(algorithm.matches(Regex("[a-z0-9._-]{1,96}"))&&revision.length in 1..64)
        require(models.matches(Regex("[0-9a-f]{64}")))
        require(strength.isFinite()&&strength in 0f..1f)
        if(algorithm==org.nlink.portrait.Body46.EFFECT)require(target==Target.MAIN_FACE){"身体匀肤仅支持主脸目标"}
        require(!projectedMain243 || nativeTexture)
        require(!nativeTexture||algorithm in setOf("textured","neutral_gray"))
        require(selected.size<=16&&selected.all{it>=0}&&selected.distinct().size==selected.size)
        if(target==Target.SELECTED_THIS_IMAGE){
            require(selectedSource.matches(Regex("[0-9a-f]{64}"))&&selected.isNotEmpty())
            if(algorithm==org.nlink.portrait.Body257.ID)require(anchor183!=null){"请重新选择身体匀肤对象"}
            anchor183?.let { SkinFaceAnchor180.verify(it,selectedSource,selected) }
        }else require(selected.isEmpty()&&selectedSource.isEmpty()&&anchor183==null)
        if(additional.isNotEmpty()){
            require(strength>0f&&additional.size<SLOT_COUNT)
            var last=slot(algorithm)
            var owner=selectedSource
            for(step in additional){
                require(!step.combined&&step.active&&slot(step.algorithm)>last){"无效的人像步骤顺序或重复效果"}
                last=slot(step.algorithm)
                if(step.selectedSource.isNotEmpty()){
                    require(owner.isEmpty()||owner==step.selectedSource){"人脸选择来自不同照片"}
                    owner=step.selectedSource
                }
            }
        }
    }
    // Each explicit tap binds this step to its own upright geometry. A legacy
    // selection keeps v1 semantics until the user explicitly selects again.
    internal fun select183(sha:String,faces:List<com.nikonlink.portrait.api.Face>,ids:List<Int>) =
        copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=ids.sorted(),
            anchor183=SkinFaceAnchor180.capture(sha,faces,ids))

    internal fun checkFaces183(sha:String,faces:List<com.nikonlink.portrait.api.Face>) {
        anchor183?.let { SkinFaceAnchor180.verify(it,sha,selected,faces) }
    }

    internal fun activeIds183(sha:String,faces:List<com.nikonlink.portrait.api.Face>):List<Int> {
        if(anchor183==null)return emptyList()
        return try { checkFaces183(sha,faces); selected } catch(_:IllegalArgumentException) { emptyList() }
    }

    internal fun switchNative243():PortraitLayer =
        copy(nativeTexture=!nativeTexture,projectedMain243=!nativeTexture)

    val active:Boolean get()=strength>0f
    val combined:Boolean get()=additional.isNotEmpty()
    val steps:List<PortraitLayer> get()=if(combined)listOf(copy(additional=emptyList()))+
        (if(minFacePercent==0)additional else additional.map { it.copy(minFacePercent=minFacePercent) })
        else listOf(this)
    fun forOtherPhoto():PortraitLayer?=if(!combined)takeUnless { target==Target.SELECTED_THIS_IMAGE }
        else combine(steps.filterNot{it.target==Target.SELECTED_THIS_IMAGE})
    fun forAuto():PortraitLayer=mapSteps{
        if(it.target==Target.SELECTED_THIS_IMAGE)it.copy(target=Target.MAIN_FACE,selectedSource="",selected=emptyList(),anchor183=null)else it
    }
    fun atFullStrength():PortraitLayer=mapSteps{it.copy(strength=1f)}
    /** A field now contains only requested face patches. Strength alone is post-analysis.
     * Freeze the ID list so a mutable caller cannot mutate an already cached key. */
    fun analysisKey():PortraitLayer=mapSteps{it.copy(strength=1f,selected=it.selected.toList())}
    /** Both operands are frozen analysis keys. A face-only subset can reuse the
     * exact same neutral fields. Body support depends on the entire selection. */
    internal fun covers256(requested:PortraitLayer):Boolean {
        if(this==requested)return true
        if(additional.size<=requested.additional.size)return false
        val all=steps
        return requested.steps.all { !org.nlink.portrait.Body46.isBody(it.algorithm) && it in all }
    }
    private fun mapSteps(transform:(PortraitLayer)->PortraitLayer):PortraitLayer=
        if(!combined)transform(this)else requireNotNull(combine(steps.map(transform)))
    // Only the adapter contract decides this. Absent weights remain installable.
    internal fun incompatible199(catalog:List<Algorithm>):Pair<PortraitLayer,String>? {
        for(step in steps) {
            if(!step.active)continue
            val supported=catalog.singleOrNull{it.id==step.algorithm}
            val reason=when {
                supported==null -> "当前版本无法识别此效果"
                supported.revision!=step.revision -> "当前版本不支持此算法版本"
                supported.modelPackSha256!=step.models -> "此配方指定的模型版本与当前版本不兼容"
                else -> continue
            }
            return step to reason
        }
        return null
    }

    internal fun removeStep199(step:PortraitLayer):PortraitLayer? {
        val all=steps
        require(step in all)
        return combine(all.filterNot{it==step})
    }

    /** Keep the last slider as a muted control in memory. It has no effect
     * in effective254 or the serialized recipe. Explicit removal still uses null. */
    internal fun adjustStrength256(current:PortraitLayer?,value:Float):PortraitLayer {
        val step=copy(strength=value)
        return combine(current?.steps.orEmpty()+step) ?: step
    }

    internal fun selects(a:Algorithm)=algorithm==a.id&&revision==a.revision&&models==a.modelPackSha256
    companion object {
        internal const val SLOT_COUNT=5
        internal fun slot(id:String)=when(id){
            "textured","neutral_gray","face_textured_smooth"->0
            "face_skin_unify","face_skin_affine187"->1
            "wrinkles_v2","face_wrinkles"->2
            "blemish_multihead",org.nlink.portrait.Blemish231.ID->3
            "body_skin_unify","body_skin_affine257"->4
            else->throw IllegalArgumentException("不支持的人像效果 $id")
        }
        /** Editor operation. Persisted records are validated without this last-write-wins merge. */
        fun combine(steps:List<PortraitLayer>):PortraitLayer? {
            val slots=arrayOfNulls<PortraitLayer>(SLOT_COUNT)
            for(step in steps){
                require(!step.combined){"请使用展开的人像步骤"}
                slots[slot(step.algorithm)]=step.takeIf{it.active}
            }
            val applied=slots.filterNotNull()
            if(applied.isEmpty())return null
            // Existing sliders may append a new step or replace the only active slot.
            val percent=steps.firstOrNull{it.minFacePercent!=0}?.minFacePercent ?: 0
            require(steps.all{it.minFacePercent==0 || it.minFacePercent==percent}){"人像组合的人脸最小占比不一致"}
            return applied.first().copy(minFacePercent=percent,additional=applied.drop(1).map {
                if(it.minFacePercent==0)it else it.copy(minFacePercent=0)
            })
        }
    }
}
