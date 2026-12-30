package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import kotlinx.coroutines.CancellationException

/** One verified input, one full-size raster, at most one request eligible for display.
 * All slow work is caller-dispatched. No view or tile is retained by the session. */
internal class EditorRawSession139 private constructor(
    private val input:FinishIo.Decoded,
    private val reader:EditorRawReader138
):AutoCloseable {
    class Ticket internal constructor(internal val request:RawWindow138,val original:Boolean)
    @Volatile private var latest:Ticket?=null
    @Volatile private var closed=false
    val width get()=reader.width
    val height get()=reader.height

    companion object {
        internal fun eligible(photo:Uri,input:FinishIo.Decoded,recipe:FinishRecipe,original:Boolean):Boolean {
            val raw=input.rawPreview?:return false
            return input.sourceUri==photo && photo.scheme in setOf("content","file") &&
                !input.editorOffline&&!input.rawDeveloped&&!input.bitmap.isRecycled &&
                input.photo.filename.endsWith(".nef",true) && input.editorRawInfo!=null &&
                input.editorSourceSha?.matches(Regex("[a-f0-9]{64}"))==true &&
                // Original detail retains the camera reference from this verified preview.
                // The color kernels may only operate on linear data, never on that reference.
                (original || (raw.camera==null && recipe.color.rawDevelop==RawDevelopMode.LINEAR &&
                    (RawPoint138.accepts(recipe) || RawAes139.accepts(recipe))))
        }

        internal fun open(photo:Uri,input:FinishIo.Decoded,recipe:FinishRecipe,original:Boolean,
                          checkpoint:()->Unit,acquire:()->EditorRawReader138):EditorRawSession139? {
            checkpoint()
            if(!eligible(photo,input,recipe,original))return null
            val raw=acquire()
            try {
                checkpoint()
                if(!eligible(photo,input,recipe,original) || raw.source139!=photo || raw.sha139!=input.editorSourceSha ||
                    input.sourceWidth!=raw.width ||
                    input.sourceHeight!=raw.height || input.editorRawInfo?.libRawFlip!=raw.nativeFlip138)
                    throw EditorRawStage.SourceChanged()
                return EditorRawSession139(input,raw)
            } catch(t:Throwable){raw.close();throw t}
        }
    }

    /** Call when scheduling, before launching background work. Rejection revokes the preceding ticket. */
    @Synchronized fun request(owner:FinishIo.Decoded,recipe:FinishRecipe,original:Boolean,
                              view:EditorRegionGeometry.Box,halo:Int):Ticket? {
        latest=null
        if(closed || owner!==input || !eligible(requireNotNull(input.sourceUri),input,recipe,original))return null
        return Ticket(RawWindow138(reader,recipe,view,halo),original).also{latest=it}
    }
    @Synchronized fun invalidate(){latest=null}

    /** Cheap final delivery gate. Re-check on the UI thread immediately before showing a result. */
    fun isCurrent(ticket:Ticket):Boolean = !closed && !input.bitmap.isRecycled &&
        (ticket.original || RawPoint138.accepts(ticket.request.recipe) || RawAes139.accepts(ticket.request.recipe)) && latest===ticket

    private fun guard(ticket:Ticket,checkpoint:()->Unit){
        checkpoint()
        if(closed || latest!==ticket || input.bitmap.isRecycled)throw CancellationException("stale editor RAW request")
    }

    @Synchronized private fun revoke(ticket:Ticket){if(latest===ticket)latest=null}

    /** For an already covered viewport. Use full=true on re-entry, never on every move. */
    fun verify(ticket:Ticket,full:Boolean,checkpoint:()->Unit){
        try{
            val check={guard(ticket,checkpoint)}
            check()
            if(full)reader.recheck(check) else reader.checkCurrent(check)
            val recipe=ticket.request.recipe
            if(!ticket.original&&recipe.color.source==ColorSource.CUBE) {
                if(full)reader.recheckCube139(recipe,check) else reader.checkCube139(recipe,check)
            }
            check()
            if(!isCurrent(ticket))throw CancellationException("changed editor RAW recipe")
        }catch(t:Throwable){revoke(ticket);throw t}
    }

    /** The explicit original path never passes through a color transform. Caller owns returned tiles. */
    fun read(ticket:Ticket,checkpoint:()->Unit):EditorJpegOriginal.Tile {
        val check={guard(ticket,checkpoint)}
        val q=ticket.request
        try{
            check()
            val tile=if(ticket.original) reader.read(q.view,q.halo,check)
                else if(RawAes139.accepts(q.recipe)) requireNotNull(reader.readAes139(q,{latest?.request},check)){
                    "缺少同原片与同上游的整图 AI 系数，保留调色代理"
                }
                else requireNotNull(reader.readAdjusted138(q,{latest?.request},check)){"当前配方尚不支持原像素调色"}
            try{check();if(!isCurrent(ticket))throw CancellationException("changed editor RAW recipe");return tile}
            catch(t:Throwable){tile.close();throw t}
        }catch(t:Throwable){revoke(ticket);throw t}
    }

    override fun close(){
        synchronized(this){closed=true;latest=null}
        reader.close()
    }
}
