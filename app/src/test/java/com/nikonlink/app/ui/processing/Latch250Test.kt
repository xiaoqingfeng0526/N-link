package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class Latch250Test {
    private fun exposure(v:Float)=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=v))))
    private val r=exposure(1.25f)
    private val f=LiveFrame(RapidPreviewLab.Frame("gallery","fixture","gpu-live",1280,853,1L,8L),r,4L,false)
    @Test fun onlyAlreadyOfferedRawExposure(){
        assertTrue(f.observe250(true,exposure(1.35f)))
        assertFalse(f.observe250(false,r))
        assertFalse(f.observe250(true,null))
        assertFalse(f.copy(settled=true).observe250(true,r))
        assertFalse(f.copy(frame=f.frame.copy(route="gpu-release")).observe250(true,r))
    }
    @Test fun noPostCheckForChangedTools(){
        for(other in listOf(r.copy(color=r.color.copy(source=ColorSource.CUBE)),
            r.copy(export=r.export.copy(ultraHdr=true)),
            r.copy(color=r.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE)),
            r.copy(color=r.color.copy(portrait=PortraitLayer("textured","1","c".repeat(64),.6f))))){
            assertFalse(f.observe250(true,other))
            assertFalse(f.copy(recipe=other).observe250(true,r))
        }
    }
}
