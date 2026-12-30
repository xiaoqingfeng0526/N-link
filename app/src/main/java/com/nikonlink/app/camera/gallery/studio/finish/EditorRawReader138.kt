package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import com.nikonlink.app.camera.gallery.shaOfStream47
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** A single oriented, decoded P6 bound to an admitted input. Never share with a different edit. */
internal class EditorRawReader138 private constructor(
    private val original:NikonRaw.EditorOriginal, private val version:()->String?,
    private val initial:String, private val verify:(()->Unit)->Unit, internal val cube139:RawCube139,
    val source139:Uri, val sha139:String
) : AutoCloseable {
    val width get()=original.width
    val height get()=original.height
    val nativeFlip138 get()=original.nativeFlip138
    private var closed=false

    /** IO only. Verify the cheap stamp before serving a tile or reusing a covered region. */
    @Synchronized fun checkCurrent(checkpoint:()->Unit) {
        checkpoint()
        check(!closed)
        val ok=try{version()==initial}catch(t:Throwable){close();throw t}
        if(!ok){close();throw EditorRawStage.SourceChanged()}
    }

    /** Extra full check on handoff/re-entry, not per frame. */
    @Synchronized fun recheck(checkpoint:()->Unit) {
        checkCurrent(checkpoint)
        try{verify(checkpoint);checkCurrent(checkpoint)}
        catch(t:java.util.concurrent.CancellationException){throw t}
        catch(t:Throwable){close();throw t}
    }

    fun read(view:EditorRegionGeometry.Box,halo:Int,checkpoint:()->Unit)=
        readLinear138(view,halo,BasicAdjust(),checkpoint)

    @Synchronized fun readLinear138(view:EditorRegionGeometry.Box,halo:Int,basic138:BasicAdjust,checkpoint:()->Unit):EditorJpegOriginal.Tile {
        checkCurrent(checkpoint)
        val tile=original.readLinear138(view,halo,basic138,checkpoint)
        try{checkCurrent(checkpoint);return tile}
        catch(t:Throwable){tile.close();throw t}
    }

    @Synchronized fun checkCube139(recipe:FinishRecipe,checkpoint:()->Unit) =
        cube139.verify(recipe.color,false,checkpoint)
    @Synchronized fun recheckCube139(recipe:FinishRecipe,checkpoint:()->Unit) =
        cube139.verify(recipe.color,true,checkpoint)

    @Synchronized override fun close(){
        if(!closed){closed=true;cube139.close();original.close()}
    }

    companion object {
        const val EMBEDDED140="当前只能读取内嵌 JPEG，无法用于 RAW 调整，请检查原片或显影支持。"

        private fun localStamp(c:Context,p:EditorCapture137,store:EditorProxyStore):String? {
            val file=File(p.source.path?:return null)
            val dir=file.parentFile?:return null
            val root=File(c.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)
            if(dir.parentFile!=root || dir.canonicalFile!=File(c.noBackupFilesDir.canonicalFile,
                    root.name+File.separator+dir.name))return null
            val stamp=StringBuilder()
            for(f in arrayOf(file,File(dir,"source-v1"),File(dir,"queued"))){
                val s=Os.lstat(f.path)
                if(!OsConstants.S_ISREG(s.st_mode)||s.st_size<1L)return null
                stamp.append(listOf(s.st_dev,s.st_ino,s.st_size,s.st_mtim.tv_sec,s.st_mtim.tv_nsec,
                    s.st_ctim.tv_sec,s.st_ctim.tv_nsec))
            }
            val prefs=c.getSharedPreferences("capture-origin47",Context.MODE_PRIVATE)
            val row=prefs.getString(sourceUri(p.source.toString()),null)
            val published=p.publicOriginal
            if(published!=null){
                if(row==null||prefs.getString(sourceUri(published.toString()),null)!=row)return null
                stamp.append(row).append(store.revisionToken138(published)?:return null)
            }else if(row!=null)return null
            return stamp.toString()
        }

        /** Separate entry for a private capture. Never attach a new receipt SHA to an older preview. */
        fun previewCapture(context:Context,io:FinishIo,proof:EditorCapture137,recipe:FinishRecipe,
                           checkpoint:()->Unit):FinishIo.Decoded {
            require(recipe.color.rawDevelop==RawDevelopMode.LINEAR)
            if(!proof.current(context,checkpoint))throw EditorRawStage.SourceChanged()
            return previewVerified140(context,io,proof,recipe,checkpoint)
        }

        /** A fresh admission is already a full read of every linked source. Never cache it
         * across opens. The supplied-proof overload must still revalidate stale receipts. */
        fun previewCapture(context:Context,io:FinishIo,uri:Uri,recipe:FinishRecipe,
                           checkpoint:()->Unit):FinishIo.Decoded {
            val proof=EditorCapture137.resolve(context,uri,checkpoint) ?: throw EditorRawStage.SourceChanged()
            return previewVerified140(context,io,proof,recipe,checkpoint)
        }

        private fun previewVerified140(context:Context,io:FinishIo,proof:EditorCapture137,recipe:FinishRecipe,
                                       checkpoint:()->Unit):FinishIo.Decoded {
            val key=proof.source.toString()
            return EditorRawStage(key,proof.sha).use { stage->
                val file=stage.capture(key,context.cacheDir,checkpoint){
                    Files.newInputStream(File(requireNotNull(proof.source.path)).toPath(),NOFOLLOW_LINKS)
                }
                val result=io.stagedPreview140(stage,key,recipe,checkpoint)
                try {
                    checkpoint()
                    // Verify delivery even when LibRaw could only return an embedded JPEG.
                    // A bitmap-only fallback would otherwise receive the saved RAW adjustments.
                    if(result.sourceUri!=Uri.fromFile(file) || result.editorOffline || result.rawDeveloped ||
                        !result.photo.filename.endsWith(".nef",true) ||
                        !proof.current(context,checkpoint))throw EditorRawStage.SourceChanged()
                    checkpoint()
                    if(result.rawPreview==null && result.editorRawInfo==null)
                        error(EMBEDDED140)
                    if(result.rawPreview==null || result.editorRawInfo==null)throw EditorRawStage.SourceChanged()
                    result.copy(sourceUri=proof.source,editorSourceSha=proof.sha)
                }catch(t:Throwable){result.bitmap.recycle();throw t}
            }
        }

        fun open(context:Context,input:FinishIo.Decoded,checkpoint:()->Unit):EditorRawReader138 {
            require(!input.editorOffline && !input.rawDeveloped &&
                input.rawPreview!=null && input.editorRawInfo!=null &&
                input.photo.filename.endsWith(".nef",true))
            val source=requireNotNull(input.sourceUri)
            val expected=requireNotNull(input.editorSourceSha)
            val store=EditorProxyStore(context)
            val proof=when(source.scheme){
                "content" -> null
                "file" -> requireNotNull(EditorCapture137.resolve(context,source,checkpoint)).also{require(it.sha==expected)}
                else -> error("此原片来源不可验证")
            }
            return bind(context,source,expected,input.sourceWidth,input.sourceHeight,input.editorRawInfo.libRawFlip,checkpoint,
                version={if(proof!=null)localStamp(context,proof,store)else store.revisionToken138(source)},
                verify={check->
                    if(proof!=null){
                        if(!proof.current(context,check))throw EditorRawStage.SourceChanged()
                    }else store.requireCurrent(source,expected,check)
                },
                stream={if(proof!=null)Files.newInputStream(File(requireNotNull(source.path)).toPath(),NOFOLLOW_LINKS)
                    else requireNotNull(context.contentResolver.openInputStream(source))},
                extract={inputFd->NikonRaw.openVerified138(context,inputFd.fd,checkpoint,input.rawPreview.camera)})
        }

        /** Internal seam for a controlled decoder, not an alternate URI authorization path. */
        internal fun bind(context:Context,source:Uri,sha:String,w:Int,h:Int,flip:Int,checkpoint:()->Unit,
                          version:()->String?,verify:(()->Unit)->Unit,stream:()->InputStream,
                          extract:(FileInputStream)->NikonRaw.EditorOriginal):EditorRawReader138 {
            require(Regex("[0-9a-f]{64}").matches(sha)&&w>0&&h>0)
            checkpoint()
            val start=requireNotNull(version()){"原片版本不可核验，请重新打开"}
            var owned:NikonRaw.EditorOriginal?=null
            try{
                val key=source.toString()
                EditorRawStage(key,sha).use { stage->
                    val staged=stage.capture(key,context.cacheDir,checkpoint,stream)
                    if(!Files.isRegularFile(staged.toPath(),NOFOLLOW_LINKS))throw EditorRawStage.SourceChanged()
                    FileInputStream(staged).use { fd->
                        // Android removes the name while retaining the opened FD; no new path lookup is needed.
                        if(File.separatorChar=='/' && !staged.delete())throw EditorRawStage.SourceChanged()
                        if(shaOfStream47(fd,checkpoint)!=sha||version()!=start)throw EditorRawStage.SourceChanged()
                        fd.channel.position(0L)
                        checkpoint()
                        owned=extract(fd)
                    }
                }
                val raw=checkNotNull(owned)
                if(raw.width!=w||raw.height!=h||raw.nativeFlip138!=flip||flip !in setOf(0,3,5,6))throw EditorRawStage.SourceChanged()
                val session=EditorRawReader138(raw,version,start,verify,RawCube139(File(context.filesDir,"finish-assets")),source,sha)
                session.recheck(checkpoint)
                owned=null
                return session
            }finally{owned?.close()}
        }
    }
}
