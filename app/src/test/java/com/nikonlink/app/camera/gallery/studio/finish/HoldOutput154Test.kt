package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.camera.gallery.*
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class HoldOutput154Test {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("studio",Context.MODE_PRIVATE)
    private val png = ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG,jpegQuality=81)
    private val raw=CameraFile(82,"DSC_0801.NEF",43_200,0xB103,1,CameraFileFormat.RAW,1734000000000L)
    private val jpeg=CameraFile(81,"DSC_0801.JPG",19_100,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
    private val draft=FinishRecipe(meta=RecipeMeta("frozen",createdAt=331L),export=png)
    private val bad="""{"format":"TIFF"}"""
    private fun corrupt() {
        check(prefs.edit().clear().putString("studio_output",bad).putBoolean("studio_enabled",true)
            .putString("studio_delivery11","FULL").putString("recipe",FinishJson.toJson(draft).toString()).commit())
    }
    private fun db()=Room.databaseBuilder(app,NLinkDatabase::class.java,"hold154.db")
        .allowMainThreadQueries().build()
    private fun open(db:NLinkDatabase)=FinishStore(app,AppSettings(app)).also{it.database=db}
    private fun FinishStore.stop(){editorScope.cancel();pipeline.shutdown()}
    private fun plan(rc:FinishRecipe,mode:AutoOutput.Mode=AutoOutput.Mode.JPEG,delivery:AutoDelivery11=AutoDelivery11.FULL)=
        planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(raw,jpeg),false,true,mode,rc,"DCIM","camera",delivery=delivery)
    @Test fun frozenRawSurvivesColdStartAndRecoveryDoesNotCreateSecondTicket(){
        app.deleteDatabase("hold154.db")
        corrupt()
        val first=db()
        val store=open(first)
        val held=store.autoStudio.value.recipe(store.recipe.value,null)!!
        val ticket:String
        val uri:String
        val home=File(app.cacheDir,"receipt154")
        try {
            check(held.export.pendingOutput154)
            val writer=FinishIo(app)
            val missing=android.net.Uri.parse("file:///missing154.nef")
            val rejected=runCatching{writer.publishVersion(missing,raw.fileName,held,null,{},{})}.exceptionOrNull()
            check(rejected is BaseColorUnavailable && rejected.message==OutputHold154.MESSAGE)
            for (m in AutoOutput.Mode.entries) for (delivery in listOf(AutoDelivery11.LEGACY,AutoDelivery11.FULL)){
                val o=plan(held,m,delivery).outputs
                check(o.filterValues{it.studioQueue}.keys==setOf(82))
                check(o.getValue(82).nef==(m!=AutoOutput.Mode.JPEG))
                check(!o.getValue(82).mayExtractNef45(raw,true))
            }
            val plan=plan(held).outputs.getValue(82)
            val file=File(app.cacheDir,"154.nef").apply{writeBytes(ByteArray(113){it.toByte()})}
            val journal=CaptureSourceJournal11(home)
            val x=journal.prepare(file,raw.fileName,FinishJson.toJson(plan.recipe!!).toString(),false,null,0,{it},{},plan.delivery)
            uri=x.source.toURI().toString()
            val dao=first.studioDao()
            val row=dao.enqueueCaptureVersions(uri,x.name,x.receipt,x.recipe,FinishJson.fromJson(JSONObject(x.recipe)),x.delivery.name).single()
            check(row.state=="blocked_base" && row.failure.contains("出片") && row.destination.isEmpty())
            check(dao.next()==null && dao.readyTicket92(row.ticket)==null && dao.get(uri)==null)
            ticket=row.ticket
            store.configureAuto(store.autoStudio.value.copy(source=StudioSource.ORIGINAL))
            check(prefs.getString("studio_output","")==bad)
            check(!store.retryOutput154(ticket))
            check(dao.next()==null)
        }finally{store.stop();first.close()}
        val second=db()
        val again=open(second)
        try{
            val journal=CaptureSourceJournal11(home)
            val x=journal.pending().single()
            val dao=second.studioDao()
            fun replay()=dao.enqueueCaptureVersions(uri,x.name,x.receipt,x.recipe,
                FinishJson.fromJson(JSONObject(x.recipe)),x.delivery.name).single()
            check(replay().ticket==ticket && dao.next()==null)
            check(again.autoStudio.value.source==StudioSource.ORIGINAL)
            check(!again.confirmAutoOutput154(png,AutoDelivery11.QUICK))
            check(!again.confirmAutoOutput154(png.copy(sizeMode=SizeMode.SOCIAL)))
            check(again.confirmAutoOutput154(png))
            check(!again.confirmAutoOutput154(ExportLayer()))
            check(again.autoStudio.value.output==png)
            check(dao.next()==null)
            check(again.retryOutput154(ticket))
            val r=dao.next()!!
            check(r.ticket==ticket && r.state=="queued" && r.value()==draft)
            check(replay()==r && dao.nextExcluding(listOf(ticket))==null)
            dao.finish(r,"content://example/finished")
            check(replay().state=="done" && dao.next()==null)
            journal.acknowledge(x)
            check(journal.pending().isEmpty())
            check(FinishJson.readExportLayer(JSONObject(prefs.getString("studio_output","")!!))==png)
            println("cold FULL same id, receipt replay, queue once, effects preserved, done replay suppressed")
        }finally{again.stop();second.close();app.deleteDatabase("hold154.db")}
    }
    @Test fun recoveryMustStillReferToTheSamePendingMode(){
        app.deleteDatabase("hold154.db")
        corrupt()
        val database=db()
        val store=open(database)
        try {
            store.configureAuto(store.autoStudio.value.copy(delivery=AutoDelivery11.QUICK))
            check(!store.confirmAutoOutput154(png, AutoDelivery11.QUICK))
            check(!store.confirmAutoOutput154(ExportLayer(), AutoDelivery11.FULL))
            check(store.autoStudio.value.output.pendingOutput154)
            val repaired=FinishJson.toJson(png).toString()
            check(prefs.edit().putString("studio_output",repaired).commit())
            check(!store.confirmAutoOutput154(ExportLayer(), AutoDelivery11.QUICK))
            check(prefs.getString("studio_output",null)==repaired)
        } finally { store.stop();database.close();app.deleteDatabase("hold154.db") }
    }

    @Test fun mixedRolesAndCorruptionBoundaries(){
        app.deleteDatabase("hold154.db")
        corrupt()
        val db=db()
        val store=open(db)
        try{
            val rc=store.autoStudio.value.recipe(store.recipe.value,null)!!
            val dao=db.studioDao()
            val src="content://test/1"
            val prior=dao.save(src,FinishRecipe(meta=RecipeMeta("user")))
            val text=FinishJson.toJson(rc).toString()
            val both=dao.enqueueCaptureVersions(src,raw.fileName,"ab".repeat(32),text,rc,"BOTH")
            val single=dao.enqueueReceipt("content://test/2",jpeg.fileName,rc,true,"bb".repeat(32))
            check((both+single).all { it.state=="blocked_base" && it.value().export.pendingOutput154 })
            check(dao.next()==null)
            val qOnly=dao.enqueueCaptureVersions(src,raw.fileName,"cd".repeat(32),text,rc,"QUICK").single()
            store.confirmAutoOutput154(png)
            check(!store.retryOutput154(qOnly.ticket) && dao.job(qOnly.ticket)!!.state=="blocked_base")
            check(!store.retryOutput154(single.ticket))
            check(dao.job(single.ticket)!!.state=="blocked_base")
            val (q,f)=both
            check(store.retryOutput154(f.ticket))
            check(dao.next()==null)
            check(store.retryOutput154(q.ticket))
            val quick=dao.next()!!
            check(quick.ticket==q.ticket && quick.value().export==png.copy(sizeMode=SizeMode.SOCIAL,format=StillFormat129.JPEG))
            dao.finish(quick,"content://example/q")
            check(dao.next()!!.ticket==f.ticket && dao.next()!!.value()==draft)
            dao.finish(dao.next()!!,"content://example/f")
            check(dao.get(src)==prior)
            val jpegOutput=png.copy(format=StillFormat129.JPEG)
            check(!store.confirmAutoOutput154(jpegOutput))
            store.configureAuto(store.autoStudio.value.copy(output=jpegOutput))
            check(store.retryOutput154(single.ticket))
            check(dao.next()!!.ticket==single.ticket && dao.next()!!.value()==draft.copy(export=jpegOutput))
            check(dao.enqueueReceipt(single.source,single.name,rc,true,"bb".repeat(32))==dao.next())
            println("BOTH Q then F, previous edit untouched, LEGACY JPEG blocks wrong PNG and resumes once")
        }finally{store.stop();db.close();app.deleteDatabase("hold154.db")}
    }
}
