package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.File
import java.nio.IntBuffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoChannel248Test {
    @get:Rule val temp=TemporaryFolder()
    private val color=ColorLayer(aes=AesLook("firered_edit_v1p1",.7f,.85f),
        adjust=Adjust(basic=BasicAdjust(exposure=.18f,shadows=28f,highlights=-38f)))
    private val recipe=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private fun scope(r:FinishRecipe,actual:Boolean=true,c:FinishRecipe=r.copy(color=r.color.afterRawExposureAndBalance()))=
        RawSpool145.channelScope248(r,c,actual)
    private fun arm(dir:File=temp.newFolder(),idle:Boolean=true,strict:Boolean=false)=
        RawAes147(2).also{it.strict229=strict;it.configure246(dir,idle)}
    @Test fun actualAndDeclaredJpegRequiredAndAllStylesAllowed(){
        assertFalse(RawSpool145(2).plainJpeg248)
        for(style in AesStyle.entries)for(strength in listOf(.01f,.55f,1f))for(local in listOf(0f,.2f,1f)){
            val r=recipe.copy(color=color.copy(aes=AesLook(style.wireId,strength,local)))
            assertTrue(scope(r))
        }
        val png=recipe.copy(export=recipe.export.copy(format=StillFormat129.PNG))
        assertFalse(scope(recipe,false))
        assertFalse(scope(png))
        assertFalse(scope(recipe,c=png))
        assertFalse(scope(png,c=recipe))
    }
    @Test fun noDormantOrDeclaredPortraitNoMissingGuideOrHdr(){
        val invalid=listOf(recipe.copy(export=recipe.export.copy(ultraHdr=true)),
            recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOCIAL)),
            recipe.copy(color=color.copy(adjust=Adjust())),
            recipe.copy(color=color.copy(aes=null)),
            recipe.copy(color=color.copy(aes=AesLook("unknown"))),
            recipe.copy(color=color.copy(aes=color.aes!!.copy(strength=0f))),
            recipe.copy(color=color.copy(aes=color.aes!!.copy(localStrength=Float.NaN))),
            recipe.copy(color=color.copy(aes=color.aes!!.copy(localStrength=1.01f))))+
            listOf(0f,.9f).map{recipe.copy(color=color.copy(portrait=PortraitLayer("textured","old","a".repeat(64),it)))}
        invalid.forEach{
            assertFalse(scope(it))
            assertFalse(scope(recipe,c=it))
        }
    }
    @Test fun explicitReferenceAndAnyConflictKeepAllChannels(){
        if(BuildConfig.BUILD_TYPE!="preview")return
        for(n in 0..7){
            val d=temp.newFolder()
            listOf("raw-channel246-audit","raw-channel246","raw-channel246-control").forEachIndexed{i,v->
                if((n and (1 shl i))!=0)assertTrue(File(d,v).createNewFile())
            }
            val t=arm(d)
            assertEquals(when(n){0,2->2;1->1;else->0},t.mode246)
            assertEquals(n==0,t.auto248)
            assertEquals(0,arm(d,strict=true).mode246)
        }
        assertEquals(0,arm(idle=false).mode246)
        val invalid=temp.newFolder()
        assertTrue(File(invalid,"raw-channel246-control").mkdir())
        assertEquals(0,arm(invalid).mode246)
    }
    @Test fun liveSignalRestoresFullOracleUntilTicketCloses(){
        if(BuildConfig.BUILD_TYPE!="preview")return
        val a=AesCoefficients(FloatArray(99){(it%33)/32f},FloatArray(12),FloatArray(12*8*16*16))
        val repair=AesRender.QuantizedBoundaryRepair(a,color.aes!!,0,1,4,1)
        // High byte 9 marks blue only. Deliberately poison green to detect continued
        // selective processing after READY without relying on telemetry or marker files.
        val exact=repair.pixelAt(-1,0,0)
        val wrong=exact xor 0xff00
        fun got(t:RawAes147,y:Int,probe:Boolean=false):Int {
            val p=intArrayOf(0x09000000 or (wrong and 0xffffff))
            assertEquals(1L,t.repair246(repair,IntBuffer.wrap(intArrayOf(-1)),p,0,1,1,y,probe){})
            return p.single()
        }
        for(pressure in QueuedMonitorPressure.entries.filter{it!=QueuedMonitorPressure.PASSIVE}){
            arm().use{t->
                assertEquals(wrong,got(t,0))
                t.pressure248(pressure)
                assertTrue(t.yielded248)
                assertEquals(exact,got(t,1))
                assertEquals(exact,got(t,1,true))
                t.pressure248(QueuedMonitorPressure.PASSIVE)
                assertEquals(exact,got(t,2))
                assertEquals(2L,t.full248)
                assertThrows(java.util.concurrent.CancellationException::class.java){
                    t.repair246(repair,IntBuffer.wrap(intArrayOf(-1)),intArrayOf(0),0,1,1,0,false){
                        throw java.util.concurrent.CancellationException()
                    }
                }
                assertEquals(2L,t.full248)
            }
        }
        arm().use{assertFalse(it.yielded248); assertEquals(wrong,got(it,0))}
    }
}
