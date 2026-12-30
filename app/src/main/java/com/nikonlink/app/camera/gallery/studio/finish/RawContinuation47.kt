package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.RawPairReady47
import com.nikonlink.app.camera.gallery.RawPairStore47
import com.nikonlink.app.camera.gallery.shaOfStream47
import com.nikonlink.app.shared.data.StudioJob
import kotlinx.coroutines.*
import java.util.concurrent.Callable
import org.json.JSONObject

/** The publication URI may differ from the private capture URI used by StudioJob.
 * Only a real camera original published by this app establishes this link. Never join by filename. */
internal class RawLinks47(private val store: FinishStore) {
    private val context get()=store.context
    private val dao get()=store.studio
    private val prefs get()=context.getSharedPreferences("capture-origin47", Context.MODE_PRIVATE)
    private val hex = Regex("[0-9a-f]{64}")

    fun bind(owned:Uri, published:Uri, sha:String) {
        val data=JSONObject().put("owned",owned.toString()).put("original",published.toString()).put("sha",sha).toString()
        check(prefs.edit().putString(sourceUri(owned.toString()),data)
            .putString(sourceUri(published.toString()),data).commit()){"联机原件关联未保存，请重试接收"}
    }
    private fun link(key:String):JSONObject? = prefs.getString(key,null)?.let { JSONObject(it) }
    // Both names are written by bind() in one commit. A stale reverse pointer
    // must not nominate a second shot, even if the JPEG bytes are identical.
    private fun current222(key:String, record:String?):Boolean {
        if(prefs.getString(key,null)!=record)return false
        if(record==null)return true
        val data=JSONObject(record)
        val privateKey=sourceUri(data.getString("owned"))
        val publicKey=sourceUri(data.getString("original"))
        return (key==privateKey||key==publicKey) && privateKey!=publicKey &&
            prefs.getString(privateKey,null)==record && prefs.getString(publicKey,null)==record
    }
    fun sources(uri:Uri):Set<String> {
        val key=sourceUri(uri.toString())
        val data=link(key)?:return setOf(key)
        return setOf(key,sourceUri(data.getString("owned")),sourceUri(data.getString("original")))
    }
    // A rejected historical recipe has a durable waiting ticket but no editable
    // revision yet. It is not permission to create an edit or revive a stale row.
    private fun parked228(photo:StudioPhoto,owned:Uri,expected:String):String? {
        val key=sourceUri(owned.toString())
        val head=dao.viewHead92(key)?:return null
        if(!head.automatic || head.state!="blocked_base" || head.source!=key)return null
        val receipt=Unreadable200.receipt(head.ticket)?:return null
        if(photo.uri.authority!="media" || photo.uri.query!=null || photo.uri.fragment!=null ||
            sourceUri(photo.uri.toString())!=photo.source)return null
        val root=java.io.File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)
        if(java.nio.file.Files.isSymbolicLink(root.toPath()))return null
        val journal=CaptureSourceJournal11(root)
        val e=journal.pending200(receipt)
        if(!e.publicOriginal || e.sha!=expected || Uri.fromFile(e.source)!=owned || !journal.usable(e))return null
        // Same receipt-specific publication as FinishIo.publishCapturedOriginal.
        // A reused MediaStore ID can contain identical bytes from another shot.
        val id=photo.uri.lastPathSegment?.toLongOrNull()?.takeIf{it>0}?:return null
        val download=e.destination==com.nikonlink.app.shared.common.AppSettings.SAVE_PATH_DOWNLOAD
        val folder=(if(download)android.os.Environment.DIRECTORY_DOWNLOADS else android.os.Environment.DIRECTORY_DCIM)+"/N-Link/"
        val name=e.name.substringBeforeLast('.').take(92)+"_original_"+receipt.take(20)+"."+(if(e.raw)"NEF" else "JPG")
        val columns=arrayOf("_id","owner_package_name","relative_path","_display_name","is_pending")
        context.contentResolver.query(photo.uri,columns,null,null,null)?.use {
            if(it.count!=1 || !it.moveToFirst() || it.getLong(0)!=id || it.getString(1)!=context.packageName ||
                it.getString(2)!=folder || it.getString(3)!=name || it.isNull(4) || it.getInt(4)!=0)return null
        }?:return null
        return Unreadable200.checkRow(dao,e).ticket.takeIf{it==head.ticket && !journal.admitted49(e)}
    }
    /** Avoid creating a second edit identity when the public original is opened.
     * Re-read both originals before routing to the owned edit. A replaced MediaStore
     * row, a stale journal, or a prior public edit must stay on its own route. */
    suspend fun original(photo:StudioPhoto):StudioPhoto {
        val record=prefs.getString(photo.source,null)?:return photo
        if(!current222(photo.source,record))return photo
        val data=JSONObject(record)
        if(sourceUri(data.getString("original"))!=photo.source)return photo
        val owned=Uri.parse(data.getString("owned"))
        val key=sourceUri(owned.toString())
        val expected=data.getString("sha")
        if(!hex.matches(expected)||owned.scheme!="file"||photo.uri.scheme!="content")return photo
        if(dao.get(photo.source)?.revision?.let{it!=0L}==true)return photo
        return try {
            val waiting=if((dao.get(key)?.revision?:0L)>0L)null
                else parked228(photo,owned,expected)?:return photo
            val checkpoint=currentCoroutineContext().job
            val (publicSha,ownedSha)=withContext(Dispatchers.IO) {
                fun digest(uri:Uri)=requireNotNull(context.contentResolver.openInputStream(uri))
                    .use{shaOfStream47(it){checkpoint.ensureActive()}}
                digest(photo.uri) to digest(owned)
            }
            checkpoint.ensureActive()
            val ok=if(waiting==null)
                RawRecipe47.aliasAllowed(dao.get(photo.source),dao.get(key),expected,publicSha,ownedSha)
            else publicSha==expected && ownedSha==expected &&
                (dao.get(photo.source)?.revision?:0L)==0L && (dao.get(key)?.revision?:0L)==0L &&
                parked228(photo,owned,expected)==waiting
            checkpoint.ensureActive()
            if(ok && current222(photo.source,record))
                StudioPhoto(owned,photo.name.ifBlank{owned.lastPathSegment.orEmpty()})
            else photo
        } catch(e:CancellationException){throw e}
        catch(_:Exception){photo}
    }
    suspend fun jpeg(uri:Uri):Uri? {
        val source=sourceUri(uri.toString())
        val result=dao.result(source)
        if(result!=null && (result.name.endsWith(".nef",true) || !store.publishedOrigin83(uri,result)))return null
        val key=result?.source?:source
        val record=prefs.getString(key,null)
        check(current222(key,record)){"原 JPEG 关联已变化，请重新选择照片"}
        val original=record?.let { JSONObject(it).getString("original") }
        return when {
            original!=null->Uri.parse(original)
            result!=null->Uri.parse(key)
            else->uri
        }
    }

    // Resolve once at render admission so recovery after publication sees the same local masks.
    // Preserve the frozen ticket for retries, PREVIOUS and further captures.
    fun retainApplied(job:StudioJob,snapshot:FinishRecipe,actual:FinishRecipe) {
        if(!job.automatic||snapshot.automaticMasks.isEmpty()||!job.name.endsWith(".jpg",true)&&
            !job.name.endsWith(".jpeg",true))return
        store.database.runInTransaction(Runnable {
            val current=dao.get(job.source)?.takeIf{it.revision==1L}?:return@Runnable
            val edit=RawRecipe47.applied(current.value(),snapshot,actual)?:return@Runnable
            val json=encoded(edit)
            dao.put(current.copy(recipe=json))
        })
    }
    private fun encoded(recipe:FinishRecipe):String {
        val json=FinishJson.toJson(recipe).toString()
        require(json.toByteArray().size<=1536*1024){"局部配方超过本机安全存储大小"}
        return json
    }

    private fun jpegFrame(uri:Uri):RawRecipe47.Frame {
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        requireNotNull(context.contentResolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it,null,opts) }
        val orientation=requireNotNull(context.contentResolver.openInputStream(uri)).use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
        }
        val swap=orientation in 5..8
        return RawRecipe47.Frame(if(swap)opts.outHeight else opts.outWidth,if(swap)opts.outWidth else opts.outHeight,orientation)
    }

    suspend fun copy(pair:RawPairReady47,preferredSource:String?):RawContinuation47 = withContext(Dispatchers.IO) {
        val raw=StudioPhoto(pair.raw,pair.rawName)
        val key=sourceUri(pair.jpeg.toString())
        val existing=RawContinuation47(raw,RawContinuationStatus47.EXISTING,"已保留此 RAW 原有调整")
        fun pause(note:String)=RawContinuation47(raw,RawContinuationStatus47.DEFERRED,"RAW 已下载。"+note)
        try {
            require(pair.rawName.endsWith(".nef",true)&&key!=raw.source&&
                hex.matches(pair.jpegSha256)&&hex.matches(pair.rawSha256)&&pair.jpegSha256!=pair.rawSha256)
                {"原片关联无效，未覆盖调整"}
            val record=prefs.getString(key,null)
            val alias=record?.let { JSONObject(it) }
            require(alias==null||alias.getString("sha")==pair.jpegSha256){"原 JPEG 已变化，请核对来源"}
            val owned=alias?.getString("owned")?.let(::sourceUri)
            val published=alias?.getString("original")?.let(::sourceUri)?:key
            val preferred=preferredSource?.let(::sourceUri)
            require(current222(key,record) && (preferred==null || preferred==published || preferred==owned))
                {"原 JPEG 关联已变化，请重新选择照片"}
            fun chosen()=RawRecipe47.source(dao.get(published),owned?.let(dao::get),preferred)
            fun checkedRaw222()=dao.get(raw.source).also { EditorBatch154.requireCurrent(it,pair.rawSha256) }
            fun hasRaw()=checkedRaw222()?.let { it.revision!=0L||it.exported!=0L }==true
            val before=chosen()
            EditorBatch154.requireCurrent(before,pair.jpegSha256)
            val outer=currentCoroutineContext().job
            // The transfer callback supplies a newly verified pair, including both
            // content hashes. Pin the receipt before potentially long native/AI work.
            val records=RawPairStore47(context)
            val receipt=requireNotNull(records.source(pair.jpeg)){"原件关联已失效，请重新接续"}
            require(receipt.localSha==pair.jpegSha256){"原 JPEG 已变化，请重新接续"}
            val identity=records.editIdentity83(pair,receipt)
            val index=identity?.let { RawEditReturn83(context,raw.source,pair.rawSha256,it,before) }
            // When the public JPEG supplies the paired RAW but a different
            // private JPEG supplied the edit, validate that donor once too.
            // Verification of the normal, single-source route is unchanged.
            fun donor222():Boolean {
                outer.ensureActive()
                if(owned!=null && owned!=key && (before?.source==owned || preferred==owned)){
                    val uri=Uri.parse(owned)
                    if(records.localKey(uri)?.startsWith("journal:")!=true ||
                        records.sha(uri){outer.ensureActive()}!=pair.jpegSha256)return false
                }
                return current222(key,record)
            }
            fun sameFiles():Boolean {
                val checked=records.verify(pair.jpeg,receipt){outer.ensureActive()}
                return checked?.copy(reused=pair.reused)==pair && records.source(pair.jpeg)==receipt &&
                    records.editIdentity83(pair,receipt)==identity && donor222()
            }
            val already=hasRaw()
            if(already && index?.hasMarker!=true)return@withContext if(donor222() && hasRaw())existing
                else pause("原 JPEG 关联已变化，请重新接续")
            // A legacy receipt without a card identity cannot create a recovery
            // binding. If there is also no recipe, do not stream both files twice.
            if (before==null && index==null)
                return@withContext if(!donor222())pause("原 JPEG 关联已变化，请重新接续")
                else RawContinuation47(raw,RawContinuationStatus47.NO_RECIPE,"RAW 已下载，JPEG 未保存调整")
            val prior=if(already)null else index?.restore(dao)
            if(already || index?.expected==true || before==null){
                if(!sameFiles())return@withContext pause("原片或配对信息已变化，请重新接续")
                return@withContext withContext(store.editDispatcher){
                    val result=store.database.runInTransaction(Callable {
                        outer.ensureActive()
                        if(!current222(key,record))return@Callable pause("原 JPEG 关联已变化，请重新接续")
                        if(hasRaw())return@Callable existing
                        if(chosen()!=before)return@Callable pause("JPEG 调整已更新，请重新接续")
                        if(prior==null)return@Callable RawContinuation47(raw,RawContinuationStatus47.NO_RECIPE,
                            if(index?.expected==true)"旧调整已改变或移除，RAW 未恢复历史调整" else "RAW 已下载，JPEG 未保存调整")
                        val donor=index?.restoredSource205(dao,prior)?:return@Callable pause("原片调整已变更，请重新接续")
                        dao.put(prior)
                        store.manualBlocks202.inherit205(donor,prior.source,prior.value())
                        RawContinuation47(raw,RawContinuationStatus47.COPIED,"已找回同一 RAW 原片的调整")
                    })
                    if(result.status!=RawContinuationStatus47.DEFERRED &&
                        !(result.status==RawContinuationStatus47.NO_RECIPE && index?.expected==true))index?.attached()
                    result
                }
            }
            val recipe=before.value()
            val info=NikonRaw.probe(context,pair.raw){outer.ensureActive()}
            val orientation=when(info.flip){0->1;3->3;5->8;6->6;else->0}
            require(info.width>0&&info.height>0&&orientation!=0){"无法确认 RAW 尺寸及方向"}
            val frame=RawRecipe47.Frame(info.width,info.height,orientation)
            val geometric=!recipe.photoCrop.isIdentity || !recipe.photoLocal.optics.neutral ||
                recipe.photoLocal.masks.any{it.kind==LocalMaskKind.LINEAR||it.kind==LocalMaskKind.RADIAL}
            val aligned by lazy { RawRecipe47.compatible(jpegFrame(pair.jpeg),frame) }
            val plan=RawRecipe47.plan(recipe,!geometric||aligned)
            // Never promote later JPEG edits to the capture baseline. A non-portable original
            // preset must not prevent a portable current edit from continuing on the RAW.
            val capture = try {
                store.captureRecipes256.read(key,pair.jpegSha256)?.let { shot ->
                    CaptureMapping256.toRaw(shot) { aligned }
                }
            } catch (e:CancellationException) { throw e }
              catch (e:Exception) {
                store.onWarning("拍摄时配方无法安全映射到 RAW，保留 JPEG 上的拍摄记录。")
                null
            }
            var lease:MaskEpochGuard12.Lease?=null
            val rebuilt=if(plan.draft.automaticMasks.isEmpty()) emptyList() else
                AutoMaskResolver.resolve(context,store.io,raw,plan.draft,{},requireRaw47=true){lease=it}.photoLocal.masks
            val edit=plan.rebuild(rebuilt)
            val json=encoded(edit)
            val note=if(geometric)"，请复核构图与局部位置" else ""
            val message="已接续 JPEG 调整，RAW 将重新显影"+note
            // No image I/O in the database transaction, no extra read per tile.
            // Reject same-URI replacements even when type and byte count are unchanged.
            if(!sameFiles())
                return@withContext pause("原片或配对信息已变化，请重新接续")
            if (capture != null) {
                outer.ensureActive()
                store.captureRecipes256.rememberRaw(raw.source,pair.rawSha256,capture,key,pair.jpegSha256)
            }
            withContext(store.editDispatcher) {
                store.database.runInTransaction(Callable {
                    outer.ensureActive()
                    if(!current222(key,record))return@Callable pause("原 JPEG 关联已变化，请重新接续")
                    val current=RawRecipe47.first(raw.source,checkedRaw222(),json)?:return@Callable existing
                    if(chosen()!=before)return@Callable pause("JPEG 调整已更新，请重新接续")
                    AutoMaskResolver.checkLease12(lease)
                    dao.put(EditorBatch154.paired158(current,pair.rawSha256))
                    store.manualBlocks202.inherit205(before.source,current.source,edit)
                    RawContinuation47(raw,RawContinuationStatus47.COPIED,message)
                }).also { if(it.status==RawContinuationStatus47.COPIED)index?.attached() }
            }
        }catch(e:CancellationException){throw e}
        catch(e:IllegalArgumentException){pause(e.message?:"请检查配方后重试")}
        catch(e:Exception){pause("无法安全接续，请核对原片、模型与调整后重试")}
        catch(e:LinkageError){pause("本机缺少显影或模型运行库")}
    }
}
