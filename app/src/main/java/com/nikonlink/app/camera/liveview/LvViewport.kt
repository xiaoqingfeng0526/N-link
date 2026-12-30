package com.nikonlink.app.camera.liveview

import kotlin.math.max
import kotlin.math.min

internal data class LvPoint(val x:Float,val y:Float)
internal data class LvRect(val l:Float,val t:Float,val r:Float,val b:Float) {
    val w get()=r-l
    val h get()=b-t
    fun contains(p:LvPoint)=p.x in l..r&&p.y in t..b
}
/** Camera JPEG source axes are independent of screen and recrop, so AF and overlays share one transform. */
internal class LvViewport(val vw:Float,val vh:Float,val fw:Float,val fh:Float,val turns:Int=0,
    val fill:Boolean=false,val zoom:Float=1f,center:LvPoint=LvPoint(.5f,.5f)) {
    init { require(vw>0&&vh>0&&fw>0&&fh>0&&turns in 0..3&&zoom in 1f..5f) }
    private val rw=if(turns%2==0)fw else fh
    private val rh=if(turns%2==0)fh else fw
    private val scale=if(fill)max(vw/rw,vh/rh) else min(vw/rw,vh/rh)
    val content=LvRect((vw-rw*scale)*.5f,(vh-rh*scale)*.5f,(vw+rw*scale)*.5f,(vh+rh*scale)*.5f)
    val visible=LvRect(max(0f,content.l),max(0f,content.t),min(vw,content.r),min(vh,content.b))
    val half=.5f/zoom
    val center=LvPoint(center.x.coerceIn(half,1-half),center.y.coerceIn(half,1-half))
    val crop=LvRect(this.center.x-half,this.center.y-half,this.center.x+half,this.center.y+half)
    private fun rot(p:LvPoint)=when(turns){1->LvPoint(1-p.y,p.x);2->LvPoint(1-p.x,1-p.y)
        3->LvPoint(p.y,1-p.x);else->p}
    private fun inv(p:LvPoint)=when(turns){1->LvPoint(p.y,1-p.x);2->LvPoint(1-p.x,1-p.y)
        3->LvPoint(1-p.y,p.x);else->p}
    fun fromScreen(p:LvPoint):LvPoint? {
        if(!visible.contains(p))return null
        val q=inv(LvPoint((p.x-content.l)/content.w,(p.y-content.t)/content.h))
        return LvPoint((crop.l+q.x*crop.w).coerceIn(0f,1f),(crop.t+q.y*crop.h).coerceIn(0f,1f))
    }
    fun toScreen(p:LvPoint):LvPoint {
        val q=rot(LvPoint((p.x-crop.l)/crop.w,(p.y-crop.t)/crop.h))
        return LvPoint(content.l+q.x*content.w,content.t+q.y*content.h)
    }
    fun pan(dx:Float,dy:Float):LvPoint {
        val zero=inv(LvPoint(0f,0f))
        val delta=inv(LvPoint(dx/content.w,dy/content.h))
        return LvPoint((center.x-(delta.x-zero.x)/zoom).coerceIn(half,1-half),
            (center.y-(delta.y-zero.y)/zoom).coerceIn(half,1-half))
    }
}
