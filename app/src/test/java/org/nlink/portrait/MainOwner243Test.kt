package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class MainOwner243Test {
    private val frame=FrameKey("a".repeat(64),1919,1125,1,"optics-off",PortraitHost.ANALYSIS)
    private fun effect(id:String)=PortraitHost.algorithms.single{it.id==id}.let {
        PortraitLayer(it.id,it.revision,it.modelPackSha256,.85f,Target.MAIN_FACE)
    }
    private fun regions()=listOf(Rect(81,339,254,512),Rect(891,111,1064,284)).mapIndexed{i,r->
        Faces.Region(r,ByteArray(r.width()*r.height()),.99f,i)
    }
    private fun plan(layer:PortraitLayer,joined:Boolean=false) =
        OriginalPortrait.plan24(layer,if(joined)frame else null,1280,750,regions(),1919,1125)
    private fun saved(layer:PortraitLayer)=FinishJson.toJson(ColorLayer(portrait=layer))
    private fun reopen(layer:PortraitLayer)=requireNotNull(FinishJson.readColorLayer(saved(layer)).portrait)

    @Test fun nativeOwnerIsStableWithOrWithoutBody() {
        val preview=PixelMasterEngine.catalog24(frame,1280,750,regions())
        assertEquals(listOf(67600,67860),preview.map{it.bounds.width*it.bounds.height})
        for(id in listOf("textured","neutral_gray")){
            val source=effect(id)
            val one=source.switchNative243()
            assertEquals(source,one.switchNative243())
            val both=PortraitLayer.combine(listOf(one,effect("body_skin_unify")))!!
            assertEquals(listOf(1,1),plan(reopen(both),true).steps.map{it.single().id})
            val restored=reopen(both).removeStep199(both.steps.last())!!
            assertEquals(one,restored)
            assertEquals(1,plan(restored).steps.single().single().id)
            assertEquals(1,plan(restored,true).steps.single().single().id)
            assertEquals(listOf(0,1),plan(one.copy(target=Target.ALL_RELIABLE)).steps.single().map{it.id})
        }
    }

    @Test fun explicitSelectionIsStillAnchoredAndKeepsProjectedRuleForAutomatic() {
        val base=effect("textured").switchNative243()
        val people=PixelMasterEngine.catalog24(frame,1280,750,regions())
        val left=base.select183(frame.sourceSha256,people,listOf(0))
        val restored=reopen(left)
        assertEquals(left,restored)
        assertEquals(6,saved(left).getJSONObject("portrait").getInt("schema"))
        assertEquals(0,plan(restored,true).steps.single().single().id)
        assertThrows(IllegalArgumentException::class.java){restored.checkFaces183(frame.sourceSha256,people.drop(1))}
        assertThrows(IllegalArgumentException::class.java){restored.checkFaces183("b".repeat(64),people)}
        assertEquals(1,plan(restored.forAuto()).steps.single().single().id)
        assertEquals(left.copy(minFacePercent=9),reopen(left.copy(minFacePercent=9)))
    }

    @Test fun oldChoiceIsStableAndMalformedRecordsCannotChangeIdentity() {
        val old=effect("textured").copy(nativeTexture=true)
        val fresh=effect("textured").switchNative243()
        assertEquals(0,plan(reopen(old)).steps.single().single().id)
        assertEquals(1,plan(reopen(old.copy(minFacePercent=1))).steps.single().single().id)
        assertEquals(1,saved(old).getJSONObject("portrait").getInt("schema"))
        assertEquals(5,saved(fresh).getJSONObject("portrait").getInt("schema"))
        assertNotEquals(saved(old).toString(),saved(fresh).toString())
        val bad=saved(fresh)
        bad.getJSONObject("portrait").put("nativeTexture",false)
        assertThrows(IllegalArgumentException::class.java){FinishJson.readColorLayer(bad)}
        bad.getJSONObject("portrait").put("nativeTexture",true).put("schema",6)
        assertThrows(IllegalArgumentException::class.java){FinishJson.readColorLayer(bad)}
    }
}
