package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class EditorInput151Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val uri=Uri.parse("content://source151/document/481")
    private val bytes=ByteArray(300027){(it*17).toByte()}
    private val replacement=bytes.clone().also{it[it.lastIndex]++}
    private fun sha(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
    private fun clean(){assertFalse(app.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")})}

    private class Document(val raw:File):ContentProvider(){
        var calls=0
        var at:(Int)->Unit={}
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/x-nikon-nef"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?)=
            MatrixCursor(arrayOf("_display_name")).apply{addRow(arrayOf("portrait.NEF"))}
        override fun openFile(u:Uri,m:String):ParcelFileDescriptor {
            at(++calls)
            return ParcelFileDescriptor.open(raw,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(u:Uri,v:ContentValues?):Uri=error("write")
        override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=error("write")
        override fun delete(u:Uri,s:String?,a:Array<out String>?)=error("write")
    }
    private fun document():Document {
        val file=File(app.cacheDir,"portrait.NEF").apply{writeBytes(bytes)}
        return Document(file).also{
            it.attachInfo(app,ProviderInfo().apply{authority=uri.authority})
            ShadowContentResolver.registerProviderInternal(uri.authority!!,it)
        }
    }

    @Test fun digestWithoutPreviousKeyIsBoundToOnlyThisStage(){
        val key=uri.toString()
        val stage=EditorRawStage(key,null)
        stage.use {
            assertThrows(IllegalStateException::class.java){it.digest151(key)}
            val file=it.captureVerified151(key,app.cacheDir,{}){bytes.inputStream()}
            assertEquals(file,it.captureVerified151(key,app.cacheDir,{}){error("second fetch")})
            assertEquals(sha(bytes),it.digest151(key))
            assertEquals(it.digest151(key),sha(file.readBytes()))
            assertThrows(IllegalStateException::class.java){it.digest151(key+"/2")}
        }
        assertThrows(IllegalStateException::class.java){stage.digest151(key)}
        clean()
    }

    @Test fun uncachedNumericNefStopsDuringCopyBeforeNativeProbe(){
        val input=document()
        val io=FinishIo(app)
        io.editorProxy.setEnabled(false)
        assertThrows(CancellationException::class.java){
            io.editorPreviewSource(uri,"481",FinishRecipe()){
                if(app.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")&&it.length()>0L})
                    throw CancellationException()
            }
        }
        assertEquals(1,input.calls)
        clean()
    }

    @Test fun sameNameLengthDifferentBytesAfterKeyReadMustNotReachNative(){
        val input=document()
        val io=FinishIo(app)
        io.editorProxy.setEnabled(true)
        // Descriptor metadata, digest stream, descriptor metadata, snapshot stream.
        input.at={index->if(index==3)input.raw.writeBytes(replacement)}
        assertThrows(EditorRawStage.SourceChanged::class.java){
            io.editorPreviewSource(uri,"portrait.NEF",FinishRecipe()){}
        }
        clean()
    }

    @Test fun transientDeniedIdentityCannotBypassRetainedDigest(){
        val input=document()
        val io=FinishIo(app)
        io.editorProxy.setEnabled(true)
        val key=sha(uri.toString().toByteArray())
        app.getSharedPreferences("p5-editor-proxy-v1",0).edit().putBoolean("pin:"+key,true)
            .putString("pin-sha:"+key,sha(replacement)).commit()
        input.at={if(it==2)throw SecurityException("transient denial")}
        assertThrows(EditorRawStage.SourceChanged::class.java){
            io.editorPreviewSource(uri,"portrait.NEF",FinishRecipe()){}
        }
        clean()
    }
}
