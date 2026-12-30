package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import com.nikonlink.app.camera.gallery.export.ExportFrame
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.io.FileDescriptor
import java.security.MessageDigest
import java.util.concurrent.CancellationException

// Keep real provider FD opens and byte reads. Supply just the platform version and stat signals.
@Implements(MediaStore::class)
class MediaVersion153 {
    companion object {
        @JvmStatic @Implementation
        fun getVersion(context:Context,volumeName:String):String="test-volume-153"
        @JvmStatic @Implementation
        fun getVolumeName(uri:Uri):String="external_primary"
    }
}

@Implements(Os::class)
class FileVersion153 {
    companion object {
        var bytes=0L
        var inode=0L
        @JvmStatic @Implementation
        fun fstat(fd:FileDescriptor):StructStat =
            StructStat(1L,inode,OsConstants.S_IFREG,1L,0,0,0L,bytes,1L,2L,3L,4096L,1L)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class,
    shadows=[MediaVersion153::class,FileVersion153::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorFirst153Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val uri=Uri.parse("content://media/external_primary/images/media/153")
    private val original=ByteArray(271091){(it*7).toByte()}
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private val sha=hash(original)
    private val recipe=FinishRecipe()
    private lateinit var source:Item
    private lateinit var store:EditorProxyStore
    private class Item(val a:File,val b:File):ContentProvider() {
        var opens=0
        var generation=6L
        var swapAt=0
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/x-nikon-nef"
        override fun query(uri:Uri,p:Array<out String>?,s:String?,args:Array<out String>?,t:String?)=
            MatrixCursor(checkNotNull(p)).apply{addRow(p.map{column->when(column){
                MediaStore.MediaColumns._ID->153L
                MediaStore.MediaColumns.SIZE->a.length()
                MediaStore.MediaColumns.GENERATION_MODIFIED->generation
                MediaStore.MediaColumns.DISPLAY_NAME->"sample.NEF"
                else->null
            }})}
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
            check(mode=="r")
            val swapped=++opens==swapAt
            FileVersion153.inode=if(swapped)44L else 43L
            return ParcelFileDescriptor.open(if(swapped)b else a,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(uri:Uri,v:ContentValues?):Uri=error("insert")
        override fun update(uri:Uri,v:ContentValues?,s:String?,args:Array<out String>?)=error("update")
        override fun delete(uri:Uri,s:String?,args:Array<out String>?)=error("delete")
    }
    @Before fun setUp() {
        val a=File(app.filesDir,"A.nef").apply{writeBytes(original)}
        val b=File(app.filesDir,"B.nef").apply{writeBytes(original.clone().also{it[it.lastIndex]++})}
        FileVersion153.bytes=a.length()
        source=Item(a,b)
        source.attachInfo(app,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",source)
        store=EditorProxyStore(app)
        store.setEnabled(true)
        // Exercise the real disk reader with a prepared record, without asynchronous writes.
        ShadowStatFs.registerStats(app.noBackupFilesDir.path,500000,0,0)
        assertNotNull(store.revisionToken138(uri))
        source.opens=0
    }
    private fun hasSnapshot()=app.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")}
    @After fun release(){
        EditorOpenTelemetry.observer=null
        assertFalse(hasSnapshot())
    }

    private fun stub(sha:String)=FinishIo.Decoded(Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888),
        FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","sample.NEF"),"",1f,"",1280,
        rawPreview=NikonRaw.Preview(6,7,FloatArray(126)),sourceUri=uri,sourceWidth=51,sourceHeight=41,
        editorSourceSha=sha,editorRawInfo=FinishIo.EditorRawInfo(14,0,DoubleArray(4),null))

    @Test fun firstOpenFreezesOnceAndTrustedHotHitSkipsStaging(){
        lateinit var receipt:EditorOpenTelemetry.Open
        EditorOpenTelemetry.observer={receipt=it}
        val key=uri.toString()
        val first=EditorOpenTelemetry.track(uri){
            store.openEditor153(uri,"sample.NEF",recipe,{},null){raw,stage->
                assertFalse(raw)
                val file=stage.captureVerified151(key,app.cacheDir,{}){error("second content read")}
                assertEquals(sha,stage.digest151(key))
                assertArrayEquals(original,file.readBytes())
                stub(stage.digest151(key))
            }
        }
        try{
            assertEquals(sha,first.editorSourceSha)
            assertEquals("miss",receipt.proxy)
            assertEquals(0L,receipt.identityReads)
            assertEquals(original.size.toLong(),receipt.rawStagingReads)
            assertFalse(hasSnapshot())
            val route=store.javaClass.getDeclaredMethod("route",FinishRecipe::class.java)
                .apply{isAccessible=true}.invoke(store,recipe)
            val id=hash((sha+"|"+route).toByteArray())
            val dest=File(app.noBackupFilesDir,"studio-editor-proxy-v1/evictable/$id.p5")
            dest.parentFile!!.mkdirs()
            dest.outputStream().use{EditorProxyCodec.write(it,id,first)}
        }finally{first.bitmap.recycle()}
        val hot=EditorOpenTelemetry.track(uri){
            store.openEditor153(uri,"sample.NEF",recipe,{assertFalse(hasSnapshot())},null){_,_->error("cache miss")}
        }
        try {
            assertEquals("hit",receipt.proxy)
            assertEquals(0L,receipt.identityReads)
            assertEquals(0L,receipt.rawStagingReads)
            assertEquals(sha,hot.editorSourceSha)
        }finally{hot.bitmap.recycle()}
    }

    @Test fun differentFdForOnlyTheActualStreamMustNotDecode(){
        source.swapAt=2
        assertThrows(EditorRawStage.SourceChanged::class.java){
            store.openEditor153(uri,"sample.NEF",recipe,{},null){_,_->error("wrong stream accepted")}
        }
    }
    @Test fun generationChangesDuringDecodeRejectsAndRecycles(){
        lateinit var frame:FinishIo.Decoded
        assertThrows(EditorRawStage.SourceChanged::class.java){
            store.openEditor153(uri,"sample.NEF",recipe,{},null){_,stage->
                source.generation++
                stub(stage.digest151(uri.toString())).also{frame=it}
            }
        }
        assertTrue(frame.bitmap.isRecycled)
    }
    @Test fun cancelWithLiveSnapshotDoesNotEnterDecoder(){
        assertThrows(CancellationException::class.java){
            FinishIo(app).editorPreviewSource(uri,"sample.NEF",recipe){if(hasSnapshot())throw CancellationException()}
        }
    }
    @Test fun absentGenerationStillIndependentlyChecksSecondRead(){
        source.generation=0L
        source.swapAt=4
        assertThrows(EditorRawStage.SourceChanged::class.java){
            FinishIo(app).editorPreviewSource(uri,"sample.NEF",recipe){}
        }
    }
}
