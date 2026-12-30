package com.nikonlink.app.camera.gallery

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class IntakePngRoom132Test {
    private val jpeg=CameraFile(81,"DSC_0801.JPG",19_100,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
    private val raw=CameraFile(82,"DSC_0801.NEF",43_200,0xB103,1,CameraFileFormat.RAW,1734000000000L)
    private val png=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
    private lateinit var db:NLinkDatabase
    private val dao get()=db.studioDao()
    @Before fun start(){
        db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun close(){db.close()}

    private fun jobs(strategy:AutoDelivery11,output:ExportLayer=png):List<com.nikonlink.app.shared.data.StudioJob>{
        val recipe=AutoStudio(enabled=true,output=output,delivery=strategy).recipe(FinishRecipe(),null)!!
        val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(raw,jpeg),true,true,
            AutoOutput.Mode.BOTH,recipe,"DCIM","camera",delivery=strategy)
        return plan.files.flatMap{f->
            val p=plan.outputs.getValue(f.handle)
            val r=p.recipe?:return@flatMap emptyList()
            val source="file:///private/"+f.fileName
            val group=p.pairedDeliveryGroup?:CaptureVersions11.hash(f.fileName)
            when(p.delivery){
                AutoDelivery11.LEGACY->listOf(dao.enqueueReceipt(source,f.fileName,r,true,group))
                else->dao.enqueueCaptureVersions(source,f.fileName,group,FinishJson.toJson(r).toString(),
                    r,p.delivery.name,p.pairedDeliveryGroup!=null)
            }
        }
    }
    @Test fun legacyIsFrozenSourceAndNeverNormalizesInvalidSocial(){
        val valid=jobs(AutoDelivery11.LEGACY).single()
        assertEquals(raw.fileName,valid.name)
        assertEquals(png,valid.value().export)
        valid.value().checkStill129(valid.name,false,true)
    }
    @Test fun invalidLegacySocialRefuses(){
        val bad=jobs(AutoDelivery11.LEGACY,png.copy(sizeMode=SizeMode.SOCIAL)).single()
        assertEquals(SizeMode.SOCIAL,bad.value().export.sizeMode)
        assertThrows(BaseColorUnavailable::class.java){bad.value().checkStill129(bad.name,false,true)}
    }
    @Test fun BOTHMakesSocialQuickJpegAndSourcePng(){
        val rows=jobs(AutoDelivery11.BOTH)
        assertEquals(2,rows.size)
        val (q,f)=rows
        assertEquals(jpeg.fileName,q.name)
        assertEquals(raw.fileName,f.name)
        assertEquals(StillFormat129.JPEG,q.value().export.format)
        assertEquals(SizeMode.SOCIAL,q.value().export.sizeMode)
        assertEquals(png,f.value().export)
        assertTrue(CaptureVersions11.quick(q.ticket))
        assertTrue(CaptureVersions11.full(f.ticket))
        assertEquals(CaptureVersions11.group(q.ticket),CaptureVersions11.group(f.ticket))
        assertEquals(q,dao.next())
        dao.finish(q,"content://test/1")
        assertEquals(f,dao.next())
        f.value().checkStill129(f.name,false,true)
    }
}
