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
import io.mockk.*
import com.nikonlink.app.shared.data.TransferRecord
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class Conflict162Test {
    @Test fun weakVsStrongCannotReturnAContradictoryCache() {
        val a=CameraFile(32,"DSC_001.JPG",567L,0x3801,2,CameraFileFormat.JPEG,1734000000000L)
        val b=a.copy(captureProof158="17:20241212T120000")
        val body=UsbBody47(7,rawHash47("camera"))
        val sha=rawHash47("jpeg")
        fun source(f:CameraFile)=RawSource47(body.digest,f,sha)
        fun stamp(f:CameraFile)=StoredJpeg47(source(f),sha,f.size)
        assertTrue(StudioSource47.reusable(source(a),stamp(a),sha))
        assertTrue(StudioSource47.reusable(source(b),stamp(b),sha))
        assertEquals("camera-v47-"+rawHash47(body.digest+":"+fileFingerprint(a))+"-"+sha+".jpg",StudioSource47.name(source(a)))
        for((earlier,now) in listOf(a to b,b to a)) {
            assertFalse(StudioSource47.reusable(source(now),stamp(earlier),sha))
            assertFalse(CardOrigins47.matches(body,stamp(earlier),now))
        }
        assertTrue(StudioSource47.confirmed(a,b))
        assertFalse(StudioSource47.confirmed(b,a))
        assertNotEquals(StudioSource47.name(source(b)),StudioSource47.name(source(a)))
    }
    @Test fun priorReceiptCannotOverrideContradictoryCard() {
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
            captureTimeMillis=1734000000000L,captureProof158="123:20241212T120000.1")
        val jpg=byteArrayOf(-1,-40,-1)+"img".repeat(188).toByteArray()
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
        val body=UsbBody47(7,source.body)
        fun rawOf(j:CameraFile)=j.copy(handle=43,fileName="DSC.NEF",size=12000L,format=CameraFileFormat.RAW,formatCode=0xb103)
        val oldRaw=rawOf(jpeg)
        val failures=mutableListOf<String>()
        val oldFile=StudioSource47.name(source)
        val manager=spyk(TransferManager(ctx,mockk(),mockk(),mockk(),mockk(),mockk(),mockk(),
            mockk(),mockk(),mockk(),mockk(),mockk(),mockk()))
        // USB identity is recorded, but the verified local pair must work after disconnect.
        every { manager.rawVisit236() } returns null
        every { manager.usbBody47() } returns body
        coEvery { manager.completedTransferRecords() } returns listOf(TransferRecord(fileHandle=jpeg.handle,
            fileName=jpeg.fileName,fileSize=jpeg.size,localPath=uri(12).toString()))
        fun chosenRaw(j:CameraFile):Uri?=runBlocking {
            val target=rawOf(j)
            val found=manager.localOrigins47(listOf(target),listOf(j,target))
            val uris=found.values.map{it.uri}
            if(uris.isEmpty())null else manager.fetchPairedRaw47(uris,destination62="unused").single().ready?.raw
        }
        assertEquals(uri(13),chosenRaw(jpeg))
        for(proof in listOf("124:20241212T120000.1","123:20241212T120000.2")) {
            val b=jpeg.copy(captureProof158=proof)
            val now=source.copy(jpeg=b)
            val newRaw=rawOf(b)
            val full=listOf(b,newRaw)
            assertEquals(fileFingerprint(jpeg),fileFingerprint(b))
            assertTrue(conflictingCapture159(jpeg,b))
            assertEquals(listOf(newRaw),rawSelection47(listOf(b),full))
            assertEquals(emptyList<CameraFile>(),rawSelection47(listOf(jpeg),full))
            assertFalse(unchangedRaw47(oldRaw,newRaw))
            val stamp=checkNotNull(cold.source(uri(12)))
            val selected=CardOrigins47.selected(listOf(newRaw),full).getValue(b.handle)
            val hint=CardOrigins47.matches(body,stamp,selected.first) && cold.sha(uri(12))==stamp.localSha
            val editor=StudioSource47.reusable(now,stamp,cold.sha(uri(12)))
            val confirmed=StudioSource47.confirmed(jpeg,b)
            val keyCollision=oldFile==StudioSource47.name(now)
            val staleSelected=CardOrigins47.selected(listOf(oldRaw),full).isNotEmpty()
            val autoHit=if(hint || editor)cold.forDownload56(uri(12),stamp){}?.raw else null
            val cardOrigin=CardOrigins47.matches(body,stamp,b)
            val hit=chosenRaw(b)
            println("completed transfer → card mapping → fetchPairedRaw47, B proof=$proof raw=$hit")
            println("proof=$proof oldCardHint=$hint staleEditor=$editor confirmed=$confirmed keyCollision=$keyCollision staleSelected=$staleSelected oldNEF=$autoHit")
            if(hint||editor||confirmed||keyCollision||staleSelected||autoHit!=null||cardOrigin||hit!=null)failures+=proof
            val bBytes=now.copy(cameraSha=rawHash47("another/jpeg"))
            assertFalse(StudioSource47.reusable(bBytes,stamp,stamp.localSha))
            assertFalse(CardOrigins47.matches(body.copy(digest=rawHash47("other")),stamp,b))
            val otherPair=listOf(jpeg.copy(handle=102),oldRaw.copy(handle=103))
            assertTrue(CardOrigins47.selected(listOf(newRaw),full+otherPair).isEmpty())
            assertTrue(rawSelection47(listOf(b),full+otherPair).isEmpty())
            assertEquals(listOf(newRaw),rawSelection47(listOf(newRaw),full+otherPair))
        }
        assertTrue(StudioSource47.reusable(source,first,cold.sha(uri(12))))
        assertTrue(CardOrigins47.matches(body,first,jpeg))
        assertEquals(uri(13),cold.forDownload56(uri(12),first){}?.raw)
        assertEquals("a different exposure must not enter cache or download via an earlier receipt",emptyList<String>(),failures)
    }
}
