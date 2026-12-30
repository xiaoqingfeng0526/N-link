package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class RawGuideEligibilityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val route = AesColorRoute(true,true,12)
    private val base = FinishRecipe(
        color = ColorLayer(aes=AesLook("firered_edit_v1p1", .6f),adjust=Adjust(basic=BasicAdjust(shadows=6f))),
        export = ExportLayer(sizeMode=SizeMode.SOURCE)
    )
    @Test fun differentNamesAndLooksNeedNoFaceOrSpecificLut() {
        for (name in listOf("my-work.NeF", "微信照片 02.nef", "DSC_4491.NEF")) {
            assertTrue(RawGuideEligibility.supported(name,base,route))
            for (sha in listOf("01".repeat(32), "aF".repeat(32))) {
                val color = base.color.copy(source=ColorSource.CUBE,cubeSha256=sha)
                assertTrue(RawGuideEligibility.supported(name,base.copy(color=color),route))
            }
        }
    }
    @Test fun pointwiseRawSharesSourceAndAesWithoutNeedingAnArtificialGuide() {
        val r=base.copy(color=base.color.copy(adjust=Adjust()))
        assertTrue(RawGuideEligibility.supported("another.NEF",r,route,allowPointwise=true))
        assertFalse(RawGuideEligibility.supported("other.jpg",r,route,allowPointwise=true))
        assertFalse(RawGuideEligibility.supported("unknown.nef",r.copy(color=r.color.copy(source=ColorSource.CUBE,cubeSha256="")),route,true))
        assertFalse(RawGuideEligibility.supported("unknown.nef",r.copy(export=r.export.copy(ultraHdr=true)),route,true))
        assertFalse(RawGuideEligibility.supported("unknown.nef",r,AesColorRoute(),true))
    }
    @Test fun incompatibleRendersRemainOnTheirExistingPaths() {
        fun ok(r:FinishRecipe) = RawGuideEligibility.supported("photo.nef",r,route)
        assertFalse(ok(base.copy(color=base.color.copy(aes=null))))
        assertFalse(ok(base.copy(color=base.color.copy(source=ColorSource.CUBE,cubeSha256="bad"))))
        assertFalse(ok(base.copy(color=base.color.copy(adjust=Adjust()))))
        assertFalse(ok(base.copy(export=base.export.copy(ultraHdr=true))))
        assertFalse(RawGuideEligibility.supported("photo.nef",base,AesColorRoute()))
        assertFalse(RawGuideEligibility.supported("photo.jpeg",base,route))
    }
    @Test fun importedSourcesCannotMasqueradeAsJournalEntries() {
        val journal=tmp.newFolder("journal")
        val photo=tmp.newFile("any.nef")
        assertTrue(RawGuideEligibility.importedFile(photo,journal))
        assertFalse(RawGuideEligibility.importedFile(tmp.newFile("journal/origin.nef"),journal))
        assertFalse(RawGuideEligibility.importedFile(tmp.root,journal))
        assertFalse(RawGuideEligibility.importedFile(java.io.File(tmp.root,"gone.nef"),journal))
    }
}
