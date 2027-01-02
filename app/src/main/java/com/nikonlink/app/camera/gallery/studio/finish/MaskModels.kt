package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.json.JSONObject
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Exact, previously verified Android graphs. No automatic network or remote inference. */
internal enum class MaskModel(val id:String,val label:String,val bytes:Long,val hash:String,val asset:String?=null) {
    SUBJECT("subject","主体 / 背景",4574861,"309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8","u2netp"),
    PERSON("person","人物",11238622,"77eb69524f99fcc714b1c334572e47db7506b4848611fd7f31b663c252ae5042"),
    SKY("sky","天空",44178701,"171ec34c2a2b15a41bc436930b5003d3de694e4310f8660993bbeaea45089ed5"),
    OBJECT_ENCODER("object-encoder","编码器",61722000,"3b6b060ecc5ee0ace7a34c4f8db00bd69deea75ddd250dcd97c03c610cd0382e","object-encoder"),
    OBJECT_DECODER("object-decoder","解码器",8387480,"bc2f62ce4d999ffc3de05df70b71bf5831b6fee6244f6489b2fe9ec7a9566fa6","object-decoder");
    val url:String? get()=asset?.let { "https://github.com/hety0211/lumen-raw/releases/download/ai-models/${it}.${hash.take(12)}.onnx" }
}
internal enum class MaskModelGroup(val label:String,val purpose:String,val parts:List<MaskModel>) {
    SUBJECT("主体 / 背景","自动分出照片主体或主体以外的背景。",listOf(MaskModel.SUBJECT)),
    PERSON("人物","选择人物轮廓，不识别身份。",listOf(MaskModel.PERSON)),
    SKY("天空","选择照片中的天空区域。",listOf(MaskModel.SKY)),
    OBJECT("物体","通过加点和减点选择物体，需要两个组件。",listOf(MaskModel.OBJECT_ENCODER,MaskModel.OBJECT_DECODER));
}
internal enum class ModelState { INSTALLED, BUILT_IN, DISABLED, MISSING, CORRUPT }

