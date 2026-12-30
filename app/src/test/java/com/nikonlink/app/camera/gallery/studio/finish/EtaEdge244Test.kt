package com.nikonlink.app.camera.gallery.studio.finish
import android.content.Context
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class,manifest=Config.NONE)
class EtaEdge244Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val prefs get()=ctx.getSharedPreferences("local-shot-estimates-240",Context.MODE_PRIVATE)
    private val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL,jpegQuality=94)).let {
        it.copy(color=it.color.copy(portrait=PortraitLayer("textured","1","a".repeat(64),.7f)))
    }
    private fun p(n:Int=1,model:String?="Z8")=ShotProfile244().apply{
        setSource("NIKON",model,8280,5520);observedFaces(n)
    }
    private fun ShotTime240.add(ms:Long,p:ShotProfile244)=saved(r,true,"no-file.nef",2560,1707,ms,true,p)
    private fun ShotTime240.forecast()=forecast(r,AutoDelivery11.QUICK)

    @Test fun boundedAndPrivate(){
        val x=ShotTime240(ctx)
        repeat(55){x.saved(r,true,"private.nef",100000,100000,86400000L,true,p(it%3,"FAKE-BODY"))}
        val raw=prefs.all.values.single().toString()
        assertFalse(raw.contains("private"));assertFalse(raw.contains("FAKE-BODY"))
        assertEquals(48,raw.lines().size)
        println("rows=48 chars="+raw.length+" bytes="+raw.toByteArray().size)
        assertTrue(raw.toByteArray().size<=8192)
        assertTrue(ShotTime240(ctx).forecast().contains("近 5 张"))
    }

    @Test fun unknownContextDoesNotPool(){
        val x=ShotTime240(ctx)
        for(profile in listOf(p(-1),p(1,null),ShotProfile244())){
            x.add(3000L,profile);x.add(6000L,profile)
            assertTrue(x.forecast().startsWith("约 6.0 秒"))
            assertTrue(x.forecast().endsWith("近 1 张"))
        }
    }
    @Test fun displayUnitsAndOrientationAndLatestFaceBucket(){
        val x=ShotTime240(ctx)
        x.add(99,p())
        assertTrue(x.forecast().startsWith("少于 0.1 秒"))
        x.add(101,ShotProfile244().apply{setSource("Nikon"," z8 ",5520,8280); observedFaces(1)})
        assertTrue(x.forecast().startsWith("约 0.1 秒"))
        assertTrue(x.forecast().endsWith("单脸 · 近 2 张"))
        x.add(7300,p(3));x.add(9100,p(2))
        assertTrue(x.forecast().startsWith("约 8.2 秒"))
        assertTrue(x.forecast().endsWith("多脸 · 近 2 张"))
    }
    @Test fun embeddedFallbackCannotOverwritePrimaryMetadata(){
        val x=ShotTime240(ctx)
        val file=java.io.File.createTempFile("synthetic244",".jpg",ctx.cacheDir)
        try{
            // A synthetically generated minimal JPEG. No device media involved.
            val a=android.graphics.Bitmap.createBitmap(4,4,android.graphics.Bitmap.Config.ARGB_8888)
            file.outputStream().use{assertTrue(a.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,it))}
            a.recycle()
            val e=ExifInterface(file.absolutePath)
            e.setAttribute(ExifInterface.TAG_MAKE,"NIKON")
            e.setAttribute(ExifInterface.TAG_MODEL,"Z8")
            e.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION,"8280")
            e.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION,"5520")
            e.setAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER,"secret-value")
            val m=ShotProfile244().apply{read(e);setSource("inner","wrong",1200,800);observedFaces(1)}
            x.add(1000,m);x.add(2000,p())
            assertTrue(x.forecast(),x.forecast().startsWith("约 1.5 秒"))
            assertFalse(prefs.all.toString().contains("secret-value"))
        }finally{file.delete()}
    }
    @Test fun taskLocalProfileDoesNotEscapeCancellation(){
        fun task(k:String)=FinishProgress47.begin(FinishPending47(k,k,k,true)).also{it.shot244=p()}
        val a=task("A");val b=task("B")
        FinishProgress47.rendering(a){
            assertSame(a,FinishProgress47.current())
            val failure=runCatching{FinishProgress47.rendering(b){
                assertSame(b,FinishProgress47.current())
                check(a.shot244!==b.shot244)
                throw java.util.concurrent.CancellationException()
            }}
            assertTrue(failure.exceptionOrNull() is java.util.concurrent.CancellationException)
            assertSame(a,FinishProgress47.current())
        }
        b.cancel();a.cancel()
        assertNull(FinishProgress47.current())
        assertTrue(prefs.all.isEmpty())
    }
}
