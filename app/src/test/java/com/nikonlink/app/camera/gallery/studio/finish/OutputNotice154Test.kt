package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.camera.gallery.*
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class OutputNotice154Test {
    private val app=RuntimeEnvironment.getApplication()
    private val p=app.getSharedPreferences("studio",Context.MODE_PRIVATE)
    private val png=ExportLayer(format=StillFormat129.PNG,sizeMode=SizeMode.SOURCE)
    private val jpeg=CameraFile(81,"DSC_0801.JPG",19_100,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
    private val raw=CameraFile(82,"DSC_0801.NEF",43_200,0xB103,1,CameraFileFormat.RAW,1734000000000L)
    private fun open(db:NLinkDatabase)=FinishStore(app,AppSettings(app)).also{it.database=db;it.editorScope.cancel()}
    private fun plan(rc:FinishRecipe?,delivery:AutoDelivery11,files:List<CameraFile> = listOf(jpeg,raw))=
        planCameraIntake(CameraIntakeOrigin.CAPTURE,files,false,true,AutoOutput.Mode.JPEG,rc,"DCIM","camera",delivery=delivery)
    @Test fun actualBlankAndMissingSource() {
        val conf=AutoStudio(enabled=true,output=ExportLayer(pendingOutput154=true))
        for(src in StudioSource.entries){
            val cfg=conf.copy(source=src)
            val rc=cfg.recipe(FinishRecipe(),null)
            val q=plan(rc,AutoDelivery11.LEGACY)
            println("source="+src+" available="+(rc!=null)+" outputs="+q.outputs.keys+" tickets="+q.outputs.filterValues{it.studioQueue}.keys)
            if(src==StudioSource.CURRENT || src==StudioSource.ORIGINAL){
                check(q.outputs.getValue(82).studioQueue)
            }else{
                check(q.outputs.keys==setOf(81) && q.outputs.getValue(81).preserveOriginal)
                check(plan(cfg.copy(fixed=FinishRecipe()).recipe(FinishRecipe(),FinishRecipe()),AutoDelivery11.LEGACY).outputs.getValue(82).studioQueue)
            }
        }
    }
    @Test fun missingChoiceAndFormatNeverForgeAnEdit(){
        check(p.edit().clear().putString("studio_output","{").putString("studio_source","FIXED").putBoolean("studio_enabled",true).commit())
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val s=open(db)
        try {
            check(s.captureSnapshot11().second!!.first==null)
            check(s.status.value.warning.contains("需要 NEF 时请从相机卡补收"))
            val contradictory=jpeg.copy(fileName="bad.NEF")
            val rc=FinishRecipe(export=ExportLayer(pendingOutput154=true))
            check(plan(rc,AutoDelivery11.LEGACY,listOf(contradictory)).files.isEmpty())
        }finally{s.pipeline.shutdown();db.close()}
    }
    private inner class Camera(d:AutoDelivery11, rc:FinishRecipe):CaptureReadPort{
        override val wire=IntakeWire(IntakeChannel.USB,1)
        var now=1L
        var cfg=UsbChoice45(5,CameraIntakeChoice11(rc,d,AutoOutput.Mode.JPEG,"DCIM"))
        val files=linkedMapOf<Int,CameraFile>()
        val info=mutableListOf<String>()
        val shots=mutableListOf<String>()
        val monitor=UsbIntakeMonitor(wire,this,{now},{cfg},{true},notice={info+=it}){batch,first,valid->
            check(valid())
            val out=planCameraIntake(CameraIntakeOrigin.CAPTURE,batch,true,first.generation!=null,
                first.output.mode,first.output.recipe,first.output.destination,"test",delivery=first.output.delivery)
            out.outputs.forEach{(id,p)->shots+="$id:"+if(p.studioQueue) "ticket" else "retain"}
        }
        private fun vec(ids:Collection<Int>)=ByteBuffer.allocate(4+4*ids.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(ids.size).also{b->ids.forEach{b.putInt(it)}}.array()
        override suspend fun storages()=vec(listOf(1))
        override suspend fun objects(storage:Int)=vec(files.keys)
        override suspend fun photo(handle:Int)=files[handle]
        suspend fun scan(delta:Long=1800){now+=delta;monitor.scan()}
        suspend fun accept(f:CameraFile){files[f.handle]=f;scan();scan()}
    }
    @Test fun observeLateNef()=runBlocking {
        for(pending in listOf(true,false))for(d in listOf(AutoDelivery11.LEGACY,AutoDelivery11.FULL,AutoDelivery11.QUICK)){
            val rc=FinishRecipe(export=if(pending) ExportLayer(pendingOutput154=true) else png)
            val c=Camera(d,rc)
            c.scan()
            c.accept(jpeg)
            c.cfg=c.cfg.copy(output=c.cfg.output.copy(recipe=FinishRecipe(export=png)))
            c.accept(raw)
            c.scan()
            println("late NEF, waiting="+pending+" role="+d+" delivered="+c.shots+" notices="+c.info)
            if(pending){
                check(c.shots==listOf("81:ticket"))
                check(c.info.any{it.contains("补收 NEF")})
            }
            if(!pending && d!=AutoDelivery11.QUICK)check(c.shots.last()=="82:ticket")
        }
    }
}
