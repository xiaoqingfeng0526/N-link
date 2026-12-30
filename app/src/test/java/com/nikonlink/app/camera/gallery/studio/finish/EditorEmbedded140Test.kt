package com.nikonlink.app.camera.gallery.studio.finish

import android.content.*
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorEmbedded140Test {
    private val c get()=RuntimeEnvironment.getApplication()
    private val io by lazy { FinishIo(c) }
    private val raw get()=File(c.cacheDir,"capture.NEF")
    private val journal get()=CaptureSourceJournal11(File(c.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
    private val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private val public=Uri.parse("content://media/external_primary/images/media/140")
    private fun fixture(publish:Boolean):Uri {
        val jpeg=ByteArrayOutputStream()
        val b=Bitmap.createBitmap(247,179,Bitmap.Config.ARGB_8888)
        try{
            b.setPixels(IntArray(b.width*b.height){-16777216 or ((it*1937) and 16777215)},0,b.width,0,0,b.width,b.height)
            check(b.compress(Bitmap.CompressFormat.JPEG,90,jpeg))
        }finally{ b.recycle() }
        val t=ByteBuffer.allocate(128+jpeg.size()).order(ByteOrder.LITTLE_ENDIAN)
        t.putShort(0x4949).putShort(42).putInt(8).putShort(2)
        fun tag(k:Int,v:Int){ t.putShort(k.toShort()).putShort(4).putInt(1).putInt(v) }
        tag(0x201,128);tag(0x202,jpeg.size());t.putInt(0)
        t.position(128);t.put(jpeg.toByteArray())
        raw.writeBytes(t.array())
        val e=journal.prepare(raw,raw.name,"{}",publish,null,1L,{it},{})
        journal.acknowledge(e)
        val u=Uri.fromFile(e.source)
        if(publish){
            val alias=JSONObject().put("owned",u.toString()).put("original",public.toString()).put("sha",e.sha).toString()
            check(c.getSharedPreferences("capture-origin47",0).edit().putString(sourceUri(u.toString()),alias)
                .putString(sourceUri(public.toString()),alias).commit())
        }
        return u
    }
    private fun checkClean(){assertFalse(c.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")})}
    private fun preview(u:Uri)=io.editorPreviewSource(u,raw.name,r){}
    class Shelf(val file:File):ContentProvider(){
        var opens=0
        var revokedAt=Int.MAX_VALUE
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/x-nikon-nef"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?)=
            MatrixCursor(p!!).apply{addRow(p.map{key->when(key){
                "_display_name"->file.name
                "_size"->file.length()
                "mime_type"->"image/x-nikon-nef"
                "_id"->140L
                else->0L
            }})}
        override fun openFile(u:Uri,m:String):ParcelFileDescriptor{
            if(++opens>=revokedAt)throw SecurityException("revoked")
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(u:Uri,v:ContentValues?):Uri=error("write")
        override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=error("write")
        override fun delete(u:Uri,s:String?,a:Array<out String>?)=error("write")
    }
    @Test fun linkedEmbeddedPreviewReadsTwiceAndChecksFinalGrant(){
        val u=fixture(true)
        val p=Shelf(raw)
        p.attachInfo(c,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",p)
        rejectEmbedded{preview(u)}
        println("publicSHA="+p.opens+" bytes="+raw.length())
        assertEquals(2,p.opens)
        p.revokedAt=p.opens+2
        assertThrows(EditorRawStage.SourceChanged::class.java){preview(u)}
        checkClean()
    }

    private fun rejectEmbedded(load:()->FinishIo.Decoded){
        val e=assertThrows(IllegalStateException::class.java){
            val input=load()
            input.bitmap.recycle()
            fail("Embedded JPEG reached the RAW worker")
        }
        assertFalse(e is EditorRawStage.SourceChanged)
        assertEquals("当前只能读取内嵌 JPEG，无法用于 RAW 调整，请检查原片或显影支持。",e.message)
        checkClean()
    }

    @Test fun contentAndPrivateCameraLookNeverFeedEmbeddedJpegToWorker(){
        val u=fixture(false)
        val p=Shelf(raw)
        p.attachInfo(c,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",p)
        for(mode in RawDevelopMode.entries){
            val saved=r.copy(color=r.color.copy(rawDevelop=mode,adjust=Adjust(basic=BasicAdjust(
                exposure=1.25f,temperature=-25f,tint=11f))))
            rejectEmbedded{io.editorPreviewSource(public,"origin.nef",saved){}}
            rejectEmbedded{io.editorPreviewSource(public,"481",saved){}}
            rejectEmbedded{io.editorPreviewSource(u,"origin.nef",saved){}}
        }
        val only=io.previewSource(u,raw.name,r)
        try{
            assertTrue(only.sourceDescription.contains("非 RAW"))
            assertNull(only.rawPreview)
        }finally{only.bitmap.recycle()}
        val jpeg=File(c.cacheDir,"real-photo.jpg")
        jpeg.writeBytes(raw.inputStream().use{checkNotNull(NefEmbeddedPreview.extract(it.channel))})
        val photo=io.editorPreviewSource(Uri.fromFile(jpeg),jpeg.name,r){}
        try{
            assertEquals(247,photo.bitmap.width);assertEquals(179,photo.bitmap.height)
            assertNull(photo.rawPreview)
        }finally{photo.bitmap.recycle()}
    }

    @Test fun existingRawEditsNeverReachJpegWorker(){
        val u=fixture(false)
        val saved=r.copy(color=r.color.copy(adjust=Adjust(basic=BasicAdjust(
            exposure=1.25f,temperature=-25f,tint=11f))))
        var worker=false
        rejectEmbedded{
            io.editorPreviewSource(u,"origin.nef",saved){}.also{worker=true}
        }
        assertFalse(worker)
        rejectEmbedded{preview(u)}
        val p=checkNotNull(EditorCapture137.resolve(c,u){})
        rejectEmbedded{EditorRawReader138.previewCapture(c,io,p,saved){}}
        val png=r.copy(export=r.export.copy(format=StillFormat129.PNG))
        assertThrows(IllegalArgumentException::class.java){io.renderNefPng(u,raw.name,png,{},{})}
        val err=assertThrows(IllegalStateException::class.java){io.renderJpeg(u,raw.name,r,null,{},{})}
        assertTrue(err.message.orEmpty().contains("NEF"))
        println("embedded refused before worker, no RAW output")
        checkClean()
    }

    @Test fun noReceiptBypassCancellationAndLateReplacement(){
        val u=fixture(false)
        val p=checkNotNull(EditorCapture137.resolve(c,u){})
        fun staged()=c.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")&&it.length()>0L}
        assertThrows(CancellationException::class.java){
            io.editorPreviewSource(u,raw.name,r){if(staged())throw CancellationException()}
        }
        checkClean()
        var changed=false
        assertThrows(EditorRawStage.SourceChanged::class.java){
            io.editorPreviewSource(u,raw.name,r){
                if(!changed&&staged()){
                    changed=true
                    val file=File(u.path!!)
                    file.writeBytes(file.readBytes().also{it[80]++})
                }
            }
        }
        assertTrue(changed)
        assertThrows(EditorRawStage.SourceChanged::class.java){EditorRawReader138.previewCapture(c,io,p,r){}}
        checkClean()
    }
}
