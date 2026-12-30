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
class Receipt162Test {
    @Test fun strongReceipt() {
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
        val jpeg=CameraFile(42,"DSC.JPG",567L,0x3801,1,CameraFileFormat.JPEG,
            captureTimeMillis=1734000000000L,captureProof158="123:20241212T120000")
        val jpg="img".repeat(189).toByteArray()
        val raw=ByteArray(12000){it.toByte()}
        val sha=shaOfStream47(raw.inputStream())
        val source=RawSource47(rawHash47("A"),jpeg,shaOfStream47(jpg.inputStream()))
        fun uri(id:Int)=Uri.parse("content://media/external/file/"+id)
        val resolver=org.robolectric.Shadows.shadowOf(ctx.contentResolver)
        resolver.registerInputStreamSupplier(uri(12)){jpg.inputStream()}
        resolver.registerInputStreamSupplier(uri(13)){raw.inputStream()}
        val first=store.remember(uri(12),source,source.cameraSha)
        val cold=RawPairStore47(ctx)
        assertEquals(first,cold.source(uri(12)))
        cold.rememberNef(uri(12),first,StoredNef47(uri(13),sha,12000,"DSC.NEF"))
        assertEquals(uri(13),cold.forDownload56(uri(12),first){}?.raw)
        jpg[0]++
        assertThrows(IllegalStateException::class.java){cold.forDownload56(uri(12),first){}}
        jpg[0]--
        val foreign=source.copy(jpeg=jpeg.copy(captureProof158="124:20241212T120000"))
        val path=java.io.File(ctx.noBackupFilesDir,"raw-links-47/j-"+rawHash47("media:12"))
        // Present a new import at the same MediaStore ID with its own JPEG record and
        // the untouched legacy RAW link still present. JVM Windows rename cannot replace
        // a live AtomicFile. Use a separate sandbox so all prior receipts remain intact.
        fun fork162(name:String):RawPairStore47 {
            val folder=java.io.File(ctx.noBackupFilesDir,name)
            val links=java.io.File(folder,"raw-links-47").apply{mkdirs()}
            path.parentFile!!.listFiles()!!.filter{it.name.startsWith("n56-")}.forEach{
                it.copyTo(java.io.File(links,it.name))
            }
            return RawPairStore47(object:android.content.ContextWrapper(ctx){
                override fun getNoBackupFilesDir()=folder
            })
        }
        val second=fork162("foreign")
        val other=second.remember(uri(12),foreign,source.cameraSha)
        assertNull(second.forDownload56(uri(12),other){})
        assertThrows(IllegalStateException::class.java){second.forDownload56(uri(12),first){}}
        assertNull(second.expectedRawSha56(uri(12),other))
        val legacy=source.copy(jpeg=jpeg.copy(captureProof158=null))
        val third=fork162("legacy")
        val old=third.remember(uri(12),legacy,source.cameraSha)
        assertNull(third.forDownload56(uri(12),old){})
        assertEquals(old,third.source(uri(12)))
        val reintroduced=cold.remember(uri(12),source,source.cameraSha)
        assertEquals(uri(13),cold.forDownload56(uri(12),reintroduced){}?.raw)
        val corrupt=fork162("corrupt")
        corrupt.remember(uri(12),source,source.cameraSha)
        val changed=java.io.File(ctx.noBackupFilesDir,"corrupt/raw-links-47/"+path.name)
        val text=changed.readText()
        check(text.contains("123:20241212T120000"))
        changed.writeText(text.replace("123:20241212T120000","124:20241212T120000"))
        assertThrows(IllegalStateException::class.java){corrupt.source(uri(12))}
        assertEquals(first,cold.source(uri(12)))
    }
}
