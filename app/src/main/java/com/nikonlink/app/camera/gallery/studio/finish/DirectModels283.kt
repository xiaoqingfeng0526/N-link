package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.app.BuildConfig
import java.io.*
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Signed APK pins both source and installed bytes. No remote manifest, credentials or image data. */
internal object DirectModels283 {
    const val enabled=BuildConfig.NLINK_DIRECT
    private const val DIR="first-run"
    private const val GRAPH="b8c2e2812cc63260e1703fde2182274d4fa52d347de231d4ee87f170ac23158a"
    private val mutex=Mutex()
    data class Pin(val id:String,val bytes:Long,val sourceHash:String,val out:Int,val hash:String,val url:String)
    private val sha=Regex("[a-f0-9]{64}")

    fun allowed(u:URL):Boolean {
        val host=u.host.lowercase()
        return u.protocol=="https" && u.userInfo==null && u.port in setOf(-1,443) &&
            (host in setOf("github.com","raw.githubusercontent.com","media.githubusercontent.com",
                "release-assets.githubusercontent.com","objects.githubusercontent.com","huggingface.co",
                "cdn-lfs.huggingface.co","cdn-lfs.hf.co","cas-bridge.xethub.hf.co","storage.googleapis.com")
                || host.endsWith(".cdn.hf.co"))
    }

    internal fun parse(lines:List<String>):List<Pin> {
        val pins=lines.map { line ->
            val r=line.split('\t')
            check(r.size==6 && r[0].matches(Regex("[a-z0-9_-]+")))
            Pin(r[0],r[1].toLong(),r[2],r[3].toInt(),r[4],r[5]).also {
                check(it.bytes in 1..100_000_000L && it.out in 1..70_000_000)
                check(it.hash.matches(sha) && it.sourceHash.matches(sha) && allowed(URL(it.url)))
            }
        }
        check(pins.size==22 && pins.map { it.id }.distinct().size==22)
        check(pins.single { it.id=="fivek" }.hash==GRAPH)
        return pins
    }

    @Volatile private var cached:List<Pin>?=null
    private fun pins(c:Context)=cached ?: synchronized(this) {
        cached ?: parse(c.assets.open("$DIR/sources.tsv").bufferedReader().use { it.readLines() }).also { cached=it }
    }
    private fun home(c:Context)=File(c.noBackupFilesDir,"direct-models")
    private fun seed(c:Context,p:Pin)=File(home(c),p.hash+".onnx")
    private fun marker(c:Context)=File(home(c),"ready-"+BuildConfig.VERSION_CODE)
    fun complete(c:Context)=marker(c).isFile
    fun present(c:Context,id:String):Boolean {
        val p=pins(c).single { it.id==id }
        return seed(c,p).length()==p.out.toLong()
    }
    fun open(c:Context,asset:String):InputStream {
        if(!enabled)return c.assets.open(asset)
        val id=when(asset) {
            FaceEncoder282.ASSET->"sface"
            "lumen/subject/u2netp.onnx"->"subject"
            else->asset.removePrefix("ai-default/").removeSuffix(".onnx")
        }
        return seed(c,pins(c).single { it.id==id }).inputStream()
    }
    fun fiveK(c:Context):ByteArray {
        val p=pins(c).single { it.id=="fivek" }
        val file=seed(c,p)
        if(file.length()!=p.out.toLong())throw IOException()
        return file.readBytes().also { if(FinishJson.sha256(it)!=GRAPH)throw IOException() }
    }

    internal fun <T> receive(pin:Pin,checkpoint:()->Unit,use:(InputStream)->T):T {
        var url=URL(pin.url)
        repeat(7) {
            checkpoint()
            check(allowed(url)) { "来源地址不在许可列表中" }
            val connection=url.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects=false
                connection.useCaches=false
                connection.connectTimeout=15000
                connection.readTimeout=30000
                connection.setRequestProperty("Accept-Encoding","identity")
                when(val code=connection.responseCode) {
                    301,302,303,307,308 -> url=URL(url,checkNotNull(connection.getHeaderField("Location")))
                    200 -> {
                        val size=connection.contentLengthLong
                        check(size<0 || size==pin.bytes) { "上游文件长度已变更" }
                        return connection.inputStream.use(use)
                    }
                    else->throw IOException("HTTP $code")
                }
            } finally { connection.disconnect() }
        }
        throw IOException("重定向次数过多")
    }

    internal fun stage(pin:Pin,dir:File,layout:()->InputStream,checkpoint:()->Unit,
                       progress:(Long)->Unit,fetch:((InputStream)->Unit)->Unit) {
        val file=File(dir,pin.hash+".onnx")
        if(file.length()==pin.out.toLong() &&
            file.inputStream().use(VerifiedModelFile::digest)==pin.hash)return
        val convert=pin.hash!=pin.sourceHash
        val target=if(convert) File(dir,pin.id+".input") else file
        try {
            fetch { input ->
                VerifiedModelFile.install(target,pin.bytes,pin.sourceHash,input,checkpoint,progress)
            }
            if(convert) {
                val data=layout().use { ModelLayout283.rebuild(target,it,pin.out,checkpoint) }
                VerifiedModelFile.install(file,pin.out.toLong(),pin.hash,data.inputStream(),checkpoint,{})
            }
        } finally { if(convert)target.delete() }
    }

    suspend fun install(c:Context,report:(String,Long,Long)->Unit)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val all=pins(c)
            val dir=home(c)
            check(dir.isDirectory || dir.mkdirs())
            dir.listFiles()?.filter { it.extension=="input" || it.extension=="part" }?.forEach { it.delete() }
            val total=all.sumOf { it.bytes }
            val task=currentCoroutineContext()
            val checkpoint={ task.ensureActive() }
            val errors=linkedMapOf<String,String>()
            var done=0L
            for((i,p) in all.withIndex()) {
                checkpoint()
                val host=URL(p.url).host
                if(host in errors && !seed(c,p).isFile)continue
                val title="第 ${i+1} / ${all.size} 项 · ${p.id}"
                report(title,done,total)
                var last=0L
                try {
                    stage(p,dir,{ c.assets.open("$DIR/${p.id}.layout.bin") },checkpoint,{ n ->
                        if(n-last>=262144 || n==p.bytes) { last=n;report(title,done+n,total) }
                    }) { consume -> receive(p,checkpoint,consume) }
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {
                    val reason=e.message?.takeIf { it.startsWith("HTTP ") && it.length<=9 }
                        ?: if(dir.usableSpace<120_000_000L)"可用空间不足" else "连接、写入或校验失败"
                    errors[host]="${p.id} · $host · $reason"
                    continue
                }
                done+=p.bytes
            }
            report("正在准备本机模型",done,total)
            BundledModels258.install(c)
            MaskModels.state(c,MaskModel.SUBJECT,true)
            checkpoint()
            if(errors.isNotEmpty()) {
                marker(c).delete()
                throw IOException(errors.values.joinToString("\n")+"\n已校验的模型已保存，重新连接后点重试。")
            }
            check(marker(c).createNewFile() || marker(c).isFile)
        }
    }
}
