package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.app.shared.data.PhotoEdit
import org.json.JSONObject

/** Within the same transaction as finish(). Never adopt another image or supersede manual edits. */
internal object PeopleEdit282 {
    // A QUICK/FULL output may change only export, giving it revision -1. A revision
    // mismatch alone is never permission to touch a pre-existing manual edit.
    private const val OWNER="_peopleOwner282"
    private fun stamp(id:String,source:String,request:FinishRecipe)=
        FinishJson.sha256("282|$id|$source|${FinishJson.toJson(request)}".toByteArray())

    fun derived(id:String,source:String,request:FinishRecipe,created:PhotoEdit?,revision:Long):String {
        val doc=FinishJson.toJson(request)
        if(request.peopleRevision282!=null && revision==-1L && created?.revision==1L &&
            created.exported==0L && created.source==source && created.value().copy(export=request.export)==request)
            doc.put(OWNER,stamp(id,source,request))
        return doc.toString()
    }

    fun retain(dao:StudioDao,job:StudioJob,applied:FinishRecipe){
        if(!job.automatic || applied.peopleRevision282!=null)return
        val original=job.value()
        if(original.peopleRevision282==null)return
        val old=dao.get(job.source)?:return
        if(old.revision!=1L || runCatching{EditorBatch154.identity(old)}.getOrElse{return}!=null)return
        if(job.revision==-1L){
            if(CaptureVersions11.group(job.ticket)==null ||
                JSONObject(job.recipe).optString(OWNER)!=stamp(job.ticket,job.source,original))return
        }else if(job.revision!=1L || old.exported!=1L)return
        // Keep the original stamp intact until the full RAW pass has retained its own
        // masks. The camera JPEG of a shared pair is a separate editable source.
        if(CaptureVersions11.quick(job.ticket) && listOf(":f:",":p:").any {
            dao.job(job.ticket.replace(":q:",it))?.source==job.source
        })return
        val current=old.value()
        val normalized=current.copy(export=original.export)
        if(normalized!=original){
            if(original.automaticMasks.isEmpty() || current.automaticMasks.isNotEmpty() ||
                !dao.retainedMasks173(original,current) || normalized!=original.copy(
                    automaticMasks=emptyList(),photoLocal=original.photoLocal.copy(
                        masks=current.photoLocal.masks,repairs=emptyList()),
                    meta=original.meta.copy(fingerprint="")))return
        }
        val layer=applied.color.portrait
        if(layer!=null && !layer.personBound282)return
        // Retain only the new, source-anchored steps. Keep any resolved masks, ratings and export settings.
        val next=current.copy(peopleRevision282=null,color=current.color.copy(portrait=layer),
            meta=current.meta.copy(fingerprint=""))
        val json=FinishJson.toJson(next).toString()
        val updated=old.copy(recipe=json)
        val final=if(Quick169.seed(old))Quick169.attach(updated,job.ticket) else updated
        if(final.recipe.toByteArray().size<=1536*1024)dao.put(final)
    }
}
