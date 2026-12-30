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
/** Pinned shares and an active production RAW spool use the same cache floor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Quota156Test {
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

    private val floor=512L shl 20
    private val spool=4L*8280*5520
    private val reserve=RawSpool145(2).reserve(spool)
    private fun volume(free:Long)=object:File(app.cacheDir,"share156"){
        override fun getUsableSpace()=free
    }.apply{mkdirs()}
    private fun volumeContext(cache:File)=object:android.content.ContextWrapper(app){
        override fun getCacheDir()=cache
    }
    private fun <T> activeRaw(cache:File,body:()->T):T {
        val token=RawSpool145(2)
        val hidden=GuidedBandTone::class.java.getDeclaredMethod("openSpool",Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Function0::class.java).apply{isAccessible=true}
        val checkpoint:()->Unit={}
        return GuidedBandTone(ColorLayer(),spoolDir=cache,rawSource=true,trial145=token).use {
            hidden.invoke(it,8280,5520,1,checkpoint)
            check(token.used && !token.diskDenied)
            body()
        }
    }
    @Test fun retainedCopyCannotSpendAnActiveRawReservation() {
        init()
        val root=volume(floor+spool+reserve+1)
        val ctx=volumeContext(root)
        val pool=java.util.concurrent.Executors.newSingleThreadExecutor()
        var rendered=0L
        fun share()=io.editorProxy.renderPinnedShare142(ctx,uri,sha(a),"source.jpg",{}){
            rendered=File(it.path!!).length()
            File(root,"served.jpg").apply{writeBytes(a)}
        }
        try{
            activeRaw(root){
                val result=pool.submit<Throwable?>{runCatching{share().delete()}.exceptionOrNull()}.get(15,java.util.concurrent.TimeUnit.SECONDS)
                println("spool=8280x5520 availableAfterBudget=1 copied=$rendered failure="+result?.message)
                check(LookSpool.removeAbandoned(root.toPath())==0)
                check(root.listFiles().orEmpty().any{it.name.startsWith("nlink-ephemeral-look")})
                check(result!=null && result.message.orEmpty().contains("空间") && rendered==0L)
            }
            check(share().delete() && rendered==a.size.toLong())
            check(file.readBytes().contentEquals(a))
        }finally{pool.shutdownNow()}
    }
    @Test fun preserveLegacyWithoutLeaseAndCollectOnlyOurOwn() {
        init()
        val root=volume(floor+(640L shl 20))
        val old=File(root,"nlink-share-original-945716.nef").apply{writeBytes(a)}
        val unrelated=File(root,"nlink-share-original-abc.img").apply{writeBytes(a)}
        val dir=File(root,".nlink-pinned156").apply{mkdirs()}
        val bad=File(dir,"share-888.img.lock").apply{writeText("not ours")}
        val keep=File(dir,"share-888.img").apply{writeBytes(a)}
        val mine=File(dir,"share-123.nef.lock").apply{writeText("nlink-pin-156")}
        val orphan=File(dir,"share-123.nef").apply{writeBytes(b)}
        LookSpool.recoverOnce145(root.toPath())
        check(!orphan.exists() && !mine.exists())
        check(old.exists() && unrelated.exists() && bad.exists() && keep.readBytes().contentEquals(a))
    }
    @Test fun twoSharesAndRealSpoolCanOverlapThenCancelOnlyOne() {
        init()
        val root=volume(floor+spool+reserve+(32L shl 20))
        val ctx=volumeContext(root)
        val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
        val entered=java.util.concurrent.CountDownLatch(2)
        val release=java.util.concurrent.CountDownLatch(1)
        val dirs=java.util.concurrent.ConcurrentHashMap<Int,File>()
        val sec=java.util.concurrent.TimeUnit.SECONDS
        val names=List(2){File(root,"stage-$it.jpg")}
        try{
            activeRaw(root){
                val jobs=List(2){index->
                    pool.submit<Result<File>>{
                        var cancel=false
                        runCatching {
                            io.editorProxy.renderPinnedShare142(ctx,uri,sha(a),"source.jpg",{
                                if(cancel)throw java.util.concurrent.CancellationException()
                            }){copy->
                                dirs[index]=File(copy.path!!)
                                entered.countDown()
                                check(release.await(15,sec))
                                check(dirs[index]!!.readBytes().contentEquals(a))
                                cancel=index==0
                                names[index].apply { writeBytes(a) }
                            }
                        }
                    }
                }
                check(entered.await(10,sec))
                check(dirs.values.toSet().size==2)
                LookSpool.recoverOnce145(root.toPath())
                check(LookSpool.removeAbandoned(root.toPath())==0)
                check(ShareTemp156.sweep(root.toPath())==0)
                check(dirs.values.all{it.readBytes().contentEquals(a)})
                release.countDown()
                check(jobs[0].get(10,sec).exceptionOrNull() is java.util.concurrent.CancellationException)
                check(jobs[1].get(10,sec).getOrThrow().readBytes().contentEquals(a))
                check(!names[0].exists() && names[1].delete())
                check(dirs.values.none{it.exists()})
                check(root.listFiles().orEmpty().any{it.name.startsWith("nlink-ephemeral-look")})
                println("shares active=2 cancel=1 success=1 simultaneousRawSpool=true")
            }
            check(file.readBytes().contentEquals(a))
            check(File(root,".nlink-pinned156").listFiles().orEmpty().isEmpty())
        }finally{release.countDown();pool.shutdownNow()}
    }
}
