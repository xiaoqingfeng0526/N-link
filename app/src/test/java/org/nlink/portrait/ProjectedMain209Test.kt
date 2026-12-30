package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.OriginalPortrait
import com.nikonlink.app.camera.gallery.studio.finish.PortraitHost
import com.nikonlink.app.camera.gallery.studio.finish.PortraitLayer
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class ProjectedMain209Test {
    @Test fun positiveThresholdUsesOriginalProjectionBeforeExclusionAndZeroPreservesLegacy() {
        val found=listOf(
            Faces.Region(Rect(81,339,254,512),ByteArray(173*173),.94f,0,Guides208.Box(47f,55f,640,375)),
            Faces.Region(Rect(891,111,1064,284),ByteArray(173*173),.95f,1,Guides208.Box(51f,58f,640,375)))
        val sha="a".repeat(64)
        val frame=FrameKey(sha,1919,1125,1,"optics-off",PortraitHost.ANALYSIS)
        val m=PortraitHost.algorithms.single{it.id=="textured"}
        val layer=PortraitLayer(m.id,m.revision,m.modelPackSha256,.8f,Target.MAIN_FACE,nativeTexture=true)
        fun pick(p:PortraitLayer,joined:Boolean=false)=OriginalPortrait.plan24(p,if(joined)frame else null,1280,750,found,1919,1125).steps.single()
        assertEquals(0,pick(layer).single().id)
        assertEquals(1,pick(layer,true).single().id)
        for(percent in listOf(1,13,14,30)){
            val positive=layer.copy(minFacePercent=percent)
            assertEquals(1,pick(positive).single().id)
            assertEquals(pick(positive,true),pick(positive))
            assertEquals(found,pick(positive.copy(target=Target.ALL_RELIABLE)))
            assertEquals(0,pick(positive.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(0))).single().id)
        }
        assertFalse(found[0].permits208(1919,1125,13))
        assertTrue(found[1].permits208(1919,1125,13))
    }
}
