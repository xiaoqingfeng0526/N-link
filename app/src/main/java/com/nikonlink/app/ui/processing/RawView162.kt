package com.nikonlink.app.ui.processing

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.nikonlink.app.camera.gallery.shaOfStream47
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*

/** Only the detail reader sees a full-raster request. No edit, export setting, analysis
 * input or proxy-render key changes. Do not strip any unsupported effect to qualify. */
internal fun detailRecipe162(recipe:FinishRecipe):FinishRecipe =
    if (recipe.export.sizeMode == SizeMode.SOURCE) recipe
    else recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOURCE))

internal fun rawColor162(input:FinishIo.Decoded?,recipe:FinishRecipe):FinishRecipe? {
    val uri=input?.sourceUri ?: return null
    val request=detailRecipe162(recipe)
    return request.takeIf { EditorRawSession139.eligible(uri,input,it,false) }
}

// Do not compare or hash the preview's float raster. Even a same-URI re-open has a new owner.
private class InputKey162(private val input:FinishIo.Decoded) {
    override fun equals(other:Any?)=other is InputKey162 && input===other.input
    override fun hashCode()=System.identityHashCode(input)
}

@Composable internal fun rememberRawView162(
    input:FinishIo.Decoded?, io:FinishIo?, inspect:Boolean
): RawView162? {
    if(!inspect || input?.rawPreview==null || io==null)return null
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if(!state.isAtLeast(Lifecycle.State.STARTED))return null
    val resolver=LocalContext.current.applicationContext.contentResolver
    val owner=remember(InputKey162(input),io,resolver){
        RawView162(input,io::openEditorRaw139){uri,check ->
            resolver.openInputStream(uri)?.use { shaOfStream47(it,check) }
        }
    }
    LaunchedEffect(owner) {
        try { awaitCancellation() }
        finally { withContext(NonCancellable + Dispatchers.IO) { owner.close() } }
    }
    return owner
}

/** A single source-bound P6 across pans, comparisons and recipe changes. Opening, reading
 * and closing are IO work. Requests are not shared between modes, even after A -> B -> A. */
internal class RawView162(
    private val input:FinishIo.Decoded,
    private val open:(android.net.Uri,FinishIo.Decoded,FinishRecipe,Boolean,()->Unit)->EditorRawSession139?,
    private val digestContent:(android.net.Uri,()->Unit)->String?
): AutoCloseable {
    private var session:EditorRawSession139?=null
    @Volatile private var latest:Pane?=null
    private var closed=false

    @Synchronized fun attach(owner:FinishIo.Decoded,r:FinishRecipe,original:Boolean,check:()->Unit):Pane {
        check()
        check(!closed && owner===input) { "原片已切换，请重新打开照片" }
        latest=null
        session?.invalidate()
        val source=requireNotNull(input.sourceUri)
        require(EditorRawSession139.eligible(source,input,r,original)) { "此 RAW 来源或配方暂不支持原像素查看" }
        val reentry=session!=null
        val s=session ?: requireNotNull(open(source,input,r,original,check)).also{session=it}
        check()
        return Pane(s,r,original,reentry).also{latest=it}
    }

    inner class Pane internal constructor(private val s:EditorRawSession139,
                                          private val recipe:FinishRecipe,val original:Boolean,
                                          private var reentry:Boolean):AutoCloseable {
        val width get()=s.width
        val height get()=s.height
        @Volatile private var last:EditorRawSession139.Ticket?=null
        fun current()=latest===this && last?.let(s::isCurrent)==true
        fun verify(check:()->Unit) {
            // A canceled covered-region verification revokes its ticket. Recheck the
            // same displayed area with a fresh token on the next settled gesture.
            val ticket=synchronized(this@RawView162) {
                check()
                if(latest!==this)throw CancellationException("RAW view changed")
                val prior=last?.request ?: throw CancellationException("RAW detail revoked")
                requireNotNull(s.request(input,recipe,original,prior.view,prior.halo)).also{last=it}
            }
            try { s.verify(ticket,false,check) }
            catch(c:CancellationException){throw c}
            catch(t:Throwable){if(last===ticket)last=null;throw t}
        }
        fun read(box:EditorRegionGeometry.Box,check:()->Unit):EditorJpegOriginal.Tile {
            val ticket=synchronized(this@RawView162) {
                check()
                if(latest!==this)throw CancellationException("RAW view changed")
                requireNotNull(s.request(input,recipe,original,box,8)){"当前配方已变化，保留编辑代理"}
                    .also{last=it}
            }
            val tile=s.read(ticket,check)
            try {
                // The initial open verified the bytes. On re-entry, verify the source and
                // any now-loaded LUT in full once, never for subsequent pan requests.
                if (reentry) {
                    val uri=requireNotNull(input.sourceUri)
                    if (uri.scheme=="content" && digestContent(uri,check)!=input.editorSourceSha)
                        throw EditorRawStage.SourceChanged()
                    s.verify(ticket,true,check)
                    reentry=false
                }
                check()
                if(!current())throw CancellationException("RAW view changed")
                return tile
            } catch(t:Throwable) {
                tile.close()
                if(last===ticket)last=null
                throw t
            }
        }
        override fun close()=synchronized(this@RawView162) {
            if(latest===this){latest=null;s.invalidate()}
        }
    }

    @Synchronized override fun close() {
        closed=true
        latest=null
        session?.close()
        session=null
    }
}
