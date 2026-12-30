package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import org.robolectric.Shadows.shadowOf
import android.provider.MediaStore
import androidx.room.Room
import com.nikonlink.app.camera.data.TransferRepository
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.usb.UsbCameraInfo
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.*
import java.io.File
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],application=android.app.Application::class)
class Manual223Test {
    // JVM fixture only. Real JPEGs; NEF fixtures test identity and pairing, not native demosaic.
    private fun jpeg(frame:Bitmap):ByteArray {
        val bytes=ByteArrayOutputStream()
        check(frame.compress(Bitmap.CompressFormat.JPEG,94,bytes))
        return bytes.toByteArray()
    }
    private fun pattern(n:Int):ByteArray {
        val image=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
        for(y in 0 until 48)for(x in 0 until 64){
            val r=(x*4+n*11)%256
            val g=(y*5+n*13)%256
            val b=(x+y*2+n*23)%256
            image.setPixel(x,y,0xff000000.toInt() or r.shl(16) or g.shl(8) or b)
        }
        return jpeg(image)
    }
    private class Media:ContentProvider() {
        class Row(val id:Long,val name:String,val path:File,val dir:String,var pending:Int){
            val uri:Uri get()=Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,id.toString())
        }
        val rows=mutableListOf<Row>()
        fun row(u:Uri)=rows.single{it.id==u.lastPathSegment!!.toLong()}
        override fun onCreate()=true
        override fun getType(uri:Uri)=if(row(uri).name.endsWith(".NEF"))"image/x-nikon-nef" else "image/jpeg"
        override fun insert(uri:Uri,values:ContentValues?):Uri {
            val v=requireNotNull(values)
            val id=100L+rows.size
            val r=Row(id,v.getAsString("_display_name"),File(requireNotNull(context).filesDir,"media60-$id"),
                v.getAsString("relative_path")?:"",1)
            rows+=r
            val resolver=shadowOf(requireNotNull(context).contentResolver)
            resolver.registerOutputStreamSupplier(r.uri){r.path.outputStream()}
            for(k in setOf(r.uri,Uri.parse(sourceUri(r.uri.toString()))))
                resolver.registerInputStreamSupplier(k){r.path.inputStream()}
            return r.uri
        }
        override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("unexpected delete")
        override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            val r=row(uri)
            check(r.pending==1 && r.path.length()>0)
            r.pending=v!!.getAsInteger("is_pending")
            return 1
        }
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
            val keys=requireNotNull(p)
            val selected=if (uri.lastPathSegment?.toLongOrNull()!=null)listOf(row(uri))
                else rows.filter{it.name==a?.getOrNull(0) && it.dir==a?.getOrNull(1)}
            val cursor=MatrixCursor(keys)
            for(r in selected)cursor.addRow(keys.map{when(it){
                "_id"->r.id
                "_display_name"->r.name
                "_size"->r.path.length()
                "is_pending"->r.pending
                "owner_package_name"->context!!.packageName
                "relative_path"->r.dir
                else->error(it)
            }})
            return cursor
        }
    }

    private fun vector(handles:List<Int>):ByteArray=ByteBuffer.allocate(4+4*handles.size)
        .order(ByteOrder.LITTLE_ENDIAN).putInt(handles.size).apply{handles.forEach{putInt(it)}}.array()
    private fun objectInfo(f:CameraFile):ByteArray{
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(f.storageId).putShort(f.formatCode.toShort()).putShort(0).putInt(f.size.toInt())
        b.position(52)
        for(v in listOf(f.fileName,"20261221T135905","","")) {
            b.put((v.length+1).toByte()).put(v.toByteArray(Charsets.UTF_16LE)).putShort(0)
        }
        return b.array().copyOf(b.position())
    }

    private suspend fun trial(id:Int,direct:Boolean=false)=coroutineScope {
        val context:Context=RuntimeEnvironment.getApplication()
        val prefs=AppSettings(context).apply{usbIntakeOnly=true}
        val media=Media()
        media.attachInfo(context,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        fun space(available:Int)=ShadowStatFs.registerStats(Environment.getExternalStorageDirectory().absolutePath,
            100_000,available,available)
        space(90_000)
        fun open()=Room.databaseBuilder(context,NLinkDatabase::class.java,"field60.db").allowMainThreadQueries().build()
        var db=open()
        val camera=mockk<UsbPtpManager>()
        var generation=70
        val identity=MutableStateFlow(UsbCameraInfo("fake",1,2,"unit","60001"))
        val files=linkedMapOf<Int,CameraFile>()
        val bytes=linkedMapOf<Int,ByteArray>()
        val reads=mutableListOf<Int>()
        val made=LocalDateTime.of(2026,12,21,13,59,5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun card(id:Int)=files.values.filter{it.storageId==id}.map{it.handle}
        fun add(n:Int,raw:Boolean):CameraFile{
            val h=100+n*2+if(raw)1 else 0
            val name="DSC_"+(n/2)+if(raw)".NEF" else ".JPG"
            val data=if(raw) byteArrayOf(73,73,42,0)+ByteArray(12500){(n*29+it).toByte()}
                else pattern(n)
            bytes[h]=data
            return CameraFile(h,name,data.size.toLong(),if(raw)0xb103 else 0x3801,1+n%2,
                if(raw) CameraFileFormat.RAW else CameraFileFormat.JPEG,made,0).also{files[h]=it}
        }
        val events=kotlinx.coroutines.flow.MutableSharedFlow<com.nikonlink.app.device.usb.UsbPtpEvent>(extraBufferCapacity=20)
        every {camera.usbState} returns MutableStateFlow(com.nikonlink.app.device.usb.UsbConnectionState.CONNECTED)
        every {camera.events} returns events
        every {camera.isConnected()} returns true
        coEvery {camera.sendCommandWithData(PtpConstants.OP_GET_STORAGE_IDS,any())} answers{vector(listOf(1,2))}
        var swap:suspend ()->Unit={}

        every { camera.sessionGeneration } answers { generation }
        every { camera.deviceInfo } returns identity
        every { camera.previewActive } returns false
        coEvery { camera.getObjectInfo(any()) } answers { objectInfo(files.getValue(firstArg())) }
        coEvery { camera.getObjectPropList() } returns null
        coEvery { camera.sendCommandWithData(PtpConstants.OP_GET_OBJECT_HANDLES,any()) } answers {
            vector(card(secondArg<List<Int>>()[0]))
        }
        coEvery { camera.getPartialObject(any(),any(),any(),any()) } coAnswers {
            val handle=firstArg<Int>()
            val data=bytes.getValue(handle)
            val offset=secondArg<Int>()
            val sink=arg<OutputStream>(3)
            reads+=handle
            if(direct&&handle==101)swap()
            sink.write(data,offset,minOf(thirdArg<Int>(),data.size-offset))
            if(!direct&&handle==100)swap()
            ByteArray(0)
        }
        // Capture now signals the private publisher directly. Keep the real
        // queue and projection; only this test's deterministic sink may claim.
        val exportLock=FinishStore::class.java.getDeclaredField("exportMutex").apply{isAccessible=true}
        fun lock(store:FinishStore)=exportLock.get(store) as kotlinx.coroutines.sync.Mutex
        fun service()=FinishStore(context,prefs).also {
            it.database=db
            check(lock(it).tryLock())
        }
        suspend fun retire(store:FinishStore) {
            store.editorScope.coroutineContext.job.cancelAndJoin()
            if(lock(store).isLocked)lock(store).unlock()
        }
        var store=service()
        val wifi=mockk<com.nikonlink.app.device.wifi_ap.WifiManager>()
        every {wifi.wifiFrequencyMhz} returns MutableStateFlow(0)
        fun manager()=TransferManager(context,mockk(relaxed=true),camera,mockk(relaxed=true),
            TransferRepository(db.transferHistoryDao()),mockk(relaxed=true),wifi,prefs,
            mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),store,mockk(relaxed=true))
        var tx=manager()
        try {
            val jpeg=add(0,false)
            val nef=add(0,true)
            val local=media.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                put("_display_name",jpeg.fileName);put("relative_path","DCIM/N-Link");put("is_pending",1)
            })!!
            media.row(local).path.writeBytes(bytes.getValue(jpeg.handle))
            media.row(local).pending=0
            val session=requireNotNull(tx.usbBody47())
            tx.rawPairs47.remember(local,RawSource47(session.digest,jpeg,tx.rawPairs47.sha(local)))
            val observer=launch(Dispatchers.Default){
                kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { cont->
                    TransferManager::class.java.getDeclaredMethod("observeUsbIntake45",kotlin.coroutines.Continuation::class.java)
                        .apply{isAccessible=true}.invoke(tx,cont)
                }
            }
            try{
                withTimeout(8000L){tx.usbIntakeStatus.first{it==UsbIntakeStatus.LISTENING}}
                val start=requireNotNull(tx.scope212())
                swap = {
                    if(id!=0) {
                        if(id==1){
                            bytes.getValue(nef.handle)[101]=101
                            bytes.getValue(jpeg.handle)[101]=101
                        }
                        for(code in listOf(CaptureAcquisition.STORE_REMOVED,CaptureAcquisition.STORE_ADDED))
                            events.emit(com.nikonlink.app.device.usb.UsbPtpEvent(code,2,listOf(id)))
                        withTimeout(5000){while((tx.scope212()?.card?:0)<start.card+2)delay(10)}
                    }
                }
                if(direct){
                    val result=runCatching{tx.fetchDirectRaws47(listOf(nef),generation){}}
                    println("DIRECT223 id="+id+" result="+result+" reads="+reads+" visible="+media.rows.size)
                    if(id==1){
                        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("存储卡已变化"))
                        assertEquals(1,media.rows.size)
                    } else {
                        assertEquals(1,result.getOrThrow())
                        assertEquals(2,media.rows.size)
                        assertEquals(97,media.rows.last().path.readBytes()[101].toInt())
                    }
                    assertTrue(context.cacheDir.listFiles().orEmpty().none{it.name.startsWith("direct47-")})
                    return@coroutineScope
                }
                val results=tx.fetchPairedRaw47(listOf(local)).single()
                val saved=tx.verifiedRawPair47(local)?.raw?.let { media.row(it).path.readBytes()[101] }
                println("RAW223 id="+id+" original="+((29*0+97) and 255)+" saved="+saved+" reads="+reads+" error="+results.error+" visible="+media.rows.size)
                if(id==1){
                    assertTrue(results.error.orEmpty().contains("存储卡已变化"))
                    assertEquals(listOf(100),reads)
                    assertNull(results.ready)
                    assertNull(saved)
                    assertEquals(1,media.rows.size)
                } else {
                    assertNotNull(results.ready)
                    assertEquals(97,saved!!.toInt())
                }
                assertTrue(context.cacheDir.listFiles().orEmpty().none{it.name.startsWith("pair47-")})
            }finally{observer.cancelAndJoin()}
        } finally {
            retire(store);db.close()
        }
    }
    @Test fun sameCardChanged()=runBlocking{trial(1)}
    @Test fun otherCardChanged()=runBlocking{trial(2)}
    @Test fun directInterrupted()=runBlocking{trial(1,true)}
    @Test fun directOther()=runBlocking{trial(2,true)}
    @Test fun noChange()=runBlocking{trial(0)}
}
