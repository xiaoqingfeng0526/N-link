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
class PinnedShare142Test {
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
    private val id="nlink142.pin"
    private val uri=Uri.parse("content://$id/481")
    private val file by lazy { File(app.filesDir,"photo.jpg") }
    private val io by lazy { FinishIo(app) }
    private val camera by lazy { Camera(file,"image/jpeg","source.jpg").also{
        it.attachInfo(app,ProviderInfo().also{info->info.authority=id})
        ShadowContentResolver.registerProviderInternal(id,it)
    }}
    private fun jpeg(rgb:Int):ByteArray{
        val bmp=Bitmap.createBitmap(307,215,Bitmap.Config.ARGB_8888)
        try{
            bmp.eraseColor(rgb)
            return java.io.ByteArrayOutputStream().use{check(bmp.compress(Bitmap.CompressFormat.JPEG,92,it));it.toByteArray()}
        }finally{bmp.recycle()}
    }
    private fun sha(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
    private val a by lazy {jpeg(0xffee0000.toInt())}
    private val b by lazy {jpeg(0xff0000ee.toInt())}
    private fun init(){
        camera.offline=false
        file.writeBytes(a)
        val alias=sha(uri.normalizeScheme().toString().toByteArray())
        app.getSharedPreferences("p5-editor-proxy-v1",0).edit().putBoolean("pin:"+alias,true)
            .putString("pin-sha:"+alias,sha(a)).commit()
        assertEquals(sha(a),io.editorProxy.retainedSha142(uri))
    }
    private fun render()=io.renderJpeg(uri,"source.jpg",FinishRecipe(),null,{},{})
    private fun pixel(out:File):Int{
        val bmp=checkNotNull(android.graphics.BitmapFactory.decodeFile(out.path))
        return try{bmp.getPixel(30,30)}finally{bmp.recycle();out.delete()}
    }
    private fun clean(){assertFalse(app.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-share-original-")})}
    @Test fun pinnedOriginalRendersButReplacementNeverEscapes(){
        init()
        val before=pixel(render())
        assertTrue(android.graphics.Color.red(before)>200)
        file.writeBytes(b)
        try{
            val after=pixel(render())
            fail("wrong pinned share escaped: "+before.toUInt().toString(16)+" -> "+after.toUInt().toString(16))
        } catch(e:IllegalStateException){assertTrue(e.message.orEmpty().contains("更换"))}
        clean()
    }
    @Test fun readThroughSnapshotFailClosedOnLateChangeOrRevokeOrCancel(){
        for(kind in listOf("late","offline","cancel","temporary")){
            init()
            val stage=File(app.cacheDir,"result.jpg")
            var cancel=false
            val status=runCatching {
                io.editorProxy.renderPinnedShare142(app,uri,sha(a),"source.jpg",{
                    if(cancel)throw java.util.concurrent.CancellationException()
                }){copy->
                    file.writeBytes(b)
                    assertArrayEquals(a,File(copy.path!!).readBytes())
                    if(kind=="offline")camera.offline=true
                    if(kind=="cancel")cancel=true
                    if(kind=="temporary")file.writeBytes(a)
                    stage.apply{writeBytes(a)}
                }
            }
            if(kind=="temporary"){assertEquals(stage,status.getOrThrow());assertTrue(stage.delete())}
            else{
                val e=status.exceptionOrNull()
                assertTrue(when(kind){
                    "late" -> e is IllegalStateException
                    "offline" -> e is java.io.FileNotFoundException
                    else -> e is java.util.concurrent.CancellationException
                })
                assertFalse(stage.exists())
            }
            clean()
        }
    }
}
