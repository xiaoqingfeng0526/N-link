package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.ui.processing.saveAutoBase83
import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.app.camera.gallery.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Retire196Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val prefs=ctx.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val source="content://media/external/images/media/42"
    private val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
        adjust=Adjust(brightness=.24f),rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
    private fun old()=FinishJson.toJson(recipe).apply {put("version",1);remove("jpegTone")}
    private fun unsupported()=old().put("version",2).put("jpegTone","LEGACY_TONE")
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"retire.db").allowMainThreadQueries().build()
    private fun store(db:NLinkDatabase)=FinishStore(ctx,AppSettings(ctx)).apply{database=db}
    private fun active(raw:String){
        check(prefs.edit().putString("recipe",raw).putBoolean("studio_enabled",true).putString("studio_source","CURRENT").commit())
    }
    @Test fun neverTreatInvalidEnumsAsNeutral() {
        val malformed=mutableListOf<JSONObject>()
        for(version in listOf<Any>(0,1.1,false,"1","bogus",JSONObject.NULL)) malformed+=old().put("version",version)
        malformed+=unsupported()
        malformed+=old().put("color","bogus")
        for(field in listOf("source","filter","rawDevelop"))for(value in listOf("missing",JSONObject.NULL,3)) {
            malformed+=old().apply{getJSONObject("color").put(field,value)}
        }
        val accepted=malformed.mapIndexedNotNull { i,r -> runCatching { FinishJson.fromJson(r);i }.getOrNull() }
        println("RETIRE196 invalidAccepted=$accepted count="+malformed.size)
        check(accepted.isEmpty())
        check(FinishJson.fromJson(old())==recipe)
        check(FinishJson.fromJson(old().apply{remove("version")})==recipe)
        check(FinishJson.fromJson(JSONObject())==FinishRecipe())
        check(FinishJson.fromJson(JSONObject().put("color",JSONObject()))==FinishRecipe())
        check(FinishJson.toJson(FinishJson.fromJson(old())).getString("jpegTone")=="AUTO_V1")
    }

    @Test fun invalidCurrentNoBlankThenExplicitOriginalAndReset()=runBlocking {
        val bad=unsupported().toString()
        active(bad)
        val db=database()
        val s=store(db)
        try{
            val snapshot=checkNotNull(s.captureSnapshot11().second)
            val immediate=s.automaticRecipe()
            println("RETIRE196 current usbBlank="+(snapshot.first==FinishRecipe())+" copyBlank="+(immediate==FinishRecipe()))
            check(snapshot.first==null && immediate==null)
            check(s.autoStudio.value.enabled && s.status.value.warning.isNotBlank())
            val file=CameraFile(handle=42,storageId=65537,fileName="DSC_0001.NEF",formatCode=0xb103,format=CameraFileFormat.RAW,size=2048L)
            val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(file),true,true,AutoOutput.Mode.JPEG,snapshot.first,"dcim","usb:test")
            val item=plan.outputs.getValue(42)
            check(item.preserveOriginal&&!item.studioQueue&&item.recipe==null)
            s.save(s.recipe.value)
            with(s) {
                val prior=unreadableRecipe196()
                check(prior!=null && saveAutoBase83(AesLook(AesStyle.STEP.wireId))==prior)
            }
            check(s.updateAutoPortrait(null)!=null && s.updateAutoPortrait(recipe.color)!=null)
            check(s.setAutomaticMask(LocalMask(LocalMaskKind.SKY, exposure=.42f),false)!=null)
            check(s.setAutomaticMask(LocalMask(LocalMaskKind.SKY),true)!=null)
            check(s.automaticRecipe()==null && prefs.getString("recipe",null)==bad)
            s.pickStudioSource(StudioSource.ORIGINAL)
            check(s.automaticRecipe()!!.color==ColorLayer())
            check(prefs.getString("recipe",null)==bad)
            s.pickStudioSource(StudioSource.CURRENT)
            check(s.automaticRecipe()==null)
            s.save(recipe)
            check(s.automaticRecipe()!!.color.filter==BuiltinFilter.WARM_FILM)
            check(s.captureSnapshot11().second?.first?.color?.adjust?.brightness==.24f)
            check(s.setAutomaticMask(LocalMask(LocalMaskKind.SKY,exposure=.42f),false)==null)
            check(s.captureSnapshot11().second?.first?.automaticMasks?.size==1)
            check(s.setAutomaticMask(LocalMask(LocalMaskKind.SKY),true)==null)
            check(s.captureSnapshot11().second?.first?.automaticMasks?.isEmpty()==true)
        }finally{s.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }
    @Test fun unsupportedPreviousKeepsDoneAndSource()=runBlocking {
        active(FinishJson.toJson(recipe).toString())
        prefs.edit().putString("studio_source","PREVIOUS").commit()
        val bad=unsupported().toString()
        val old=StudioJob("auto:old",source,"A.jpg",1L,bad,true,55L,"done","content://media/external/images/media/43")
        val db=database()
        db.studioDao().insert(old)
        check(db.studioDao().latestAutomatic()==old)
        val s=store(db)
        try{
            check(s.automaticRecipe()==null)
            check(s.captureSnapshot11().second?.first==null)
            check(withTimeout(6000L){s.latestAutomatic.first()}==null)
            check(db.studioDao().job(old.ticket)==old)
            val next=old.copy(ticket="auto:current",recipe=old().toString(),created=77L)
            db.studioDao().insert(next)
            check(withTimeout(6000L){s.latestAutomatic.first()}==recipe)
            check(s.status.value.warning.isNotBlank())
        }finally{s.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }
    @Test fun fixedAndPresetsRemain()=runBlocking {
        active(FinishJson.toJson(recipe).toString())
        val bad=unsupported().toString()
        prefs.edit().putString("studio_source","FIXED").putString("studio_fixed",bad)
          .putString("studio_presets",JSONArray().put(JSONObject(bad)).put(old()).toString()).commit()
        val db=database()
        val s=store(db)
        try{
            check(s.automaticRecipe()==null)
            s.configureAuto(s.autoStudio.value.copy(enabled=false))
            check(prefs.getString("studio_fixed",null)==bad)
            s.savePreset("safe",recipe)
            val records=JSONArray(prefs.getString("studio_presets",null))
            check((0 until records.length()).any { records.get(it).toString()==bad })
            check(s.presets.value.any{it.meta.displayName=="safe"})
            check(s.presets.value.size==2)
            check(prefs.edit().putString("studio_presets","not-an-array").commit())
            s.savePreset("again",recipe)
            check(prefs.getString("studio_presets",null)=="not-an-array")
            val invalidLook=JSONObject().put("name","unknown").put("color",JSONObject().put("filter","gone"))
            prefs.edit().putString("looks",JSONArray().put(invalidLook).toString()).commit()
            s.updateLook(null,StudioLook("new",recipe.color))
            val savedLooks=JSONArray(prefs.getString("looks",null))
            check(savedLooks.length()==2&&savedLooks.get(1).toString()==invalidLook.toString())
        }finally{s.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }

    @Test fun invalidSnapshotsFailBeforePublishAndJournalKeepsBytes()=runBlocking {
        active(FinishJson.toJson(recipe).toString())
        val original=java.io.File(ctx.cacheDir,"recover.NEF").apply{writeBytes(ByteArray(8192){(it*47).toByte()})}
        val malformed=old().apply{getJSONObject("color").put("source","UNKNOWN_FILTER")}.toString()
        val journal=CaptureSourceJournal11(java.io.File(ctx.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
        val entry=journal.prepare(original,"recover.NEF",malformed,false,"dcim",0L,{it},{})
        val db=database()
        val queued=StudioJob("auto:bytes:"+"d".repeat(64),source,"queue.jpg",2L,malformed,true,77L)
        val running=queued.copy(ticket="manual:sample",automatic=false,name="running.jpg",state="running",
            destination="content://media/external/images/media/60")
        val done=queued.copy(ticket="auto:old",name="old.jpg",state="done",destination="content://media/external/images/media/59")
        val dao=db.studioDao()
        val edit=PhotoEdit(source,malformed,2L,1L,4,true)
        dao.put(edit)
        listOf(queued,running,done).forEach{check(dao.insert(it)!=-1L)}
        db.close()
        val reopened=database()
        val active=store(reopened)
        try{
            active.recoverCapturedSources()
            val disk=reopened.studioDao()
            suspend fun failed(row:StudioJob){
                val outcome=withTimeout(12000L){
                    while(disk.job(row.ticket)?.state!="failed")delay(15)
                    checkNotNull(disk.job(row.ticket))
                }
                check(outcome.failure.contains("source"))
                check(outcome.copy(state=row.state,failure="")==row)
            }
            failed(queued)
            failed(running)
            disk.retry(queued.ticket)
            active.resumeJobs()
            failed(queued)
            check(disk.get(source)==edit)
            check(disk.result(done.destination)==done)
            check(journal.verify(entry){} && original.readBytes().contentEquals(entry.source.readBytes()))
            check(!journal.admitted49(entry))
            check(journal.pending().single()==entry)
            println("RETIRE196 queued=failed retry=failed running=failed reservation=preserved done=untouched journal=pending")
        }finally{active.editorScope.coroutineContext.job.cancelAndJoin();reopened.close()}
    }
}
