package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class HoldBoth155Test {
    private val app=RuntimeEnvironment.getApplication()
    private val p=app.getSharedPreferences("studio",Context.MODE_PRIVATE)
    private val png=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
    private val privateRaw="file:///private/155.NEF"
    private val jpg="file:///private/155.JPG"
    private val ordinary=FinishRecipe(meta=RecipeMeta("ordinary",createdAt=34))
    private val user=FinishRecipe(meta=RecipeMeta("edited",createdAt=38))
    private val receipt="15".repeat(32)
    private fun db()=Room.databaseBuilder(app,NLinkDatabase::class.java,"hold155.db").allowMainThreadQueries().build()
    private fun open(db:NLinkDatabase)=FinishStore(app,AppSettings(app)).also{it.database=db;it.editorScope.cancel()}
    private fun scenario(firstQuick:Boolean=true,split:Boolean=false,rated:Boolean=false,handEdit:Boolean=false,
        failed:Boolean=false,rf:ExportLayer=png) {
        app.deleteDatabase("hold155.db")
        check(p.edit().clear().putString("studio_output","{").putString("studio_delivery11","BOTH")
            .putString("recipe",FinishJson.toJson(ordinary).toString()).putBoolean("studio_enabled",true).commit())
        val first=db()
        val s=open(first)
        val held=s.captureSnapshot11().second!!.first!!
        val text=FinishJson.toJson(held).toString()
        fun admit(db:NLinkDatabase):List<String>{
            val dao=db.studioDao()
            val rows=if(!split)dao.enqueueCaptureVersions(privateRaw,"155.NEF",receipt,text,held,"BOTH")
                else dao.enqueueCaptureVersions(jpg,"155.JPG",receipt,text,held,"QUICK",true)+
                    dao.enqueueCaptureVersions(privateRaw,"155.NEF",receipt,text,held,"FULL",true)
            return rows.map { it.ticket }
        }
        val (q,f)=admit(first)
        val quickSrc=if(split)jpg else privateRaw
        val wanted=ordinary.copy(export=rf)
        try{
            val dao=first.studioDao()
            if(rated)dao.rate(privateRaw,5,true)
            val before=dao.get(privateRaw)
            check(!s.retryOutput154(q))
            check(dao.next()==null)
            check(s.confirmAutoOutput154(rf))
            check(!s.confirmAutoOutput154(ExportLayer()))
            if(!firstQuick)check(s.retryOutput154(f) && dao.next()==null)
            check(s.retryOutput154(q))
            val jr=dao.next()!!
            val edit=dao.get(privateRaw)
            println("firstQ="+firstQuick+" split="+split+" rated="+rated+" qRevision="+jr.revision+" edit="+edit?.value()?.export?.format+" size="+edit?.value()?.export?.sizeMode)
            check(jr.ticket==q && jr.value().export.format==StillFormat129.JPEG)
            val batch=if(firstQuick) EditorBatch154.enqueue(first,privateRaw,"155.NEF") else null
            if(batch!=null)println("batch emitted non-authorized format="+batch.value().export.format+" size="+batch.value().export.sizeMode+" automatic="+batch.automatic)
            if(firstQuick)check(edit==before && batch==null) {
                "QUICK created a batch-eligible edit on a NEF whose FULL is unconfirmed"
            }
            if(!split)check(jr.revision==-1L)
            else check(dao.get(jpg)!!.value().export.format==StillFormat129.JPEG)
            dao.publishing(q,"")
        }finally{s.pipeline.shutdown();first.close()}
        val second=db()
        val a=open(second)
        try {
            val dao=second.studioDao()
            val job=dao.next()!!
            check(job.ticket==q && job.state=="running")
            if(handEdit)dao.save(privateRaw,user)
            if(failed)dao.failed(q,"cancelled") else dao.finish(job,"content://test/q")
            if(firstQuick)check(a.retryOutput154(f))
            val full=dao.next()!!
            check(full.ticket==f && full.value()==wanted)
            dao.finish(full,"content://test/f")
            if(failed){
                check(a.retryOutput154(q))
                val re=dao.next()!!
                check(re.ticket==q && re.value()==job.value())
                dao.finish(re,"content://test/q")
            }
            check(dao.next()==null && admit(second)==listOf(q,f))
            val edit=dao.get(privateRaw)!!
            check(edit.value()==if(handEdit)user else wanted)
            check(edit.pending==handEdit)
            check((edit.stars==5 && edit.favorite)==rated)
            check((EditorBatch154.enqueue(second,privateRaw,"155.NEF")!=null)==handEdit)
            if(split)check(!dao.get(quickSrc)!!.pending)
        }finally{a.pipeline.shutdown();second.close();app.deleteDatabase("hold155.db")}
    }
    @Test fun quickThenRaw()=scenario()
    @Test fun rawThenQuick()=scenario(firstQuick=false)
    @Test fun splitBothDirections(){scenario(split=true);scenario(split=true,firstQuick=false,rated=true)}
    @Test fun ratedAndFailure(){scenario(rated=true);scenario(rated=true,failed=true)}
    @Test fun userAdjustmentPreserved(){scenario(rated=true,handEdit=true);scenario(firstQuick=false,handEdit=true,failed=true)}
    @Test fun jpegRecoveryStillKeepsFull()=scenario(rf=png.copy(format=StillFormat129.JPEG))
}