/** Android-independent bounded SHA verification, fsync and atomic replacement (no unsafe fallback). */
internal object VerifiedModelFile {
    private fun hex(b:ByteArray):String {
        val digits="0123456789abcdef"
        return buildString(b.size*2){for(v in b){append(digits[(v.toInt() and 255) shr 4]);append(digits[v.toInt() and 15])}}
    }
    fun digest(input:InputStream):String {
        val sha=MessageDigest.getInstance("SHA-256");val buf=ByteArray(65536)
        while(true){val n=input.read(buf);if(n<0)break;if(n>0)sha.update(buf,0,n)}
        return hex(sha.digest())
    }
    fun install(dst:File,expected:Long,hash:String,input:InputStream,checkpoint:()->Unit,progress:(Long)->Unit,
                commit:((()->Unit)->Unit)={it()},validateEnd:()->Unit={}){
        val home=checkNotNull(dst.parentFile)
        check(home.isDirectory||home.mkdirs()){ "无法建立模型目录" }
        val temp=File.createTempFile("install-",".part",home)
        try {
            val sha=MessageDigest.getInstance("SHA-256");var count=0L
            FileOutputStream(temp).use { stream ->
                val buf=ByteArray(65536)
                while(true){
                    checkpoint()
                    val n=input.read(buf)
                    if(n<0)break
                    if(n==0)continue
                    count+=n
                    check(count<=expected){ "文件太大，不是此模型版本" }
                    stream.write(buf,0,n);sha.update(buf,0,n);progress(count)
                }
                check(count==expected&&hex(sha.digest())==hash){ "模型大小或 SHA-256 不匹配，未替换原模型" }
                validateEnd()
                stream.fd.sync()
            }
            checkpoint()
            commit { Files.move(temp.toPath(),dst.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
        } finally {temp.delete()}
    }
}
internal object MaskModels {
    private const val asset="lumen/subject/u2netp.onnx"
    private const val deleted="subject_deleted"
    private val mutate=Mutex()
    private val personVersion53 = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val personEpoch53: kotlinx.coroutines.flow.StateFlow<Long> get() = personVersion53
    private val epochs12=MaskEpochGuard12(MaskModel.entries.size)
    internal fun lease12(vararg models:MaskModel):MaskEpochGuard12.Lease =
        epochs12.lease(*models.map { it.ordinal }.toIntArray())
    private data class Stamp(val bytes:Long,val time:Long,val valid:Boolean)
    private val known=HashMap<String,Stamp>()
    @Volatile private var packaged:Boolean?=null
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences("nlink-mask-model-center",Context.MODE_PRIVATE)
    private fun path(c:Context,m:MaskModel)=File(c.applicationContext.filesDir,"nlink-local-mask-models/${m.id}-${m.hash}.onnx")
    private fun disabled(c:Context,m:MaskModel)=m==MaskModel.SUBJECT&&prefs(c).getBoolean(deleted,false)
    private fun valid(c:Context,m:MaskModel,force:Boolean):Boolean{
        val p=path(c,m)
        if(!p.isFile||p.length()!=m.bytes)return false
        val last=p.lastModified()
        if(!force)synchronized(known){known[p.absolutePath]?.takeIf{it.bytes==m.bytes&&it.time==last}?.let{return it.valid}}
        val value=runCatching{p.inputStream().use{VerifiedModelFile.digest(it)}==m.hash}.getOrDefault(false)
        synchronized(known){known[p.absolutePath]=Stamp(m.bytes,last,value)}
        return value
    }
    private fun builtin(c:Context,force:Boolean=false):Boolean {
        if(!force && (!DirectModels283.enabled || packaged==true))packaged?.let{return it}
        return runCatching{DirectModels283.open(c,asset).use{VerifiedModelFile.digest(it)}==MaskModel.SUBJECT.hash}
            .getOrDefault(false).also{packaged=it}
    }
    fun state(c:Context,m:MaskModel,force:Boolean=false):ModelState=when{
        disabled(c,m)->ModelState.DISABLED
        valid(c,m,force)->ModelState.INSTALLED
        path(c,m).exists()->ModelState.CORRUPT
        m==MaskModel.SUBJECT&&builtin(c,force)->ModelState.BUILT_IN
        else->ModelState.MISSING
    }
    /** Cheap UI affordance; inference still verifies before it hands the bytes to ORT. */
    fun suggestedReady(c:Context,m:MaskModel):Boolean {
        if(disabled(c,m))return false
        val p=path(c,m)
        if(!p.exists())return m==MaskModel.SUBJECT && (if(DirectModels283.enabled) DirectModels283.present(c,"subject") else packaged!=false)
        if(!p.isFile||p.length()!=m.bytes)return false
        val last=p.lastModified()
        return synchronized(known){known[p.absolutePath]?.takeIf{it.bytes==m.bytes&&it.time==last}?.valid!=false}
    }
    fun verifiedSelectedFile(c:Context,m:MaskModel):File? {
        check(!disabled(c,m)){ "主体模型已停用，请到 AI 模型管理重新启用" }
        val p=path(c,m)
        if(p.exists()){check(valid(c,m,false)){ "模型校验失败，请到 AI 模型管理重新安装" };return p}
        check(m==MaskModel.SUBJECT&&builtin(c)){ "模型未安装，请到 AI 模型管理安装" }
        return null
    }
    fun packagedSubject(c:Context):ByteArray {
        check(!disabled(c,MaskModel.SUBJECT)&&builtin(c)){ "主体模型不可用" }
        return DirectModels283.open(c,asset).use{it.readBytes()}
    }
    private fun installLocal(m:MaskModel,dst:File,source:InputStream,checkpoint:()->Unit,progress:(Long)->Unit,
                             commit:((()->Unit)->Unit)){
        val buffered=BufferedInputStream(source)
        buffered.mark(4)
        val zip=buffered.read()==0x50&&buffered.read()==0x4b&&buffered.read()==3&&buffered.read()==4
        buffered.reset()
        if(!zip) {
            VerifiedModelFile.install(dst,m.bytes,m.hash,buffered,checkpoint,progress,commit=commit)
            return
        }
        ZipInputStream(buffered).use { pack ->
            val meta=pack.nextEntry
            require(meta?.name=="manifest.json"&&!meta.isDirectory){"模型资源包缺少清单"}
            val out=java.io.ByteArrayOutputStream()
            val buf=ByteArray(1024)
            while(true) {
                checkpoint()
                val n=pack.read(buf)
                if(n<0)break
                check(out.size()+n<=4096){"模型资源包清单过大"}
                out.write(buf,0,n)
            }
            val info=JSONObject(out.toString("UTF-8"))
            require(info.optString("format")=="nlink-model-v1"&&info.optString("id")==m.id
                &&info.optLong("bytes")==m.bytes&&info.optString("sha256")==m.hash) {
                "模型资源包与当前选择不匹配，未替换原模型"
            }
            checkpoint()
            val data=pack.nextEntry
            require(data?.name=="model.onnx"&&!data.isDirectory){"模型资源包缺少 ONNX"}
            // Do not extract names. Verify both payload and complete entry list before replacement.
            VerifiedModelFile.install(dst,m.bytes,m.hash,pack,checkpoint,progress,commit=commit) {
                check(pack.nextEntry==null){"模型资源包含额外条目，未替换原模型"}
            }
        }
    }
    private suspend fun replace(c:Context,m:MaskModel,progress:(Long)->Unit,local:Boolean=false,onlyMissing:Boolean=false,input:((InputStream)->Unit)->Unit)=
        withContext(Dispatchers.IO){
            mutate.withLock{
                val scope=currentCoroutineContext();val p=path(c,m);val wasDisabled=disabled(c,m)
                if(onlyMissing && p.exists())return@withLock
                val commit:((()->Unit)->Unit)={activate->
                    epochs12.changing(m.ordinal,Runnable {
                        try {
                            activate()
                            if(wasDisabled&&!prefs(c).edit().remove(deleted).commit()){p.delete();error("无法保存主体模型状态，未启用")}
                        } finally {changed(p,m)}
                    })
                }
                input{stream->
                    if(local) installLocal(m,p,stream,{scope.ensureActive()},progress,commit)
                    else VerifiedModelFile.install(p,m.bytes,m.hash,stream,{scope.ensureActive()},progress,commit=commit)
                }
            }
        }
    private fun changed(p:File,m:MaskModel){
        synchronized(known){known.remove(p.absolutePath)}
        if(m==MaskModel.PERSON)personVersion53.value++
        if(m in MaskModelGroup.OBJECT.parts)LocalObjectSelection.invalidate()
    }
    suspend fun import(c:Context,m:MaskModel,uri:Uri,progress:(Long)->Unit={}) =
        replace(c,m,progress,local=true){use->checkNotNull(c.contentResolver.openInputStream(uri)){ "无法读取已选模型文件" }.use(use)}
    suspend fun download(c:Context,m:MaskModel,progress:(Long)->Unit)=
        replace(c,m,progress){use->fromRelease(checkNotNull(m.url),m.bytes,use)}
    suspend fun restoreBundled258(c:Context,m:MaskModel,onlyMissing:Boolean=false){
        require(m!=MaskModel.SUBJECT)
        replace(c,m,{},onlyMissing=onlyMissing){use-> DirectModels283.open(c,"ai-default/${m.id}.onnx").use(use) }
    }
    suspend fun restoreBuiltIn(c:Context)=withContext(Dispatchers.IO){
        mutate.withLock{
            check(builtin(c,true)){ "内置模型校验失败" }
            val p=path(c,MaskModel.SUBJECT)
            epochs12.changing(MaskModel.SUBJECT.ordinal,Runnable {
                try {
                    if(p.exists())check(p.delete()){ "无法清理旧模型" }
                    check(prefs(c).edit().remove(deleted).commit()){ "无法保存主体模型状态" }
                } finally {changed(p,MaskModel.SUBJECT)}
            })
        }
    }
    suspend fun delete(c:Context,m:MaskModel)=withContext(Dispatchers.IO){
        mutate.withLock{
            val p=path(c,m)
            epochs12.changing(m.ordinal,Runnable {
                try {
                    if(m==MaskModel.SUBJECT)check(prefs(c).edit().putBoolean(deleted,true).commit()){ "无法保存停用状态" }
                    if(p.exists())check(p.delete()){ "无法删除模型文件" }
                } finally {changed(p,m)}
            })
        }
    }
    private fun fromRelease(start:String,bytes:Long,use:(InputStream)->Unit){
        var u=URL(start)
        repeat(5){
            check(u.protocol=="https"&&u.host in setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")&&
                u.userInfo==null&&u.port in listOf(-1,443)){ "模型发布地址无法确认" }
            val c=(u.openConnection() as HttpsURLConnection).apply{
                connectTimeout=12000;readTimeout=12000;instanceFollowRedirects=false
                setRequestProperty("Accept","application/octet-stream");setRequestProperty("Accept-Encoding","identity")
            }
            try{
                when(val status=c.responseCode){
                    200->{check(c.contentLengthLong<0||c.contentLengthLong==bytes){ "下载内容与模型大小不符" };c.inputStream.use(use);return}
                    301,302,303,307,308->u=URL(u,checkNotNull(c.getHeaderField("Location")){ "下载重定向无地址" })
                    else->error("模型发布端返回 HTTP ${status}，可改用离线导入")
                }
            }finally{c.disconnect()}
        }
        error("模型发布端重定向过多")
    }
}

