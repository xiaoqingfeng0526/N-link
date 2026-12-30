package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class FaceMinimum208Test {
    @Test fun exactBoundaryUsesUnpaddedShortSideInBothOrientations() {
        val fit=Guides208.Box(42f,40f,640,400)
        assertTrue(fit.permits(3200,2000,10))
        assertTrue(Guides208.Box(40f,42f,400,640).permits(2000,3200,10))
        assertFalse(Guides208.Box(Math.nextDown(40f),42f,400,640).permits(2000,3200,10))
        assertFalse(Guides208.Box(42f,Math.nextDown(40f),640,400).permits(3200,2000,10))
        assertFalse(Guides208.Box(Float.NaN,40f,640,400).permits(3200,2000,10))
        assertFalse(Guides208.Box(49f,40f,640,400).permits(3200,2000,11))
        assertFalse(Guides208.Box(41f,40f,640,401).permits(3200,2000,10))
    }
    @Test fun rawIdentityAndCopyKeepAllGuidesForBodyIsolation() {
        val raw=Guides208()
        val eye=floatArrayOf(110f,90f,18f,.91f)
        raw.add208(eye,Guides208.Box(18f,20f,640,400))
        raw.add208(eye.clone(),Guides208.Box(80f,60f,640,400))
        val copy=Guides208.copy208(raw)
        assertEquals(2,copy.size)
        assertNotSame(eye,copy[0])
        assertFalse(Guides208.allows(copy,0,1600,1000,10))
        assertTrue(Guides208.allows(copy,1,1600,1000,10))
        assertFalse(Guides208.allows(listOf(eye),0,1600,1000,1))
        assertTrue(Guides208.allows(listOf(eye),0,1600,1000,0))
    }
    @Test fun resolveBeforeFilteringKeepsRosterAndNeverFallsBackToAnotherPerson() {
        val sha="a".repeat(64)
        val frame=FrameKey(sha,640,400,1,"optics-off",PortraitHost.ANALYSIS)
        // Deliberately give the smaller detected face a larger retouch ROI.
        val regions=listOf(
            Faces.Region(Rect(20,20,230,230),ByteArray(210*210),.9f,0,Guides208.Box(32f,50f,640,400)),
            Faces.Region(Rect(390,25,500,135),ByteArray(110*110),.9f,1,Guides208.Box(42f,60f,640,400)))
        val roster=PixelMasterEngine.catalog24(frame,640,400,regions)
        val blocked=regions.filterNot{it.permits208(640,400,10)}.map{it.id}.toSet()
        assertEquals(setOf(0),blocked)
        val model=PixelMasterEngine().use{it.capabilities().single{a->a.id=="face_skin_unify"}}
        val layer=PortraitLayer(model.id,model.revision,model.modelPackSha256,.5f,minFacePercent=10)
        PixelMasterEngine.preparedField(frame,model,PortraitCore.Field(640,400),roster,min208=10,blocked208=blocked).use{field->
            fun planned(p:PortraitLayer)=PortraitPass24.plan(frame,listOf(field),p).single()
            assertEquals(listOf(1),planned(layer).faces.map{it.id})
            assertTrue(planned(layer.copy(target=Target.MAIN_FACE)).faces.isEmpty())
            assertTrue(planned(layer.select183(sha,roster,listOf(0))).faces.isEmpty())
            assertEquals(listOf(1),planned(layer.select183(sha,roster,listOf(0,1))).selection.faceIds)
            assertEquals(roster,field.faces)
            assertThrows(IllegalArgumentException::class.java){planned(layer.copy(minFacePercent=11))}
            assertThrows(IllegalArgumentException::class.java){planned(layer.copy(minFacePercent=0))}
        }
    }
}
