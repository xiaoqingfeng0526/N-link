package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Guard172Test {
    private val r=FinishRecipe.fresh63().copy(export=ExportLayer(jpegQuality=79,sizeMode=SizeMode.SOCIAL))

    private fun legacy(name:String="one.NEF", ticket:FinishRecipe=r, edited:FinishRecipe=r,
        revision:Long=1L, signed:Boolean=false):Boolean {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),
            NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            val src=if(signed)"content://media/external/file/101" else "file:///private/"+name
            if(signed)EditorBatch154.save(db,src,edited,true,"a".repeat(64))
            else dao.put(PhotoEdit(src,FinishJson.toJson(edited).toString(),revision))
            val text=FinishJson.toJson(ticket).toString()
            val id=CaptureVersions11.id(CaptureVersions11.hash("legacy"),CaptureVersions11.hash(text),true)
            val old=StudioJob(id,src,name,revision,text,true,8L)
            dao.insert(old)
            dao.publishing(id,"content://out/1")
            dao.finish(dao.job(id)!!,"content://out/1")
            assertEquals("done",dao.job(id)!!.state)
            assertNull(dao.readyTicket92(id))
            return dao.get(src)!!.pending
        } finally {db.close()}
    }
    @Test fun unsignedFirstClaimRemainsValid() {
        assertFalse(legacy())
        assertFalse(legacy("one.JPG"))
    }
    @Test fun manualEvidenceIsNotConsumed() {
        assertTrue(legacy(revision=3L))
        assertTrue(legacy(signed=true))
        assertTrue(legacy(edited=r.copy(photoCrop=PhotoCrop(left=.1f))))
        assertTrue(legacy(edited=r.copy(export=r.export.copy(sizeMode=SizeMode.SOURCE))))
    }
    @Test fun retainedJpegMaskIsNotMistakenForAHandEdit() {
        val sky=LocalMask(LocalMaskKind.SKY,exposure=.55f,modelTag="sky.12",raster=LocalRaster(1,1,"a"))
        val job=r.copy(automaticMasks=listOf(AutoMaskCommand.from(sky)),meta=r.meta.copy(fingerprint="prior"))
        val applied=RawRecipe47.applied(job,job,job.copy(photoLocal=PhotoLocal(masks=listOf(sky))))!!
        assertFalse(legacy("one.JPG",job,applied))
        assertTrue(legacy("one.JPG",job,applied.copy(photoCrop=PhotoCrop(left=.1f))))
        assertTrue(legacy("one.NEF",job,applied))
    }
    @Test fun retainedMaskMustFollowTheActualRequestedControls173() {
        val base = LocalMask(LocalMaskKind.RADIAL, exposure=.2f)
        val sky = LocalMask(LocalMaskKind.SKY, exposure=.5f, modelTag="sky.v1", raster=LocalRaster(1,1,"a"))
        val human = sky.copy(kind=LocalMaskKind.PERSON, modelTag="person.v1")
        val ticket = r.copy(automaticMasks=listOf(AutoMaskCommand.from(human), AutoMaskCommand.from(sky)),
            photoLocal = PhotoLocal(masks=listOf(base)))
        fun pending(vararg masks:LocalMask) = legacy("one.jpg", ticket, ticket.copy(
            automaticMasks=emptyList(), photoLocal=PhotoLocal(masks=masks.toList())))
        assertFalse(pending(base,human,sky))
        assertFalse(pending(base,sky))
        assertFalse(pending(base))
        assertTrue(pending(base,sky.copy(exposure=.75f)))
        assertTrue(pending(base,human.copy(modelTag="person.v2")))
        assertTrue(pending(base,sky,sky))
        assertTrue(pending(base,sky,human))
        assertTrue(pending(base,sky.copy(raster=null)))
        assertTrue(pending(base.copy(exposure=-.2f)))
        assertTrue(pending(sky))
        assertTrue(pending(base,base))
    }
    @Test fun unpinnedModelCanBeResolvedAndIrrelevantMasksCanBeSkipped173() {
        val sky = LocalMask(LocalMaskKind.SKY, exposure=.55f, raster=LocalRaster(1,1,"a"))
        val disabled = sky.copy(kind=LocalMaskKind.PERSON, enabled=false)
        val ticket = r.copy(automaticMasks=listOf(AutoMaskCommand.from(disabled), AutoMaskCommand.from(sky)))
        fun pending(vararg masks:LocalMask) = legacy("one.jpeg", ticket, ticket.copy(
            automaticMasks=emptyList(), photoLocal=PhotoLocal(masks=masks.toList())))
        assertFalse(pending(sky.copy(modelTag="sky.12")))
        assertTrue(pending(disabled,sky))
    }
}
