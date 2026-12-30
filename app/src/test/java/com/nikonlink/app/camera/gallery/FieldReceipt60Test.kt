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
class FieldReceipt60Test {
    // JVM fixture only. Real JPEGs; NEF fixtures test identity and pairing, not native demosaic.
    private fun jpeg(frame:Bitmap):ByteArray {
        val bytes=ByteArrayOutputStream()
        check(frame.compress(Bitmap.CompressFormat.JPEG,94,bytes))
        return bytes.toByteArray()
    }
    private fun decode(data:ByteArray)=requireNotNull(BitmapFactory.decodeByteArray(data,0,data.size,BitmapFactory.Options().apply { inMutable=true }))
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
    // Exercise the real point-contrast operator. Other recipe fields are migration
    // assertions only. This does not invoke the native encoder, portrait or Aes models.
    private fun render(source:ByteArray,adjust:Adjust):ByteArray {
        val image=decode(source)
        check(image.width==64 && image.height==48)
        var changed=0
        fun reference(v:Int)=Math.round(((v and 255)-127.5)*1.11+127.5).toInt().coerceIn(0,255)
        for(y in 0 until 48)for(x in 0 until 64){
            val p=image.getPixel(x,y)
            val q=ColorPipeline.adjustPixel(p,adjust)
            for(bit in 16 downTo 0 step 8)check(reference(p ushr bit)==q.ushr(bit).and(255))
            if(p!=q)changed++
            image.setPixel(x,y,q or 0xff000000.toInt())
        }
        check(changed>0)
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

    @Test fun tenOriginalsTransferAcrossRestartAndRecoverWithoutReplacingEdits()=runBlocking {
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
        every { camera.isConnected() } returns true
        every { camera.sessionGeneration } answers { generation }
        every { camera.deviceInfo } returns identity
        every { camera.previewActive } returns false
        coEvery { camera.getObjectInfo(any()) } answers { objectInfo(files.getValue(firstArg())) }
        coEvery { camera.getObjectPropList() } returns null
        coEvery { camera.sendCommandWithData(PtpConstants.OP_GET_OBJECT_HANDLES,any()) } answers {
            vector(card(secondArg<List<Int>>()[0]))
        }
        var interrupt=0
        var disconnect=0
        coEvery { camera.getPartialObject(any(),any(),any(),any()) } answers {
            val handle=firstArg<Int>()
            val data=bytes.getValue(handle)
            val offset=secondArg<Int>()
            val sink=arg<OutputStream>(3)
            reads+=handle
            if(interrupt==handle) {
                sink.write(data,offset,10)
                throw CancellationException("test")
            }
            if(disconnect==handle)generation++
            sink.write(data,offset,minOf(thirdArg<Int>(),data.size-offset))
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
        mockkObject(NikonRaw)
        try {
            every{ NikonRaw.probe(any(),any(),any()) }returns NikonRaw.Info(8280,5520,0,14,0,DoubleArray(4),null)
            val recipe=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.11f),
                aes=AesLook(AesStyle.STEP.wireId,.8f,.9f),portrait=PortraitLayer("textured","1","a".repeat(64),.62f)))
            val port=object:CaptureReadPort{
                override val wire get()=IntakeWire(IntakeChannel.USB,generation)
                override suspend fun storages()=vector(listOf(1,2))
                override suspend fun objects(storage:Int)=vector(card(storage))
                override suspend fun photo(handle:Int)=files[handle]
            }
            var clock=100L
            val choice=UsbChoice45(1,CameraIntakeChoice11(recipe,AutoDelivery11.QUICK,AutoOutput.Mode.JPEG,"DCIM"))
            val received=mutableMapOf<Int,Uri>()
            fun listener()=UsbIntakeMonitor(port.wire,port,{clock},{choice},{true},port::photo){items,c,valid->
                check(valid())
                val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,items,true,true,c.output.mode,
                    c.output.recipe,c.output.destination,"usb:60001",delivery=c.output.delivery)
                for (file in plan.files){
                    val task=plan.outputs.getValue(file.handle).copy(usbSession45=generation,captureEpoch=0)
                    val saved=tx.downloadPhoto(file,automatic=task)
                    check(saved is TransferResult.Success){"$file $saved"}
                    check(received.put(file.handle,Uri.parse(saved.path))==null)
                    if(received.size==4)store.pauseFilm()
                }
            }
            store.toggleFilm()
            val monitor=listener()
            monitor.scan()
            for(i in 0..9){
                val j=add(i,false)
                repeat(3){monitor.signal(PtpConstants.EVENT_OBJECT_ADDED,listOf(j.handle))}
                if(i<8)add(i,true)
            }
            clock+=100;monitor.scan()
            clock+=62_000
            add(8,true);add(9,true)
            repeat(3){monitor.scan();clock+=2_000}
            assertEquals((100..118 step 2).toList(),received.keys.sorted())
            assertEquals(10,received.size)
            assertEquals(10,reads.size)
            assertEquals(10,media.rows.size)
            assertEquals(10,store.film.value.film.size)
            assertEquals(sourceUri(received.values.elementAt(3).toString()),store.film.value.current)
            assertEquals(6,store.film.value.unseen)
            store.toggleFilm()
            assertEquals(sourceUri(received.values.last().toString()),store.film.value.current)
            val jobs=store.studio.queue().first()
            assertEquals(10,jobs.size)
            val parked=jobs.first()
            store.studio.blockedBase(parked.ticket,"missing-model-60")
            val output=mutableMapOf<Int,Uri>()
            fun publish(){
                while(true){
                    val job=store.studio.next()?:break
                    val dest=media.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{put("_display_name","test.jpg")})
                    val source=File(Uri.parse(job.source).path!!).readBytes()
                    val handle=bytes.keys.single{source.contentEquals(bytes.getValue(it))}
                    assertEquals(.11f,job.value().color.adjust.contrast)
                    check(output.put(handle,dest)==null)
                    store.studio.publishing(job.ticket,dest.toString())
                    media.row(dest).path.writeBytes(render(source,job.value().color.adjust))
                    media.row(dest).pending=0
                    // Model the immutable receipt written by FinishIo before real publication.
                    val pin=rawHash47(job.ticket)
                    val dir=File(context.noBackupFilesDir,"nlink-visible-seals12").apply{mkdirs()}
                    val row=media.row(dest)
                    java.io.DataOutputStream(File(dir,pin+".receipt").outputStream()).use {
                        it.writeUTF("NLPUB12-1");it.writeUTF(pin);it.writeUTF(context.packageName)
                        it.writeUTF("external_primary");it.writeUTF("images");it.writeLong(row.id)
                        it.writeUTF("Pictures/NLinkStudio/");it.writeUTF(row.name);it.writeLong(row.path.length())
                        it.writeInt(64);it.writeInt(48);it.writeUTF(row.path.inputStream().use{src->shaOfStream47(src)})
                    }
                    store.studio.finish(job,sourceUri(dest.toString()))
                }
            }
            publish()
            assertEquals(9,output.size)
            generation++
            assertEquals(UsbIntakeStatus.WAITING,monitor.scan())
            val reconnected=listener()
            reconnected.scan()
            for(h in files.keys)reconnected.signal(PtpConstants.EVENT_OBJECT_ADDED,listOf(h))
            reconnected.scan();reconnected.scan()
            retire(store)
            db.close();db=open();store=service();tx=manager()
            assertNull(store.studio.next())
            repeat(3){store.studio.retry(parked.ticket)}
            publish()
            assertEquals(10,output.size)
            assertEquals(10,store.studio.queue().first().count{it.state=="done"})
            val targets=output.toSortedMap().map{(h,u)->
                val jpeg=checkNotNull(store.captureJpeg47(u))
                assertEquals(received[h],jpeg)
                assertArrayEquals(bytes[h],media.row(jpeg).path.readBytes())
                val key=sourceUri(jpeg.toString())
                store.studio.rate(key,4,true)
                if(h%4==0)store.studio.save(key,recipe.copy(color=recipe.color.copy(adjust=Adjust(contrast=.35f))))
                jpeg
            }
            assertEquals(10,output.values.map{media.row(it).path.inputStream().use{stream->shaOfStream47(stream)}}.distinct().size)
            val serial=identity.value
            identity.value=serial.copy(serialNumber="60002")
            val wrong=tx.fetchPairedRaw47(targets.take(1)).single()
            assertNull(wrong.ready)
            assertTrue(wrong.error.orEmpty().contains("另一台"))
            assertEquals(10,reads.size)
            identity.value=serial
            disconnect=101
            val changed=tx.fetchPairedRaw47(targets.take(1)).single()
            disconnect=0
            assertNull(changed.ready)
            assertEquals(20,media.rows.size)
            assertNull(tx.verifiedRawPair47(targets.first()))
            interrupt=101
            var cancelled=false
            try{tx.fetchPairedRaw47(targets.take(1))}catch(e:CancellationException){cancelled=true}
            interrupt=0
            assertTrue(cancelled)
            space(0)
            val low=tx.fetchPairedRaw47(targets.take(1)).single()
            assertNull(low.ready)
            assertTrue(low.error.orEmpty().contains("空间不足"))
            assertNull(tx.verifiedRawPair47(targets.first()))
            assertTrue(context.cacheDir.listFiles().orEmpty().none{it.name.startsWith("pair47-")})
            assertEquals(20,media.rows.size)
            space(90_000)
            prefs.savePath = AppSettings.SAVE_PATH_DCIM
            val fetched=tx.fetchPairedRaw47(targets,onReady = { prefs.savePath = AppSettings.SAVE_PATH_DOWNLOAD })
            assertEquals(AppSettings.SAVE_PATH_DOWNLOAD, prefs.savePath)
            assertEquals(10,fetched.mapNotNull{it.ready?.raw}.distinct().size)
            for((i,result) in fetched.withIndex()) {
                val pair=checkNotNull(result.ready){"$result"}
                assertFalse(pair.reused)
                assertEquals("DCIM/N-Link", media.row(pair.raw).dir)
                assertArrayEquals(bytes[101+2*i],media.row(pair.raw).path.readBytes())
                assertEquals(RawContinuationStatus47.COPIED,store.continueRaw47(pair).status)
                val key=sourceUri(pair.raw.toString())
                val raw=store.studio.get(key)!!.value()
                assertEquals(if(i%2==0).35f else .11f,raw.color.adjust.contrast)
                assertEquals(recipe.color.aes,raw.color.aes)
                assertEquals(recipe.color.portrait,raw.color.portrait)
                store.studio.save(key,recipe.copy(color=recipe.color.copy(adjust=Adjust(contrast=-.31f))))
            }
            assertEquals(10,fetched.size)
            retire(store);db.close();db=open();store=service();tx=manager()
            val transfers=reads.toList()
            tx.fetchPairedRaw47(targets).forEach {
                val pair=checkNotNull(it.ready)
                assertTrue(pair.reused)
                assertEquals(RawContinuationStatus47.EXISTING,store.continueRaw47(pair).status)
                assertEquals(-.31f,store.studio.get(sourceUri(pair.raw.toString()))!!.value().color.adjust.contrast)
            }
            assertEquals(transfers,reads)
            assertEquals(30,media.rows.size)
            assertTrue(media.rows.none{it.pending!=0})
            assertEquals(10,store.studio.queue().first().size)
            for((i,jpeg) in targets.withIndex()) {
                val original=checkNotNull(store.studio.get(sourceUri(jpeg.toString())))
                assertEquals(4,original.stars)
                assertTrue(original.favorite)
                assertEquals(if(i%2==0).35f else 0f,original.value().color.adjust.contrast)
                assertArrayEquals(bytes[100+2*i],media.row(jpeg).path.readBytes())
                val edited=media.row(output.getValue(100+2*i)).path.readBytes()
                assertEquals(64,decode(edited).width)
                println("capture60 i=$i jpeg="+shaOfStream47(bytes.getValue(100+2*i).inputStream())+
                    " output="+shaOfStream47(edited.inputStream())+" nef="+fetched[i].ready!!.rawSha256)
            }
            println("field60 10 JPEG + 10 synthetic outputs + 10 NEF; ratings-only=5, manual=5; reads="+reads)
        } finally {
            unmockkObject(NikonRaw)
            retire(store);db.close()
        }
    }
}

