package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiskGuard146Test {
    @get:Rule val dir=TemporaryFolder()

    @Test fun eachLiveSpoolKeepsItsOwnOutputAllowanceUntilClosed(){
        val w=8280
        val h=5520
        val bytes=4L*w*h
        val reserve=RawSpool145(2).reserve(bytes)
        val floor=512L shl 20
        val initial=floor+3L*bytes+reserve
        val open=GuidedBandTone::class.java.getDeclaredMethod("openSpool",Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Function0::class.java).apply{isAccessible=true}
        val checkpoint:()->Unit={}
        fun <T> own(space:Long,body:(RawSpool145)->T):T {
            val storage=object:File(dir.root.path){override fun getUsableSpace()=space}
            val token=RawSpool145(2)
            return GuidedBandTone(ColorLayer(),spoolDir=storage,rawSource=true,trial145=token).use {
                open.invoke(it,w,h,1,checkpoint)
                body(token)
            }
        }
        val pool=Executors.newSingleThreadExecutor()
        try {
            own(initial){a->
                assertTrue(a.used)
                // First file is modeled as already occupying its entire declared size.
                val b=pool.submit<RawSpool145>{own(initial-bytes){it}}.get(10,TimeUnit.SECONDS)
                assertFalse("second spool reused the first output allowance",b.used)
                assertTrue(b.diskDenied)
            }
            own(floor+bytes+reserve){assertTrue(it.used)}
            own(floor+bytes+reserve-1){assertTrue(it.diskDenied)}
            assertTrue(dir.root.listFiles().orEmpty().isEmpty())
        }finally{pool.shutdownNow()}
    }
}
