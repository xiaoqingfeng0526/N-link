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
@Config(sdk=[34],manifest=Config.NONE,application=Application::class,shadows=[PinRename141::class])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Retained142Test {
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


    private val uri=Uri.parse("content://nlink142.pin/doc/481")
    private val dir get()=File(app.noBackupFilesDir,"studio-editor-proxy-v1/retained")
    private val source get()=File(app.filesDir,"photo142.jpg")
    private lateinit var provider:Camera
    private lateinit var kept:File
    private lateinit var identity:String
    private var pixel=0

    private fun open(checkpoint:()->Unit={}):FinishIo.Decoded {
        val io=FinishIo(app)
        val name=FinishFiles(app,io.assets).name(uri)
        return io.editorPreviewSource(uri,name,FinishRecipe(),checkpoint=checkpoint)
    }
    // The existing asynchronous writer is single-threaded. Join it before changing source availability.
    private fun flushed(){
        val f=EditorProxyStore::class.java.getDeclaredField("writer").apply{isAccessible=true}
        val queue=f.get(null) as java.util.concurrent.ThreadPoolExecutor
        val until=System.nanoTime()+15_000_000_000L
        // A dequeued job need not count as active yet. Wait on a FIFO barrier.
        while(true){
            val barrier=try{queue.submit(Runnable {})}catch(e:java.util.concurrent.RejectedExecutionException){
                if(queue.isShutdown || System.nanoTime()>=until)throw e
                Thread.sleep(5)
                continue
            }
            barrier.get(until-System.nanoTime(),java.util.concurrent.TimeUnit.NANOSECONDS)
            return
        }
    }
    @org.junit.Before fun pin(){
        val img=Bitmap.createBitmap(214,177,Bitmap.Config.ARGB_8888)
        try{
            img.eraseColor(0xff118eca.toInt())
            source.outputStream().use{check(img.compress(Bitmap.CompressFormat.JPEG,92,it))}
        }finally{img.recycle()}
        identity=hash(source.readBytes())
        provider=Camera(source,"image/jpeg","valid.jpg")
        provider.attachInfo(app,ProviderInfo().also{it.authority=uri.authority})
        ShadowContentResolver.registerProviderInternal(uri.authority!!,provider)
        val am=app.getSystemService(android.app.ActivityManager::class.java)
        org.robolectric.Shadows.shadowOf(am).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply{
            availMem=2L shl 30;totalMem=8L shl 30})
        ExportPressure.connect(app)
        // Robolectric rewinds uptime between tests but retains the admission sample
        // and last monitor frame in a shared SDK sandbox. Advance the test clock only.
        val pressure=ExportPressure::class.java
        val sample=(pressure.getDeclaredField("cached").apply{isAccessible=true}
            .get(ExportPressure) as java.util.concurrent.atomic.AtomicReference<*>).get()!!
        val stamp=sample.javaClass.getDeclaredField("stamp").apply{isAccessible=true}.getLong(sample)
        val draw=pressure.getDeclaredField("latestDraw").apply{isAccessible=true}.getLong(ExportPressure)
        val now=android.os.SystemClock.uptimeMillis()
        android.os.SystemClock.sleep(maxOf(now,stamp,draw)+901L-now)
        assertEquals(QueuedMonitorPressure.PASSIVE,ExportPressure.queuedMonitorPressure())
        org.robolectric.shadows.ShadowStatFs.registerStats(app.noBackupFilesDir.path,3000000,2500000,2400000)
        val cache=EditorProxyStore(app)
        cache.setPinned(uri,true)
        val frame=open()
        try{pixel=frame.bitmap.getPixel(37,84);assertEquals(identity,frame.editorSourceSha)}
        finally{frame.bitmap.recycle();flushed()}
        assertEquals(EditorProxyStore.Pin.AVAILABLE,cache.pinStatus(uri))
        kept=dir.listFiles()!!.single{it.name.endsWith(".p5")}
        provider.offline=true
        checkOpen(true)
    }
    private fun checkOpen(offline:Boolean) {
        val frame=open()
        try{
            assertEquals(offline,frame.editorOffline)
            assertEquals(pixel,frame.bitmap.getPixel(37,84))
            assertEquals(identity,frame.editorSourceSha)
        }finally{frame.bitmap.recycle();flushed()}
    }
    private fun failReading(fault:Throwable,replace:Boolean=false){
        val expected=hash(kept.readBytes())
        var injected=false
        val cause=runCatching{ open{
            if(!injected && Thread.currentThread().stackTrace.any{
                it.className==EditorProxyCodec::class.java.name&&it.methodName=="read"}){
                injected=true
                if(replace){
                    val other=File(dir,"replacement.tmp")
                    kept.copyTo(other)
                    java.nio.file.Files.move(other.toPath(),kept.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                }
                throw fault
            }
        }.bitmap.recycle() }.exceptionOrNull()
        assertTrue(injected)
        assertTrue("retained proxy vanished after "+fault::class.simpleName,kept.isFile)
        assertEquals(expected,hash(kept.readBytes()))
        if(fault is java.util.concurrent.CancellationException||fault is InterruptedException)
            assertSame(fault,cause)
        else assertTrue(cause?.message.orEmpty().contains("重新连接原片"))
        checkOpen(true)
    }
    @Test fun transientReadFailureDoesNotUnlink(){
        failReading(java.io.IOException("read interrupted"))
        failReading(SecurityException("grant unavailable"))
    }
    @Test fun cancelledReaderCannotDeleteNewerPin(){
        failReading(java.io.IOException("older reader failed"),true)
    }
    @Test fun cancellationAndExplicitUnpinHaveDifferentEffects(){
        failReading(java.util.concurrent.CancellationException("photo changed"))
        failReading(InterruptedException())
        val cache=EditorProxyStore(app)
        cache.clearOrdinary()
        checkOpen(true)
        cache.setPinned(uri,false)
        assertFalse(kept.exists())
        assertEquals(EditorProxyStore.Pin.OFF,cache.pinStatus(uri))
    }
    @Test fun corruptRecordRecoversOnlyFromVerifiedSource(){
        val good=kept.readBytes()
        val alternate=File(dir.parentFile,"evictable/"+kept.name.substringAfter('-'))
        alternate.parentFile!!.mkdirs()
        alternate.writeBytes(good)
        val bad=good.copyOf(24)
        kept.writeBytes(bad)
        val problem=runCatching{open().bitmap.recycle()}.exceptionOrNull()
        assertTrue(problem?.message.orEmpty().contains("重新连接原片"))
        assertArrayEquals(bad,kept.readBytes())
        provider.offline=false
        val correct=source.readBytes()
        source.writeBytes(correct+1.toByte())
        assertThrows(IllegalStateException::class.java){open().bitmap.recycle()}
        assertArrayEquals(bad,kept.readBytes())
        source.writeBytes(correct)
        checkOpen(false)
        assertTrue(kept.length()>bad.size)
        provider.offline=true
        EditorProxyStore(app).clearOrdinary()
        assertFalse(alternate.exists())
        checkOpen(true)
    }
}
