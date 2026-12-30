package com.nikonlink.app.camera.liveview

import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbPtpResponse
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.ap.ApConnectionService
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.capture.RemoteShootingManager
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The fixture replaces the transport, not focus(), focusTransaction(), or timeouts. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class FocusSession178Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val settings=AppSettings(ctx)
    private val usb=mockk<UsbPtpManager>(relaxed=true)
    private val wifi=mockk<PtpSessionManager>(relaxed=true)
    private val ap=mockk<ApConnectionService>(relaxed=true)
    private val lv=LiveViewManager(wifi,usb,ap,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),settings,ctx)
    private val wires=java.util.concurrent.CopyOnWriteArrayList<String>()
    private val gen=java.util.concurrent.atomic.AtomicInteger(11)
    private val move=PtpConstants.OP_NIKON_CHANGE_AF_AREA
    private val drive=PtpConstants.OP_NIKON_AF_DRIVE
    private fun key(k:String)=LiveViewManager::class.java.getDeclaredField(k).apply{isAccessible=true}
    private fun put(k:String,v:Any?)=key(k).set(lv,v)
    private fun get(k:String)=key(k).get(lv)
    private fun header(dx:Int=0,dy:Int=0)=LiveViewHeader.Info(2,0,1024,1280,720,
        4000,3000,2000,1200,2200+dx,1400+dy,0,0,0,0,0,0,0,0,emptyList())
    private fun pin(route:String){
        put("sessionChannel",get(route))
        put("streamUsbGeneration",if(route=="usbChannel")gen.get()else -1)
        LiveViewManager::class.java.declaredMethods.firstOrNull{it.name=="bindFocus178"}?.apply{
            isAccessible=true
            invoke(lv)
        }
    }
    private fun setup(bus:String="usbChannel",reply:(Int)->Int={0x2001}){
        settings.usbIntakeOnly=false
        every {usb.isConnected()} returns (bus=="usbChannel")
        every {usb.sessionGeneration} answers {gen.get()}
        every {wifi.isConnected()} returns (bus=="wifiChannel")
        every {wifi.connectGeneration} answers {gen.get()}
        every {ap.isConnected()} returns (bus=="apChannel")
        coEvery{usb.sendCommand(any(),any(),any())} coAnswers {
            val op=firstArg<Int>()
            wires+=op.toString(16)+"@"+gen.get()+":"+secondArg<List<Int>>()
            UsbPtpResponse(1,reply(op),emptyList())
        }
        put("liveViewHeader",header())
        pin(bus)
        @Suppress("UNCHECKED_CAST")
        (get("_liveViewState") as MutableStateFlow<LiveViewState>).value=LiveViewState.RUNNING
    }
    private suspend fun tap(case:String,expected:List<String>,stale:Boolean=true,mode:FocusIntent=FocusIntent.MOVE_AND_DRIVE){
        val result=lv.focus(mode,.25f,.75f)
        println("focus "+case+" "+wires+" stale="+result.stale+" accepted="+result.accepted(mode))
        check(wires==expected&&result.stale==stale&&result.accepted(mode)!=stale){case+" sent "+wires+" "+result}
    }
    private val area="9205@11:[1700, 1700]"
    private val af="90c1@11:[]"
    @Test fun normalAndBusyOnce()=runBlocking{
        setup{if(it==move&&wires.size==1)0x2019 else 0x2001}
        tap("stable",listOf(area,area,af),false)
    }
    @Test fun noRetryAfterBusyReplug()=runBlocking{
        setup{if(it==move&&wires.size==1){gen.incrementAndGet();0x2019}else 0x2001}
        tap("busy-reconnect",listOf(area))
    }
    @Test fun noDriveOnSecondCamera()=runBlocking{
        setup{if(it==move)gen.incrementAndGet();0x2001}
        tap("after-move",listOf(area))
    }
    @Test fun oldDriveReceiptStale()=runBlocking{
        setup{if(it==drive)gen.incrementAndGet();0x2001}
        tap("after-drive",listOf(area,af))
    }
    @Test fun noDriveAfterIntakeRoundtrip()=runBlocking{
        setup{if(it==move){settings.usbIntakeOnly=true;settings.usbIntakeOnly=false};0x2001}
        tap("mode-toggle",listOf(area))
    }
    @Test fun intakeOnlyDoesNotSend()=runBlocking{
        setup();settings.usbIntakeOnly=true
        try{tap("intake-only",emptyList())}finally{settings.usbIntakeOnly=false}
    }
    @Test fun oldStreamBeforeMove()=runBlocking{
        setup();gen.incrementAndGet();tap("old-frame",emptyList())
        wires.clear();pin("usbChannel")
        tap("new-stream",listOf("9205@12:[1700, 1700]"),false,FocusIntent.MOVE_ONLY)
    }
    @Test fun oldGeometryInWait()=runBlocking{
        setup()
        val gate=get("startMutex") as Mutex
        gate.lock()
        val x=async(start=CoroutineStart.UNDISPATCHED){lv.focus(FocusIntent.MOVE_AND_DRIVE,.25f,.75f)}
        put("liveViewHeader",header(380,170));gate.unlock()
        val result=x.await()
        println("focus geometry "+wires+" stale="+result.stale)
        check(result.stale&&wires.isEmpty())
    }
    @Test fun sameGeometryDoesNotDependOnHeaderObject()=runBlocking{
        setup{if(it==move)put("liveViewHeader",header().copy(focusState=3,focusDrive=1));0x2001}
        tap("equal-geometry",listOf(area,af),false)
    }
    @Test fun stopInFlight()=runBlocking{
        setup{if(it==move)lv.stopLiveView(true);0x2001}
        tap("stop",listOf(area))
        withTimeout(2000){lv.awaitStop()}
        Unit
    }
    @Test fun timedOutResponseOfOtherConnection()=runBlocking{
        setup()
        coEvery{usb.sendCommand(move,any(),any())} coAnswers {gen.incrementAndGet();delay(5000L);null}
        val result=lv.focus(FocusIntent.MOVE_ONLY,.25f,.75f)
        println("timeout stale="+result.stale+" timedOut="+result.timedOut)
        check(result.stale)
    }
    @Test fun oldWifiRejectBeforeDispatch()=runBlocking{
        setup("wifiChannel")
        gen.incrementAndGet()
        val result=lv.focus(FocusIntent.DRIVE_ONLY)
        coVerify(exactly=0){wifi.sendCommand(any(),any())}
        check(result.stale)
    }
    @Test fun apReplacedSameServiceReject()=runBlocking{
        val first=com.camerakit.api.CameraState.Connected(mockk(relaxed=true),mockk(relaxed=true))
        val second=first.copy()
        val state=MutableStateFlow<com.camerakit.api.CameraState>(first)
        val engine=mockk<com.camerakit.api.CameraSession>()
        every{ap.client.state} returns state
        every{ap.session()} returns engine
        setup("apChannel")
        state.value=com.camerakit.api.CameraState.Disconnected
        state.value=second
        check(first!==second&&first==second&&ap.session()===engine)
        val result=lv.focus(FocusIntent.DRIVE_ONLY)
        verify(exactly=0){ap.bridge()}
        check(result.stale)
    }
    @Test fun unchangedApAuthorizesExactlyOneDrive()=runBlocking{
        val first=com.camerakit.api.CameraState.Connected(mockk(relaxed=true),mockk(relaxed=true))
        every{ap.client.state} returns MutableStateFlow<com.camerakit.api.CameraState>(first)
        every{ap.session()} returns mockk(relaxed=true)
        val bridge=mockk<com.camerakit.ap.ApEngineBridge>(relaxed=true)
        every{ap.bridge()} returns bridge
        setup("apChannel")
        val result=lv.focus(FocusIntent.DRIVE_ONLY)
        coVerify(exactly=1){bridge.command(drive,any())}
        check(!result.stale)
    }
    @Test fun shutterOwnsAfAndNeverTriggersAnotherDrive()=runBlocking{
        setup()
        val remote=RemoteShootingManager(wifi,usb,ap,lv,settings)
        val started=CompletableDeferred<Unit>()
        val shutterAf=CompletableDeferred<Unit>()
        coEvery{usb.afDrive()} coAnswers {wires+="capture-af";shutterAf.complete(Unit);true}
        coEvery{usb.sendCommand(move,any(),any())} coAnswers {
            wires+=area;started.complete(Unit);withTimeout(2000){shutterAf.await()}
            UsbPtpResponse(1,0x2001,emptyList())
        }
        val pending=async(start=CoroutineStart.UNDISPATCHED){lv.focus(FocusIntent.MOVE_AND_DRIVE,.25f,.75f)}
        withTimeout(3000){started.await()}
        check(remote.capture(true,1L))
        val result=pending.await()
        println("shutter "+wires+" stale="+result.stale)
        check(result.stale&&wires==listOf(area,"capture-af","100e@11:[0]"))
    }
    @Test fun oldTapDoesNotReenterOnNextResume()=runBlocking{
        setup{if(it==move){lv.setTabIdle(true);lv.setTabIdle(false)};0x2001}
        tap("hidden",listOf(area))
    }
}
