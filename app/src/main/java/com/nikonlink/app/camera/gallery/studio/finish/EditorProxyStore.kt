package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

/** Scoped to the editor. Writer owns a separate frozen bitmap; export always reads the original. */
internal class EditorProxyStore(context:Context) {
    private val ctx=context.applicationContext
    private val resolver=ctx.contentResolver
    private val prefs=ctx.getSharedPreferences("p5-editor-proxy-v1",Context.MODE_PRIVATE)
    private val root=File(ctx.noBackupFilesDir,"studio-editor-proxy-v1")
    private val cache=File(root,"evictable")
    private val saved=File(root,"retained")
    enum class Pin { OFF, PENDING, AVAILABLE, ORIGINAL_CHANGED }
    val enabled get()=prefs.getBoolean("enabled",true)
    fun setEnabled(enabled:Boolean){prefs.edit().putBoolean("enabled",enabled).apply()}
    fun usage():Pair<Long,Long> = records(cache).sumOf(File::length) to records(saved).sumOf(File::length)
    fun clearOrdinary(){synchronized(disk){epoch.incrementAndGet();records(cache).forEach{it.delete()}}}
    private fun alias(uri:Uri)=hash(uri.normalizeScheme().toString())
    private fun isPinned(a:String)=prefs.getBoolean("pin:"+a,false)
    private fun pinnedSha(a:String)=prefs.getString("pin-sha:"+a,null)?.takeIf{hashPattern.matches(it)}
    internal fun retainedSha142(uri:Uri):String?=synchronized(disk){
        val a=alias(uri)
        if(!isPinned(a))return@synchronized null
        check(!blocked(a)){"保留原片已更换，请恢复原片并重新打开后分享。"}
        pinnedSha(a)
    }
    private fun blocked(a:String)=prefs.getBoolean("pin-unverified:"+a,false)
    private fun blockRetainedAlias(a:String){
        val edit=prefs.edit().putBoolean("pin-unverified:"+a,true)
        prefs.all.keys.filter{it.startsWith("offline:"+a+":")}.forEach{edit.remove(it)}
        edit.commit()
    }
    internal fun requirePinnedOriginal(uri:Uri,checkpoint:()->Unit){
        val a=alias(uri)
        if(!isPinned(a))return
        val original=pinnedSha(a)?:return
        requireCurrent(uri,original,checkpoint)
    }
    internal fun requireCurrent(uri:Uri,expected:String,checkpoint:()->Unit){
        val current=identity(uri,alias(uri),checkpoint)
            ?:throw IllegalStateException("原片暂不可读取。编辑已保留，恢复原片后重试。")
        require(current.digest==expected){"此位置的原片已替换。请恢复核验过的原件；不会将旧编辑应用到替换照片。"}
    }
    private fun kept(a:String,key:String)=File(saved,a+"-"+key+".p5")
    private fun evictable(key:String)=File(cache,key+".p5")
    private fun stateKey(a:String,route:String)="offline:"+a+":"+route
    private fun records(d:File)=d.listFiles()?.filter{it.isFile&&leafPattern.matches(it.name)}?:emptyList()
    fun pinStatus(uri:Uri):Pin{
        val a=alias(uri);if(!isPinned(a))return Pin.OFF
        if(blocked(a))return Pin.ORIGINAL_CHANGED
        return if(records(saved).any{it.name.startsWith(a+"-")})Pin.AVAILABLE else Pin.PENDING
    }
    // Call on a worker. When the exact current snapshot is already cached, pin immediately.
    fun setPinned(uri:Uri,value:Boolean){
        val a=alias(uri)
        // Ordinary records are shared by digest and can carry another URI's display name.
        // Resolve the current alias only on the pin worker, outside the disk monitor.
        val label=if(value)FinishFiles(ctx,File(ctx.filesDir,"finish-assets")).name(uri) else ""
        synchronized(disk){
            prefs.edit().putBoolean("pin:"+a,value).apply()
            if(!value){
                records(saved).filter{it.name.startsWith(a+"-")}.forEach{it.delete()}
                val edit=prefs.edit().remove("pin-sha:"+a).remove("pin-unverified:"+a).remove("pin-label141:"+a)
                prefs.all.keys.filter{it.startsWith("offline:"+a+":")}.forEach{edit.remove(it)}
                edit.apply()
                return
            }
            val last=prefs.getString("last:"+a,null)?.split(":")?:return
            if(last.size !in 3..4||last.any{!hashPattern.matches(it)})return
            val (storedRoute,storedKey,digest)=last
            val route=last.getOrNull(3)?:storedRoute
            val grid=last.size==4
            if(storedKey!=hash(digest+"|"+storedRoute)||
                (grid && storedRoute!=hash(route+"|"+EditorGrid18.ID)))return
            val key=if(grid)hash(digest+"|"+route) else storedKey
            val prior=pinnedSha(a)
            if(prior!=null&&prior!=digest)return
            val current=identity(uri,a){}?:return
            if(current.digest!=digest)return
            val source=evictable(storedKey)
            if(!source.isFile||!space()||usage().second+source.length()>pinnedBudget)return
            saved.mkdirs()
            val dest=kept(a,key)
            if(!dest.exists()){
                val temp=File(saved,dest.name+"."+UUID.randomUUID()+".tmp")
                try{
                    if(grid){
                        // Pins are always legacy, even across a downgrade or removal of the experiment.
                        try{
                            val record=EditorProxyCodec.read(source,storedKey,uri){}
                            try{
                                val canonical=EditorGrid18().restore(record,withDisplay=false)
                                try{FileOutputStream(temp).use{EditorProxyCodec.write(it,key,canonical)}}
                                finally{canonical.bitmap.recycle()}
                            }finally{record.bitmap.recycle()}
                            if(identity(uri,a){}?.digest!=digest || usage().second+temp.length()>pinnedBudget)return
                        }catch(_:Exception){return}catch(_:OutOfMemoryError){return}
                    }else FileOutputStream(temp).use{out->source.inputStream().use{it.copyTo(out)};out.fd.sync()}
                    Os.rename(temp.path,dest.path)
                }finally{temp.delete()}
            }
            prefs.edit().putString(stateKey(a,route),key).putString("pin-sha:"+a,digest)
                .putString("pin-label141:"+a,digest+"|"+label).remove("pin-unverified:"+a).commit()
        }
    }

