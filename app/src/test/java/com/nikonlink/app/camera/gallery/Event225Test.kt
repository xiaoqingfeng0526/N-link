package com.nikonlink.app.camera.gallery

import android.hardware.usb.*
import com.nikonlink.app.device.usb.*
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.camera.gallery.studio.finish.*
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Event225Test {
    @Test fun staleInterrupt()=runBlocking {run("stale")}
    @Test fun duplicateOnSwitch()=runBlocking {run("toggle")}
    @Test fun reconnectedWithoutCancel()=runBlocking {run("late")}
    @Test fun oldEnvelopeAfterReconnect()=runBlocking {run("queued")}
    @Test fun distinctSameParameters()=runBlocking {run("two")}
    @Test fun freshAfterReopen()=runBlocking {run("reopen")}
    @Test fun normal()=runBlocking {run("normal")}

    @Test fun bulkMessage()=runBlocking {bulk(false)}
    @Test fun bulkMessageFromOldWire()=runBlocking {bulk(true)}

    private suspend fun bulk(change:Boolean)=coroutineScope {
        val ctx=RuntimeEnvironment.getApplication()
        val camera=UsbPtpManager(ctx,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
        fun field(n:String)=UsbPtpManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        val input=mockk<UsbEndpoint>()
        val output=mockk<UsbEndpoint>()
        val conn=mockk<UsbDeviceConnection>()
        field("usbConnection").set(camera,conn)
        field("bulkIn").set(camera,input)
        field("bulkOut").set(camera,output)
        val generation=field("connectionGeneration")
        generation.setInt(camera,7)
        every {conn.bulkTransfer(output,any<ByteArray>(),any<Int>(),any<Int>())} answers {arg<Int>(2)}
        var calls=0
        every {conn.bulkTransfer(input,any<ByteArray>(),any<Int>(),any<Int>())} answers {
            check(++calls==1)
            if(change)generation.setInt(camera,8)
            ByteBuffer.wrap(arg<ByteArray>(1)).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(16);putShort(4);putShort(CaptureAcquisition.STORE_ADDED.toShort());putInt(728);putInt(1)
                putInt(12);putShort(3);putShort(0x2001);putInt(1)
            }
            28
        }
        val seen=mutableListOf<UsbPtpEvent>()
        val observe=launch(start=CoroutineStart.UNDISPATCHED){camera.events.collect{seen+=it}}
        try{
            val entry=UsbPtpManager::class.java.declaredMethods.single{it.name=="executeTransactOnce"}.apply{isAccessible=true}
            val out=kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any>{cont->
                entry.invoke(camera,PtpConstants.OP_GET_STORAGE_IDS,emptyList<Int>(),null,null,null,1000,null,7,cont)
            }
            yield()
            println("BULK225 change="+change+" reads="+calls+" packets="+seen+" result="+out.javaClass.simpleName)
            assertEquals(1,calls)
            if(change)assertTrue(seen.isEmpty())else {
                assertEquals(7,seen.single().source225)
                assertEquals(CaptureAcquisition.STORE_ADDED,seen.single().eventCode)
            }
        }finally{observe.cancelAndJoin()}
    }

    private suspend fun run(kind:String) {
        val ctx=RuntimeEnvironment.getApplication()
        val opts=AppSettings(ctx).apply{usbIntakeOnly=kind!="queued";autoDownload=false}
        val db=androidx.room.Room.inMemoryDatabaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(ctx,opts).also{it.database=db}
        val dispatcher=java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val worker=CoroutineScope(SupervisorJob()+dispatcher)
        val camera=UsbPtpManager(ctx,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
        fun cameraField(n:String)=UsbPtpManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        val actualEvents=cameraField("_events").get(camera) as MutableSharedFlow<UsbPtpEvent>
        val generation=cameraField("connectionGeneration")
        generation.setInt(camera,7)
        val request=CompletableDeferred<Unit>()
        val release=CountDownLatch(1)
        val done=CompletableDeferred<Unit>()
        val lock=CountDownLatch(1)
        val sendAgain=java.util.concurrent.atomic.AtomicBoolean(false)
        val conn=mockk<UsbDeviceConnection>()
        val endpoint=mockk<UsbEndpoint>()
        val packet=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(16);putShort(4);putShort(CaptureAcquisition.STORE_REMOVED.toShort());putInt(728);putInt(1)
        }.array()
        val first=java.util.concurrent.atomic.AtomicBoolean(true)
        every {conn.bulkTransfer(endpoint,any<ByteArray>(),any<Int>(),any<Int>())} answers {
            if(first.compareAndSet(true,false)){
                request.complete(Unit)
                check(release.await(15,TimeUnit.SECONDS))
                packet.copyInto(arg<ByteArray>(1))
                done.complete(Unit)
                if(kind=="two"){
                    packet.copyInto(arg<ByteArray>(1),packet.size)
                    packet.size*2
                }else packet.size
            } else if(sendAgain.compareAndSet(true,false)) {
                packet.copyInto(arg<ByteArray>(1))
                packet.size
            }else {Thread.sleep(10);0}
        }
        cameraField("scope").set(camera,worker)
        cameraField("usbConnection").set(camera,conn)
        cameraField("interruptIn").set(camera,endpoint)
        val port=mockk<UsbPtpManager>()
        every {port.usbState} returns MutableStateFlow(UsbConnectionState.CONNECTED)
        every {port.events} returns camera.events
        every {port.isConnected()} returns true
        every {port.sessionGeneration} answers { generation.getInt(camera) }
        every {port.previewActive} returns false
        every {port.deviceInfo} returns MutableStateFlow(UsbCameraInfo("fake",1,2,"unit","60001"))
        coEvery {port.sendCommandWithData(any(),any(),any(),any(),any(),any())} coAnswers {
            ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(if(arg<Int>(0)==PtpConstants.OP_GET_STORAGE_IDS)1 else 40).array()
        }
        coEvery { port.getObjectInfo(any()) } returns null
        val manager=TransferManager(ctx,mockk { every { isConnected() } returns false;every { events } returns MutableSharedFlow() },port,
            mockk {every{isConnected()} returns false},mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},opts,
            mockk(relaxed=true),mockk(),mockk(relaxed=true),store,mockk{every{intakeShutters}returns MutableSharedFlow()})
        fun seen()=TransferManager::class.java.getDeclaredField("latest223").apply{isAccessible=true}.getLong(manager)
        fun counter()=(TransferManager::class.java.getDeclaredField("cardEvent55").apply{isAccessible=true}.get(manager) as java.util.concurrent.atomic.AtomicLong).get()
        val observed=java.util.concurrent.CopyOnWriteArrayList<UsbPtpEvent>()
        try {
            UsbPtpManager::class.java.getDeclaredMethod("startEventPolling").apply{isAccessible=true}.invoke(camera)
            withTimeout(5000){request.await()}
            val polling=cameraField("eventPollJob").get(camera) as Job
            if(kind=="stale"||kind=="late"){
                if(kind=="stale")polling.cancel()
                generation.setInt(camera,8)
            }
            worker.launch(Dispatchers.IO){camera.events.collect{observed.add(it)}}
            manager.start(worker)
            withTimeout(7500){
                if(kind=="queued"){
                    actualEvents.subscriptionCount.first{it==2}
                    while(counter()==0L)delay(10)
                }else{
                    manager.usbIntakeStatus.first{it==UsbIntakeStatus.LISTENING}
                    actualEvents.subscriptionCount.first{it>=3}
                }
            }
            val start=counter()
            val waiting=CompletableDeferred<Unit>()
            worker.launch { waiting.complete(Unit);check(lock.await(10,TimeUnit.SECONDS)) }
            withTimeout(3000){waiting.await()}
            release.countDown()
            withTimeout(4000){done.await()}
            if(kind=="stale")polling.join()
            if(kind=="queued"){
                withTimeout(4500){while(observed.isEmpty())delay(5)}
                generation.setInt(camera,8)
            }else if(kind!="stale"&&kind!="late")withTimeout(4500){while(counter()==start||observed.isEmpty())delay(5)}
            delay(160)
            val firstSeen=seen()
            val firstCard=counter()
            if(kind=="toggle"){
                opts.usbIntakeOnly=false
                withTimeout(3000){manager.usbIntakeStatus.first{it==UsbIntakeStatus.OFF}}
            }
            val secondCard=counter()
            lock.countDown()
            val idle=CompletableDeferred<Unit>()
            worker.launch{idle.complete(Unit)}
            withTimeout(6000){idle.await()}
            delay(120)
            val last=seen()
            println("EVENT225 kind="+kind+" readGen=7 connNow="+generation.getInt(camera)+" cancelled="+polling.isCancelled+
                " packets="+observed+" card="+listOf(start,firstCard,secondCard,counter())+" swap="+firstSeen+"->"+last)
            if(kind=="stale"||kind=="late"||kind=="queued"){
                assertEquals(0L,last)
                assertEquals(if(kind=="queued")1 else 0,observed.size)
            }else{
                val wanted=if(kind=="two")2 else 1
                assertEquals(wanted,observed.size)
                assertEquals(start+wanted,firstCard)
                assertEquals(firstSeen,last)
                assertEquals(secondCard,counter())
                if(kind=="two"){
                    assertNotSame(observed[0],observed[1])
                    assertEquals(observed[0],observed[1])
                }
                if(kind=="reopen"){
                    opts.usbIntakeOnly=false
                    withTimeout(3000){
                        manager.usbIntakeStatus.first{it==UsbIntakeStatus.OFF}
                        actualEvents.subscriptionCount.first{it==2}
                    }
                    opts.usbIntakeOnly=true
                    withTimeout(5000){
                        manager.usbIntakeStatus.first{it==UsbIntakeStatus.LISTENING}
                        actualEvents.subscriptionCount.first{it==3}
                    }
                    val prior=counter()
                    assertEquals(last,seen())
                    sendAgain.set(true)
                    withTimeout(4000){while(counter()==prior||observed.size<2)delay(10)}
                    delay(80)
                    assertEquals(prior+1,counter())
                    assertEquals(prior+1,seen())
                    println("REOPEN225 prior="+prior+" final="+counter()+" envelopes="+observed.size)
                }
            }
            assertTrue(observed.all{it.source225==7})
        }finally{
            release.countDown();lock.countDown()
            worker.coroutineContext.job.cancelAndJoin();dispatcher.close()
            store.editorScope.coroutineContext.job.cancelAndJoin();db.close()
        }
    }
}
