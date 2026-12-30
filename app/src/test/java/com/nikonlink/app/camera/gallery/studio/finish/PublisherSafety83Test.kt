package com.nikonlink.app.camera.gallery.studio.finish
import android.graphics.Bitmap
import android.net.Uri
import android.content.ContentValues
import android.content.ContentProvider
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.MediaColumns as M
import android.database.MatrixCursor
import androidx.room.Room
import java.io.File
import com.nikonlink.app.shared.data.*
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class PublisherSafety83Test {
    val context get()=RuntimeEnvironment.getApplication()
    class Shelf(val home:File): ContentProvider() {
        var fault="none"; var inserted=0;var gone=0;var published=0; var killedAfter=0
        var present=false;var pending=1; var current=ContentValues()
        val output=File(home,"row83.jpg")
        var ownerChanged=false
        var race=false
        override fun onCreate()=true
        override fun getType(u:Uri)="image/jpeg"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?):MatrixCursor {
            if(fault=="lost-grant-all"&&present)throw SecurityException("access revoked")
            val cursor=MatrixCursor(p!!)
            if(present)cursor.addRow(arrayOf<Any?>(42L,"external_primary",if(ownerChanged)"other.app" else context!!.packageName,current.getAsString(M.DISPLAY_NAME),current.getAsString(M.RELATIVE_PATH),"image/jpeg",pending,output.length(),2L))
            return cursor
        }
        override fun insert(u:Uri,v:ContentValues?):Uri {
            if(fault=="no-insert")throw SecurityException("denied")
            if(present)error("duplicate insert")
            // A newly inserted MediaStore pending row is empty, even when an id is reused.
            output.writeBytes(byteArrayOf())
            inserted++;current=ContentValues(v!!);present=true;pending=1
            return Uri.parse("content://media/external_primary/images/media/42")
        }
        override fun delete(u:Uri,w:String?,a:Array<out String>?):Int {
            check(u.lastPathSegment=="42")
            if(fault=="lost-grant-all")throw SecurityException("access revoked")
            if(!present)return 0
            if(fault=="between-check-delete"){race=true;pending=0;published++}
            if(w!=null){
                check(w.contains(M.IS_PENDING)&&w.contains(M.OWNER_PACKAGE_NAME)&&w.contains(M.RELATIVE_PATH)&&w.contains(M.DISPLAY_NAME)&&w.contains(M.MIME_TYPE))
                val keys=w.split(" AND ").map{it.trim().removeSuffix("=?")}
                check(keys.size==a!!.size)
                val row=mapOf(M._ID to "42",M.VOLUME_NAME to "external_primary",M.IS_PENDING to pending.toString(),
                    M.OWNER_PACKAGE_NAME to (if(ownerChanged)"other.app" else context!!.packageName),
                    M.RELATIVE_PATH to current.getAsString(M.RELATIVE_PATH),M.DISPLAY_NAME to current.getAsString(M.DISPLAY_NAME),
                    M.MIME_TYPE to "image/jpeg",M.SIZE to output.length().toString(),M.GENERATION_MODIFIED to "2")
                if(keys.indices.any{row.getValue(keys[it])!=a[it]})return 0
            }
            if(pending==0)killedAfter++
            present=false;gone++;return 1
        }
        override fun openFile(u:Uri,mode:String):ParcelFileDescriptor{
            if(mode=="rwt")when(fault){
                "oom"->throw OutOfMemoryError("simulated allocation failure")
                "no-write"->throw SecurityException("revoked")
                "full"->throw java.io.FileNotFoundException("ENOSPC")
            }
            check(u.lastPathSegment=="42"&&present)
            return ParcelFileDescriptor.open(output,ParcelFileDescriptor.parseMode(mode))
        }
        override fun update(u:Uri,v:ContentValues?,w:String?,a:Array<out String>?):Int {
            check(u.lastPathSegment=="42"&&present&&pending==1)
            if(fault=="wrong-owner")ownerChanged=true
            if(fault=="cancel")throw CancellationException("cancel in commit")
            if(fault=="fatal")throw AssertionError("not OOM")
            if(fault in setOf("deny-publish","wrong-owner","between-check-delete"))throw SecurityException("no publish")
            if(fault=="oom-publish")throw OutOfMemoryError("simulated allocation failure after copy")
            pending=0;published++
            if(fault=="published-oom")throw OutOfMemoryError("late OOM after visibility")
            if(fault=="after-publish")throw SecurityException("late binder error")
            return 1
        }
    }
    @Test fun matrix(){
        val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL))
        val f=File(context.filesDir,"source83.jpg")
        val img=Bitmap.createBitmap(384,256,Bitmap.Config.ARGB_8888)
        f.outputStream().use{check(img.compress(Bitmap.CompressFormat.JPEG,95,it))}
        val original=f.readBytes()
        val uri=Uri.fromFile(f)
        val db=Room.inMemoryDatabaseBuilder(context,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(context,AppSettings(context)).also{it.database=db}
        val actual=store.javaClass.declaredMethods.single{it.name=="renderJob"}.apply{isAccessible=true}
        val dao=db.studioDao()
        fun send(job:StudioJob):Throwable? {
            dao.publishing(job.ticket,job.destination)
            return runCatching{runBlocking {
                kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { cont ->
                    try{actual.invoke(store,this,job,FinishIo(context),null,1,1,0L,cont)}
                    catch(e:java.lang.reflect.InvocationTargetException){throw e.targetException}
                }
            }}.exceptionOrNull()
        }
        fun shelf()=Shelf(context.filesDir).also{
            it.attachInfo(context,android.content.pm.ProviderInfo().apply{authority="media"})
            ShadowContentResolver.registerProviderInternal("media",it)
        }
        try {
            for((i,fault) in listOf("none","no-insert","no-write","full","deny-publish","oom","oom-publish","after-publish","lost-grant-all","published-oom").withIndex()){
                val sink=shelf().apply{this.fault=fault}
                val src=File(context.filesDir,"photo$i.jpg").apply{writeBytes(original)}
                val source=Uri.fromFile(src).toString()
                val job=dao.enqueue(source,src.name,r,true)
                val error=send(job)
                val result=dao.job(job.ticket)!!
                fun line(stage:String,a:StudioJob,e:Throwable?)=println("$fault $stage inserted="+sink.inserted+" visible="+(sink.present&&sink.pending==0)+" reserved="+(sink.present&&sink.pending==1)+" published="+sink.published+" deleted="+sink.gone+" ticket="+a.state+" escaped="+e?.javaClass?.simpleName+" failure="+a.failure)
                line("fault",result,error)
                if(error!=null)error.stackTrace.take(3).forEach{println(it)}
                if(fault=="none")check(result.state=="done"&&sink.present&&sink.pending==0){"control failed"}
                else {
                    check(result.state=="failed"&&sink.killedAfter==0&&error==null)
                    check(dao.next()==null)
                    if(fault.contains("oom"))check(result.failure.contains("内存"))
                    if(fault=="lost-grant-all")check(sink.present&&sink.pending==1&&result.destination.endsWith("/42"))
                    else if(fault in setOf("after-publish","published-oom"))check(sink.present&&sink.pending==0&&sink.published==1)
                    else check(!sink.present)
                    sink.fault="none"
                    dao.retry(job.ticket)
                    val second=send(dao.job(job.ticket)!!)
                    val final=dao.job(job.ticket)!!
                    line("retry",final,second)
                    check(final.state=="done"&&sink.published==1&&sink.present&&sink.pending==0)
                }
                check(src.readBytes().contentEquals(original))
                check(context.cacheDir.walk().none{it.isFile&&it.name.startsWith("finish-")})
            }
            for(fault in listOf("cancel","fatal")){
                val sink=shelf().apply{this.fault=fault}
                val src=File(context.filesDir,"probe"+fault+".jpg").apply{writeBytes(original)}
                val job=dao.enqueue(Uri.fromFile(src).toString(),src.name,r,true)
                val escaped=send(job)
                check(if(fault=="fatal")escaped is AssertionError else escaped is CancellationException)
                check(!sink.present&&sink.gone==1&&sink.published==0&&dao.job(job.ticket)?.state=="running")
                check(src.readBytes().contentEquals(original))
                println("unabsorbed "+fault+" thrown="+escaped?.javaClass?.name)
            }
            for(fault in listOf("wrong-owner","between-check-delete","no-write")){
                val s=shelf().apply{this.fault=fault}
                val err=runCatching{FinishIo(context).publish(uri,f.name,r,null,{},{})}.exceptionOrNull()
                check(err is SecurityException&&s.killedAfter==0&&s.present==(fault!="no-write"))
                if(fault=="wrong-owner")check(s.ownerChanged&&s.gone==0)
                if(fault=="between-check-delete")check(s.race&&s.published==1)
                println("ticketless "+fault+" ownPendingRemoved="+s.gone+" deletedAfterPublish="+s.killedAfter)
            }
            val plain=shelf().apply{fault="after-publish"}
            val fail=runCatching{FinishIo(context).publish(uri,f.name,r,null,{},{})}.exceptionOrNull()
            println("ticketless late exception="+fail?.javaClass?.simpleName+" published="+plain.published+" deletedAfterPublish="+plain.killedAfter)
            check(f.readBytes().contentEquals(original))
            check(fail is SecurityException&&plain.published==1&&plain.killedAfter==0&&plain.present)
        }finally{store.editorScope.cancel();db.close()}
    }
}



