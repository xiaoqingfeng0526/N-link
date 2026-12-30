package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class,manifest=Config.NONE)
class ShotTime240Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
    private val full=AutoDelivery11.FULL
    private val wait="待首张完成"
    private fun sample()=ShotTime240(ctx)
    private fun ShotTime240.add(ms:Long,name:String="photo.nef",w:Int=6064,h:Int=4040)=saved(r,false,name,w,h,ms)
    @Test fun noTargetOrInventedTime() {
        val x=sample()
        x.add(0);x.add(2400,"bad");x.add(-1);x.add(1000,h=0)
        assertEquals(wait,x.forecast(r,full))
    }
    @Test fun persistedMedianIsLocalBoundedAndRobust() {
        val x=sample()
        for(i in listOf(1L,3000L,6000L,4800L,4100L,90000L))x.add(i)
        val value=sample().forecast(r.copy(meta=RecipeMeta("unused")),full)
        assertEquals("约 4.8 秒 · NEF → 24.5 MP · 近 5 张",value)
        val raw=ctx.getSharedPreferences("local-shot-estimates-240",Context.MODE_PRIVATE).all.toString()
        assertFalse(raw.contains("photo.nef"))
        assertFalse(raw.contains("unused"))
    }
    @Test fun outputAndInputCannotPolluteOtherMeasurements(){
        val x=sample()
        x.add(2000);x.add(5000,w=4040,h=6064)
        assertTrue(x.forecast(r,full).startsWith("约 3.5 秒"))
        x.add(6100,w=8280,h=5520)
        assertEquals("约 6.1 秒 · NEF → 45.7 MP · 近 1 张",x.forecast(r,full))
        x.add(2100,"a.JPG",8280,5520)
        assertEquals("约 2.1 秒 · JPEG → 45.7 MP · 近 1 张",x.forecast(r,full))
        assertEquals(wait,x.forecast(r.copy(export=r.export.copy(jpegQuality=50)),full))
        assertEquals(wait,x.forecast(r.copy(export=r.export.copy(format=StillFormat129.PNG)),full))
        assertEquals(wait,x.forecast(r.copy(color=r.color.copy(adjust=r.color.adjust.copy(basic=r.color.adjust.basic.copy(exposure=0.5f)))),full))
    }
    @Test fun twoDeliveriesUseTheirOwnNormalizedOutputs() {
        val x=sample()
        val q=r.copy(export=r.export.copy(sizeMode=SizeMode.SOCIAL))
        x.saved(q,true,"x.nef",1200,1800,1200)
        assertEquals(wait,x.forecast(r,full))
        assertEquals(wait,x.forecast(q,AutoDelivery11.LEGACY))
        x.add(10250)
        val both=x.forecast(q,AutoDelivery11.BOTH)
        assertTrue(both.startsWith("快速 约 1.2 秒"))
        assertTrue(both.contains("\n高画质 约 10.3 秒"))
    }
    @Test fun autoPageReadsActualDualQueueRecipesFromRoom(){
        val db=androidx.room.Room.inMemoryDatabaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val config=AutoStudio(enabled=true,source=StudioSource.CURRENT,output=r.export,delivery=AutoDelivery11.BOTH)
            val current=r.copy(color=r.color.copy(adjust=r.color.adjust.copy(basic=r.color.adjust.basic.copy(exposure=0.5f))))
            val frozen=requireNotNull(config.recipe(current,null))
            val dao=db.studioDao()
            val jobs=dao.enqueueCaptureVersions("content://test/frame","frame.nef",CaptureVersions11.hash("frame1"),
                FinishJson.toJson(frozen).toString(),frozen,config.delivery.name)
            assertEquals(2,jobs.size)
            val history=sample()
            for (ticket in jobs) {
                val job=requireNotNull(dao.job(ticket.ticket))
                val quick=CaptureVersions11.quick(job.ticket)
                history.saved(job.value(),quick,job.name,if(quick)1200 else 6064,if(quick)1800 else 4040,
                    if(quick)1100L else 4400L,embedded=quick)
            }
            val ui=requireNotNull(config.preview(current,null))
            assertEquals("快速 约 1.1 秒 · NEF内嵌JPEG → 2.2 MP · 近 1 张\n高画质 约 4.4 秒 · NEF → 24.5 MP · 近 1 张",
                sample().forecast(ui,config.delivery))
            assertEquals(wait,history.forecast(r,full))
        } finally { db.close() }
    }
    @Test fun quickNefEmbeddedAndRawDecodeAreSeparate(){
        val x=sample()
        val q=r.copy(export=r.export.copy(sizeMode=SizeMode.SOCIAL))
        x.saved(q,true,"x.NEF",1200,1800,1200,embedded=true)
        x.saved(q,true,"y.NEF",1200,1800,6700)
        assertEquals("约 6.7 秒 · NEF → 2.2 MP · 近 1 张",sample().forecast(r,AutoDelivery11.QUICK))
        x.saved(q,true,"z.NEF",1200,1800,1400,embedded=true)
        assertEquals("约 1.3 秒 · NEF内嵌JPEG → 2.2 MP · 近 2 张",sample().forecast(r,AutoDelivery11.QUICK))
    }
    @Test fun unreadableHistoryDoesNotBreakEditing(){
        val x=sample()
        x.add(5000)
        val prefs=ctx.getSharedPreferences("local-shot-estimates-240",Context.MODE_PRIVATE)
        prefs.edit().putString(prefs.all.keys.single(),"bad\nimport,PNG,9,7,90").apply()
        assertEquals(wait,x.forecast(r,full))
        x.add(3980)
        assertTrue(x.forecast(r,full).startsWith("约 4.0 秒"))
    }
}
