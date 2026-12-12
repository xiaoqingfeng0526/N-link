package com.nikonlink.app.camera.gallery.export

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class Np3CurveTest {
    private fun recipe(points: ((Int) -> Int)?): ByteArray {
        val data = ByteBuffer.allocate(if (points == null) 392 else 978)
        data.putInt(0x4E435000)
        data.putInt(0x100).putInt(376).put(ByteArray(376))
        if (points != null) {
            data.putInt(2).putInt(578).putShort(0x4930).put(ByteArray(62))
            for (i in 0..256) data.putShort(points(i).toShort())
        }
        return data.putInt(0).array()
    }

    @Test fun parameterOnlyRecipeSkipsCurve() {
        assertNull(Np3Curve.parse(recipe(null)))
    }

    @Test fun liftedBlackAndWhiteMapToNeutralAndPreserveAlpha() {
        val curve = requireNotNull(Np3Curve.parse(recipe { 8192 }))
        assertEquals(0x7f404040, curve.mapArgb(0x7f000000))
        assertEquals(0xff404040.toInt(), curve.mapArgb(0xffffffff.toInt()))
    }

    @Test fun identityPreservesColorAndNonMonotonicCurvesAreAccepted() {
        val identity = requireNotNull(Np3Curve.parse(recipe { (it * 128).coerceAtMost(32767) }))
        val color = 0xffc0452a.toInt()
        assertEquals(color, identity.mapArgb(color))
        val descending = requireNotNull(Np3Curve.parse(recipe { 32767 - it * 100 }))
        assertEquals(0xffffffff.toInt(), descending.mapArgb(0xff000000.toInt()))
        assertEquals(0xff383838.toInt(), descending.mapArgb(0xffffffff.toInt()))
    }

    @Test fun rejectsBrokenContainersBeforeRendering() {
        val good = recipe { 0 }
        val broken = listOf(
            good.copyOf(580), good.copyOf(974),
            good.clone().apply { this[0] = 0 },
            good.clone().apply { this[392] = -1 },
            good.clone().apply { this[396] = 0 },
            good.clone().apply { this[460] = -1 },
        )
        for (data in broken) assertThrows(IllegalArgumentException::class.java) { Np3Curve.parse(data) }
    }
}
