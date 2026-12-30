package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.util.Log
import com.nikonlink.app.BuildConfig
import java.io.File
import java.io.IOException

/** Isolated RAW12 candidate only. A normal build acquires no lock or startup worker. */
internal object RawP6Scratch12 {
    private var instance:RawP6ScratchOwner12?=null
    private fun enabled(context:Context)=BuildConfig.NLINK_RAW12_PRODUCT&&context.packageName=="com.nikonlink.app.p12raw42051"
    @Synchronized private fun holder(context:Context)=instance?:
        RawP6ScratchOwner12(context.cacheDir,context.noBackupFilesDir).also{instance=it}
    private fun report(s:RawP6ScratchOwner12.Sweep){
        if(s.count>0)Log.i("NLinkRawP6Scratch12","reclaimedOwnedP6="+s.count+" bytes="+s.bytes)
    }
    fun recoverAsync(context:Context){
        if(!enabled(context)||!File(context.cacheDir,RawP6ScratchOwner12.FOLDER).exists())return
        try{
            Thread({
                try{
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    report(holder(context).recoverCold())
                }catch(e:IOException){Log.w("NLinkRawP6Scratch12","private cold sweep unavailable: "+e.javaClass.simpleName)}
                catch(e:SecurityException){Log.w("NLinkRawP6Scratch12","private cold sweep denied")}
            },"NLinkOwnedP6Sweep12").start()
        }catch(e:RuntimeException){Log.w("NLinkRawP6Scratch12","private cold sweep not started")}
    }
    fun reserveIfEnabled(context:Context,waitForSlot:Boolean,checkpoint:()->Unit):RawP6ScratchOwner12.Sensor?{
        if(!enabled(context))return null
        val owner=holder(context)
        return try{owner.reserve(waitForSlot,Runnable{checkpoint()}).also{report(owner.takeWriterSweep())}}
        catch(e:InterruptedException){
            Thread.currentThread().interrupt()
            throw kotlinx.coroutines.CancellationException("waiting for previous private RAW P6").apply{initCause(e)}
        }
    }
}
