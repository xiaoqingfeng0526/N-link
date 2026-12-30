package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.PixelCopy
import android.view.ViewGroup
import android.view.Window
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import com.nikonlink.app.ui.liveview.LiveViewScreen
import com.nikonlink.app.ui.liveview.LiveViewUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Test-only physical display for the production monitor composable; no physical camera. */
internal class ScreenMonitor private constructor(private val host:Activity?,private val privateDisplay:PrivateMonitorDisplay?) {
    constructor(host:Activity):this(host,null)
    constructor(d:PrivateMonitorDisplay):this(null,d)
    private val uiContext:android.content.Context=host ?: requireNotNull(privateDisplay).presenter.context
    private val window:Window get()=host?.window ?: checkNotNull(privateDisplay?.presenter?.window)
    private fun shownHere():Boolean=if(privateDisplay==null)screen.hasWindowFocus() else
        screen.isShown&&screen.isAttachedToWindow&&screen.display?.displayId==privateDisplay.displayId

    private val main=Handler(Looper.getMainLooper())
    private val frame=mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    private val histogram=mutableStateOf(FloatArray(0))
    private val zebra=mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    private var source=-1
    private var serial=0
    private var last=-1
    var report:(Int,Long)->Unit={_,_->}
    var onSize:(Int,Int)->Unit={_,_->}
    private val copies=AtomicInteger()
    private val frameNs=CopyOnWriteArrayList<Long>()
    private val pixelShas=ConcurrentHashMap.newKeySet<String>()
    private val droppedMetrics=AtomicInteger()
    private val metrics=Window.OnFrameMetricsAvailableListener { _, info, dropped ->
        frameNs+=info.getMetric(FrameMetrics.TOTAL_DURATION);droppedMetrics.addAndGet(dropped)
    }
    private val screen:ComposeView=ComposeView(uiContext).apply {
        keepScreenOn=host!=null
        setContent {
            NLinkTheme(darkTheme=true) {
                LiveViewScreen(state=LiveViewUiState(lvRunning=true,lvStateLabel="实验回放",histogramVisible=true,zebraIre=90),
                    isLandscape=uiContext.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE,
                    locked=false,onLock={},onVideo={},frameProvider={frame.value},onFrameDrawn={
                        val n=serial
                        if(last!=n&&shownHere()){
                            last=n
                            report(source,SystemClock.elapsedRealtimeNanos())
                            if(n%125==7)post { takeEvidence(n) }
                        }
                    },osdProvider={null},onToggleCameraOsd={},onToggleAppOsd={},histogramProvider={histogram.value},
                    onViewportSizeChanged={w,h->onSize(w,h)},onTapFocus={_,_->},zebraProvider={zebra.value},
                    onClose={},onClickMode={},onClickAfMode={},onToggleLiveView={},onReport={},onSaveUsbDiagnostics={},
                    onClickRotate={},onClickParam={},onSelectSheetOption={},onManualParamInput={},onDismissSheet={},
                    onToggleGrid={},onGridOptions={},onFps={},onLook={},onToggleSafeArea={},onToggleHistogram={},
                    onCycleHistogram={},onCycleZoom={},onToggleControls={},onClickShootingOptions={},onClickShutter={},
                    modifier=Modifier.fillMaxSize(),connectionLabel="本地实验回放")
            }
        }
    }
    fun mount(){
        check(Looper.myLooper()==Looper.getMainLooper())
        if(host!=null){
            host.addContentView(screen,ViewGroup.LayoutParams(-1,-1))
            screen.bringToFront()
        }else requireNotNull(privateDisplay).show(screen)
        window.addOnFrameMetricsAvailableListener(metrics,main)
    }
    fun windowReady():Boolean=shownHere()&&screen.width>0&&screen.height>0
    fun unmount(){
        window.removeOnFrameMetricsAvailableListener(metrics)
        (screen.parent as? ViewGroup)?.removeView(screen)
        screen.disposeComposition()
        frame.value=null; zebra.value=null
    }
    fun present(b:Bitmap){
        source=(0..4).sumOf { j -> val px=b.getPixel((464+24*j)*b.width/640,385*b.height/424) and 255
            if(px>127)1 shl j else 0 }
        check(source in 0..17){"fixture code out of range"}
        serial++
        frame.value=b.asImageBitmap()
    }
    fun overlay(values:FloatArray,pixels:IntArray,w:Int,h:Int){
        histogram.value=values
        zebra.value=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    private fun takeEvidence(serial:Int){
        if(privateDisplay!=null||!shownHere()||screen.width<32||screen.height<32)return
        val at=IntArray(2);screen.getLocationInWindow(at)
        val dst=Bitmap.createBitmap(180,300,Bitmap.Config.ARGB_8888)
        PixelCopy.request(window,Rect(at[0],at[1],at[0]+screen.width,at[1]+screen.height),dst,{ code->
            try{
                if(code!=PixelCopy.SUCCESS)return@request
                val bytes=java.io.ByteArrayOutputStream().also { dst.compress(Bitmap.CompressFormat.PNG,100,it) }.toByteArray()
                val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){ "%02x".format(it.toInt() and 255) }
                if(pixelShas.add(hash)){
                    val f=File(uiContext.filesDir,"nlink-gpu-physical").apply{mkdirs()}
                    File(f,"monitor-"+android.os.Process.myPid()+"-"+serial+".png").writeBytes(bytes)
                }
                copies.incrementAndGet()
            } finally {dst.recycle()}
        },main)
    }
    fun summary():String {
        val values=frameNs.filter{it>0}.sorted()
        val p=if(values.isEmpty())0L else values[(.95*(values.size-1)).toInt()]
        return "windowFrames="+values.size+" windowMetricsDropped="+droppedMetrics.get()+" windowFrameDurationP95Ns="+p+
            " pixelCopies="+copies.get()+" distinctWindowPixelCopies="+pixelShas.size+" "+(privateDisplay?.summary()?:"displayId=0")
    }
}


