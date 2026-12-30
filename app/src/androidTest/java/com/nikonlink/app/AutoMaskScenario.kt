package com.nikonlink.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.gallery.capturePublicationKey
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.PtpConstants
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Actual event ingestion, queue snapshot, worker and exported URI; only camera transport is scripted. */
internal object AutoMaskScenario {
    private fun sha(input:InputStream):String=input.use {
        val d=MessageDigest.getInstance("SHA-256")
        val b=ByteArray(32768)
        while(true){val i=it.read(b);if(i<=0)break;d.update(b,0,i)}
        d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    suspend fun run(transfer:TransferManager,store:FinishStore,large:Int?=null):String {
        val c=store.context
        val root=File(c.cacheDir,"after-b14")
        require(large==null||large in setOf(4899,6710))
        val pics=listOf(File(root,if(large==null)"public-collins.jpg" else "public-collins-"+large+"px.jpg"),
            File(root,if(large==null)"public-rocket.jpg" else "public-empty-"+large+"px.jpg"))
        check(pics.all(File::isFile))
        check(LocalSemanticSelection.installed(c,LocalSemanticSelection.Mode.PERSON))
        val old=store.recipe.value;val config=store.autoStudio.value;val dl=store.settings.autoDownload
        val cmd=AutoMaskCommand.from(LocalMask(LocalMaskKind.PERSON,exposure=.6f,tint=12f))
        val out=ExportLayer(sizeMode=SizeMode.SOURCE)
        val recipe=FinishRecipe(export=out,automaticMasks=listOf(cmd))
        val stamp=SystemClock.elapsedRealtime()
        val files=pics.mapIndexed{i,p->CameraFile(893322+i,"mask-auto-"+stamp+"-"+p.name,p.length(),
            0x3801,1,CameraFileFormat.JPEG,(i+2).toLong())}
        val results=mutableListOf<String>()
        try {
            store.settings.autoDownload=false
            store.configureAuto(AutoStudio(enabled=true,source=StudioSource.CURRENT,output=out))
            store.save(recipe)
            transfer.cancelAll();delay(130);transfer.pause();delay(100)
            val fake=FakeIntakePort(1894,mapOf(1 to emptyList()))
            val session=checkNotNull(transfer.bindIntake(fake))
            transfer.refreshCaptureIntake(session,fake)
            for((i,cam) in files.withIndex()) {
                fake.card(1,files.take(i+1))
                transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(cam.handle))
                transfer.processCaptureIntake(session,fake,"mask-auto")
                val job=checkNotNull(transfer.queue.value.find{it.file.handle==cam.handle})
                val plan=checkNotNull(job.automatic)
                check(plan.studioQueue&&plan.recipe?.automaticMasks==listOf(cmd))
                val bytes=sha(pics[i].inputStream())
                val raw=File.createTempFile("nlink-mask-auto-",".jpg",root)
                try {
                    pics[i].copyTo(raw,overwrite=true)
                    val saved=transfer.saveAutomatic(raw,cam,cam.fileName,plan) as TransferManager.SaveOutcome.Saved
                    transfer.markCaptureReceipt(checkNotNull(plan.captureReceipt))
                    val received=Uri.parse(saved.path)
                    check(sha(checkNotNull(c.contentResolver.openInputStream(received)))==bytes)
                    val ticket="auto:bytes:"+capturePublicationKey(plan.captureFingerprint,bytes)
                    val dest=withTimeout(35000) {
                        while(true){
                            val j=checkNotNull(store.studio.job(ticket))
                            check(j.state!="failed"){j.failure}
                            if(j.state=="done"){
                                check(j.value().automaticMasks==listOf(cmd)&&j.value().photoLocal.masks.isEmpty())
                                return@withTimeout j.destination
                            }
                            delay(100)
                        }
                        error("unreachable")
                    }
                    val options=BitmapFactory.Options().apply{inSampleSize=if(large!=null)8 else 1}
                    val lens=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    checkNotNull(c.contentResolver.openInputStream(Uri.parse(dest))).use{BitmapFactory.decodeStream(it,null,lens)}
                    if(large!=null)check(lens.outWidth==large&&lens.outHeight==large){
                        "large semantic output reduced: "+lens.outWidth+"x"+lens.outHeight
                    }
                    val actual=checkNotNull(c.contentResolver.openInputStream(Uri.parse(dest))).use {
                        checkNotNull(BitmapFactory.decodeStream(it,null,options))
                    }
                    val base=store.io.renderJpeg(received,cam.fileName,recipe.copy(automaticMasks=emptyList()),null,{},{})
                    try {
                        val plain=checkNotNull(BitmapFactory.decodeFile(base.absolutePath,options))
                        try {
                            check(plain.width==actual.width&&plain.height==actual.height)
                            val a=IntArray(plain.width*plain.height);val b=IntArray(a.size)
                            plain.getPixels(a,0,plain.width,0,0,plain.width,plain.height)
                            actual.getPixels(b,0,actual.width,0,0,actual.width,actual.height)
                            val hit=a.indices.count{a[it]!=b[it]}
                            check(if(i==0)hit>a.size/12 else hit==0){"unexpected pixels changed: "+hit}
                            results+="item="+pics[i].name+" dims="+lens.outWidth+"x"+lens.outHeight+
                                " comparison="+plain.width+"x"+plain.height+" changed="+hit+" pixels="+a.size+
                                " orig="+bytes+" output="+dest
                        }finally{plain.recycle()}
                    }finally{actual.recycle();base.delete()}
                }finally{raw.delete()}
            }
            files.forEach{transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(it.handle))}
            val before=transfer.queue.value.map{it.file.handle}
            transfer.processCaptureIntake(session,fake,"mask-auto-replay")
            check(before==transfer.queue.value.map{it.file.handle})
            return "AUTO MASK production PASS, same person command, subject positive and non-person exact negative, no copied coordinates, replay dedupe"+
                (if(large!=null)", high-resolution derivative inputs; 1/8 readback sample, full dimensions verified" else "")+"\n"+
                results.joinToString("\n")
        }finally{
            transfer.cancelAll()
            store.settings.autoDownload=dl;store.save(old);store.configureAuto(config)
        }
    }
}
