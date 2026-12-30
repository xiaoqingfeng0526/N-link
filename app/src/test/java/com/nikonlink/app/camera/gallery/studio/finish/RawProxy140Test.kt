package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import android.os.ParcelFileDescriptor
import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.ExportFrame
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/** Read persisted proxy records through the editor with a changed provider label. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class RawProxy140Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private class Camera(val file:File,val type:String?="image/x-nef",val display:String?="owner.NEF"):ContentProvider(){
        override fun onCreate()=true
        override fun openFile(uri:Uri, mode:String)=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri:Uri)=type
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,
                           selectionArgs:Array<out String>?,order:String?)=
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(display)) }
        override fun insert(uri:Uri,values:ContentValues?):Uri?=error("No publication expected")
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=error("No delete expected")
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=error("No update expected")
    }


    private fun hash(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
    private fun checkHit(raw:Boolean,stored:String,offered:String,expect:String?) {
        val ctx=RuntimeEnvironment.getApplication()
        val id="nlink140.raw.cache"
        val uri=Uri.parse("content://$id/doc/481")
        val file=File(ctx.filesDir,"proxy-source").apply{writeBytes(ByteArray(101){it.toByte()})}
        val camera=Camera(file)
        camera.attachInfo(ctx,ProviderInfo().also{it.authority=id})
        ShadowContentResolver.registerProviderInternal(id,camera)
        val io=EditorProxyStore(ctx)
        val rec=FinishRecipe()
        val route=io.javaClass.getDeclaredMethod("route",FinishRecipe::class.java).apply{isAccessible=true}.invoke(io,rec)
        val key=hash((hash(file.readBytes())+"|"+route).toByteArray())
        val path=File(ctx.noBackupFilesDir,"studio-editor-proxy-v1/evictable/$key.p5")
        path.parentFile!!.mkdirs()
        val source=FinishIo.Decoded(Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888),
            FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"",stored),"",1f,"",1280,
            rawPreview=if(raw)NikonRaw.Preview(6,7,FloatArray(126))else null,sourceUri=uri,sourceWidth=51,sourceHeight=41,
            editorRawInfo=if(raw)FinishIo.EditorRawInfo(14,3,DoubleArray(4),null)else null)
        try {path.outputStream().use{EditorProxyCodec.write(it,key,source)}} finally {source.bitmap.recycle()}
        var missed=false
        val hit=io.openIdentified(uri,offered,rec,{},null){_,sha->
            assertEquals(hash(file.readBytes()),sha)
            missed=true
            throw Missing()
        }
        try {
            assertFalse(missed)
            assertEquals(expect,hit.photo.filename)
            assertEquals(raw,hit.rawPreview!=null)
            assertEquals(hash(file.readBytes()),hit.editorSourceSha)
        }finally{hit.bitmap.recycle()}
    }
    private class Missing:RuntimeException()
    @Test fun rawOpaqueNameRetainsKindWithoutOldAlias()=checkHit(true,"owner.NEF","481","481.NEF")
    @Test fun rawExplicitNameSurvives()=checkHit(true,"owner.NEF","new.nef","new.nef")
    @Test fun ordinaryJpegStillHits()=checkHit(false,"a.jpg","b.jpg","b.jpg")
    @Test fun oldEmbeddedRecordMustMiss(){assertThrows(Missing::class.java){checkHit(false,"owner.NEF","481",null)}}
    @Test fun jpegCannotSupplyNamedNef(){assertThrows(Missing::class.java){checkHit(false,"a.jpg","photo.NEF",null)}}
}
