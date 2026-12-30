package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.*
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

/** Test-only in-process provider. No media insertion, exported provider, UI or camera. */
class EditorRawStage40 : Instrumentation() {
    private val uri=Uri.parse("content://local.nlink.proxy40/source.NEF")
    private val sha="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"

    override fun onCreate(arguments:Bundle?) {
        super.onCreate(arguments)
        check(arguments?.getString("case")=="proxy40")
        start()
    }

    private inner class Provider(val source:File,val direct:Boolean):ContentProvider() {
        val writers=mutableListOf<Thread>()
        override fun onCreate()=true
        override fun getType(u:Uri)="image/x-nikon-nef"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):Cursor?=null
        override fun delete(u:Uri,s:String?,a:Array<out String>?):Int=error("read only")
        override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("read only")
        override fun insert(u:Uri,v:ContentValues?):Uri?=error("read only")
        override fun openFile(u:Uri,mode:String):ParcelFileDescriptor {
            check(u==uri && mode=="r")
            if(direct)return ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY)
            // A regular pipe can block when LibRaw reopens /proc/self/fd/n. A UNIX socket
            // is readable as a stream but the kernel won't allow that second open.
            val (read,write)=ParcelFileDescriptor.createSocketPair()
            writers+=thread(name="proxy40-source") {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                        source.inputStream().use { it.copyTo(out,128*1024) }
                    }
                }catch(_:IOException){ /* Direct probe and cancel close the reader early. */ }
            }
            return read
        }
    }

    private fun hash(data:MessageDigest)=data.digest().joinToString("") { "%02x".format(it) }
    private fun hash(file:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf=ByteArray(128*1024)
            while(true) {
                val n=input.read(buf)
                if(n<0)break
                md.update(buf,0,n)
            }
        }
        return hash(md)
    }

    override fun onStart() {
        val report=Bundle()
        val app=targetContext
        try {
            check(BuildConfig.DEBUG && app.packageName=="com.nikonlink.app.p12raw42051" &&
                context.packageName==app.packageName+".test")
            val root=File(app.filesDir.canonicalFile,"nlink-gpu-fixtures")
            val file=File(root,"aes-z8-portrait.NEF")
            check(file.canonicalFile==file && Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS) && hash(file)==sha)
            report.putLong("inputBytes",file.length())
            fun scratch()=app.cacheDir.listFiles()!!.filter {
                it.name.startsWith("nlink-raw-original-") || it.name.startsWith("nlink-bayer-")
            }.toSet()
            val before=scratch()
            check(EditorOpenTelemetry.observer==null)
            fun run(name:String, direct:Boolean, shared:Boolean):String {
                val provider=Provider(file,direct)
                provider.attachInfo(app,ProviderInfo().apply { authority=uri.authority;exported=false })
                val resolver=ContentResolver.wrap(provider)
                val host=object:ContextWrapper(app) {
                    override fun getContentResolver():ContentResolver=resolver
                }
                var row:EditorOpenTelemetry.Open?=null
                EditorOpenTelemetry.observer={row=it}
                val result=try {
                    EditorOpenTelemetry.track(uri) {
                        (if(shared)EditorRawStage(uri.toString(),sha) else null).use { stage ->
                            val info=NikonRaw.probeSource(host,uri,stage){}
                            val frame=NikonRaw.read(host,uri,1280,true,BasicAdjust(),editorStage=stage)
                            try {
                                val p=checkNotNull(frame.preview)
                                val md=MessageDigest.getInstance("SHA-256")
                                val buf=ByteBuffer.allocate(64*1024)
                                for(x in p.rgb){
                                    if(!buf.hasRemaining()){md.update(buf.array());buf.clear()}
                                    buf.putInt(x.toRawBits())
                                }
                                md.update(buf.array(),0,buf.position())
                                check(info.flip==frame.info.flip)
                                "${info.width}x${info.height} flip=${info.flip} ${p.width}x${p.height} rgb=${hash(md)}"
                            } finally { frame.bitmap.recycle() }
                        }
                    }
                } finally {
                    EditorOpenTelemetry.observer=null
                    provider.writers.forEach { it.join(5000);check(!it.isAlive) }
                }
                val r=checkNotNull(row)
                report.putString(name,"probe=${r.rawProbeCalls} develop=${r.rawDevelopCalls} staged=${r.rawStagingReads} $result")
                check(r.rawStagingReads==file.length()*(if(direct)0 else if(shared)1 else 2))
                check(r.rawProbeCalls==if(direct)1 else 2)
                check(r.rawDevelopCalls==if(direct||shared)1 else 2)
                check(scratch()==before)
                return result
            }
            val base=run("separate",false,false)
            check(run("shared",false,true)==base)
            check(run("direct",true,true)==base)
            val cancelled=runCatching {
                EditorRawStage(uri.toString(),sha).use { stage ->
                    var n=0
                    stage.capture(uri.toString(),app.cacheDir,{ if(++n==3)throw CancellationException() }){file.inputStream()}
                }
            }.exceptionOrNull()
            check(cancelled is CancellationException && scratch()==before && hash(file)==sha)
            report.putString("result","proxy40 PASS")
            finish(Activity.RESULT_OK,report)
        }catch(t:Throwable) {
            report.putString("failure",t.stackTraceToString().take(2000))
            finish(Activity.RESULT_CANCELED,report)
        }
    }
}
