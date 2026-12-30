package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class RawCapture56Test {
    @Test fun ratingBeforeAutomaticKeepsRecipeAndDoesNotOverwriteSubsequentChanges() {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),
            NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            val recipe=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.11f)))
            val json=FinishJson.toJson(recipe).toString()
            for(mode in listOf("LEGACY","BOTH")) {
                val src="content://media/external/file/"+if(mode=="BOTH")"70" else "71"
                val receipt=rawHash47(mode)
                dao.rate(src,4,true)
                fun admit()=if(mode=="BOTH")
                    dao.enqueueCaptureVersions(src,"DSC.JPG",receipt,json,recipe,mode)
                else listOf(dao.enqueueReceipt(src,"DSC.JPG",recipe,true,receipt))
                val tickets=admit().map{it.ticket}
                val initial=checkNotNull(dao.get(src))
                assertEquals(4,initial.stars)
                assertTrue(initial.favorite)
                assertEquals(1L,initial.revision)
                assertEquals(.11f,initial.value().color.adjust.contrast)
                val changed=dao.save(src,FinishRecipe())
                assertEquals(tickets,admit().map{it.ticket})
                assertEquals(changed,dao.get(src))
            }
        } finally { db.close() }
    }

    @Test fun sameCameraSameJpegOnAnotherCardDoesNotInheritRaw() {
        val ctx=RuntimeEnvironment.getApplication()
        val media=object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri):String?=null
            override fun insert(uri:Uri,values:ContentValues?):Uri?=error("read only")
            override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("read only")
            override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("read only")
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                val raw=uri.lastPathSegment in listOf("13","15")
                return MatrixCursor(requireNotNull(p)).apply {
                    addRow(arrayOf<Any>(if(raw)12000L else 567L,if(raw)"DSC.NEF" else "DSC.JPG",0))
                }
            }
        }
        media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val store=RawPairStore47(ctx)
        val jpeg=CameraFile(42,"DSC.JPG",567L,0x3801,1,CameraFileFormat.JPEG,1453L)
        val jpegBytes=ByteArray(567){it.toByte()}
        val localRaw=ByteArray(12000){it.toByte()}
        val sha=shaOfStream47(localRaw.inputStream())
        val source=RawSource47("2".repeat(64),jpeg,shaOfStream47(jpegBytes.inputStream()))
        fun uri(id:Int)=Uri.parse("content://media/external/file/"+id)
        fun stamp(id:Int)=store.remember(uri(id),source,source.cameraSha)
        store.rememberNef(uri(12),stamp(12),StoredNef47(uri(13),sha,12000,"DSC.NEF"))
        val imported=stamp(14)
        assertNull(store.status(uri(14)).raw)
        store.rememberNef(uri(14),imported,StoredNef47(uri(15),"c".repeat(64),12000,"DSC.NEF"))
        assertEquals(uri(13),store.status(Uri.parse("content://media/external_primary/images/media/12")).raw)
        assertEquals(uri(15),store.status(uri(14)).raw)
        val resolver=org.robolectric.Shadows.shadowOf(ctx.contentResolver)
        resolver.registerInputStreamSupplier(uri(12)){jpegBytes.inputStream()}
        resolver.registerInputStreamSupplier(uri(13)){localRaw.inputStream()}
        val receipt=checkNotNull(store.source(uri(12)))
        assertEquals(uri(13),store.forDownload56(uri(12),receipt){}!!.raw)
        localRaw[59]++
        assertThrows(IllegalStateException::class.java){store.forDownload56(uri(12),receipt){}}
        assertNull(store.status(uri(12)).raw)
        assertEquals(uri(15),store.status(uri(14)).raw)
        assertNull(store.forDownload56(uri(12),receipt){})
        assertEquals(sha,store.expectedRawSha56(uri(12),receipt))
        assertThrows(IllegalStateException::class.java){store.verify(uri(12),receipt){}}
        localRaw[59]--
        assertEquals(uri(13),store.forDownload56(uri(12),receipt){}!!.raw)
        jpegBytes[17]++
        repeat(2){assertThrows(IllegalStateException::class.java){store.forDownload56(uri(12),receipt){}}}
    }
}
