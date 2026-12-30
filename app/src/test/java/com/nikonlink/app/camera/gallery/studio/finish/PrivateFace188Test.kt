package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class PrivateFace188Test {
    private val ctx:Context get()=RuntimeEnvironment.getApplication()
    private val safe=JpegPacket76.Pressure(2048L shl 20,false,1,0,QueuedMonitorPressure.PASSIVE,0,1)
    private val stack get()=requireNotNull(PortraitLayer.combine(listOf(
        "textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify").map { id->
        val p=PortraitHost.algorithms.single{it.id==id}
        PortraitLayer(p.id,p.revision,p.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
    }))
    private val recipe get()=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE),color=ColorLayer(source=ColorSource.CUBE,cubePath="a.cube",
        cubeSha256="b".repeat(64),portrait=stack,aes=AesLook("firered_edit_v1p1",.7f,.85f),
        adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
        develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f))))
    private val bytes=ByteArray(200000){it.toByte()}
    private fun sha(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
    private fun take(u:Uri,r:FinishRecipe=recipe,p:JpegPacket76.Pressure=safe,h:Long=128L shl 20,
                     route:AesColorRoute=AesColorRoute())=PrivateFace188.select(ctx,u,r,route,p,h)
    private fun input(f:File):Uri {
        f.parentFile!!.mkdirs()
        f.writeBytes(bytes)
        return Uri.fromFile(f)
    }

    @Test fun receiptProtectedCameraRawOrPrivateImportOnly(){
        val f=File(ctx.cacheDir,"studio-source/unpaired47-"+sha(bytes)+".nef")
        val u=input(f)
        if(com.nikonlink.app.BuildConfig.BUILD_TYPE!="preview" || com.nikonlink.app.BuildConfig.NLINK_HTP14 ||
            RawSpool145.ARM !in 1..2){assertNull(take(u));return}
        val p=checkNotNull(take(u))
        p.attest(sha(bytes))
        assertArrayEquals(bytes,p.open(u).use{it.readBytes()})
        assertNotNull(take(u,recipe.copy(export=recipe.export.copy(format=StillFormat129.PNG))))
        val b=input(File(ctx.filesDir,"import/portrait.NEF"))
        assertNotNull(take(b))
        assertThrows(IllegalStateException::class.java){p.open(b).close()}
        assertThrows(IllegalStateException::class.java){p.attest("a".repeat(64))}
        assertNull(take(u.buildUpon().appendQueryParameter("x","y").build()))
        assertNull(take(input(File(ctx.cacheDir,"studio-source/other.nef"))))
        assertNull(take(input(File(ctx.noBackupFilesDir,"capture-source-v11/origin.nef"))))
        assertNull(take(input(File(ctx.cacheDir,"alternate.nef"))))
        assertNull(take(input(File(ctx.filesDir,"import/image.jpg"))))
        assertNull(take(Uri.fromFile(File(ctx.filesDir,"import/../import/portrait.NEF"))))
        assertNull(take(Uri.parse("content://media/1")))
        assertNull(take(u,p=safe.copy(status=QueuedMonitorPressure.READY)))
        assertNull(take(u,p=safe.copy(thermal=2)))
        assertNull(take(u,h=72L shl 20))
        assertNull(take(u,route=AesColorRoute(gpu=true)))
        assertNull(take(u,recipe.copy(export=recipe.export.copy(ultraHdr=true))))
        assertNull(take(u,recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOCIAL))))
        assertNull(take(u,recipe.copy(color=recipe.color.copy(portrait=null))))
        assertNull(take(u,recipe.copy(color=recipe.color.copy(aes=null))))
        val point=recipe.copy(color=recipe.color.copy(adjust=Adjust()))
        assertNotNull(take(u,point))
        assertFalse(RawSpool145.supports(point,true,AesColorRoute()))
        assertFalse(RawSpool145.hotEligible149(point,false))
        assertNull(take(u,point.copy(export=point.export.copy(format=StillFormat129.PNG))))
        assertNull(take(u,point,route=AesColorRoute(gpu=true)))
        assertNull(take(u,point,p=safe.copy(status=QueuedMonitorPressure.READY)))
        assertNull(take(u,point,p=safe.copy(thermal=2)))
        assertNull(take(u,point,h=72L shl 20))
        assertNull(ExportPerf.record(ExportPerf.Trace("F")){take(u,point)})
        assertNull(ExportPerf.record(ExportPerf.Trace("F")){take(u)})
    }

    private fun gate(io:FinishIo,u:Uri,p:PrivateFace188):Any {
        val k=Class.forName("com.nikonlink.app.camera.gallery.studio.finish.FinishIo\$PublicRaw150")
        k.getDeclaredConstructor(FinishIo::class.java,Uri::class.java)
        return k.getDeclaredConstructor(FinishIo::class.java,Uri::class.java,PrivateFace188::class.java)
            .apply{isAccessible=true}.newInstance(io,u,p)
    }
    private fun call(o:Any,name:String,vararg args:Any?):Any? {
        val method=o.javaClass.declaredMethods.single{it.name==name}
        method.isAccessible=true
        return try{method.invoke(o,*args)}catch(e:InvocationTargetException){throw e.targetException}
    }
    private fun copy(io:FinishIo,u:Uri,p:PrivateFace188,check:()->Unit={})=
        call(io,"rawJobSnapshot",u,check,ExportPerf.Trace("F"),null,p) as AutoCloseable?
    @Test fun sameSizeSameTimeReplacedBeforePublishAndNoLeaseReuse(){
        val io=FinishIo(ctx)
        val file=File(ctx.filesDir,"item.NEF")
        val u=input(file)
        if(com.nikonlink.app.BuildConfig.BUILD_TYPE!="preview" || com.nikonlink.app.BuildConfig.NLINK_HTP14 ||
            RawSpool145.ARM !in 1..2){assertNull(take(u));return}
        val p=checkNotNull(take(u))
        val guard=gate(io,u,p)
        val changed=bytes.copyOf().also{it[97]++}
        val digest=sha(bytes)
        val owner=checkNotNull(copy(io,u,p))
        val f=call(owner,"getFile") as File
        val read=Uri.fromFile(f)
        val noop:()->Unit={}
        owner.use{
            assertEquals(digest,call(owner,"verifiedDigest",read))
            call(guard,"acquired",digest)
            assertThrows(IllegalStateException::class.java){call(owner,"verifiedDigest",u)}
            val other=checkNotNull(copy(io,u,p))
            other.use{
                val twin=Uri.fromFile(call(other,"getFile") as File)
                assertThrows(IllegalStateException::class.java){call(owner,"verifiedDigest",twin)}
            }
        }
        assertFalse(f.exists())
        assertThrows(IllegalStateException::class.java){call(owner,"verifiedDigest",read)}
        call(guard,"finalCheck",digest,bytes.size.toLong(),noop)
        val t=file.lastModified()
        file.writeBytes(changed);check(file.setLastModified(t))
        assertThrows(IllegalStateException::class.java){call(guard,"finalCheck",digest,bytes.size.toLong(),noop)}
        assertArrayEquals(changed,file.readBytes())
    }
    @Test fun cameraClaimMismatchAndCancelClose(){
        val io=FinishIo(ctx)
        val f=File(ctx.cacheDir,"studio-source/unpaired47-"+sha(bytes)+".nef")
        val u=input(f)
        if(com.nikonlink.app.BuildConfig.BUILD_TYPE!="preview" || com.nikonlink.app.BuildConfig.NLINK_HTP14 ||
            RawSpool145.ARM !in 1..2){assertNull(take(u));return}
        val p=checkNotNull(take(u))
        val guard=gate(io,u,p)
        val cancel:()->Unit={throw CancellationException()}
        assertThrows(CancellationException::class.java){copy(io,u,p,cancel)}
        assertTrue(ctx.cacheDir.listFiles()!!.none{it.name.startsWith("nlink-job-immutable-")})
        val digest=sha(bytes)
        val stop:()->Unit=object:()->Unit{var n=0;override fun invoke(){if(++n==3)cancel()}}
        assertThrows(CancellationException::class.java){call(guard,"finalCheck",digest,bytes.size.toLong(),stop)}
        f.writeBytes(bytes.copyOf().also{it[500]++})
        checkNotNull(copy(io,u,p)).use{copy->
            val sha=call(copy,"getDigest")
            assertThrows(IllegalStateException::class.java){call(guard,"acquired",sha)}
        }
        assertThrows(IllegalStateException::class.java){call(guard,"acquired",null)}
        assertTrue(f.exists())
    }
}
