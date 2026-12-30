package com.nikonlink.app

import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import com.nikonlink.app.camera.liveview.video.*
import java.io.ByteArrayInputStream
import java.security.MessageDigest

private object Coop08Native {
    init { System.loadLibrary("nlink_coop08_probe") }
    @JvmStatic external fun capabilities(): IntArray
}

internal object PrivateCoop08Arm {
    private class MonitorResult {
        @Volatile var frame: VideoFrameStats? = null
        @Volatile var error: String? = null
    }

    fun run(inst: Instrumentation, out: Bundle) {
        val context=inst.targetContext
        check(context.packageName=="com.nikonlink.app.p12raw42051"&&BuildConfig.DEBUG&&Build.DEVICE=="xuanyuan"&&
            Build.MODEL=="25019PNF3C"&&Build.SOC_MODEL=="SM8750"&&Build.VERSION.SDK_INT>=36&&
            Build.SUPPORTED_ABIS.firstOrNull()=="arm64-v8a"&&SystemCoop.mode==SystemCoop.Mode.SYSTEM)
        check(MonitorWorkHints.activeSessions()==0)
        val cap=Coop08Native.capabilities()
        check(cap.size==8)
        out.putString("coop08Capabilities","symbol="+cap[0]+" manager="+cap[1]+" surface="+cap[2]+
            " graphics="+cap[3]+" autoCpu="+cap[4]+" autoGpu="+cap[5]+" maxGraphicsThreads="+cap[6]+" platformErrnoBusy="+cap[7])
        val w=320; val h=180; val n=16; val stride=w*h*3/2
        val frames=ByteArray(stride*n) { at ->
            val frame=at/stride; val pix=at%stride
            if(pix<w*h) {
                (35+((pix%w+2*(pix/w)+frame*17)%172)).toByte()
            } else (if(pix%2==0)108+(frame%7)*5 else 151-(frame%9)*5).toByte()
        }
        val pin=MessageDigest.getInstance("SHA-256").digest(frames).joinToString(""){"%02x".format(it.toInt() and 255)}
        out.putString("coop08Source","synthetic-NV12 320x180 30fps, samples=16 sha="+pin+" noPhoto=true")
        val spec=YuvSpec(w,h,YuvFormat.NV12,Plane(0,w,1),Plane(w*h,w,2),VisibleCrop(0,0,w,h),stride,
            MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED))
        var own: PrivateVideoSurface11? = null
        var session: VideoSurfaceSession? = null
        val stats=MonitorResult()
        try {
            inst.runOnMainSync{own=PrivateVideoSurface11(context)}
            val screen=requireNotNull(own)
            check(screen.id!=Display.DEFAULT_DISPLAY&&screen.awaitSurface())
            lateinit var surface:Surface
            inst.runOnMainSync{surface=screen.confirm(); screen.beginWorkPixelProbe()}
            out.putString("coop08PrivateDisplay",screen.stats())
            session=VideoSurfaceSession(context,ShootingVideoSource.RawFrames(ByteInput{ByteArrayInputStream(frames)},spec,30,true,true),
                surface,VideoOutputPolicy(false),drawTick={},aux={VideoAux()},effectSurface={null},showEffects={},auxSink={},
                callback={value,failure->stats.frame=value;if(failure!=null)stats.error=failure})
            session.start()
            val samples=ArrayList<String>()
            val stop=SystemClock.elapsedRealtime()+5900
            while(SystemClock.elapsedRealtime()<stop&&stats.error==null){
                val now=SystemClock.elapsedRealtime()
                val r=SystemCoop.reading
                fun v(s:SystemCoop.Signal)=s.state+":"+s.at(now)+":"+s.stampMs
                samples.add(now.toString()+","+v(r.cpu)+","+v(r.gpu)+","+v(r.thermal)+","+MonitorWorkHints.activeSessions())
                Thread.sleep(550)
            }
            inst.runOnMainSync{screen.endWorkPixelProbe()}
            val f=stats.frame
            out.putString("coop08SignalsOffRenderWorker",samples.joinToString(";"))
            out.putString("coop08Rendered",f.toString())
            out.putString("coop08Roi",screen.workProbeReceipt())
            out.putString("coop08RouteError",stats.error?:"none")
            out.putInt("coop08ActiveBeforeClose",MonitorWorkHints.activeSessions())
            check(stats.error==null&&f!=null&&f.backend.startsWith("GLES3 ")&&f.hardware&&f.framesRendered>=30&&
                screen.workProbeCounts().second>=2)
        } finally {
            try { session?.closeAndWaitForPrivateHarness() }
            finally {
                out.putInt("coop08ActiveAfterClose",MonitorWorkHints.activeSessions())
                val screen=own
                if(screen!=null){
                    inst.runOnMainSync{screen.close()}
                    val end=SystemClock.elapsedRealtime()+1500
                    while(!screen.screenRemoved()&&SystemClock.elapsedRealtime()<end)Thread.sleep(25)
                    out.putBoolean("coop08NullOnlyOwnDisplay",screen.screenRemoved())
                }
            }
        }
        check(MonitorWorkHints.activeSessions()==0 && own?.screenRemoved()==true)
    }
}
