package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class RawDeleteSeal56Test {
    @Test fun onlyUnchangedRenderedJpegCanOfferRemovalOfItsRaw()=runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(ctx,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val store=FinishStore(ctx,AppSettings(ctx)).also{it.database=db}
            val raw=Uri.parse("content://media/external/file/101")
            val picked=Uri.parse("content://media/external/file/102")
            val jpeg=Uri.parse("content://media/external/file/103")
            val dao=db.studioDao()
            val job=dao.enqueueReceipt(jpeg.toString(),"DSC.JPG",FinishRecipe(),true,rawHash47("receipt"))
            dao.finish(job,picked.toString())
            val pin=rawHash47(job.ticket)
            val name="DSC_finish_"+pin.take(20)+".jpg"
            val image=byteArrayOf(-1,-40,-1)+ByteArray(60){it.toByte()}
            val nef=byteArrayOf(73,73,42,0)+ByteArray(500)
            val media=object:ContentProvider(){
                override fun onCreate()=true
                override fun getType(uri:Uri):String?=null
                override fun insert(uri:Uri,values:ContentValues?):Uri?=error("read only")
                override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("read only")
                override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("read only")
                override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                    require(uri==raw || uri==picked)
                    return MatrixCursor(requireNotNull(p)).apply {
                        addRow(arrayOf<Any>(uri.lastPathSegment!!.toLong(),if(uri==raw)"DSC.NEF" else name,
                            if(uri==raw)"image/x-nikon-nef" else "image/jpeg",
                            if(uri==raw)nef.size else image.size,120L,0,1,0))
                    }
                }
            }
            media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
            ShadowContentResolver.registerProviderInternal("media",media)
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(picked){image.inputStream()}
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(raw){nef.inputStream()}
            val tx=mockk<TransferManager>()
            every{tx.rawPairs47} returns RawPairStore47(ctx)
            coEvery{tx.verifiedRawPair47(jpeg)} returns RawPairReady47(jpeg,raw,"b".repeat(64),
                shaOfStream47(nef.inputStream()),"DSC.JPG","DSC.NEF",true)
            val file=CameraFile(-102,name,image.size.toLong(),0,102,CameraFileFormat.JPEG)
            suspend fun plan()=planLocalRawDelete47(ctx,tx,store,listOf(file))
            val photo=StudioPhoto(picked,name)
            assertTrue(plan().isEmpty())
            assertEquals(photo,store.originalFor(photo))
            assertNull(store.captureJpeg47(picked))
            val dir=java.io.File(ctx.noBackupFilesDir,"nlink-visible-seals12").apply{mkdirs()}
            val receipt=java.io.File(dir,pin+".receipt")
            java.io.DataOutputStream(receipt.outputStream()).use {
                it.writeUTF("NLPUB12-1")
                it.writeUTF(pin)
                it.writeUTF(ctx.packageName)
                it.writeUTF("external_primary")
                it.writeUTF("images")
                it.writeLong(102)
                it.writeUTF("Pictures/NLinkStudio/")
                it.writeUTF(name)
                it.writeLong(image.size.toLong())
                it.writeInt(32)
                it.writeInt(24)
                it.writeUTF(shaOfStream47(image.inputStream()))
            }
            assertEquals(jpeg,store.originalFor(photo).uri)
            assertEquals(jpeg,store.captureJpeg47(picked))
            val clean=plan()
            assertEquals(101L,clean.single().id)
            image[45]++
            val replaced=plan()
            assertTrue(replaced.isEmpty())
            assertFalse(deletionConfirmed47(clean,replaced))
            assertEquals(photo,store.originalFor(photo))
            assertNull(store.captureJpeg47(picked))
            image[45]--
            val io=shadowOf(ctx.contentResolver)
            io.registerInputStreamSupplier(picked){throw SecurityException("revoked")}
            assertEquals(photo,store.originalFor(photo))
            assertNull(store.captureJpeg47(picked))
            io.registerInputStreamSupplier(picked){throw kotlinx.coroutines.CancellationException("cancel")}
            assertTrue(runCatching{store.originalFor(photo)}.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertTrue(runCatching{store.captureJpeg47(picked)}.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        } finally { db.close() }
    }
}
