package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbConnectionState
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Handoff222Test {
    private enum class Case { CONTROL, EXISTING, EXISTING_CONFLICT, DETACHED, REBOUND, SHIFT, CANCEL, MUTATED, PRIOR_UNSIGNED, RACE_RAW, REVERSE, ALBUM }
    @Test fun currentPrivateJpegAcceptsNewestUserValues() = verify(Case.CONTROL)
    @Test fun priorVerifiedRawEditWins() = verify(Case.EXISTING)
    @Test fun reusedRawUriWithDifferentEditSealCannotSwitch() = verify(Case.EXISTING_CONFLICT)
    @Test fun replacedOwnedJpegCannotTransferOldLook() = verify(Case.DETACHED)
    @Test fun publicAliasReboundBeforeFetchCannotSubstituteAnotherRecipe() = verify(Case.REBOUND)
    @Test fun publicAliasReboundDuringProbeCannotWrite() = verify(Case.SHIFT)
    @Test fun cancellationDuringProbeDoesNotClaimThePair() = verify(Case.CANCEL)
    @Test fun privateReplacementDuringProbeCannotWrite() = verify(Case.MUTATED)

    @Test fun unsignedLegacyRawCannotBeOverwritten() = verify(Case.PRIOR_UNSIGNED)
    @Test fun differentRawEditBoundDuringProbeCannotSwitch() = verify(Case.RACE_RAW)
    @Test fun stalePublicSideCannotRetargetToAnotherPublicRow() = verify(Case.REVERSE)
    @Test fun galleryBatchUsesOriginalAutoValuesWithoutNavigating() = verify(Case.ALBUM)

    private fun verify(case:Case) = runBlocking {

        val ctx=RuntimeEnvironment.getApplication()
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"raw158.db").allowMainThreadQueries().build()
        var db=open()
        val store=FinishStore(ctx,AppSettings(ctx)).also{it.database=db}
        mockkObject(NikonRaw)
        try {
            val prefs=AppSettings(ctx)
            val port=mockk<UsbPtpManager>(relaxed=true)
            every { port.usbState } returns MutableStateFlow(UsbConnectionState.DISCONNECTED)
            every { port.isConnected() } returns false
            val tx=TransferManager(ctx,mockk(relaxed=true),port,mockk(relaxed=true),mockk(),mockk(),mockk(),prefs,
                mockk(),mockk(),mockk(),store,mockk())
            var raw=Uri.parse("content://media/external/file/101")
            val jpeg=Uri.parse("content://media/external/file/102")
            val rName="DSC_201.NEF"
            val jName="DSC_201.JPG"
            val rBytes=byteArrayOf(73,73,42,0)+ByteArray(1200){it.toByte()}
            val jBytes=byteArrayOf(-1,-40,-1)+ByteArray(100){it.toByte()}
            var nef=rBytes.copyOf()
            var jpg=jBytes.copyOf()
            val media=object:ContentProvider(){
                override fun onCreate()=true
                override fun getType(uri:Uri):String?=null
                override fun insert(uri:Uri,values:ContentValues?):Uri?=error("no write")
                override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("no deletion")
                override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("no write")
                override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                    require(uri==raw||uri==jpeg)
                    val rawFile=uri==raw
                    return MatrixCursor(requireNotNull(p)).apply {
                        addRow(p.map{key->when(key){
                            "_id"->uri.lastPathSegment!!.toLong()
                            "_display_name"->if(rawFile)rName else jName
                            "mime_type"->if(rawFile)"image/x-nikon-nef" else "image/jpeg"
                            "_size"->if(rawFile)nef.size else jpg.size
                            "date_modified"->123L
                            "generation_modified"->17L
                            "is_pending","is_trashed"->0
                            else->error(key)
                        }})
                    }
                }
            }
            media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
            ShadowContentResolver.registerProviderInternal("media",media)
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(raw){nef.copyOf().inputStream()}
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(jpeg){jpg.copyOf().inputStream()}
            val cameraFile=CameraFile(11,jName,jpg.size.toLong(),0x3801,17,CameraFileFormat.JPEG,2016L)
            val stamp=tx.rawPairs47.remember(jpeg,RawSource47(rawHash47("body"),cameraFile,tx.rawPairs47.sha(jpeg)))
            tx.rawPairs47.rememberNef(jpeg,stamp,StoredNef47(raw,tx.rawPairs47.sha(raw),nef.size.toLong(),rName),
                CameraFile(12,rName,nef.size.toLong(),0x3800,17,CameraFileFormat.RAW,2016L))
            val pair=checkNotNull(tx.rawPairs47.verify(jpeg,stamp){})
            val j=jpeg.toString()
            val u=raw.toString()
            val auto=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.15f)))
            val settings=auto.copy(color=auto.color.copy(adjust=Adjust(contrast=.38f)))
            val oldRaw=auto.copy(color=auto.color.copy(adjust=Adjust(contrast=-.12f)))
            fun owned(suffix:String):java.io.File {
                val original=java.io.File(ctx.cacheDir,"capture-"+suffix+".jpg").apply{writeBytes(jpg)}
                return store.prepareCaptureSource(original,jName,auto,true,"dcim",0L,{suffix.repeat(64)},{}).source
            }
            val earlier=owned("a")
            val primary=Uri.fromFile(earlier)
            val alternate=Uri.fromFile(owned("b"))
            val aliases=RawLinks47(store)
            aliases.bind(primary,jpeg,pair.jpegSha256)
            val shot=store.studio.enqueue(primary.toString(),jName,auto,true)
            store.studio.finish(shot,"content://media/external/file/493")
            val frozen=store.studio.job(shot.ticket)
            store.studio.rate(u,4,true)
            if(case==Case.EXISTING||case==Case.EXISTING_CONFLICT)
                EditorBatch154.save(db,u,oldRaw,true,if(case==Case.EXISTING)pair.rawSha256 else rawHash47("another"))
            if(case==Case.PRIOR_UNSIGNED)store.studio.save(u,oldRaw)
            val initial=store.studio.get(u)
            fun rebind(){
                aliases.bind(alternate,jpeg,pair.jpegSha256)
                store.studio.save(alternate.toString(),auto)
            }
            fun mutate(){
                val at=earlier.lastModified()
                earlier.writeBytes(jpg.copyOf().apply{this[42]++})
                earlier.setLastModified(at)
            }
            val rawActions=RawActions47(tx,store,port)
            val info=NikonRaw.Info(8280,5520,0,14,1024L,doubleArrayOf(1.0,1.0,1.0),null)
            var probes=0
            every { NikonRaw.probe(any(),raw,any()) } answers {
                probes++
                when(case){
                    Case.CANCEL -> rawActions.cancel()
                    Case.RACE_RAW -> EditorBatch154.save(db,u,oldRaw,true,rawHash47("another"))
                    Case.SHIFT -> rebind()
                    Case.MUTATED -> mutate()
                    else -> Unit
                }
                info
            }
            if(case==Case.DETACHED)mutate()
            if(case==Case.REBOUND)rebind()
            if(case==Case.REVERSE){
                aliases.bind(primary,Uri.parse("content://media/external/file/112"),pair.jpegSha256)
                assertEquals(j,store.originalFor(StudioPhoto(jpeg,jName)).source)
                assertTrue(runCatching{store.captureJpeg47(jpeg)}.getOrNull()==null)
                return@runBlocking
            }
            val photo=StudioPhoto(if(case==Case.ALBUM)jpeg else primary,jName)
            val started=rawActions.start(listOf(photo),if(case==Case.ALBUM)null else settings)
            check(started)
            val result=withTimeout(5000){rawActions.state.first{it.number>0&&!it.active}}
            val dest=store.studio.get(u)
            println("HANDOFF222 "+case+" status="+result.label+" next="+result.next?.source+" probes="+probes+
                " raw="+dest?.revision+" contrast="+dest?.value()?.color?.adjust?.contrast)
            assertEquals(frozen,store.studio.job(shot.ticket))
            assertEquals(4,dest?.stars)
            when(case){
                Case.RACE_RAW -> {assertNull(result.next);assertEquals(rawHash47("another"),EditorBatch154.identity(dest))}
                Case.ALBUM -> {assertNull(result.next);assertEquals(.15f,dest?.value()?.color?.adjust?.contrast)
                    assertEquals(pair.rawSha256,EditorBatch154.identity(dest))}
                Case.EXISTING,Case.PRIOR_UNSIGNED -> {assertEquals(u,result.next?.source);assertEquals(initial,dest)}
                Case.CONTROL -> {assertEquals(u,result.next?.source);assertEquals(.38f,dest?.value()?.color?.adjust?.contrast)
                    assertEquals(pair.rawSha256,EditorBatch154.identity(dest))}
                else -> {assertNull(result.next);assertEquals(initial,dest)}
            }
            if(case==Case.CANCEL)assertEquals(1,probes)
            Unit
        }finally{
            unmockkObject(NikonRaw)
            store.editorScope.cancel()
            db.close()
        }
    }
}
