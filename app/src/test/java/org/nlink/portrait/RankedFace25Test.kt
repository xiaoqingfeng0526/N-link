package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class RankedFace25Test {
    @Test fun projectedRankingMatchesFullCatalogIncludingClippedFaces() {
        val random=kotlin.random.Random(2501)
        for((w,h) in listOf(1280 to 1067,768 to 1280,1024 to 1024,311 to 708)){
            val frame=FrameKey("b".repeat(64),w*6+5,h*6+9,1,"off","neutral")
            repeat(100) {
                val candidates=List(8){floatArrayOf(random.nextFloat()*w,random.nextFloat()*h,3f+random.nextFloat()*150f,.95f)}
                val regions=candidates.mapIndexed{i,g->
                    val d=maxOf(40,Math.round(3.95f*g[2]))
                    val x=Math.round(g[0]-d/2f)
                    val y=Math.round(g[1]-1.70f*g[2])
                    Faces.Region(Rect(maxOf(0,x),maxOf(0,y),minOf(w,x+d),minOf(h,y+d)),byteArrayOf(),g[3],i)
                }
                val catalog=PixelMasterEngine.catalog24(frame,w,h,regions)
                val ranked=candidates.indices.sortedByDescending{Faces.projectedArea25(candidates[it],w,h,frame.width,frame.height)}
                assertEquals(catalog.indices.sortedByDescending{
                    val b=catalog[it].bounds
                    b.height.toLong()*b.width
                },ranked)
                val qualified=catalog.indices.filter{random.nextBoolean()}
                assertEquals(qualified.maxByOrNull{val b=catalog[it].bounds;b.height.toLong()*b.width},
                    ranked.firstOrNull{it in qualified})
            }
        }
    }
}
