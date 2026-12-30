package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawGpu194Test {
    @get:Rule val temp=TemporaryFolder()
    private val enabled=BuildConfig.BUILD_TYPE=="preview"
    private val edit=DevelopColor().with(MixerColor.BLUE,DevelopHsl(16f,27f,-8f))
    @Test fun requiresOneLocalOptIn() {
        val target=File(temp.root,"finish-raw-graph-frame")
        assertEquals(0,RawGpu194.arm(target))
        val audit=temp.newFile("raw-tail194-audit")
        assertEquals(if(enabled)1 else 0,RawGpu194.arm(target))
        temp.newFile("raw-tail194-live")
        assertEquals(0,RawGpu194.arm(target))
        check(audit.delete())
        assertEquals(if(enabled)2 else 0,RawGpu194.arm(target))
        assertEquals(0,RawGpu194.arm(File(temp.root,"other")))
    }

    @Test fun rejectsOverflowAndUnfundedBand() {
        val heap=8L*8288*96+(3L shl 20)
        assertNull(RawGpu194.plan(Int.MAX_VALUE,Int.MAX_VALUE,edit,Long.MAX_VALUE,2))
        assertNull(RawGpu194.plan(8288,96,edit,heap-1,2))
        val p=RawGpu194.plan(8288,96,edit,heap,2)
        if(!enabled){ assertNull(p);return }
        requireNotNull(p)
        assertEquals(8288*96,p.cells)
        assertEquals(heap,p.heap)
    }

    @Test fun unsupportedColorDoesNotLaunch() {
        assertNull(RawGpu194.plan(6064,96,DevelopColor(),Long.MAX_VALUE,2))
        assertNull(RawGpu194.plan(6064,96,edit.copy(monochrome=true),Long.MAX_VALUE,1))
        assertNull(RawGpu194.plan(6064,96,edit,Long.MAX_VALUE,0))
        assertNull(RawGpu194.plan(6064,96,edit,Long.MAX_VALUE,3))
    }
}
