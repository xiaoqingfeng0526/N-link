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

// Robolectric 34's default Linux.rename is a no-op. Only replace this syscall,
// never create a successful pin on behalf of a failed production branch.
@org.robolectric.annotation.Implements(android.system.Os::class)
class PinRename141 {
    companion object {
        @JvmStatic @org.robolectric.annotation.Implementation
        fun rename(from:String,to:String) {
            java.nio.file.Files.move(File(from).toPath(),File(to).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/** Read persisted proxy records through the editor with a changed provider label. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class,shadows=[PinRename141::class])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Pin141Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private class Camera(val file:File,val type:String?="image/x-nef",val display:String?="owner.NEF"):ContentProvider(){
        var offline=false
        override fun onCreate()=true
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
            if(offline)throw java.io.FileNotFoundException()
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri:Uri)=if(offline)null else type
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,
                           selectionArgs:Array<out String>?,order:String?)=
            if(offline)null else MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(display)) }
        override fun insert(uri:Uri,values:ContentValues?):Uri?=error("No publication expected")
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=error("No delete expected")
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=error("No update expected")
    }


    private fun hash(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}

    /** Two distinct URIs can point to identical bytes. Only B is kept for this test. */
    private fun pinned(raw:Boolean,labelA:String,labelB:String,segment:String,expected:String,legacy:Boolean=false){
        val ctx=app
        val id="nlink141.pin"
        val uri=Uri.parse("content://$id/doc/$segment")
        val oldUri=Uri.parse("content://$id/doc/previous")
        val file=File(ctx.filesDir,"proxy-source-141")
        if(raw||legacy)file.writeBytes(ByteArray(101){it.toByte()}) else {
            val source=Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888)
            try{file.outputStream().use{check(source.compress(Bitmap.CompressFormat.JPEG,90,it))}}finally{source.recycle()}
        }
        val camera=Camera(file,if(raw||legacy)"image/x-nef" else "image/jpeg",labelB)
        camera.attachInfo(ctx,ProviderInfo().also{it.authority=id})
        ShadowContentResolver.registerProviderInternal(id,camera)
        org.robolectric.shadows.ShadowStatFs.registerStats(ctx.noBackupFilesDir.path,3000000,2500000,2400000)
        val files=FinishFiles(ctx,File(ctx.filesDir,"finish-assets"))
        val io=FinishIo(ctx)
        val cache=io.editorProxy
        val rec=FinishRecipe()
        val route=cache.javaClass.getDeclaredMethod("route",FinishRecipe::class.java).apply{isAccessible=true}.invoke(cache,rec)
        val digest=hash(file.readBytes())
        val key=hash(("$digest|$route").toByteArray())
        val alias=hash(uri.normalizeScheme().toString().toByteArray())
        val base=File(ctx.noBackupFilesDir,"studio-editor-proxy-v1")
        val path=File(base,"evictable/$key.p5")
        val kept=File(base,"retained/$alias-$key.p5")
        path.parentFile!!.mkdirs()
        fun write(embedded:Boolean){
            val source=FinishIo.Decoded(Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888),
                FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"",labelA),"",1f,"",1280,
                rawPreview=if(raw&&!embedded)NikonRaw.Preview(6,7,FloatArray(126))else null,sourceUri=oldUri,
                sourceDescription=if(embedded)"内嵌 JPEG（非 RAW） · legacy" else "",
                sourceWidth=51,sourceHeight=41,
                editorRawInfo=if(raw&&!embedded)FinishIo.EditorRawInfo(14,3,DoubleArray(4),null)else null)
            try { (if(embedded)kept else path).outputStream().use{EditorProxyCodec.write(it,key,source)} }
            finally {source.bitmap.recycle()}
        }
        write(false)
        val live=io.editorPreviewSource(uri,files.name(uri),rec){}
        try{
            assertEquals(expected,live.photo.filename)
            assertFalse(live.editorOffline)
        }finally{live.bitmap.recycle()}
        cache.setPinned(uri,true)
        assertTrue("copy must finish",kept.isFile)
        assertEquals(EditorProxyStore.Pin.AVAILABLE,cache.pinStatus(uri))
        assertArrayEquals(path.readBytes(),kept.readBytes())
        cache.clearOrdinary()
        assertFalse(path.exists())
        if(legacy)write(true)
        val old=hash(kept.readBytes())
        camera.offline=true
        val fresh=FinishIo(ctx)
        val hint=files.name(uri)
        assertEquals(segment,hint)
        try{
            if(legacy) {
                val failure=runCatching{fresh.editorPreviewSource(uri,hint,rec){}.also{it.bitmap.recycle()}}.exceptionOrNull()
                assertNotNull("embedded fallback returned",failure)
                println("PIN141 old embedded refused: "+failure!!::class.simpleName)
            } else {
                val offline=fresh.editorPreviewSource(uri,hint,rec){}
                try{
                    println("PIN141 stored=$labelA live=$labelB uriHint=$hint offline="+offline.photo.filename+" raw="+(offline.rawPreview!=null))
                    assertTrue(offline.editorOffline)
                    assertEquals(digest,offline.editorSourceSha)
                    assertEquals(expected,offline.photo.filename)
                    assertEquals(raw,offline.rawPreview!=null)
                    assertNull(fresh.openEditorRaw139(uri,offline,rec,true){})
                } finally {offline.bitmap.recycle()}
            }
        }finally{assertTrue(kept.isFile);assertEquals(old,hash(kept.readBytes()))}
        fresh.editorProxy.setPinned(uri,false)
        assertFalse(kept.exists())
    }
    @Test fun jpegEvenWhenDisconnectedUriEndsInNef()=pinned(false,"FRAME.JPG","FRAME.JPG","legacy.NEF","FRAME.JPG")
    @Test fun rawKeepsCurrentAlias()=pinned(true,"owner.NEF","481","481","481.NEF")
    @Test fun jpegKeepsCurrentAlias()=pinned(false,"owner.jpg","other.jpg","509","other.jpg")
    @Test fun rejectedLegacyRecordIsNotDeleted()=pinned(true,"owner.NEF","481","481","481.NEF",true)
}
