package com.nikonlink.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.nikonlink.app.camera.gallery.studio.finish.NikonRaw
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** C v2 negatives. Private test fixture only; no Gallery output, UI or shared path enumeration. */
internal object Raw12P6CrashProbe14 {
    private const val SHA="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private const val bytes=51232548L
    private const val p6bytes=274233619L
    private val generated=Regex("full-p6-12-[0-9]{1,32}\\.ppm")
    private fun hash(file:File):String{
        val m=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { i->
            val b=ByteArray(65536)
            while(true){val n=i.read(b);if(n<0)break;check(n>0);m.update(b,0,n)}
        }
        return m.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun run(c:Context,args:Bundle,out:Bundle) {
        check(Build.DEVICE=="xuanyuan"&&c.packageName=="com.nikonlink.app.p12raw42051")
        val mode=requireNotNull(args.getString("raw12P6CrashMode"))
        val nonce=requireNotNull(args.getString("raw12P6CrashNonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val root=File(c.cacheDir,"nlink-p6-graph12")
        val tag="NLinkRawP6Crash14"
        val observer=File(root,"unrelated-keep-$nonce.txt")
        if(mode=="recover"){
            val name=requireNotNull(args.getString("raw12P6CrashExactFile")).also{require(it.matches(generated))}
            val target=File(root,name)
            val deadline=SystemClock.elapsedRealtime()+5000
            while(target.exists()&&SystemClock.elapsedRealtime()<deadline) Thread.sleep(25)
            check(!Files.exists(target.toPath(),LinkOption.NOFOLLOW_LINKS)){"orphan still present"}
            val absent=try{target.inputStream().use{false}}catch(_:java.io.FileNotFoundException){true}
            check(absent&&observer.isFile&&observer.readText()==nonce){"non-target not preserved"}
            check(observer.delete())
            out.putString("raw12P6Recovery14","nonce=$nonce exact=$name queryAbsent=true openAbsent=true otherKept=true")
            return
        }
        require(mode in setOf("writing","closed"))
        val source=File(c.filesDir,"nlink-gpu-fixtures/aes-z8-portrait.NEF")
        check(Files.isRegularFile(source.toPath(),LinkOption.NOFOLLOW_LINKS)&&source.length()==bytes&&hash(source)==SHA)
        val own=Uri.fromFile(source)
        val running=AtomicBoolean(true)
        val attempted=AtomicBoolean(false)
        fun stopOwned(file:File) {
            check(file.parentFile==root&&file.name.matches(generated))
            val n=file.length()
            if(mode=="writing"&&n !in 65536L until p6bytes)return
            if(mode=="closed")check(n==p6bytes)
            if(!attempted.compareAndSet(false,true))return
            observer.writeText(nonce)
            check(observer.isFile)
            Log.i(tag,"STOP nonce=$nonce mode=$mode file="+file.name+" bytes=$n pid="+android.os.Process.myPid())
            // Only the independently pinned debug-companion Process. The host must verify
            // logged size class AND exact cold orphan size; a write-race is a failed witness.
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        val watcher=if(mode=="writing")Thread({
            val start=SystemClock.elapsedRealtime()
            while(running.get()&&SystemClock.elapsedRealtime()-start<8500L){
                val ownFile=root.listFiles()?.filter { it.name.matches(generated)&&
                    Files.isRegularFile(it.toPath(),LinkOption.NOFOLLOW_LINKS) }?.singleOrNull()
                if(ownFile!=null)stopOwned(ownFile)
                Thread.sleep(4)
            }
        },"nlink-p6-test-observer").apply{isDaemon=true;start()}else null
        try {
            NikonRaw.prepareFullGraphP6(c,own,{}).use { sealed ->
                if(mode=="closed")stopOwned(sealed.file)
                else error("No independent writing-stage stop; never infer a partial from this run")
            }
        }finally{
            running.set(false)
            watcher?.join(200)
            if(observer.isFile&&observer.readText()==nonce)observer.delete()
        }
    }
}