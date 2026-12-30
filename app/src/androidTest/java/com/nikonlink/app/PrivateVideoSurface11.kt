package com.nikonlink.app

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** No activity start, default-screen target, focus, mirroring, taps or screen wake flags. */
internal class PrivateVideoSurface11(private val context:Context):AutoCloseable {
    private val width=1024;private val height=576;private val density=320
    private val manager=checkNotNull(context.getSystemService(DisplayManager::class.java))
    private val receiver=HandlerThread("nlink-11-surface-consumer").apply{start()}
    private val read=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3)
    private val captured=AtomicLong()
    private val nonEmpty=AtomicLong()
    private val countSampled=AtomicLong()
    private val signatures=HashSet<Long>()
    @Volatile private var stride=3L
    private val activeWitness=AtomicLong()
    private data class WorkSample(val clockNs:Long,val sequence:Long,val rgbHash:Long)
    private val workSamples=ArrayList<WorkSample>(256)
    private val workSignatures=HashSet<Long>()
    private var workEnabled=false
    private var workOverflow=0L
    @Volatile private var sample=true
    @Volatile private var visible=false
    @Volatile private var quadrantObserver11A:((Long,Long,IntArray)->Unit)?=null
    private val created=CountDownLatch(1)
    private val display=try{
        check(Looper.getMainLooper()==Looper.myLooper())
        checkNotNull(manager.createVirtualDisplay("NLink11-own-video",width,height,density,read.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION))
    }catch(t:Throwable){read.close();receiver.quitSafely();throw t}
    val id=display.display.displayId
    private val host=Presentation(context,display.display,android.R.style.Theme_Material_NoActionBar_Fullscreen)
    private val frame=FrameLayout(host.context)
    private val video=SurfaceView(host.context)

    init {
        try {
            check(id!=Display.DEFAULT_DISPLAY && (display.display.flags and Display.FLAG_PRIVATE)!=0)
            check(host.display.displayId==id)
            frame.setBackgroundColor(Color.BLACK)
            frame.addView(video,FrameLayout.LayoutParams(-1,-1))
            video.holder.addCallback(object:SurfaceHolder.Callback{
                override fun surfaceCreated(h:SurfaceHolder){created.countDown()}
                override fun surfaceDestroyed(h:SurfaceHolder){visible=false}
                override fun surfaceChanged(h:SurfaceHolder,fmt:Int,w:Int,hg:Int){}
            })
            read.setOnImageAvailableListener({ reader->
                reader.acquireLatestImage()?.use { im->
                    val n=captured.incrementAndGet()
                    val observer=quadrantObserver11A
                    if (visible&&observer!=null){
                        val q=im.planes.firstOrNull()?:return@use
                        val buf=q.buffer
                        val bits=IntArray(4)
                        for(i in bits.indices){
                            val x=(2*(i%2)+1)*width/4
                            val y=(2*(i/2)+1)*height/4
                            val o=y*q.rowStride+x*q.pixelStride
                            if(o+2>=buf.limit())return@use
                            bits[i]=((buf.get(o).toInt() and 255) shl 16) or
                                ((buf.get(o+1).toInt() and 255) shl 8) or (buf.get(o+2).toInt() and 255)
                        }
                        observer(System.nanoTime(),im.timestamp,bits)
                        return@use
                    }
                    if(!sample||!visible||n%stride!=0L)return@use
                    val p=im.planes.firstOrNull()?:return@use
                    val b=p.buffer
                    var hash=1469598103934665603L;var lo=768;var hi=-1
                    // Only over the decoded picture, well inside the actual full-size SurfaceView.
                    // There is no other content layer in this window. An animation/toolbar cannot count.
                    for(y in height*2/9 until height*7/9 step 31) for(x in width*2/9 until width*7/9 step 37){
                        val i=y*p.rowStride+x*p.pixelStride
                        if(i+2>=b.limit())continue
                        val a=b.get(i).toInt() and 255;val g=b.get(i+1).toInt() and 255;val z=b.get(i+2).toInt() and 255
                        val l=a+g+z
                        lo=minOf(lo,l);hi=maxOf(hi,l)
                        hash=(hash xor ((a.toLong() shl 16) or (g.toLong() shl 8) or z.toLong()))*1099511628211L
                    }
                    countSampled.incrementAndGet()
                    if(hi>42&&hi-lo>10){
                        nonEmpty.incrementAndGet()
                        synchronized(signatures){if(signatures.size<512)signatures.add(hash)}
                        synchronized(workSamples){
                            if(workEnabled){
                                activeWitness.incrementAndGet()
                                if(workSamples.size<4096){
                                    workSamples.add(WorkSample(System.nanoTime(),n,hash))
                                    workSignatures.add(hash)
                                }else workOverflow++
                            }
                        }
                    }
                }
            },Handler(receiver.looper))
            host.requestWindowFeature(Window.FEATURE_NO_TITLE)
            host.setContentView(frame)
            val window=checkNotNull(host.window)
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            host.show()
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
        }catch(t:Throwable){close();throw t}
    }
    fun awaitSurface():Boolean=created.await(5,TimeUnit.SECONDS)
    /** Called only after surface created, by the instrumentation main thread. */
    fun confirm():android.view.Surface {
        check(Looper.getMainLooper()==Looper.myLooper())
        val owner=video.display?.displayId
        check(owner==id&&host.display.displayId==id&&id!=Display.DEFAULT_DISPLAY&&video.isAttachedToWindow&&video.isShown)
        val coordinates=IntArray(2);video.getLocationOnScreen(coordinates)
        check(coordinates[0]==0&&coordinates[1]==0&&video.width==width&&video.height==height){
            "Unproven content ROI: "+coordinates.joinToString()+" "+video.width+"x"+video.height
        }
        visible=true
        check(video.holder.surface.isValid)
        return video.holder.surface
    }
    fun confirmLayer11A(observer:(Long,Long,IntArray)->Unit):android.view.SurfaceControl {
        confirm()
        val control=video.surfaceControl
        check(control.isValid&&id!=Display.DEFAULT_DISPLAY)
        quadrantObserver11A=observer
        return control
    }
    fun roiOkay():Boolean=nonEmpty.get()>=3&&synchronized(signatures){signatures.size>=3}
    fun freezePixelProbe(){sample=false}
    fun beginWorkPixelProbe()=synchronized(workSamples){
        check(!workEnabled&&workSamples.isEmpty())
        workEnabled=true
        stride=17L
    }
    fun endWorkPixelProbe()=synchronized(workSamples){workEnabled=false;sample=false}
    fun workProbeCounts()=synchronized(workSamples){workSamples.size to workSignatures.size}
    fun workProbeReceipt()=synchronized(workSamples){
        val anchors=if(workSamples.size<=24)workSamples else
            listOf(workSamples.first(),workSamples[workSamples.size/2],workSamples.last())
        "clock=System.nanoTime workNonempty="+workSamples.size+" workDistinct="+workSignatures.size+
            " overflow="+workOverflow+" sampleAnchors="+anchors.joinToString(","){
                it.clockNs.toString()+":"+it.sequence+":"+java.lang.Long.toUnsignedString(it.rgbHash,16)}
    }
    fun stats():String="displayId=$id flags="+display.display.flags+" accountUid="+android.os.Process.myUid()+
        " width=$width height=$height density=$density refresh="+display.display.refreshRate+
        " callbackFrameBuffer="+captured.get()+" sampleRoi="+countSampled.get()+" nonemptyRoi="+nonEmpty.get()+
        " workloadNonemptyRoi="+activeWitness.get()+" roiFingerprintDistinct="+synchronized(signatures){signatures.size}+" virtual=true defaultMirrored=false"
    override fun close(){
        check(Looper.getMainLooper()==Looper.myLooper())
        visible=false
        try{
            if(host.isShowing)host.dismiss()
        }finally{
            read.setOnImageAvailableListener(null,null)
            display.release()
            read.close()
            receiver.quitSafely()
        }
    }
    fun screenRemoved()=manager.getDisplay(id)==null
}
