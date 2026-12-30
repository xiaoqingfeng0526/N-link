package com.nikonlink.app.camera.liveview.video

import android.content.Context
import android.graphics.Color
import android.view.Surface
import android.view.TextureView
import android.graphics.SurfaceTexture
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import com.nikonlink.app.camera.liveview.LvPoint
import com.nikonlink.app.camera.liveview.LvViewport
import kotlin.math.roundToInt

/** Codec/GLES output under the existing shooting grid and OSD, without a CPU raster. */
internal class VideoSurfaceHost(context:Context):FrameLayout(context),SurfaceHolder.Callback {
    private val video=SurfaceView(context).also{
        it.setZOrderMediaOverlay(false);it.holder.addCallback(this);addView(it,LayoutParams(1,1))
    }
    @Volatile private var effect:Surface?=null
    private val processed=TextureView(context).also { tv ->
        tv.tag="nlink-encoded-preview";tv.alpha=0f;tv.visibility=android.view.View.INVISIBLE
        tv.surfaceTextureListener=object:TextureView.SurfaceTextureListener{
            override fun onSurfaceTextureAvailable(t:SurfaceTexture,w:Int,h:Int){effect=Surface(t)}
            override fun onSurfaceTextureSizeChanged(t:SurfaceTexture,w:Int,h:Int){}
            override fun onSurfaceTextureUpdated(t:SurfaceTexture){}
            override fun onSurfaceTextureDestroyed(t:SurfaceTexture):Boolean{
                effect?.release();effect=null;tv.alpha=0f;return true
            }
        }
        addView(tv,LayoutParams(1,1))
    }
    // Read on Main, including the window before Compose delivers the next update().
    internal var acceptsLook95:(Long)->Boolean={ true }
    private var available=false
    private var enabled=false
    private var source:ShootingVideoSource?=null
    private var policy=VideoOutputPolicy(false)
    @Volatile private var generation=0L
    private var playing:VideoSurfaceSession?=null
    private var config=MonitorPlacement()
    @Volatile private var auxiliary=VideoAux()
    private var auxReport:(VideoAuxSample)->Unit={}
    private var report:(VideoFrameStats,String?)->Unit={_,_->}
    init{clipChildren=true;clipToPadding=true;setBackgroundColor(Color.BLACK)}
    fun update(src:ShootingVideoSource,enable:Boolean,render:VideoOutputPolicy,sizing:MonitorPlacement,
               aux:VideoAux=VideoAux(),tabRate:Int=0,auxResult:(VideoAuxSample)->Unit={},callback:(VideoFrameStats,String?)->Unit){
        report=callback;auxiliary=aux.presented83(auxiliary);auxReport=auxResult
        if(sizing!=config){config=sizing;requestLayout()}
        if(source!=src||enable!=enabled||policy!=render){
            if(!enable)playing?.leaveForTab(tabRate)
            source=src;enabled=enable;policy=render;stop();requestLayout();open()
        }
        val wantsTarget=enable&&aux.active&&!render.hdr&&src !is ShootingVideoSource.RawFrames
        if(wantsTarget && processed.visibility!=android.view.View.VISIBLE){
            processed.alpha=.002f;processed.visibility=android.view.View.VISIBLE
        }
        if(!wantsTarget&&processed.alpha<.01f)processed.visibility=android.view.View.INVISIBLE
    }
    fun prepareForTab(fps:Int){playing?.leaveForTab(fps)}
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int){
        if(width<1||height<1)return
        val s=source?:return
        val v=LvViewport(width.toFloat(),height.toFloat(),s.size.first.toFloat(),s.size.second.toFloat(),
            config.turns,config.fill,config.zoom,LvPoint(config.cx,config.cy))
        val c=v.content
        val p=v.toScreen(LvPoint(.5f,.5f))
        val w=((if(config.turns%2==0)c.w else c.h)*config.zoom).roundToInt().coerceAtLeast(1)
        val h=((if(config.turns%2==0)c.h else c.w)*config.zoom).roundToInt().coerceAtLeast(1)
        val x=(p.x-w*.5f).roundToInt();val y=(p.y-h*.5f).roundToInt()
        video.layout(x,y,x+w,y+h)
        processed.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
        processed.layout(x,y,x+w,y+h);processed.pivotX=w*.5f;processed.pivotY=h*.5f
        processed.rotation=config.turns*90f
        video.pivotX=w*.5f;video.pivotY=h*.5f;video.rotation=config.turns*90f
    }
    override fun surfaceCreated(holder:SurfaceHolder){available=true;open()}
    override fun surfaceDestroyed(holder:SurfaceHolder){available=false;stop()}
    override fun surfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int){}
    override fun onDetachedFromWindow(){stop();super.onDetachedFromWindow()}
    private fun stop(){generation++;playing?.close();playing=null;processed.alpha=0f;processed.visibility=android.view.View.INVISIBLE}
    private fun open(){
        val s=source?:return
        if(!enabled||!available||playing!=null||!video.holder.surface.isValid)return
        val token=++generation
        val session=VideoSurfaceSession(context.applicationContext,s,video.holder.surface,policy,{
            if(token==generation)com.nikonlink.app.camera.gallery.studio.finish.ExportPressure.monitorDrawn()
        },{auxiliary},{effect},{event->
            post{if(token==generation&&event.lookEpoch94==auxiliary.lookEpoch94&&acceptsLook95(event.lookEpoch94)){
                processed.alpha=if(event.visible)1f else 0f
                if(!event.visible&&!auxiliary.active)processed.visibility=android.view.View.INVISIBLE
            }}
        },{sample->
            post{if(token==generation&&sample.applies83(auxiliary)&&acceptsLook95(sample.lookEpoch94))
                auxReport(sample) else MonitorOwnership.stale.incrementAndGet()}
        }){metrics,problem->
            post{if(token==generation)report(metrics,problem) else MonitorOwnership.stale.incrementAndGet()}
        }
        playing=session;session.start()
    }
}
data class MonitorPlacement(val turns:Int=0,val fill:Boolean=false,val zoom:Float=1f,val cx:Float=.5f,val cy:Float=.5f)

