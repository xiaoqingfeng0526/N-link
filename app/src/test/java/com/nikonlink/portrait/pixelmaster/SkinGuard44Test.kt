package com.nikonlink.portrait.pixelmaster

import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.MappedRgb8
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Rgb8
import com.nikonlink.portrait.api.Selection
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Mode
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Owner
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Packed
import com.nikonlink.portrait.pixelmaster.SkinGuard44.Skin
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SkinGuard44Test {
    private val go = CancelSignal { false }
    private val frame = FrameKey("a".repeat(64), 25, 15, 6, "identity", "unit")
    private val all = Owner(frame, 7, Selection(Target.ALL_RELIABLE))
    private val main = Owner(frame, 7, Selection(Target.MAIN_FACE))
    private fun only(ids: List<Int>) = Owner(frame, 7, Selection(Target.SELECTED_THIS_IMAGE, ids), frame.sourceSha256)

    private fun face(id: Int, left: Int, right: Int, alpha: Int): Skin {
        val roi = RectPx(left, 1, right - left, 3)
        return Skin(Face(id, RectPx(left * 2, 1, 2 * roi.width, 10), .98f),
            roi, ByteArray(roi.width * roi.height) { alpha.toByte() })
    }

    private val a = face(1, 2, 7, 255)
    private val b = face(3, 5, 9, 191)
    private val regions = listOf(a, b)
    private fun capture(owner: Owner = all, list: List<Skin> = regions) =
        SkinGuard44.capture(owner, 10, 5, list, go)

    private fun draw(
        field: SkinGuard44, owner: Owner, w: Int = 25, h: Int = 15,
        power: Float = 1f, step: Int = h
    ): IntArray {
        val stride = w + 7
        val src = IntArray(2 + h * stride) { 0x66234567 }
        val dst = IntArray(src.size) { 0x31000000 }
        for (y in 0 until h step step) {
            val n = minOf(step, h - y)
            val bounds = if (step == h) frame.bounds else RectPx(0, y, w, n)
            fun view(pixels: IntArray) = Packed(pixels, w, n, bounds, stride, 2 + y * stride)
            field.apply(owner, view(src), view(dst), Mode.RESTORE, power, go)
        }
        assertTrue(src.all { it == 0x66234567 })
        assertTrue(dst.all { it ushr 24 == 0x31 })
        assertEquals(0x31000000, dst[1])
        for (y in 0 until h) for (x in w until stride) assertEquals(0x31000000, dst[2 + y * stride + x])
        return IntArray(w * h) { dst[2 + (it / w) * stride + it % w] and 0xffffff }
    }

    @Test fun noFacesAndZeroStrengthAreNeutral() {
        assertTrue(draw(capture(all, emptyList()), all).all { it == 0 })
        assertTrue(draw(capture(), all, power = 0f).all { it == 0 })
        assertThrows(IllegalArgumentException::class.java) { draw(capture(), all, power = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { draw(capture(), all, power = 1.01f) }
    }

    @Test fun scaledExportUsesAbsoluteGridEvenWithOffsetBands() {
        val field = capture()
        val w = 19; val h = 13; val stride = 25
        val src = IntArray(3 + h * stride) { 0x66234567 }
        val dst = IntArray(src.size) { 0x31000000 }
        val expected = draw(field, all, w, h).also { for (i in it.indices) it[i] = it[i] or 0x31000000 }
        for (y in 0 until h step 4) for (x in 0 until w step 7) {
            val area = RectPx(x,y,minOf(7,w-x),minOf(4,h-y))
            fun view(a:IntArray) = Packed(a,area.width,area.height,area,stride,3 + y*stride + x)
            field.applyBand(all,view(src),view(dst),Mode.RESTORE,1f,go,w,h)
        }
        val actual = IntArray(w*h){ dst[3 + (it/w)*stride + it%w] }
        assertArrayEquals(expected,actual)
        assertTrue(actual.any { it!=0x31000000 })
        for (y in 0 until h) for (x in w until stride) assertEquals(0x31000000,dst[3 + y*stride + x])
    }

    @Test fun overlapOrderAndExplicitFaceSelection() {
        val first = only(listOf(1))
        val firstPixels = draw(capture(first), first)
        assertArrayEquals(firstPixels, draw(capture(main), main))
        assertArrayEquals(firstPixels, draw(capture(first, regions.reversed()), first))
        val both = draw(capture(), all)
        assertArrayEquals(both, draw(capture(all, regions.reversed()), all))
        assertTrue(firstPixels.any { it != 0 })
        for (i in firstPixels.indices) {
            val x = ((i % 25 + .5) * 10 / 25).toInt()
            val y = ((i / 25 + .5) * 5 / 15).toInt()
            if (x !in 2..4 || y !in 1..3) assertEquals(0, firstPixels[i])
        }
        assertEquals(0x234567, both[7 * 25 + 14])
        assertEquals(0, firstPixels[7 * 25 + 14])
    }

    @Test fun nonintegralMappingAndStripsKeepOriginalPixelCenters() {
        val field = capture()
        val full = draw(field, all)
        assertArrayEquals(full, draw(field, all, step = 4))
        assertArrayEquals(full, draw(field, all, step = 6))
        val proxy = draw(field, all, 5, 3)
        for (y in 0..2) for (x in 0..4) assertEquals(full[(y * 5 + 2) * 25 + x * 5 + 2], proxy[y * 5 + x])
        assertEquals(10L * 5 + 8L * 5, field.retainedArrayBytes)
    }

    @Test fun releasedMaskAndMutableSelectionCannotRetargetField() {
        val ids = mutableListOf(1)
        val owner = only(ids)
        val field = capture(owner)
        val original = draw(field, owner)
        a.alpha.fill(0)
        b.alpha.fill(0)
        ids[0] = 3
        assertArrayEquals(original, draw(field, only(listOf(1))))
        assertThrows(IllegalArgumentException::class.java) { draw(field, owner) }
    }

    @Test fun changedSourceGenerationGeometryOrTargetCannotReuse() {
        val field = capture()
        for (owner in listOf(main, all.copy(modelGeneration = 8),
            all.copy(frame = frame.copy(sourceSha256 = "b".repeat(64))),
            all.copy(frame = frame.copy(originalExifOrientation = 8)),
            all.copy(frame = frame.copy(opticsKey = "lens")),
            all.copy(frame = frame.copy(analysisPreprocess = "rev2")))) {
            assertThrows(IllegalArgumentException::class.java) { draw(field, owner) }
        }
        assertThrows(IllegalArgumentException::class.java) { only(listOf(1)).copy(selectedSource = "b".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) { capture(only(listOf(2))) }
    }

    @Test fun badCatalogAndStorageAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { capture(all, listOf(a, a)) }
        assertThrows(IllegalArgumentException::class.java) { capture(all, listOf(a.copy(alpha = ByteArray(0)))) }
        assertThrows(IllegalArgumentException::class.java) { capture(all, listOf(face(2, 5, 11, 255))) }
        assertThrows(IllegalArgumentException::class.java) { capture(all, listOf(a.copy(face = a.face.copy(confidence = Float.NaN)))) }
        assertThrows(IllegalArgumentException::class.java) { Packed(IntArray(4), 3, 2, frame.bounds) }
        val view = Packed(IntArray(375), 25, 15, frame.bounds)
        val field = capture()
        assertThrows(IllegalArgumentException::class.java) { field.apply(all, view, view, Mode.CHROMA, 1f, go) }
        val wrong = Packed(IntArray(375), 25, 15, frame.bounds.copy(left = 1))
        assertThrows(IllegalArgumentException::class.java) { field.apply(all, view, wrong, Mode.CHROMA, 1f, go) }
    }

    @Test fun cancellationAtEntryAndBetweenRowsIsObserved() {
        val stop = CancelSignal { true }
        assertThrows(InterruptedException::class.java) { SkinGuard44.capture(all, 10, 5, regions, stop) }
        val field = capture()
        fun view() = Packed(IntArray(375), 25, 15, frame.bounds)
        var count = 0
        assertThrows(InterruptedException::class.java) {
            field.apply(all, view(), view(), Mode.RESTORE, 1f, CancelSignal { ++count > 5 })
        }
        assertEquals(6, count)
    }

    @Test fun rgbAndArgbMatchAtEveryStrengthWithOffsetsAndGamutClipping() {
        val random = Random(44)
        val one = Skin(Face(0, frame.bounds, 1f), RectPx(0, 0, 1, 1), byteArrayOf(255.toByte()))
        val field = SkinGuard44.capture(all, 1, 1, listOf(one), go)
        val src = IntArray(375) { random.nextInt() }
        val grade = IntArray(375) { if (it % 2 == 0) random.nextInt() else 0x7ffefefe }
        fun toRgb(c: IntArray) = ByteArray(3 + 81 * 15) { 111 }.also { a ->
            for (i in c.indices) for (q in 0..2)
                a[3 + i / 25 * 81 + i % 25 * 3 + q] = (c[i] ushr (16 - q * 8)).toByte()
        }
        fun rgb(a: ByteArray) = MappedRgb8(Rgb8(a, 25, 15, 81, 3), frame.bounds)
        fun packed(a: IntArray) = Packed(a, 25, 15, frame.bounds)
        fun y(c: Int) = (13933 * (c ushr 16 and 255) + 46871 * (c ushr 8 and 255) + 4732 * (c and 255))
        for (mode in Mode.entries) for (power in listOf(0f, .25f, .5f, .75f, 1f)) {
            val bytes = toRgb(grade)
            val out = grade.copyOf()
            val n = field.apply(all, rgb(toRgb(src)), rgb(bytes), mode, power, go)
            assertEquals(if (power == 0f) 0 else 375, n)
            assertEquals(n, field.apply(all, packed(src), packed(out), mode, power, go))
            assertArrayEquals(bytes, toRgb(out))
            for (i in out.indices) {
                assertEquals(grade[i] ushr 24, out[i] ushr 24)
                if (mode == Mode.CHROMA) assertTrue(abs(y(grade[i]) - y(out[i])) <= 32769)
                if (power == 1f && mode == Mode.RESTORE) assertEquals(src[i] and 0xffffff, out[i] and 0xffffff)
            }
        }
    }

    @Test fun occludedUnselectedFaceNeverInheritsSelectedSkin() {
        val target = only(listOf(1))
        val blank = b.copy(alpha = ByteArray(b.alpha.size))
        val result = draw(capture(target, listOf(a, blank)), target)
        assertTrue(result.any { it != 0 })
        for (y in 0 until 15) for (x in 13 until 25) assertEquals(0, result[y*25+x])
    }

    @Test fun darkBacklitReferenceIsRestoredExceptNarrowBeardAndHair() {
        val roi = frame.bounds
        val veto = SkinGuard44.occlusions(25,15,listOf(roi),go) { _, y, row ->
            for (x in row.indices) row[x] = if (x == 12 || y == 5) 0x040404 else 0x010101 * (42 + x)
        }
        assertTrue(veto.get(7*25+12))
        assertTrue(veto.get(5*25+6))
        assertFalse(veto.get(7*25+6))
        val whole = Skin(Face(0,roi,1f),roi,ByteArray(375) { -1 })
        val field = SkinGuard44.capture(all,25,15,listOf(whole),go,veto)
        val afterBeauty = IntArray(375) { 0xff624339.toInt() }
        val graded = IntArray(375) { 0xff333335.toInt() }
        field.apply(all,Packed(afterBeauty,25,15,roi),Packed(graded,25,15,roi),Mode.RESTORE,1f,go)
        for (i in graded.indices) assertEquals(if(veto.get(i)) 0xff333335.toInt() else afterBeauty[i],graded[i])
        assertThrows(InterruptedException::class.java) {
            SkinGuard44.occlusions(25,15,listOf(roi),CancelSignal { true }) { _,_,_ -> error("read canceled row") }
        }
    }

    @Test fun selectedRetouchMustIncludeMainForBody() {
        val mainFace = a.face
        val selected = Selection(Target.SELECTED_THIS_IMAGE,listOf(3))
        assertFalse(BodyStep46.includesMain(mainFace,listOf(main.selection,selected)))
        assertFalse(BodyStep46.includesMain(null,listOf(selected)))
        assertTrue(BodyStep46.includesMain(mainFace,listOf(all.selection,only(listOf(1,3)).selection)))
    }
}
