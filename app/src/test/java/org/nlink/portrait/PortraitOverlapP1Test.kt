package org.nlink.portrait

import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.SkinGuard44
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Packed
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Skin
import org.junit.Assert.*
import org.junit.Test

class PortraitOverlapP1Test {
    private val go = CancelSignal { false }
    private val frame = FrameKey("9".repeat(64), 47, 41, 6, "upright", "p1")
    private val selection = Selection(Target.MAIN_FACE)

    @Test fun projectedHolesAndCornersBelongToTheOtherPersonBeforeWarp() {
        val owner = SkinGuard44.Owner(frame, 1, selection)
        val target = Skin(Face(2, frame.bounds, 1f), RectPx(0,0,13,11), ByteArray(143){ -1 })
        val behind = Skin(Face(5, RectPx(21,18,16,12), 1f), RectPx(6,5,4,3), ByteArray(12))
        val neighbor = Skin(Face(9, RectPx(14,14,12,9), 1f), RectPx(4,4,3,2), ByteArray(6){ -1 })
        val others = listOf(behind, neighbor)
        val guard = SkinGuard44.capture(owner,13,11,others + target,go)
        for ((w,h) in listOf(47 to 41, 17 to 13, 8 to 7, 39 to 22)) {
            val rgb = IntArray(w*h)
            val white = IntArray(w*h){0xffffff}
            for (y in 0 until h step 5) for (x in 0 until w step 8) {
                val box = RectPx(x,y,minOf(8,w-x),minOf(5,h-y))
                fun view(a:IntArray)=Packed(a,box.width,box.height,box,w,y*w+x)
                guard.applyBand(owner,view(white),view(rgb),SkinGuard44.Mode.RESTORE,1f,go,w,h)
            }
            assertTrue("selected texture disappeared",rgb.count{it!=0}>w*h/3)
            val full = IntArray(w*h)
            guard.apply(owner,Packed(white,w,h,frame.bounds),Packed(full,w,h,frame.bounds),
                SkinGuard44.Mode.RESTORE,1f,go)
            assertArrayEquals("full-frame preview must match resized bands",rgb,full)
            val exclusions = others.map { it.roi }
            for (y in 0 until h) for (x in 0 until w) for (r in exclusions) {
                if (x*13 < r.right*w && (x+1)*13 > r.left*w &&
                    y*11 < r.bottom*h && (y+1)*11 > r.top*h)
                    assertEquals("$w x $h veto $x,$y",0,rgb[y*w+x])
            }
        }
    }

    @Test fun coarseArmCrossingAnotherFacePreservesPreviousPassEvenOnDownscaledCrop() {
        val f = frame.copy(width=256,height=256)
        val mask = ByteArray(256*256)
        for (y in 110 until 239) for (x in 70 until 147) mask[y*256+x]=-1
        val field = Body46.Prepared(f,Body46.State.READY,mask,BodySkin46.Window(mask,256,256),
            ShortArray(3*512*512){1280})
        val other = RectPx(99,172,31,47)
        val faces = mutableListOf(Face(8,other,1f), Face(1,RectPx(8,8,125,125),.98f))
        val body = BodyStep46(Algorithm(Body46.EFFECT,"p1","a".repeat(64),0),faces,field)
        faces.clear()
        body.use {
            val crop = RectPx(64,112,96,128)
            for ((w,h) in listOf(96 to 128,45 to 37)) {
                val src=Rgb8(ByteArray(7+(3*w+2)*h){(it%70+60).toByte()},w,h,3*w+2,7)
                val dst=Rgb8(ByteArray(5+(3*w+7)*h){-1},w,h,3*w+7,5)
                val req=RenderRequest(f,MappedRgb8(src,crop),crop,dst,1f,selection,go)
                assertEquals(Outcome.READY,it.render(req).outcome)
                var edited=0
                for (y in 0 until h) for (x in 0 until w) {
                    val touches=x*96 < (other.right-64)*w && (x+1)*96 > (other.left-64)*w &&
                        y*128 < (other.bottom-112)*h && (y+1)*128 > (other.top-112)*h
                    for (c in 0..2) {
                        val before = src.data[src.offset+y*src.rowStride+3*x+c]
                        val after = dst.data[dst.offset+y*dst.rowStride+3*x+c]
                        if (touches) assertEquals("$x,$y channel $c",before,after)
                        if (before!=after) edited++
                    }
                }
                assertTrue("arm must remain editable", edited > w*h)
                assertEquals(-1,dst.data[dst.offset+3*w].toInt())
            }
        }
    }
}
