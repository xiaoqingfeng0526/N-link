package com.nikonlink.app.camera.liveview

import com.nikonlink.app.ui.liveview.*
import org.junit.Assert.*
import org.junit.Test

class MonitorRequest62Test {
    private val view = Any()
    private val route = Any()
    private val ap = "ap".toCharArray().concatToString()
    private val camera = MovieConfirm47.capture(null,true,ap,null)
    private fun origin(v:Any=view, r:Any=route, epoch:Long=4L, usb:Int=7, channel:MovieConfirm47?=camera) =
        MonitorOrigin62(v,r,PickerSession62(epoch,usb,channel))
    private fun result(now:MonitorOrigin62?, index:Int?): List<Int> {
        val calls = mutableListOf<Int>()
        val request = MonitorRequest62(monitorShootingPanel(connected = false, source = false), origin()) { calls += it }
        request.finish(now,index)
        request.finish(origin(),12)
        return calls
    }
    @Test fun lateClicksAreIgnoredAndConsumeOneAttempt() {
        assertEquals(listOf(12),result(origin(),12))
        assertTrue(result(origin(),null).isEmpty())
        assertTrue(result(null,12).isEmpty())
        for (o in listOf(origin(v=Any()),origin(r=Any()),origin(epoch=6),origin(usb=9),
            origin(channel=null),origin(channel=MovieConfirm47.capture(null,true,ap.toCharArray().concatToString(),null))))
            assertTrue(result(o,12).isEmpty())
        for (id in listOf(-1,1,2,3,6,13,99)) assertTrue(result(origin(),id).isEmpty())
    }

    @Test fun independentMonitorLookListsPreserveChoiceOffsetsAndNeverAddAPhantomPreset() {
        val names=listOf("A\n摄影", "A\n仅预览滤镜，不含 AI 调色")
        val jpg=monitorLookPanel62(false, names)
        assertEquals(listOf(0,1,2,IMPORT_LOOK62),jpg.items.map{it.id})
        assertEquals("仅预览滤镜，不含 AI 调色",jpg.items[2].summary)
        assertFalse(jpg.allows(3))
        val video=monitorLookPanel62(true,names)
        assertEquals("暖调示例",video.items.first{it.id==3}.title)
        assertEquals(listOf(0,IMPORT_LOOK62),monitorLookPanel62(false, emptyList()).items.map{it.id})
        assertFalse(monitorVideoPanel62(listOf("SDR"),false).allows(VIDEO_SOURCE62))
        assertTrue(monitorVideoPanel62(listOf("SDR"),true).allows(VIDEO_SOURCE62))
    }
    @Test fun activeCaptureCannotSwitchSourceOrChangeIntake() {
        for (id in 1..3) {
            val panel=monitorShootingPanel(busy=true,activeId=id)
            assertTrue(panel.allows(id))
            assertFalse(panel.allows(0))
            assertFalse(panel.allows(6))
            assertFalse(panel.allows(12))
            assertFalse(panel.allows(13))
        }
        val ap=monitorShootingPanel(connected=true,usb=false)
        assertTrue(ap.allows(1))
        assertFalse(ap.allows(6))
        assertTrue(ap.allows(12))
    }
}
