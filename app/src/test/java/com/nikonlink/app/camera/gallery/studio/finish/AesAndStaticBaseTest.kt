
package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [34],
    application = android.app.Application::class)
class AesAndStaticBaseTest {
    private val h="a".repeat(64)
    private val s="b".repeat(64)
    @Test fun legacyPayloadMigratesBesidePhotographyAndKeepsItsScope() {
        for(locked in listOf(false,true)){
            val data=JSONObject().put("source","CUBE").put("cubePath","photo.cube").put("cubeSha256","c".repeat(64))
                .put("adaptive",JSONObject().put("schema",1).put("path","old.cube").put("sha",h)
                    .put("photoSha",s).put("strength",.38).put("locked",locked))
            val color=FinishJson.readColorLayer(data)
            assertEquals("photo.cube",color.cubePath)
            assertEquals(.38f,color.staticBase!!.amount,0f)
            assertEquals(s,color.staticBase.sourceDigest)
            assertEquals(if(locked)StaticBaseScope.PORTABLE else StaticBaseScope.SOURCE,color.staticBase.scope)
            val json=FinishJson.toJson(color)
            assertFalse(json.has("adaptive"))
            assertEquals(color,FinishJson.readColorLayer(json))
            assertEquals(locked,AutoStudio(true).recipe(FinishRecipe(color=color),null)!!.color.staticBase!=null)
        }
    }
    @Test fun malformedLegacyDoesNotLoseOtherEditsOrBecomeNeutral() {
        val d=JSONObject().put("source","CUBE").put("cubePath","retain.cube")
            .put("adaptive",JSONObject().put("schema",99).put("secretOldField","retain"))
        val r=FinishJson.readColorLayer(d)
        assertEquals("retain.cube",r.cubePath)
        assertTrue(r.staticBase!!.active)
        assertTrue(r.staticBase.retainedRecord!!.contains("secretOldField"))
        assertNotNull(r.staticBase.forOtherPhoto())
        assertEquals(r,FinishJson.readColorLayer(FinishJson.toJson(r)))
    }
    @Test fun inheritedMissingDigestAndUnsafeFileRejectInsteadOfNoOp() {
        val root=java.nio.file.Files.createTempDirectory("nlink-static-unit").toFile()
        val source=File(root,"shape.cube")
        try {
            val ref=StaticColorBase(source.path,h,s,1f,StaticBaseScope.SOURCE)
            val missing=runCatching{StaticColorAssets.read(root,ref)}.exceptionOrNull() as BaseColorUnavailable
            assertEquals(BaseColorUnavailable.Reason.STATIC_MISSING,missing.reason)
            source.writeText("changed")
            val changed=runCatching{StaticColorAssets.read(root,ref)}.exceptionOrNull() as BaseColorUnavailable
            assertEquals(BaseColorUnavailable.Reason.STATIC_DIGEST,changed.reason)
        } finally { source.delete();root.delete() }
    }
    @Test fun strengthUsesUnclippedIntermediateAndGlobalPixelCentres() {
        assertEquals(.65f,AesRender.blend(.60f,1.20f,.20f,.5f,.5f),1e-6f)
        val grid=FloatArray(12*4*4*4){q->val i=q%64; (i%4+i/4%4*10+i/16*100).toFloat() }
        val knots=FloatArray(3*2){(it%2).toFloat()}
        val a=AesCoefficients(knots,FloatArray(12),grid,2,4,4,4)
        assertEquals(120f,AesRender.sampleAbsolute(a,0,4,3,12,10,.40f),1e-5f)
        assertEquals(110f,AesRender.sampleAbsolute(a,0,0,0,5,4,.40f),1e-5f)
        val whole=IntArray(12){i->0xff000000.toInt() or (i*0x10101+0x338080)}
        val crop=whole.copyOfRange(4,9)
        val settings=AesLook(AesStyle.FLUX.wireId,.5f,.5f)
        AesRender.row(whole,a,settings,0,3,12,10)
        AesRender.row(crop,a,settings,4,3,12,10)
        assertArrayEquals(whole.copyOfRange(4,9),crop)
    }
    @Test fun zeroStrengthBypassesWithoutPixelRoundingAndLocalZeroIgnoresGrid() {
        val original=intArrayOf(0x010258ee,0xffffffff.toInt(),0xdc293412.toInt())
        val neutral=AesCoefficients(FloatArray(6){(it%2).toFloat()},FloatArray(12),FloatArray(12*8){9f},2,2,2,2)
        val direct=original.clone()
        AesRender.row(direct,neutral,AesLook(AesStyle.FLUX.wireId,0f,1f),0,0,3,1)
        assertArrayEquals(original,direct)
        AesRender.row(direct,neutral,AesLook(AesStyle.FLUX.wireId,1f,0f),0,0,3,1)
        assertArrayEquals(original,direct)
    }
    @Test fun hostViewKeepsAspectAndHistogramPreNormalized() {
        val v=AesPreprocess.make(7,3){_,row->row.fill(0xff804000.toInt())}
        assertEquals(256,v.width);assertEquals(110,v.height)
        assertEquals(128f/255,v.summary[0],.000002f)
        assertEquals(64f/255,v.summary[1],.000002f)
        assertEquals(1f,v.summary[6+8],0f)
        assertEquals(1f,v.summary[6+16+4],0f)
        assertEquals(1f,v.summary[6+32],0f)
    }
}

