package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class GrainGrid23Test {
    private fun grid(sw:Int,sh:Int,w:Int,h:Int,size:Float=30f)=
        GrainGrid23.forRaster(sw,sh,w,h,size)?.let{it.width to it.height}

    @Test fun originalLatticeWhenProxyRoundsATieToEven() {
        assertEquals(640 to 427,grid(6000,4000,1280,853))
        assertEquals(427 to 640,grid(5504,8256,853,1280))
        assertNull(grid(6000,4000,720,480))
        assertNull(grid(5504,8256,480,720))
        assertNull(grid(4096,4096,1280,1280))
        assertNull(grid(6144,4096,1280,853,20f))
        assertEquals(1600 to 1067,grid(6000,4000,1280,853,0f))
    }

    @Test fun invalidRasterAndUnsupportedGeometryKeepLegacy() {
        assertNull(grid(6000,4000,853,1280))
        assertNull(grid(6000,4000,1280,854))
        assertNull(grid(6000,4000,1280,720))
        assertNull(grid(6000,4000,1024,683))
        assertNull(grid(0,4000,1280,853))
        assertNull(grid(6000,4000,1280,853,Float.NaN))
        assertNull(grid(9000,6000,1280,853))
    }

    @Test fun explicitAndSourceOnly() {
        assertFalse(GrainGrid23.probe)
        val base=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE))
        assertFalse(GrainGrid23.eligible(base))
        val r=base.copy(color=ColorLayer(finishing=DevelopFinish(grain=12f)))
        assertTrue(GrainGrid23.eligible(r))
        assertFalse(GrainGrid23.eligible(r.copy(export=ExportLayer(sizeMode=SizeMode.SOCIAL))))
        assertFalse(GrainGrid23.eligible(r.copy(photoCrop=PhotoCrop(left=.1f))))
        assertFalse(GrainGrid23.eligible(r.copy(color=ColorLayer(finishing=DevelopFinish(grain=12f,bloom=1f)))))
    }
}
