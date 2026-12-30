package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.*
import org.junit.Assert.*
import org.junit.Test

/** Same source and recipe do not imply the same held analysis. */
class RawPublic158Test {
    @Test fun onlyCurrentBorrowOfThisExactOwner() {
        val key=FrameKey("a".repeat(64),64,48,1,"none","neutral")
        val epoch=PortraitHost.exportModelGeneration12()
        fun owner()=PortraitHost.Session(null,object:PreparedPortrait {
            override val frame=key
            override val algorithm=Algorithm("textured","r","b".repeat(64),0)
            override val faces=emptyList<Face>()
            override fun render(request:RenderRequest):Status=error("Not a render")
            override fun close()=Unit
        },key,Outcome.READY,modelEpoch12=epoch)
        owner().use { a ->
            owner().use { b ->
                val view=a.borrowExport120({},{})
                view.use {
                    assertTrue(view.borrows158(a,epoch))
                    assertFalse(view.borrows158(b,epoch))
                    assertFalse(view.borrows158(a,epoch+1))
                    assertFalse(a.borrows158(a,epoch))
                }
                assertFalse(view.borrows158(a,epoch))
                val second=a.borrowExport120({},{})
                second.use {
                    a.close()
                    assertFalse(second.borrows158(a,epoch))
                }
            }
        }
    }
}
