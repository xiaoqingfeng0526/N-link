package com.nikonlink.app

import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import java.lang.reflect.InvocationTargetException
import kotlinx.coroutines.delay

/** Runs only when the unchanged B05 main APK is installed. Reflection avoids linking removed
 * before-version methods into B06, but these calls execute B05's actual TransferManager queue. */
internal object B05IntakeControl {
    private fun TransferManager.method(prefix: String, size: Int) = javaClass.declaredMethods.single {
        it.name.startsWith(prefix) && it.parameterCount == size && !it.name.endsWith("default")
    }.apply { isAccessible=true }
    private suspend fun TransferManager.admit(epoch:Long, ids:List<CameraFile>, list:List<CameraFile>?,
        difference:List<CameraFile>, camera:String) = suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
        try { method("admitCameraCapture",6).invoke(this,epoch,ids,list,difference,camera,continuation) }
        catch(e:InvocationTargetException){ throw e.targetException }
    }
    private fun photo(h:Int,s:Int=1)=CameraFile(h,"T$h.JPG",7000L+h,0x3801,s,CameraFileFormat.JPEG,(100+h).toLong())
    suspend fun run(transfer:TransferManager, store:FinishStore):String {
        val previous=store.autoStudio.value
        val legacy=store.settings.autoDownload
        val old=photo(25);val fresh=photo(26);val next=photo(27);val oldB=photo(24,2)
        val camera="b05-before-"+System.currentTimeMillis()
        val log=mutableListOf<String>()
        try {
            store.settings.autoDownload=false
            store.configureAuto(AutoStudio(enabled=true))
            suspend fun clean(): Long {
                transfer.cancelAll();delay(125);transfer.pause();delay(125)
                check(transfer.queue.value.isEmpty())
                return transfer.method("beginCaptureSession",0).invoke(transfer) as Long
            }
            fun baseline(session:Long,files:List<CameraFile>) {
                transfer.method("noteCaptureBaseline",2).invoke(transfer,session,files)
            }
            suspend fun record(label:String, session:Long, direct:List<CameraFile> = emptyList(),
                list:List<CameraFile>?=null, delta:List<CameraFile> = emptyList()) {
                val before=transfer.queue.value.map { it.file.handle }.toSet()
                transfer.admit(session,direct,list,delta,camera)
                val rows=transfer.queue.value
                log += "$label: B05 actual queue "+rows.map { it.file.handle }+
                    " new="+rows.map{it.file.handle}.filterNot(before::contains)+
                    " studio="+rows.filter{it.automatic?.studioQueue==true}.map{it.file.handle}
            }
            var s=clean();record("explicit old before baseline",s,listOf(old))
            s=clean();baseline(s,listOf(old));record("same old after baseline",s,listOf(old))
            s=clean();baseline(s,listOf(old));record("before-event positive control",s,listOf(fresh),listOf(old,fresh))
            record("duplicate control",s,listOf(fresh),listOf(old,fresh))
            s=clean();baseline(s,listOf(old,fresh));record("initial scan already includes genuine 26",s,listOf(fresh),listOf(old,fresh))
            s=clean();baseline(s,emptyList());record("confirmed empty then first capture",s,list=listOf(fresh))
            record("confirmed empty case second capture",s,list=listOf(fresh,next))
            s=clean();baseline(s,listOf(old));store.configureAuto(AutoStudio(false));store.configureAuto(AutoStudio(true))
            record("26 during disabled interval; enabled completion for 27",s,list=listOf(old,fresh,next))
            s=clean();baseline(s,listOf(old))
            record("old from recovering B injected using B05 downstream differential argument",s,delta=listOf(oldB,fresh))
            return log.joinToString("\n")
        } finally {transfer.cancelAll();store.configureAuto(previous);store.settings.autoDownload=legacy}
    }
}
