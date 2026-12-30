package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryStream
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class LookRecovery145Test {
    @Test fun firstWorkerExportSweepsOnceAndPreservesLiveAndUnrelatedEntries(){
        val ctx=RuntimeEnvironment.getApplication()
        val dir=ctx.cacheDir
        val source=File(dir,"camera-source.jpg")
        val bmp=Bitmap.createBitmap(139,97,Bitmap.Config.ARGB_8888)
        try{bmp.eraseColor(0xff1762ee.toInt());source.outputStream().use{check(bmp.compress(Bitmap.CompressFormat.JPEG,95,it))}}
        finally{bmp.recycle()}
        val original=source.readBytes()
        fun orphan(name:String,base:File=dir)=File(base,"nlink-ephemeral-look-v3-$name.argb").apply{writeText("stale")}
        val old=orphan("001")
        val similar=orphan("01x")
        val nested=orphan("002",File(dir,"nested").apply{mkdir()})
        val outside=orphan("003",ctx.filesDir)
        val io=FinishIo(ctx)
        fun export(){
            val output=io.renderJpeg(Uri.fromFile(source),"camera-source.jpg",FinishRecipe(),null,{},{})
            try{assertTrue(output.length()>0)}finally{output.delete()}
        }
        val root=dir.toPath()
        val pool=Executors.newSingleThreadExecutor()
        try{
            requireNotNull(LookSpool.open(root,19,2,2,152){}).use{spool->
                val words=IntArray(38){it or 0xff000000.toInt()}
                spool.append(0,2,words)
                val active=dir.listFiles()!!.single{it.name.startsWith("nlink-ephemeral-look-v3-")&&it!=old&&it!=similar}
                export()
                assertTrue("do not claim the sweep on the main thread",old.exists())
                pool.submit{export()}.get(30,TimeUnit.SECONDS)
                assertFalse("ordinary non-spool export left last process's spool",old.exists())
                val late=orphan("004")
                pool.submit{export()}.get(30,TimeUnit.SECONDS)
                assertTrue("must not rescan per render",late.exists())
                assertTrue(active.exists());assertEquals(1,LookSpool.removeAbandoned(root))
                assertTrue(active.exists());assertFalse(late.exists())
                spool.finish()
                val result=IntArray(38)
                spool.read(0,2,result)
                assertArrayEquals(words,result)
                for(f in listOf(similar,nested,outside))assertEquals("stale",f.readText())
                assertArrayEquals(original,source.readBytes())
            }
        }finally{
            pool.shutdownNow()
        }
    }
    @Test fun directoryIterationIoFailureDoesNotFailAnExport(){
        val root=RuntimeEnvironment.getApplication().cacheDir.toPath()
        var closed=false
        val list:()->DirectoryStream<Path> = {
            object:DirectoryStream<Path>{
                override fun iterator():MutableIterator<Path> = throw DirectoryIteratorException(IOException("injected"))
                override fun close(){closed=true}
            }
        }
        val companion=LookSpool.Companion
        val scan=companion.javaClass.getDeclaredMethod("scan145",Path::class.java,Function0::class.java)
        scan.isAccessible=true
        assertEquals(0,scan.invoke(companion,root,list))
        assertTrue(closed)
    }
}
