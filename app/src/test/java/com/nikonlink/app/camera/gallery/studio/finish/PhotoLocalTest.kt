package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class PhotoLocalTest {
    @Test fun photoCoordinatesSurviveOnlyTheirPhoto() {
        val shared=FinishRecipe()
        assertFalse(FinishJson.toJson(shared).has("photoLocal"))
        val brush=LocalStroke(listOf(LocalPoint(.2f,.3f),LocalPoint(.6f,.7f)),.03f)
        val local=PhotoLocal(OpticsChoice(85f,true,45f),
            listOf(LocalMask(LocalMaskKind.BRUSH,strokes=listOf(brush))),
            listOf(LocalRepair(LocalRepairKind.CLONE,brush,LocalPoint(.8f,.8f))))
        val own=shared.copy(photoLocal=local)
        assertEquals(own,FinishJson.fromJson(FinishJson.toJson(own)))
        assertNotEquals(FinishJson.fingerprint(shared),FinishJson.fingerprint(own))
        assertEquals(PhotoLocal(),own.applyTo(shared,RecipeScope.ALL).photoLocal)
        assertEquals(local,shared.applyTo(own,RecipeScope.ALL).photoLocal)
        assertEquals(local,shared.applyTo(own,RecipeScope.COLOR_ONLY).photoLocal)
    }
    @Test fun localCoverageUsesFullFrameRowsAndCorrectReference() {
        val a=LocalPoint(.5f,.5f)
        val stroke=LocalStroke(listOf(a),.09f)
        val mask=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(stroke,stroke.copy(erase=true)))
        val half=mask.copy(strokes=listOf(stroke),opacity=50f)
        val all=LocalCoverage.stamps(half,101,81,0,81)
        val band=LocalCoverage.stamps(half,101,81,34,13)
        assertArrayEquals(all.copyOfRange(34*101,47*101),band,0f)
        assertEquals(.5f,all[40*101+50],.0001f)
        assertEquals(0f,LocalCoverage.stamps(mask,101,81,40,1)[50],.0001f)
        assertEquals(1f,LocalCoverage.shape(LocalMask(LocalMaskKind.RADIAL),.5f,.5f,0f),.0001f)
        assertEquals(0f,LocalCoverage.shape(LocalMask(LocalMaskKind.RADIAL),0f,0f,1f),.0001f)
        assertEquals(.5f,LocalCoverage.shape(LocalMask(LocalMaskKind.LINEAR),.5f,.5f,0f),.0001f)
        val luminance=LocalMask(LocalMaskKind.LUMINANCE,low=60f,high=80f,falloff=20f)
        assertEquals(.5f,LocalCoverage.shape(luminance,0f,0f,.5f),.0001f)
        assertEquals(1f,LocalCoverage.shape(luminance,0f,0f,.7f),.0001f)
    }
    @Test fun backgroundComplementsOnlyCredibleSubjectAndStaysOnOwnPhoto() {
        assertNull(LocalRaster.background(null))
        assertNull(LocalRaster.background(LocalRaster.of(3,1,byteArrayOf(0,0,0))))
        assertNull(LocalRaster.background(LocalRaster.of(3,1,byteArrayOf(-1,-1,-1))))
        val subject=LocalRaster.of(5,1,byteArrayOf(0,32,127,225.toByte(),255.toByte()))
        val background=requireNotNull(LocalRaster.background(subject))
        assertArrayEquals(byteArrayOf(-1,223.toByte(),128.toByte(),30,0),background.decode())
        assertArrayEquals(subject.decode(),requireNotNull(LocalRaster.background(background)).decode())
        val mask=LocalMask(LocalMaskKind.BACKGROUND,exposure=.25f,raster=background)
        val base=FinishRecipe()
        val with=base.copy(photoLocal=PhotoLocal(masks=listOf(mask)))
        assertEquals(with,FinishJson.fromJson(FinishJson.toJson(with)))
        assertEquals(base.photoLocal,with.applyTo(base,RecipeScope.ALL).photoLocal)
        assertEquals(with.photoLocal,base.applyTo(with,RecipeScope.COLOR_ONLY).photoLocal)
        assertTrue(LocalMaskKind.BACKGROUND.requiresRaster)
    }
    @Test fun nikonTermsMatchPinnedLensfunAndRejectWrongMount() {
        val facts=OpticsFacts("NIKON CORPORATION","NIKON Z 6_2","NIKKOR Z 24-70mm f/4 S",31.0,4.0,10.0)
        val roots=listOf(File("src/main/assets/lumen/lensfun"),File("app/src/main/assets/lumen/lensfun"))
        val db=roots.first{it.isDirectory}
        fun match(s:OpticsFacts)=NikonOptics.verifyBundled(s){File(db,it).inputStream()}
        val ok=requireNotNull(match(facts))
        assertArrayEquals(doubleArrayOf(.1058824995,-.214034993,.1190692255,0.0),
            requireNotNull(ok.distortion).toDoubleArray(),2e-5)
        assertEquals(1.0000872816,requireNotNull(ok.chromatic)[0][0],2e-6)
        assertEquals(1.0001311312,requireNotNull(ok.chromatic)[1][0],2e-6)
        assertArrayEquals(doubleArrayOf(-.3641185016,-.902847277,.5924563278),
            requireNotNull(ok.vignette).toDoubleArray(),2e-5)
        assertNull(match(facts.copy(body="NIKON D750")))
        assertNull(match(facts.copy(lens="unidentified test optic")))
        assertNull(requireNotNull(match(facts.copy(aperture=null))).vignette)
    }
}