    private data class Revision(val accessible:Boolean,val fingerprint:String?,
                                val file153:String?=null,val bytes153:Long=0L)
    private fun physical153(s:android.system.StructStat):String? =
        if(!OsConstants.S_ISREG(s.st_mode) || s.st_ino==0L) null else
            listOf(s.st_dev,s.st_ino,s.st_size,s.st_mtim.tv_sec,s.st_mtim.tv_nsec,
                s.st_ctim.tv_sec,s.st_ctim.tv_nsec).joinToString("|")
    private data class Identity(val digest:String,val revision:Revision,val bytes:Long)
    private fun revision(uri:Uri):Revision {
        // A metadata row alone is insufficient proof that storage is offline or has returned.
        val stat=try{resolver.openFileDescriptor(uri,"r")?.use{fd->
            runCatching{Os.fstat(fd.fileDescriptor)}.getOrNull() ?: return Revision(true,null)
        }}catch(c:CancellationException){throw c}catch(e:Exception){null}
        if(stat==null)return Revision(false,null)
        if(Build.VERSION.SDK_INT<30||uri.authority!="media"||!OsConstants.S_ISREG(stat.st_mode))
            return Revision(true,null)
        val row=runCatching{
            val volume=MediaStore.getVolumeName(uri)
            val version=MediaStore.getVersion(ctx,volume)
            resolver.query(uri,arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.GENERATION_MODIFIED,
                MediaStore.MediaColumns.SIZE),null,null,null)?.use{
                if(!it.moveToFirst()||it.isNull(1)||it.isNull(2)||
                    it.getLong(1)<=0||it.getLong(2)!=stat.st_size||version.isBlank())null
                else hash(listOf(volume,version,it.getLong(0),it.getLong(1),stat.st_dev,stat.st_ino,
                    stat.st_size,stat.st_mtim.tv_sec,stat.st_mtim.tv_nsec,stat.st_ctim.tv_sec,
                    stat.st_ctim.tv_nsec).joinToString("|"))
            }
        }.getOrNull()
        return if(row==null)Revision(true,null)
            else Revision(true,row,physical153(stat),stat.st_size)
    }
    /** A read permit is required on every probe. Null cannot attest a retained full-resolution session. */
    internal fun revisionToken138(uri:Uri):String? = revision(uri).fingerprint

    // First known NEF on versioned MediaStore only. A weak provider, a pin, or any
    // existing alias retains the independent digest and the existing cache path.
    // Bind both sides of this read to its own FD too: querying the URI before and
    // after is insufficient when a different file was served for just this open.
    private fun first153(uri:Uri,a:String,check:()->Unit,stage:EditorRawStage,before:Revision):Identity? {
        val generation=before.fingerprint?:return null
        val fdKey=before.file153?:return null
        if(before.bytes153 !in 1L..(256L shl 20) || isPinned(a) || pinnedSha(a)!=null ||
            prefs.contains("last:"+a) || prefs.contains("digest:"+a) ||
            ctx.cacheDir.usableSpace-(560L shl 20)<before.bytes153)return null
        check()
        val source=uri.toString()
        val digest=requireNotNull(resolver.openInputStream(uri)){"无法读取 NEF 原件"}.use{stream->
            if(stream !is java.io.FileInputStream)return null
            fun verifyFd(){
                if(physical153(Os.fstat(stream.fd))!=fdKey)throw EditorRawStage.SourceChanged()
            }
            verifyFd()
            val snapshot=stage.captureVerified151(source,ctx.cacheDir,check){
                // Outer use owns the descriptor through the second fstat.
                EditorOpenTelemetry.stream(object:java.io.FilterInputStream(stream){
                    override fun close()=Unit
                },EditorOpenTelemetry.Phase.RAW_STAGING)
            }
            verifyFd()
            if(snapshot.length()!=before.bytes153)throw EditorRawStage.SourceChanged()
            stage.digest151(source)
        }
        check()
        if(revision(uri)!=before)throw EditorRawStage.SourceChanged()
        prefs.edit().putString("version:"+a,generation).putString("digest:"+a,digest).apply()
        return Identity(digest,before,0L)
    }

    private fun identity(uri:Uri,a:String,check:()->Unit):Identity?=identity(uri,a,check,null)

    private fun identity(uri:Uri,a:String,check:()->Unit,first:EditorRawStage?):Identity?{
        val before=revision(uri)
        if(!before.accessible)return null
        if(before.fingerprint!=null&&prefs.getString("version:"+a,null)==before.fingerprint){
            val old=prefs.getString("digest:"+a,null)
            if(old!=null&&hashPattern.matches(old)&&revision(uri)==before)return Identity(old,before,0)
        }
        if(first!=null)first153(uri,a,check,first,before)?.let{return it}
        val md=MessageDigest.getInstance("SHA-256")
        var bytes=0L
        try{
            resolver.openInputStream(uri)?.let{EditorOpenTelemetry.stream(it,EditorOpenTelemetry.Phase.IDENTITY)}?.use{input->
                val buffer=ByteArray(128*1024)
                while(true){check();val n=input.read(buffer);if(n<0)break
                    if(n>0){md.update(buffer,0,n);bytes+=n}}
            }?:return null
        }catch(c:CancellationException){throw c}catch(c:InterruptedException){throw c}
        catch(e:IOException){return null}catch(e:SecurityException){return null}
        if(bytes<=0||revision(uri)!=before)return null
        val digest=hex(md.digest())
        if(before.fingerprint!=null)prefs.edit().putString("version:"+a,before.fingerprint).putString("digest:"+a,digest).apply()
        return Identity(digest,before,bytes)
    }
    private fun route(recipe:FinishRecipe)=hash(listOf(EditorProxyCodec.format,
        Build.VERSION.SDK_INT,decoderVersion,recipe.photoCrop,recipe.layout,
        recipe.marks.exifPlate,recipe.export.sizeMode,recipe.color.rawDevelop).joinToString("|"))

    fun open(uri:Uri,name:String,recipe:FinishRecipe,checkpoint:()->Unit,grid:EditorGrid18?=null,decode:(Boolean)->FinishIo.Decoded):FinishIo.Decoded =
        openIdentified(uri,name,recipe,checkpoint,grid) { rawProxy, _ -> decode(rawProxy) }

    fun openIdentified(uri:Uri,name:String,recipe:FinishRecipe,checkpoint:()->Unit,grid:EditorGrid18?,decode:(Boolean,String?)->FinishIo.Decoded):FinishIo.Decoded =
        openInternal153(uri,name,recipe,checkpoint,grid,null,decode)

    /** A synchronous owner, never shared with other opens or the proxy writer. */
    fun openEditor153(uri:Uri,name:String,recipe:FinishRecipe,checkpoint:()->Unit,grid:EditorGrid18?,
                      decode:(Boolean,EditorRawStage)->FinishIo.Decoded):FinishIo.Decoded {
        val source=uri.toString()
        val eligible=uri.scheme=="content" && grid==null && name.endsWith(".nef",true)
        val first=if(eligible)EditorRawStage(source,null)else null
        return first.use{
            openInternal153(uri,name,recipe,checkpoint,grid,first){raw,expected->
                if(first!=null && first.current(source)!=null){
                    if(first.digest151(source)!=expected)throw EditorRawStage.SourceChanged()
                    decode(raw,first)
                }else EditorRawStage(source,expected).use{lease->decode(raw,lease)}
            }
        }
    }

    private fun openInternal153(uri:Uri,name:String,recipe:FinishRecipe,checkpoint:()->Unit,grid:EditorGrid18?,
                                first:EditorRawStage?,decode:(Boolean,String?)->FinishIo.Decoded):FinishIo.Decoded{
        if(uri.scheme!="content")return decode(false,null).also{EditorOpenTelemetry.route("non-content",it)}
        val a=alias(uri)
        if(!enabled&&!isPinned(a))return decode(false,null).also{EditorOpenTelemetry.route("disabled",it)}
        val started=System.nanoTime();val canonical=route(recipe);val seenEpoch=epoch.get()
        val experiment=grid?.takeIf{!isPinned(a) && EditorGrid18.enabled(ctx) && EditorGrid18.eligible(recipe)}
        val route=if(experiment==null)canonical else hash(canonical+"|"+EditorGrid18.ID)
        val suffix=if(experiment==null)"" else ":"+canonical
        val seq=requests.incrementAndGet()
        val id=identity(uri,a,checkpoint,first)
        if(experiment!=null && id==null)throw EditorGrid18.Reject()
        val held=synchronized(disk){
            val previous=seen[a]
            if(previous==null||previous.seq<seq){
                if(previous==null&&seen.size>=1024)seen.remove(seen.keys.first())
                seen[a]=Observation(seq,id?.digest)
                val savedDigest=pinnedSha(a)
                if(savedDigest!=null&&id!=null&&savedDigest!=id.digest){
                    blockRetainedAlias(a)
                    throw IllegalStateException("此位置的原片已替换。离线编辑仍保留；恢复原片后再打开。")
                }
            }
            pinnedSha(a)
        }
        // A changed or unreadable live descriptor is a miss; only explicitly retained artifacts may
        // be served offline, never as evidence of original identity to the export path.
        val disconnected=id==null&&!revision(uri).accessible
        val key=if(id!=null)hash(id.digest+"|"+route)else if(disconnected&&isPinned(a)&&!blocked(a))
            prefs.getString(stateKey(a,route),null) else null
        if(key!=null&&hashPattern.matches(key)){
            val retained=kept(a,key)
            val choices=if(disconnected)listOf(retained)else listOf(retained,evictable(key))
            for(file in choices){
                val cached=try{
                    if(!file.isFile)continue
                    val record=EditorProxyCodec.read(file,key,uri,checkpoint)
                    if(experiment==null)record
                    else try{experiment.restore(record).also{experiment.fromCache=true}}finally{record.bitmap.recycle()}
                }
                    catch(c:CancellationException){throw c}catch(c:InterruptedException){throw c}
                    catch(e:Exception){
                    if(file==retained){
                        // A failed descriptor may refer to a retired inode. Never unlink a pin
                        // by name. A verified live source can rebuild through save() below.
                        Log.w(tag,"retained read skipped ("+e.javaClass.simpleName+")")
                        if(experiment!=null)throw EditorGrid18.Reject()
                        if(disconnected||isPinned(a))break
                        continue
                    }
                    if(experiment!=null){
                        synchronized(disk){if(seen[a]?.seq==seq)file.delete()}
                        throw EditorGrid18.Reject()
                    }
                    file.delete();Log.w(tag,"corrupt miss ("+e.javaClass.simpleName+")");null
                }
                if(cached!=null){
                    // A failed RAW decode may have left a legacy JPEG under the same digest.
                    // Retry from source instead of relabelling it for a differently named URI.
                    if(cached.rawPreview==null &&
                        ((!disconnected && name.endsWith(".nef",true))||cached.photo.filename.endsWith(".nef",true)||
                            cached.sourceDescription.startsWith("内嵌 JPEG（非 RAW）"))){
                        cached.bitmap.recycle()
                        if(file==retained && (disconnected||isPinned(a)))break
                        continue
                    }
                    try{
                        checkpoint()
                        if(experiment!=null && (isPinned(a) || identity(uri,a,checkpoint)?.digest!=id?.digest))
                            throw EditorGrid18.Reject()
                    }catch(t:Throwable){cached.bitmap.recycle();throw t}
                    if(file!=retained)file.setLastModified(System.currentTimeMillis())
                    // When offline the caller's last path component is only a hint.
                    // Never infer a different image kind from it. Keep legacy pins readable.
                    val offered=if(!disconnected)name else held?.let { digest ->
                        prefs.getString("pin-label141:"+a,null)?.takeIf{it.startsWith(digest+"|")}
                            ?.substringAfter('|')?.takeIf { it.isNotBlank() &&
                                (cached.rawPreview!=null || !it.endsWith(".nef",true)) }
                    } ?:cached.photo.filename
                    val label=when{
                        // A numeric document ID must not turn verified linear pixels into a JPEG.
                        // Do not expose another URI's filename just because the bytes match.
                        cached.rawPreview!=null && !offered.endsWith(".nef",true) ->
                            offered.ifBlank{"NLink-photo"}.substringBeforeLast('.')+".NEF"
                        else -> offered
                    }
                    val actual=cached.copy(photo=cached.photo.copy(filename=label),
                        editorSourceSha=id?.digest?:held,editorOffline=disconnected)
                    if(disconnected){
                        EditorOpenTelemetry.route("offline-hit",actual)
                        Log.i(tag,"offline-hit originalBytes=0 sourceDecodes=0")
                        return actual.copy(warning="原片暂不可读。可保存编辑，原尺寸导出等待原片恢复。")
                    }
                    synchronized(disk){
                        if(seen[a]?.seq==seq){
                            val digest=requireNotNull(id).digest
                            val edit=prefs.edit().putString("last:"+a,route+":"+key+":"+digest+suffix)
                            if(isPinned(a)&&pinnedSha(a)==digest&&file==kept(a,key))
                                edit.putString(stateKey(a,route),key).putString("pin-label141:"+a,digest+"|"+label)
                                    .remove("pin-unverified:"+a)
                            edit.commit()
                        }
                    }
                    EditorOpenTelemetry.route("hit",actual)
                    log("hit",actual,id?.bytes?:0,0,started)
                    return actual
                }
            }
            if(disconnected){
                checkpoint()
                error("离线编辑代理暂时不可用，请重试或重新连接原片后打开照片。")
            }
        }
        checkpoint()
        // A transient identity probe failure must neither bypass a pin nor erase
        // the digest of the exact NEF snapshot that was successfully decoded.
        val loaded=decode(experiment!=null,id?.digest?:held)
        if(first?.current(uri.toString())!=null)try{
            checkpoint()
            if(id==null || loaded.rawPreview==null || loaded.editorSourceSha!=id.digest ||
                revision(uri)!=id.revision || pinnedSha(a)?.let{it!=id.digest}==true)
                throw EditorRawStage.SourceChanged()
        }catch(failure:Throwable){
            loaded.bitmap.recycle()
            throw failure
        }
        val record=if(id==null)loaded else loaded.copy(editorSourceSha=id.digest)
        try{
        if(experiment!=null && (isPinned(a) || identity(uri,a,checkpoint)?.digest!=id?.digest))
            throw EditorGrid18.Reject()
        val decoded=if(experiment==null)record else try{experiment.restore(record)}
            catch(_:Exception){throw EditorGrid18.Reject()}
        EditorOpenTelemetry.route("miss",decoded)
        log("miss",decoded,id?.bytes?:0,1,started)
        if(id!=null&&key!=null&&eligible(name,record)&&space()&&writer.queue.remainingCapacity()>0){
            // The optional writer's private copy must not discard an already decoded preview.
            val copy=try{record.bitmap.copy(Bitmap.Config.ARGB_8888,false)}
                catch(_:OutOfMemoryError){null}
            if(copy!=null){
                try{writer.execute{
                    try{
                        // Cheap rejection before any expensive background digest or deflate.
                        val current=revision(uri)
                        if(!space()||!current.accessible||ExportPressure.queuedMonitorPressure()!=QueuedMonitorPressure.PASSIVE)return@execute
                        val still=if(id.revision.fingerprint!=null)current==id.revision
                            else identity(uri,a){}?.digest==id.digest
                        if(!still)return@execute
                        val retain=isPinned(a);val location=if(retain)kept(a,key)else evictable(key)
                        val previous=pinnedSha(a)
                        if(previous!=null&&previous!=id.digest)return@execute
                        // If a pending pin became active while the writer was compressing
                        // the test grid, only ever publish the old upright raster as a pin.
                        val frozen=record.copy(bitmap=copy)
                        var published=(!retain || experiment==null) &&
                            save(location,key,frozen,a,retain,seenEpoch,uri,route,seq,id,suffix)
                        if(!published && experiment!=null && isPinned(a) &&
                            (pinnedSha(a)?.let{it==id.digest}?:true) &&
                            synchronized(disk){seen[a]?.seq==seq}){
                            val pinKey=hash(id.digest+"|"+canonical)
                            val upright=try{EditorGrid18().restore(frozen,withDisplay=false)}
                                catch(_:OutOfMemoryError){return@execute}
                            try{
                                published=save(kept(a,pinKey),pinKey,upright,a,true,seenEpoch,uri,canonical,seq,id,"")
                            }finally{upright.bitmap.recycle()}
                        }
                        if(com.nikonlink.app.BuildConfig.DEBUG&&ctx.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                            EditorProxyLab.aliasResult?.invoke(uri,published)

                    }catch(_:OutOfMemoryError){Log.w(tag,"write skipped (low memory)")}
                    catch(e:Exception){Log.w(tag,"write skipped ("+e.javaClass.simpleName+")")}
                    finally{copy.recycle()}
                }}catch(_:RejectedExecutionException){copy.recycle()}
            }
        }
        return decoded
        }finally{if(experiment!=null)record.bitmap.recycle()}
    }
    private fun save(location:File,key:String,decoded:FinishIo.Decoded,a:String,retain:Boolean,seenEpoch:Long,
                    uri:Uri,route:String,seq:Long,source:Identity,suffix:String):Boolean{
        val directory=location.parentFile?:return false
        directory.mkdirs()
        val tmp=File(directory,location.name+"."+UUID.randomUUID()+".tmp")
        try{
            FileOutputStream(tmp).use{EditorProxyCodec.write(it,key,decoded)}
            if(com.nikonlink.app.BuildConfig.DEBUG&&ctx.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                EditorProxyLab.beforeAliasPublish?.invoke(uri)
            synchronized(disk){
                val match=seen[a]
                if(match?.seq!=seq||match.digest!=source.digest){
                    Log.i(tag,"reject stale alias generation")
                    return false
                }
                val verified=identity(uri,a){}
                if(verified?.digest!=source.digest||(source.revision.fingerprint!=null&&verified.revision!=source.revision)){
                    if(isPinned(a)&&pinnedSha(a)!=null&&verified!=null&&verified.digest!=pinnedSha(a))blockRetainedAlias(a)
                    Log.i(tag,"reject changed original at commit")
                    return false
                }
                if(retain && pinnedSha(a)?.let{it!=source.digest}==true)return false
                if(!space()||retain!=isPinned(a)||(!retain&&epoch.get()!=seenEpoch)||
                    (retain&&records(saved).sumOf{if(it==location)0L else it.length()}+tmp.length()>pinnedBudget))return false
                Os.rename(tmp.path,location.path)
                val edit=prefs.edit().putString("last:"+a,route+":"+key+":"+source.digest+suffix)
                if(retain)edit.putString(stateKey(a,route),key).putString("pin-sha:"+a,source.digest)
                    .putString("pin-label141:"+a,source.digest+"|"+decoded.photo.filename)
                    .remove("pin-unverified:"+a)
                edit.commit()
                if(!retain){
                    val files=records(cache).sortedBy(File::lastModified)
                    var size=files.sumOf(File::length)
                    for(f in files){if(size<=ordinaryBudget)break;val n=f.length();if(f.delete())size-=n}
                }
            }
            Log.i(tag,"wrote bytes="+location.length()+" retained="+retain)
            return true
        }finally{tmp.delete()}
    }
    private fun eligible(name:String,d:FinishIo.Decoded):Boolean{
        val raw=d.rawPreview
        return (raw!=null || (!name.endsWith(".nef",true)&& !d.photo.filename.endsWith(".nef",true)))&&
            (Build.VERSION.SDK_INT<34||!d.bitmap.hasGainmap())&&d.bitmap.colorSpace?.isSrgb==true&&
            maxOf(d.bitmap.width,d.bitmap.height,d.limit)<=EditorProxyCodec.maxEdge&&
            (raw==null||maxOf(raw.width,raw.height)<=EditorProxyCodec.maxEdge)
    }
    private fun space()=try{StatFs(ctx.noBackupFilesDir.path).availableBytes>=minimumFree}
        catch(e:Exception){false}
    private fun log(kind:String,d:FinishIo.Decoded,identityBytes:Long,decodes:Int,start:Long){
        Log.i(tag,"$kind raw="+(d.rawPreview!=null)+" identityBytes="+identityBytes+
            " sourceDecodes="+decodes+" raster="+d.bitmap.width+"x"+d.bitmap.height+
            " workMs="+(System.nanoTime()-start)/1_000_000)
    }
    companion object {
        private const val tag="NLinkEditorProxy"
        private const val ordinaryBudget=256L*1024*1024
        private const val pinnedBudget=768L*1024*1024
        private const val minimumFree=384L*1024*1024
        private data class Observation(val seq:Long,val digest:String?)
        private val seen=LinkedHashMap<String,Observation>()
        private val requests=AtomicLong()
        private val disk=Any()
        private val epoch=AtomicLong()
        private val hashPattern=Regex("[0-9a-f]{64}")
        private val leafPattern=Regex("(?:[0-9a-f]{64}-)?[0-9a-f]{64}\\.p5")
        private val digits="0123456789abcdef"
        private val decoderVersion by lazy { if(RawNative.available)RawNative.version()else "bitmap" }
        private val writer=ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,ArrayBlockingQueue(1),{r->
            Thread(r,"nlink-editor-proxy").apply{isDaemon=true;priority=Thread.MIN_PRIORITY}
        }).apply{allowCoreThreadTimeOut(true)}
        private fun hex(bytes:ByteArray)=buildString(bytes.size*2){
            for(x in bytes){val v=x.toInt() and 255;append(digits[v shr 4]);append(digits[v and 15])}
        }
        private fun hash(value:String)=hex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
    }
}

/** Only read by the isolated debug writer; normal app always leaves this null. */
internal object EditorProxyLab {
    @Volatile var beforeAliasPublish:((Uri)->Unit)?=null
    @Volatile var aliasResult:((Uri,Boolean)->Unit)?=null
}
