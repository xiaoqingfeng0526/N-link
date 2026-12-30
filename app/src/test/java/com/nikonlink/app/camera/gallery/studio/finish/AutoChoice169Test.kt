package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class AutoChoice169Test {
    private val jpg=ExportLayer()
    private val png=jpg.copy(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
    @Test fun explicitChoices() {
        val base=AutoStudio(delivery=AutoDelivery11.QUICK,output=png)
        assertEquals(OutputHold154.MESSAGE,base.copy(output=jpg.copy(pendingOutput154=true)).outputConflict169())
        assertTrue("JPEG" in base.outputConflict169()!!)
        assertTrue("原尺寸" in base.copy(delivery=AutoDelivery11.FULL,output=png.copy(sizeMode=SizeMode.SOCIAL)).outputConflict169()!!)
        assertTrue("SDR" in base.copy(delivery=AutoDelivery11.BOTH,output=png.copy(ultraHdr=true)).outputConflict169()!!)
        assertNull(base.copy(delivery=AutoDelivery11.FULL).outputConflict169())
        assertNull(base.copy(delivery=AutoDelivery11.BOTH).outputConflict169())
        assertNull(base.copy(delivery=AutoDelivery11.LEGACY).outputConflict169())
        assertNull(base.copy(output=jpg).outputConflict169())
        assertEquals(StillFormat129.PNG,base.output.format)
        assertEquals(AutoDelivery11.QUICK,base.delivery)
    }
    @Test fun oldConflictMayTurnOffOrRecoverButNotRestartOrCreateNewConflict() {
        val legacy=AutoStudio(delivery=AutoDelivery11.QUICK,output=png,enabled=true)
        val off=legacy.copy(enabled=false)
        val good=legacy.copy(delivery=AutoDelivery11.BOTH)
        assertNull(legacy.outputChangeConflict169(off))
        assertNull(legacy.outputChangeConflict169(legacy.copy(output=png.copy(toDownloads=true))))
        assertNotNull(off.outputChangeConflict169(legacy))
        assertNotNull(good.outputChangeConflict169(legacy))
        assertNull(legacy.outputChangeConflict169(good))
        val jpgOnly=legacy.copy(output=jpg)
        assertNull(legacy.outputChangeConflict169(jpgOnly))
        assertNotNull(jpgOnly.outputChangeConflict169(legacy))
        val damaged=legacy.copy(output=jpg.copy(pendingOutput154=true))
        assertNull(damaged.outputChangeConflict169(damaged.copy(delivery=AutoDelivery11.FULL)))
        assertEquals(OutputHold154.MESSAGE,damaged.outputChangeConflict169(good))
    }
}
