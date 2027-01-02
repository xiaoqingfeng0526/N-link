package com.nikonlink.portrait.pixelmaster

import com.nikonlink.portrait.api.Algorithm
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Selection
import org.nlink.portrait.Faces
import org.nlink.portrait.PortraitCore

/**
 * Single editor, single immutable neutral analysis. The previous session owns every
 * patch until a complete replacement can be committed. No output raster, strength
 * or mutable model session participates in the cache.
 */
internal class PortraitDelta25 private constructor(
    val owner:FrameKey, val w:Int, val h:Int, private val regions:List<Faces.Region>,
    val opaque:IntArray, val policy:Int,
) {
    companion object {
        const val MAX_SEED=8L shl 20
        const val MAX_IDLE=8L shl 20
        const val RESERVE=56L shl 20
        fun create(frame:FrameKey,w:Int,h:Int,regions:List<Faces.Region>,pixels:IntArray,
                   policy:Int,free:Long):PortraitDelta25? {
            if(policy<0||free<RESERVE||pixels.size*4L>MAX_SEED||regions.isEmpty())return null
            require(w>0&&h>0&&w.toLong()*h==pixels.size.toLong())
            require(regions.map{it.id}.distinct().size==regions.size)
            // Pixels are the opaque pack created by prepareTogether, never a caller array.
            return PortraitDelta25(frame,w,h,regions.toList(),pixels,policy)
        }
    }
    val catalog=PixelMasterEngine.catalog24(owner,w,h,regions)
    val count get()=regions.size
    data class Result(val fields:List<PortraitCore.Field>,val reused:Int,val added:Int,val idleBytes:Long,val remaining:Long)
    // One recently disabled step stays with this immutable frame. Its bytes and
    // idle faces on active steps share a single budget. Never retain a model.
    private var dormant:Pair<Algorithm,PortraitCore.Field>?=null
    fun remember27(value:Pair<Algorithm,PortraitCore.Field>?) { dormant=value }
    fun previous27(forAlgorithm:Algorithm):PortraitCore.Field? =
        dormant?.takeIf{it.first==forAlgorithm}?.second
    fun stash27(old:Map<Algorithm,PortraitCore.Field>,active:Set<Algorithm>,remaining:Long):Pair<Algorithm,PortraitCore.Field>? {
        val (algorithm,field)=old.entries.firstOrNull{it.key !in active}?.toPair()
            ?:dormant?.takeIf{it.first !in active}?:return null
        val bytes=field.patches.sumOf{size27(it)}
        return if(bytes in 1..remaining)algorithm to field else null
    }
    fun size27(patch:PortraitCore.Patch)=2L*patch.delta.size+(patch.blemishHeads?.size?:0)+patch.face.alpha.size+256L
    /** A miss returns null before the first forward. Invalid selections and cancellation
     * propagate and never publish a partial step. Keep the original tie order for dx. */
    fun build(frame:FrameKey,mode:Int,old:Map<Algorithm,PortraitCore.Field>,
              steps:List<Pair<Algorithm,Selection>>,free:Long,check:()->Unit,
              infer:(Algorithm,List<Faces.Region>)->PortraitCore.Field):Result? {
        check()
        if(frame!=owner||mode!=policy||free<RESERVE)return null
        require(steps.size in 1..9 && steps.map{it.first.id}.distinct().size==steps.size)
        val requested=steps.map{PixelMasterEngine.targets24(catalog,regions,it.second)}
        val pending=steps.mapIndexed { i,(algorithm,_) ->
            val prior=old[algorithm]
            if(prior!=null){
                require(prior.w==w&&prior.h==h)
                require(prior.patches.all{p->regions.any{it===p.face}})
                require(prior.patches.map{it.face.id}.distinct().size==prior.patches.size)
            }
            requested[i].filter{r->prior?.patches?.any{it.face===r}!=true}
        }
        // A skipped wrinkle patch is valid only alongside another selected,
        // usable face. Do a complete prepare for a hidden-only choice or when
        // the pending-only call would hide an already cached usable face.
        for(i in steps.indices)if(steps[i].first.id==org.nlink.portrait.Wrinkle44.MODEL){
            if(requested[i].all{it.lostWrinkleSupport53()} ||
                (pending[i].isNotEmpty() && pending[i].all{it.lostWrinkleSupport53()}))return null
        }
        var extra=0L
        for(i in steps.indices)for(r in pending[i]){
            val bytes=if(org.nlink.portrait.Blemish231.supports(steps[i].first.id))9L else 6L
            extra+=r.rect.width().toLong()*r.rect.height()*bytes+256L
        }
        if(extra>free-RESERVE)return null
        var idle=0L
        val idleCap=minOf(MAX_IDLE,free-RESERVE-extra)
        val fields=steps.mapIndexed { i,(algorithm,_) ->
            check()
            val existing=old[algorithm]?.patches.orEmpty()
            val fresh=if(pending[i].isEmpty())emptyList() else {
                val part=infer(algorithm,pending[i])
                check()
                require(part.w==w&&part.h==h&&part.patches.size==pending[i].size)
                require(part.patches.indices.all{k->part.patches[k].face===pending[i][k]})
                part.patches
            }
            val merged=PortraitCore.Field(w,h)
            for(r in regions){
                val patch=existing.firstOrNull{it.face===r}?:fresh.firstOrNull{it.face===r}
                if(r in requested[i])merged.patches.add(requireNotNull(patch))
                else if(patch!=null){
                    val bytes=size27(patch)
                    if(bytes<=idleCap-idle){merged.patches.add(patch);idle+=bytes}
                }
            }
            merged
        }
        check()
        val added=pending.sumOf{it.size}
        return Result(fields,requested.sumOf{it.size}-added,added,idle,idleCap-idle)
    }
}
