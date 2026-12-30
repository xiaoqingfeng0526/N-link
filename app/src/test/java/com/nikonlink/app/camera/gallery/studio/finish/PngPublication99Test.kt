package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class PngPublication99Test {
    private class Media(val mode:String,val dir:String):ContentProvider() {
        val bytes=ByteArrayOutputStream()
        var visible=false
        var deleted=false
        var owner=""
        var name="case_finish_e970cccc (1).png"
        var reading=false
        var verified=false
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/png"
        override fun insert(uri:Uri,v:ContentValues?):Uri {
            val ctx=checkNotNull(context)
            owner=ctx.packageName
            check(v!!.getAsInteger("is_pending")==1 && v.getAsString("mime_type")=="image/png" &&
                v.getAsString("relative_path")==dir)
            val dest=Uri.withAppendedPath(uri,"3479")
            val resolver=shadowOf(ctx.contentResolver)
            resolver.registerOutputStreamSupplier(dest) {
                object:java.io.OutputStream(){
                    override fun write(b:Int)=error("not buffered")
                    override fun write(b:ByteArray,off:Int,len:Int){
                        if(mode=="full")throw IOException("disk full")
                        bytes.write(b,off,if(mode=="short")len-1 else len)
                    }
                }
            }
            resolver.registerInputStreamSupplier(dest){
                reading=true
                bytes.toByteArray().also { if(mode=="changed")it[120]=it[120].inc() }.inputStream()
            }
            return dest
        }
        private fun matches(uri:Uri,where:String?,args:Array<out String>?,leaf:Boolean=true):Boolean {
            check(uri.lastPathSegment=="3479")
            val cols=listOf("_id","is_pending","owner_package_name","relative_path","mime_type")+
                if(leaf)listOf("_display_name") else emptyList()
            check(where==cols.joinToString(" AND "){it+"=?"})
            return args?.toList()==listOf("3479",if(visible)"0" else "1",owner,dir,"image/png")+
                if(leaf)listOf(name) else emptyList()
        }
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=
            MatrixCursor(arrayOf("_display_name")).also{if(matches(uri,s,a,false))it.addRow(arrayOf(name))}
        override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            check(verified && v!!.getAsInteger("is_pending")==0)
            if(!matches(uri,s,a) || mode=="refuse")return 0
            visible=true
            if(mode=="lost")throw IOException("lost publication reply")
            return 1
        }
        override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int {
            if(!matches(uri,s,a))return 0
            deleted=true
            return 1
        }
    }

    private fun execute(mode:String) {
        val app=RuntimeEnvironment.getApplication()
        val download=mode=="download"
        val table=if(download)MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val dir=if(download)"Download/NLinkStudio/" else "Pictures/NLinkStudio/"
        val media=Media(mode,dir)
        media.attachInfo(app,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val staged=File.createTempFile("case",".png",app.cacheDir)
        val tiff=PngExif97.encode(352,292,false,true){if(it==ExifInterface.TAG_LENS_MODEL)"NIKKOR Z" else null}
        val sink=PngBandSink97(staged,352,292,tiff,Runnable{})
        val random=java.util.Random(3)
        try {sink.write(IntArray(352*292){random.nextInt()},292);sink.finish()} finally {sink.close()}
        val expected=staged.readBytes()
        check(expected.size>131072)
        val result=runCatching{
            PngPublication99.publish(app,table,dir,"case_finish_e970cccc.png",{staged},{
                if((mode=="stop" && media.bytes.size()>0) || (mode=="late" && media.verified))
                    throw CancellationException()
            },{u,hash,n->
                check(!media.visible && media.reading && u.lastPathSegment=="3479")
                check(n==expected.size.toLong() && hash==PublicationSeal12.toHex(PublicationSeal12.sha256().digest(expected)))
                media.verified=true
                if(mode=="owner")media.owner="foreign"
            }){release->if(mode=="stale")error("model replaced") else release()}
        }
        assertFalse(mode,staged.exists())
        if(mode=="ok"||download){
            assertEquals(Uri.withAppendedPath(table,"3479"),result.getOrThrow())
            assertTrue(media.visible && media.verified && !media.deleted)
            assertArrayEquals(expected,media.bytes.toByteArray())
            assertEquals("NIKKOR Z",ExifInterface(media.bytes.toByteArray().inputStream()).getAttribute(ExifInterface.TAG_LENS_MODEL))
        }else{
            assertTrue(mode,result.isFailure)
            if(mode in setOf("stop","late")) assertTrue(result.exceptionOrNull() is CancellationException)
            assertEquals(mode,mode=="lost",media.visible)
            assertEquals(mode,mode!="lost" && mode!="owner",media.deleted)
        }
    }
    @Test fun publishesAutoRenamedGalleryAndDownloads(){ execute("ok");execute("download") }
    @Test fun cancelledDuringWriteAndAfterReadback(){execute("stop");execute("late")}
    @Test fun rejectsShortChangedAndFull(){execute("short");execute("changed");execute("full")}
    @Test fun keepsVisibleOrForeignRows(){execute("lost");execute("owner")}
    @Test fun commitGatesAreFinal(){execute("refuse");execute("stale")}
}
