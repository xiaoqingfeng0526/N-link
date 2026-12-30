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
class Mixed236Test {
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
        val dual=id in listOf(5,6,8,20)
        var generation=70
        var connected=true
        var observe:(Int)->Unit={}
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
        every {camera.isConnected()} answers { connected }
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
            observe(handle)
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
        val tx=manager()
        if(dual){
            mockkObject(NikonRaw)
            every { NikonRaw.probe(any(),any(),any()) } returns NikonRaw.Info(4000,3000,0,14,1024L,doubleArrayOf(1.0,1.0,1.0),null)
        }
        try {
            val jpeg=add(0,false)
            val nef=add(0,true)
            val directNef=add(1,true)
            val local=media.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                put("_display_name",jpeg.fileName);put("relative_path","DCIM/N-Link");put("is_pending",1)
            })!!
            media.row(local).path.writeBytes(bytes.getValue(jpeg.handle))
            media.row(local).pending=0
            val session=requireNotNull(tx.usbBody47())
            tx.rawPairs47.remember(local,RawSource47(session.digest,jpeg,tx.rawPairs47.sha(local)))
            val second=if(dual){
                val f=add(1,false)
                val u=media.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                    put("_display_name",f.fileName);put("relative_path","DCIM/N-Link");put("is_pending",1)
                })!!
                media.row(u).path.writeBytes(bytes.getValue(f.handle))
                media.row(u).pending=0
                tx.rawPairs47.remember(u,RawSource47(session.digest,f,tx.rawPairs47.sha(u)))
                store.studio.save(sourceUri(u.toString()),FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=-.14f))))
                store.studio.save(sourceUri(local.toString()),FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.38f))))
                u
            }else null
            val observer=launch(Dispatchers.Default){
                kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { cont->
                    TransferManager::class.java.getDeclaredMethod("observeUsbIntake45",kotlin.coroutines.Continuation::class.java)
                        .apply{isAccessible=true}.invoke(tx,cont)
                }
            }
            try{
                withTimeout(8000L){tx.usbIntakeStatus.first{it==UsbIntakeStatus.LISTENING}}
                val start=requireNotNull(tx.scope212())
                val actions=RawActions47(tx,store,camera)
                swap = {
                    if(id in 1..2) {
                        if(id==2)bytes.getValue(directNef.handle)[101]=101
                        for(code in listOf(CaptureAcquisition.STORE_REMOVED,CaptureAcquisition.STORE_ADDED))
                            events.emit(com.nikonlink.app.device.usb.UsbPtpEvent(code,2,listOf(id)))
                        withTimeout(5000){while((tx.scope212()?.card?:0)<start.card+2)delay(10)}
                    }
                }
                if(id in 14..18) {
                    val pin=RawListing236().apply { displayed=start; select(setOf(directNef.handle)) }
                    val rows=listOf(directNef)
                    val initial=media.row(local).path.readBytes()
                    if(id==16)generation++ else {
                        val slot=if(id==15)1 else 2
                        if(slot==2)bytes.getValue(directNef.handle)[101]=101
                        for(code in listOf(CaptureAcquisition.STORE_REMOVED,CaptureAcquisition.STORE_ADDED))
                            events.emit(com.nikonlink.app.device.usb.UsbPtpEvent(code,2,listOf(slot)))
                        withTimeout(5000){while((tx.scope212()?.card?:0)<start.card+2)delay(10)}
                    }
                    if(id>=17){
                        pin.displayed=tx.rawVisit236() // silent refresh, identical row metadata
                        if(id==18)pin.select(emptySet()) // explicit reselection
                        pin.select(setOf(directNef.handle))
                    }
                    val visit=pin.visit(tx.deletionWire47(),rows,rows,tx::rawSlotCurrent236)
                    if(visit!=null){
                        check(actions.start(emptyList(),direct=rows,epoch=generation,visit236=visit))
                        withTimeout(12000L){actions.state.first{it.number>0&&!it.active}}
                    }
                    val saved=media.rows.filter{it.name.endsWith("NEF")}.map{it.path.readBytes()[101].toInt()}
                    println("LIST236 id=$id reads=$reads saved=$saved number="+actions.state.value.number)
                    assertArrayEquals(initial,media.row(local).path.readBytes())
                    if(id==15 || id==18){
                        assertEquals(listOf(103),reads)
                        assertEquals(listOf(if(id==15)126 else 101),saved)
                    }else{
                        assertNull(visit)
                        assertTrue(reads.isEmpty() && saved.isEmpty())
                        assertEquals(0L,actions.state.value.number.toLong())
                    }
                    return@coroutineScope
                }
                if(id==19 || id==20) {
                    val third=add(2,true)
                    val cards=listOf(nef,directNef,third)
                    val localRows=if(id==19)emptyList() else {
                        val other=add(2,false)
                        val u=media.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                            put("_display_name",other.fileName);put("relative_path","DCIM/N-Link");put("is_pending",1)
                        })!!
                        media.row(u).path.writeBytes(bytes.getValue(other.handle))
                        media.row(u).pending=0
                        tx.rawPairs47.remember(u,RawSource47(session.digest,other,tx.rawPairs47.sha(u)))
                        listOf(local,checkNotNull(second),u).map{StudioPhoto(it)}
                    }
                    val phases=mutableListOf<Int>()
                    var savedHint:RawTile236?=null
                    observe={handle->
                        val snapshot=actions.state.value
                        val tiles=snapshot.tiles236()
                        val current=tiles.single { it.phase!=RawPhase236.WAITING }
                        val pos=snapshot.items236.indexOfFirst{current.matches(it)}
                        phases+=pos
                        check(!actions.prefer236(current))
                        if(handle==100 || handle==101 && id==19) {
                            val clicked=if(id==19)tiles.single{it.onCard(third,tx::rawSlotCurrent236)}
                                else checkNotNull(tiles.local236(localRows.last().source))
                            savedHint=clicked
                            check(!actions.prefer236(clicked.copy(run=clicked.run-1)))
                            check(actions.prefer236(clicked))
                            check(actions.prefer236(clicked))
                        }
                    }
                    check(actions.start(localRows,direct=if(id==19)cards else emptyList(),epoch=generation))
                    val state=withTimeout(12000L){actions.state.first{it.number>0&&!it.active}}
                    println("BRIDGE236 id=$id reads=$reads positions=$phases final="+state.items236.map{it.phase})
                    assertFalse(actions.prefer236(checkNotNull(savedHint)))
                    assertTrue(state.tiles236().isEmpty())
                    assertTrue(state.items236.all{it.phase==RawPhase236.READY})
                    assertEquals(if(id==19)listOf(101,105,103) else listOf(100,101,104,105,102,103),reads)
                    assertEquals(if(id==19)listOf(0,2,1) else listOf(0,0,2,2,1,1),phases)
                    if(id==20) {
                        val edits=media.rows.filter{it.name.endsWith("NEF")}.map{
                            store.studio.get(sourceUri(it.uri.toString()))?.value()?.color?.adjust?.contrast
                        }
                        assertEquals(listOf(.38f,null,-.14f),edits)
                    }
                    return@coroutineScope
                }
                val target236=if(id>=9) {
                    TransferRepository(db.transferHistoryDao()).recordTransfer(jpeg.handle,jpeg.fileName,jpeg.size,local.toString())
                    val selected=mutableMapOf<String,CardPair236>()
                    val origin=tx.localOrigins47(listOf(nef),files.values.toList()){p,c->selected[p.source]=c}
                    check(selected==mapOf(StudioPhoto(local).source to CardPair236(jpeg,nef)))
                    check(origin.keys==setOf(nef.handle)&&origin[nef.handle]!!.uri==local)
                    if(id==9){
                        val replacement=nef.copy(handle=105)
                        files.remove(101)
                        files[105]=replacement
                        bytes[105]=bytes.remove(101)!!.also { it[101]=44 }
                    }
                    if(id==13) {
                        val switched=jpeg.copy(handle=104)
                        // Scoped test only. Simulate a receipt disappearing and a new
                        // upload taking its URI. Windows cannot atomically rename over it.
                        val receipt=java.io.File(context.noBackupFilesDir,"raw-links-47").listFiles()!!.single{it.name.startsWith("j-")}
                        check(receipt.renameTo(java.io.File(receipt.parentFile,"prior-236")))
                        check(tx.rawPairs47.source(local)==null)
                        tx.rawPairs47.remember(local,RawSource47(session.digest,switched,tx.rawPairs47.sha(local)))
                        check(tx.rawPairs47.source(local)?.source?.jpeg?.handle==104)
                    }
                    selected
                }else emptyMap()
                val earlier=media.row(local).path.readBytes()
                val phases=mutableListOf<Pair<Int,List<RawPhase236>>>()
                observe={handle->
                    val now=actions.state.value
                    phases+=handle to now.items236.map{it.phase}
                    if(id==3 && handle==100)generation++
                    if(id==4 && handle==103)actions.cancel()
                    if(id==6 && handle==102)connected=false
                    if(id==7 && handle==103)connected=false
                }
                val items=listOfNotNull(local,second).map { StudioPhoto(it) }
                val edits=items.map{store.studio.get(it.source)}
                check(actions.start(items,direct=if(dual)emptyList()else listOf(directNef),epoch=generation,paired236=target236))

                val state=withTimeout(12000L){actions.state.first{it.number>0&&!it.active}}
                val saved=media.rows.filter{it.name.endsWith("NEF")}.map{it.path.readBytes()[101].toInt()}
                println("MIXED236 id=$id reads=$reads saved=$saved label="+state.label)
                assertArrayEquals(earlier,media.row(local).path.readBytes())
                assertTrue(context.cacheDir.listFiles().orEmpty().none{it.name.startsWith("pair47-")||it.name.startsWith("direct47-")})
                assertTrue(state.tiles236().isEmpty())
                val pair=state.items236[0]
                val another=state.items236[1]
                assertEquals(items[0].source,pair.source)
                assertEquals(items[0].source,pair.jpeg)
                assertNull(state.next)
                assertFalse(state.items236.any { it.pending })
                assertEquals(edits,items.map { store.studio.get(it.source) })
                assertEquals(if(dual)null else directNef,another.card)
                assertEquals(if(dual)items[1].source else null,another.source)
                assertEquals(if(dual)items[1].source else null,another.jpeg)
                val complete=RawPhase236.READY
                val failed=RawPhase236.FAILED
                val stages=state.items236.map{it.phase}
                println("STAGES236 id=$id transitions=$phases end=$stages")
                if(dual) {
                    val expected=if(id==6)listOf(.38f)else listOf(.38f,-.14f)
                    assertArrayEquals(bytes.getValue(102),media.row(checkNotNull(second)).path.readBytes())
                    val editsRaw=media.rows.filter{it.name.endsWith("NEF")}.map{
                        store.studio.get(sourceUri(it.uri.toString()))?.value()?.color?.adjust?.contrast
                    }
                    println("COLOR236 id=$id contrast=$editsRaw")
                    assertEquals(expected,editsRaw)
                    assertEquals(if(id==6)listOf(100,101,102)else listOf(100,101,102,103),reads)
                    assertEquals(listOf(complete,if(id==6)failed else complete),stages)
                    if(id==8) {
                        val count=reads.size
                        connected=false
                        withTimeout(2000L){while(!actions.start(items))delay(10)}
                        val localState=withTimeout(5000L){actions.state.first{it.number>state.number&&!it.active}}
                        assertEquals(listOf(complete,complete),localState.items236.map{it.phase})
                        assertEquals(count,reads.size)
                        println("OFFLINE236 count=$count reused=2")
                    }
                    return@coroutineScope
                }
                if(id>=9){
                    assertEquals(nef,pair.card)
                    assertNotNull(pair.visit)
                }
                if(id==9||id==13){
                    assertEquals(listOf(103),reads)
                    assertEquals(listOf(126),saved)
                    assertEquals(listOf(failed,complete),stages)
                    return@coroutineScope
                }
                if(id in 10..12){
                    assertEquals(listOf(complete,complete),stages)
                    assertEquals(listOf(100,101,103),reads)
                    assertEquals(listOf(97,126),saved)
                    if(id==10)return@coroutineScope
                    if(id==11)bytes.getValue(101)[101]=44
                    val localRaw=media.rows.first{it.name.endsWith("NEF")}.path
                    val before=localRaw.readBytes()
                    withTimeout(2000L){while(!actions.start(items,epoch=generation,paired236=target236))delay(10)}
                    val secondState=withTimeout(8000L){actions.state.first{it.number>state.number&&!it.active}}
                    val secondRow=secondState.items236.single()
                    println("BINDING236 id=$id reads=$reads phase="+secondRow.phase+" label="+secondState.label)
                    assertEquals(if(id==11)failed else complete,secondRow.phase)
                    assertEquals(listOf(100,101,103,100,101),reads)
                    assertEquals(2,media.rows.count{it.name.endsWith("NEF")})
                    assertArrayEquals(before,localRaw.readBytes())
                    assertArrayEquals(earlier,media.row(local).path.readBytes())
                    assertTrue(context.cacheDir.listFiles().orEmpty().none{it.name.startsWith("pair47-")||it.name.startsWith("direct47-")})
                    return@coroutineScope
                }
                when(id){
                    3->{assertEquals(listOf(100),reads);assertTrue(saved.isEmpty());assertEquals(listOf(failed,RawPhase236.NOT_STARTED),stages)}
                    4->{assertEquals(listOf(97),saved);assertEquals(listOf(complete,RawPhase236.CANCELLED),stages)}
                    7->{assertEquals(listOf(97),saved);assertEquals(listOf(complete,failed),stages)}
                    2->{assertEquals(listOf(complete,failed),stages);assertFalse(103 in reads);assertEquals(listOf(97),saved)}
                    0->{assertEquals(listOf(complete,complete),stages);assertEquals(listOf(100,101,103),reads);assertEquals(listOf(97,126),saved)}
                    else->{assertEquals(listOf(failed,complete),stages);assertEquals(listOf(100,103),reads);assertEquals(listOf(126),saved)}
                }
            }finally{observer.cancelAndJoin()}
        }finally{if(dual)unmockkObject(NikonRaw);retire(store);db.close()}
    }
    @Test fun priorityBindsDirectProgressToActualObject()=runBlocking{trial(19)}
    @Test fun priorityBindsLocalProgressToActualJpeg()=runBlocking{trial(20)}
    @Test fun ringsRequireUniquePhotoAndVisitAndPendingPhase(){
        val visit=ManualEpoch186(IntakeWire(IntakeChannel.USB,42),12L,2L)
        val raw=CameraFile(42,"A.NEF",200L,0xb103,1,CameraFileFormat.RAW,12345L)
        val source="content://media/external/file/9"
        val item=RawItem236(source,raw,visit,jpeg="content://media/external/file/7",
            phase=RawPhase236.READING,bytes=32,total=80)
        val run=RawRun47(2,active=true,items236=listOf(item))
        val tile=checkNotNull(run.tiles236().local236(source))
        assertEquals(40,tile.percent)
        assertNull(run.tiles236().local236(item.jpeg!!))
        assertNull(run.copy(items236=listOf(item,item)).tiles236().local236(source))
        assertFalse(tile.onCard(raw.copy(storageId=2)){_,_->true})
        assertFalse(tile.onCard(raw.copy(size=201)){_,_->true})
        assertFalse(tile.onCard(raw.copy(captureProof158="mismatch")){_,_->true})
        assertFalse(tile.onCard(raw){_,_->false})
        assertTrue(tile.onCard(raw.copy(pairedJpegHandle=13)){slot,actual->slot==1 && actual==visit})
        for(phase in RawPhase236.values()) {
            val shown=run.copy(items236=listOf(item.copy(phase=phase))).tiles236()
            assertEquals(phase in listOf(RawPhase236.WAITING,RawPhase236.CHECKING,RawPhase236.READING,
                RawPhase236.VERIFYING),shown.isNotEmpty())
            if(phase!=RawPhase236.READING)assertNull(shown.singleOrNull()?.percent)
        }
        assertTrue(run.copy(active=false).tiles236().isEmpty())
        assertEquals(0,run.copy(items236=listOf(item.copy(bytes=0))).tiles236().single().percent)
        assertNull(run.copy(items236=listOf(item.copy(total=0))).tiles236().single().percent)
    }
    @Test fun selectedCameraRawMustNotBecomeAnotherHandle()=runBlocking{trial(9)}
    @Test fun selectedCameraRawIdentifiedForEachRow()=runBlocking{trial(10)}
    @Test fun selectedCameraRawDifferentBytesDespiteValidLocalCopy()=runBlocking{trial(11)}
    @Test fun selectedCameraRawReusesVerifiedWithoutRepublishing()=runBlocking{trial(12)}
    @Test fun selectedCameraJpegReboundAfterLocalCheck()=runBlocking{trial(13)}
    @Test fun otherSlotChangedBeforeDirectPhase()=runBlocking{trial(2)}
    @Test fun sameSlotChangedDuringPair()=runBlocking{trial(1)}
    @Test fun connectionChangesDuringPair()=runBlocking{trial(3)}
    @Test fun cancelWhileReadingDirect()=runBlocking{trial(4)}
    @Test fun twoSameNameJpegsOnDifferentCards()=runBlocking{trial(5)}
    @Test fun secondJpegDisconnect()=runBlocking{trial(6)}
    @Test fun directDisconnect()=runBlocking{trial(7)}
    @Test fun verifiedLocalPairAvailableOffline()=runBlocking{trial(8)}
    @Test fun swappedAfterSelectionBeforeClick()=runBlocking{trial(14)}
    @Test fun unrelatedSlotStillDownloads()=runBlocking{trial(15)}
    @Test fun reconnectedSameHandlesBeforeClick()=runBlocking{trial(16)}
    @Test fun identicalSilentRefreshMustNotRebaseSelection()=runBlocking{trial(17)}
    @Test fun explicitReselectionAfterRefreshUsesNewCard()=runBlocking{trial(18)}
    @Test fun bothSlotsIntact()=runBlocking{trial(0)}
}
