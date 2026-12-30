package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class,manifest=Config.NONE)
class Eta244Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL,jpegQuality=94)).let {
        it.copy(color=it.color.copy(portrait=PortraitLayer("textured","1","a".repeat(64),.7f)))
    }
    @Test fun sameOutputQuickMismatch() {
        val x=ShotTime240(ctx)
        fun check(t:Long,model:String,w:Int,h:Int,n:Int,expected:String){
            x.saved(r,true,"photo.nef",2560,1707,t,embedded=true,profile244=ShotProfile244().apply{setSource("NIKON",model,w,h); observedFaces(n)})
            val ui=x.forecast(r,AutoDelivery11.QUICK)
            println("$model w=$w n=$n t=$t -> $ui")
            assertTrue(ui,ui.contains(expected))
        }
        check(1200,"Z6II",6064,4040,0,"约 1.2 秒")
        check(12400,"Z8",8280,5520,1,"约 12.4 秒")
        check(14000,"Z8",8280,5520,1,"约 13.2 秒")
        check(3400,"Z8",8280,5520,0,"约 3.4 秒")
        check(1500,"Z6II",6064,4040,0,"约 1.4 秒")
    }
    @Test fun sameModelSameOutputsDifferentFaces(){
        val x=ShotTime240(ctx)
        fun record(t:Long,n:Int){
            val model="Z8";val w=8280;val h=5520
            x.saved(r,true,"capture.jpg",2560,1707,t,embedded=false,profile244=ShotProfile244().apply{setSource("NIKON",model,w,h); observedFaces(n)})
        }
        record(1600,0);record(14100,1)
        val ui=x.forecast(r,AutoDelivery11.QUICK)
        println("face workload -> "+ui)
        assertTrue(ui,ui.contains("约 14.1 秒"))
    }
    @Test fun sameModelSameOutputsDifferentSources(){
        val x=ShotTime240(ctx)
        fun record(t:Long,w:Int,h:Int){
            val model="Z8";val n=1
            x.saved(r,true,"capture.jpg",2560,1707,t,embedded=false,profile244=ShotProfile244().apply{setSource("NIKON",model,w,h); observedFaces(n)})
        }
        record(2600,4128,2752);record(12100,8280,5520)
        val ui=x.forecast(r,AutoDelivery11.QUICK)
        println("source resolution -> "+ui)
        assertTrue(ui,ui.contains("约 12.1 秒"))
    }
    @Test fun sameSizeSameOutputsDifferentBodies(){
        val x=ShotTime240(ctx)
        fun record(t:Long,model:String){
            val w=6000;val h=4000;val n=1
            x.saved(r,true,"capture.jpg",2560,1707,t,embedded=false,profile244=ShotProfile244().apply{setSource("NIKON",model,w,h); observedFaces(n)})
        }
        record(3600,"A");record(9100,"B")
        val ui=x.forecast(r,AutoDelivery11.QUICK)
        println("camera partition -> "+ui)
        assertTrue(ui,ui.contains("约 9.1 秒"))
    }
}
