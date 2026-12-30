package com.nikonlink.app.camera.gallery.studio.finish

// LightCraft (MIT), 265248c86fa3267709aea45633d0d135331e180c:
// pipeline/upright.rs (analysis and solving) and transform.rs (camera homography).
import android.graphics.Bitmap
import android.graphics.Matrix
import kotlin.math.*

data class PerspectiveGuide(val x1: Float,val y1: Float,val x2: Float,val y2: Float) {
    init { require(listOf(x1,y1,x2,y2).all { it.isFinite() && it in 0f..1f }) }
}
data class PhotoPerspective(
    val matrix: List<Double> = emptyList(),
    val guides: List<PerspectiveGuide> = emptyList(),
    val constrain: Boolean = true,
) {
    init { require((matrix.isEmpty() || matrix.size==9 && matrix.all(Double::isFinite)) && guides.size<=4) }
    val isIdentity get() = Warp.valid(matrix)?.isIdentity != false
    internal fun warp(w:Int,h:Int): Warp? {
        val m=Warp.valid(matrix) ?: return null
        if (m.isIdentity) return null
        return m.cover(w,h,constrain)
    }
}

internal data class WPoint(val x:Double,val y:Double)
internal data class WSegment(val a:WPoint,val b:WPoint) {
    // Endpoint order is intentionally irrelevant, including for the angular error.
    val dx get()=b.x-a.x
    val dy get()=b.y-a.y
    val length get()=hypot(dx,dy)
    val mid get()=WPoint((a.x+b.x)*.5,(a.y+b.y)*.5)
    val tilt get()=atan2(abs(dx),abs(dy))*180/PI
    fun line(): DoubleArray {
        val d=length.coerceAtLeast(1e-12)
        return doubleArrayOf(-dy/d,dx/d,(a.x*b.y-a.y*b.x)/d)
    }
}

internal data class Warp(val values:List<Double>) {
    val isIdentity get()=values.zip(identity.values).all { abs(it.first-it.second)<=1e-8 }
    operator fun times(right:Warp)=Warp(List(9){ i -> (0..2).sumOf { values[i/3*3+it]*right.values[it*3+i%3] } })
    fun denominator(x:Double,y:Double)=values[6]*x+values[7]*y+values[8]
    fun map(x:Double,y:Double):WPoint {
        val z=denominator(x,y)
        return WPoint((values[0]*x+values[1]*y+values[2])/z,(values[3]*x+values[4]*y+values[5])/z)
    }
    fun inverse():Warp? {
        val (a,b,c,d,e)=values; val f=values[5];val g=values[6];val h=values[7];val i=values[8]
        val co=listOf(e*i-f*h,c*h-b*i,b*f-c*e,f*g-d*i,a*i-c*g,c*d-a*f,d*h-e*g,b*g-a*h,a*e-b*d)
        val det=a*co[0]+b*co[3]+c*co[6]
        if(!det.isFinite()||abs(det)<1e-10)return null
        return Warp(co.map { it/det })
    }
    fun center():Warp {
        val o=map(0.0,0.0)
        val t=shift(-o.x,-o.y)*this
        val e=1e-4
        val px=t.map(e,0.0);val py=t.map(0.0,e)
        val d=abs(px.x*py.y-px.y*py.x)/(e*e)
        return scale(if (d>1e-12) 1/sqrt(d) else 1.0)*t
    }
    /** Inscribed rectangle, no black corners and no second image resampling. */
    fun cover(w:Int,h:Int,constrain:Boolean):Warp? {
        val long=max(w,h)*.5;val x=w*.5/long;val y=h*.5/long
        val corners=listOf(WPoint(-x,-y),WPoint(x,-y),WPoint(-x,y),WPoint(x,y))
        if(corners.any { denominator(it.x,it.y)<.06 })return null
        if(!constrain)return this
        val inv=inverse()?:return null
        fun fits(s:Double)=corners.all { p ->
            val a=p.x/s;val b=p.y/s
            val r=inv.map(a,b)
            inv.denominator(a,b)>.03 && abs(r.x)<=x && abs(r.y)<=y
        }
        if(fits(1.0))return this
        if(!fits(2.5))return null
        var low=1.0;var hi=2.5
        repeat(28) { val m=(low+hi)*.5;if(fits(m))hi=m else low=m }
        return scale(hi)*this
    }
    fun pixels(w:Int,h:Int):Matrix {
        val l=max(w,h)*.5
        return Matrix().apply { setValues((shift(w*.5,h*.5)*scale(l)*this@Warp*scale(1/l)*shift(-w*.5,-h*.5)).values.map(Double::toFloat).toFloatArray()) }
    }
    companion object {
        val identity=Warp(listOf(1.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0,1.0))
        fun valid(v:List<Double>):Warp? {
            if(v.size!=9||v.any { !it.isFinite() || abs(it)>128 }||abs(v[8])<1e-8)return null
            return Warp(v.map { it/v[8] }).takeIf { it.inverse()!=null }
        }
        fun shift(x:Double,y:Double)=Warp(listOf(1.0,0.0,x,0.0,1.0,y,0.0,0.0,1.0))
        fun scale(s:Double)=Warp(listOf(s,0.0,0.0,0.0,s,0.0,0.0,0.0,1.0))
    }
}
internal object LightCraftUpright {
    private const val F=1.5
    private val degree=PI/180
    data class Result(val perspective:PhotoPerspective?,val vertical:Int,val horizontal:Int)
    fun guideLines(guides:List<PerspectiveGuide>,w:Int,h:Int):List<WSegment> {
        val l=max(w,h)*.5
        fun p(x:Float,y:Float)=WPoint((x.toDouble()-.5)*w/l,(y.toDouble()-.5)*h/l)
        return guides.take(4).map { WSegment(p(it.x1,it.y1),p(it.x2,it.y2)) }.filter { it.length>1e-6 }
    }
    fun guided(guides:List<PerspectiveGuide>,w:Int,h:Int,constrain:Boolean):Result {
        val (v,hor)=guideLines(guides,w,h).partition { it.tilt<=45 }
        val vv=if(v.size>=2) refine(v) else null
        val hh=if(hor.size>=2) refine(hor) else null
        val warp=when {
            vv!=null && hh!=null -> {
                val f=focal(vv,hh); homography(full(vv,hh,f),f).center()
            }
            vv!=null -> homography(vertical(vv),F).center()
            hh!=null -> {
                val turn=rotate(-90.0)
                val turned=hor.map { WSegment(WPoint(it.a.y,-it.a.x),WPoint(it.b.y,-it.b.x)) }
                (rotate(90.0)*homography(vertical(refine(turned)),F)*turn).center()
            }
            else -> if(v.size+hor.size>=2) rotate(level(v,hor)?:0.0) else Warp.identity
        }
        return Result(safe(warp,w,h,constrain,guides),v.size,hor.size)
    }

    fun analyze(image:Bitmap,constrain:Boolean=true):Result {
        val w=image.width;val h=image.height
        val k=min(1.0,1024.0/max(w,h))
        val b=if(k==1.0)image else Bitmap.createScaledBitmap(image,max(1,(w*k).roundToInt()),max(1,(h*k).roundToInt()),true)
        val px=IntArray(b.width*b.height)
        val ww=b.width;val hh=b.height
        try { b.getPixels(px,0,ww,0,0,ww,hh) } finally { if(b!==image)b.recycle() }
        fun lin(c:Int):Double { val q=c/255.0;return if(q<=.04045)q/12.92 else ((q+.055)/1.055).pow(2.4) }
        val codes=DoubleArray(256,::lin)
        val y=FloatArray(px.size) { i -> val p=px[i]; (.2126*codes[(p ushr 16) and 255]+.7152*codes[(p ushr 8) and 255]+.0722*codes[p and 255]).toFloat() }
        val sorted=y.copyOf().also(FloatArray::sort)
        val white=sorted[sorted.size*99/100].coerceAtLeast(1e-4f)
        for(i in y.indices)y[i]=(y[i]/white).coerceIn(0f,1.5f).pow(1f/2.4f)
        return solve(detect(y,ww,hh),w,h,constrain)
    }

    internal fun solve(s:List<WSegment>,w:Int,h:Int,constrain:Boolean=true):Result {
        val v=s.filter{it.tilt<30};val hor=s.filter{it.tilt>60}
        val vv=vanish(v)?.takeIf { vHint -> reliable(v,vHint,true) }
        val hh=vanish(hor)?.takeIf { hHint -> reliable(hor,hHint,false) }
        val roll=vv?.let { atan2(if(it[1]<0)-it[0] else it[0],abs(it[1]))/degree }
        val valid=roll!=null && (abs(roll)<=3 || level(emptyList(),hor)?.let{abs(it-roll)<=3}==true)
        val f=if(valid&&vv!=null&&hh!=null)focal(vv,hh) else F
        val both=if(valid&&vv!=null&&hh!=null)full(vv,hh,f).takeIf{angle(it)<20*degree} else null
        val vert=if(valid&&vv!=null)vertical(vv).takeIf{angle(it)<25*degree} else null
        val warp=when {
            both!=null -> homography(both,f).center()
            vert!=null -> homography(vert,F).center()
            else -> rotate(level(v,hor)?.takeIf{abs(it)<=5}?:0.0)
        }
        return Result(safe(warp,w,h,constrain,emptyList()),v.size,hor.size)
    }

    private fun safe(m:Warp,w:Int,h:Int,c:Boolean,g:List<PerspectiveGuide>):PhotoPerspective? {
        val valid=Warp.valid(m.values)?:return null
        if(valid.isIdentity||valid.cover(w,h,c)==null)return null
        return PhotoPerspective(valid.values,g,c)
    }
    private fun rotate(deg:Double):Warp {
        val s=sin(deg*degree);val c=cos(deg*degree)
        return Warp(listOf(c,-s,0.0,s,c,0.0,0.0,0.0,1.0))
    }
    private fun dot(a:DoubleArray,b:DoubleArray)=(0..2).sumOf{a[it]*b[it]}
    private fun norm(a:DoubleArray)=a.map {it/sqrt(dot(a,a)).coerceAtLeast(1e-300)}.toDoubleArray()
    private fun cross(a:DoubleArray,b:DoubleArray)=doubleArrayOf(a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0])
    private fun dir(v:DoubleArray,f:Double,axis:Int):DoubleArray {
        val a=norm(doubleArrayOf(v[0]/f,v[1]/f,v[2]))
        return if(a[axis]<0)DoubleArray(3){-a[it]} else a
    }
    private fun angle(r:DoubleArray)=acos(((r[0]+r[4]+r[8]-1)*.5).coerceIn(-1.0,1.0))
    private fun homography(r:DoubleArray,f:Double)=Warp(List(9){i->r[i]*(if(i/3<2)f else 1.0)/(if(i%3<2)f else 1.0)})
    private fun vertical(v:DoubleArray):DoubleArray {
        val a=dir(v,F,1);val b=doubleArrayOf(0.0,1.0,0.0)
        val x=cross(a,b);val s=sqrt(dot(x,x));if(s<1e-12)return Warp.identity.values.toDoubleArray()
        val c=dot(a,b);val (u,vv,w)=DoubleArray(3){x[it]/s}
        val k=doubleArrayOf(0.0,-w,vv,w,0.0,-u,-vv,u,0.0)
        return DoubleArray(9){i-> (if(i/3==i%3)1.0 else 0.0)+s*k[i]+(1-c)*(0..2).sumOf{j->k[i/3*3+j]*k[j*3+i%3]} }
    }
    private fun full(v:DoubleArray,h:DoubleArray,f:Double):DoubleArray {
        val dv=dir(v,f,1);val dh=dir(h,f,0);val p=dot(dv,dh)
        val r1=norm(DoubleArray(3){dh[it]-p*dv[it]})
        return r1+dv+cross(r1,dv)
    }
    private fun focal(v:DoubleArray,h:DoubleArray):Double {
        if(abs(v[2])<1e-9||abs(h[2])<1e-9)return F
        val s=-(v[0]*h[0]+v[1]*h[1])/(v[2]*h[2])
        return sqrt(s).takeIf{it in .5..6.0}?:F
    }
    private fun level(v:List<WSegment>,h:List<WSegment>):Double? {
        val lh=h.sumOf(WSegment::length);val lv=v.sumOf(WSegment::length)
        val vertical=!(lh>=lv*.5 && lh>0)
        val data=(if(vertical)v else h).map { s ->
            var d=(if(vertical) atan2(s.dx,s.dy) else atan2(s.dy,s.dx))/degree
            if(d>90)d-=180 else if(d< -90)d+=180
            (if(vertical)-d else d) to s.length
        }.sortedBy { it.first }
        val tot=data.sumOf {it.second};var seen=0.0
        val med=data.firstOrNull { seen+=it.second;seen>=tot*.5 }?.first?:return null
        return if(data.filter{abs(it.first-med)<=2}.sumOf{it.second}>=tot*.5) -med else null
    }
    private fun error(s:WSegment,v:DoubleArray):Double {
        val m=s.mid;val dx=v[0]-m.x*v[2];val dy=v[1]-m.y*v[2];val d=hypot(dx,dy)
        return if(d<1e-12)0.0 else acos(abs((dx*s.dx+dy*s.dy)/(d*s.length.coerceAtLeast(1e-12))).coerceAtMost(1.0))
    }
    private fun reliable(s:List<WSegment>,v:DoubleArray,vertical:Boolean):Boolean {
        if(abs(v[2])>1e-9 && hypot(v[0]/v[2],v[1]/v[2])<2)return false
        val inliers=s.filter{error(it,v)<3*degree}
        if(inliers.size<3)return false
        val a=inliers.map{if(vertical)it.mid.x else it.mid.y}
        val sum=inliers.sumOf(WSegment::length)
        return sum>=.5 && a.max()-a.min()>=.4 && sum>=.6*s.sumOf(WSegment::length)
    }
    private fun vanish(s:List<WSegment>):DoubleArray? {
        val long=s.sortedByDescending(WSegment::length).take(60).map(WSegment::line)
        var best:DoubleArray?=null;var score=-1.0
        for(i in long.indices)for(j in i+1 until long.size){
            val p=cross(long[i],long[j]);if(dot(p,p)<1e-24)continue
            val v=norm(p);val sc=s.filter{error(it,v)<1.5*degree}.sumOf(WSegment::length)
            if(sc>score){score=sc;best=v}
        }
        val b=best?:return null
        val inliers=s.filter{error(it,b)<3*degree}
        if(inliers.size<2)return null
        return refine(inliers).takeIf{v->s.count{error(it,v)<3*degree}>=2}
    }
    private fun refine(s:List<WSegment>):DoubleArray {
        val m=DoubleArray(9)
        for(seg in s){val l=seg.line();for(i in m.indices)m[i]+=seg.length*l[i/3]*l[i%3]}
        val v=Warp.identity.values.toDoubleArray()
        for(it in 0 until 50) {
            var p=0;var q=1;var big=0.0
            for(i in 0..2)for(j in i+1..2)if(abs(m[i*3+j])>big){p=i;q=j;big=abs(m[i*3+j])}
            if(big<1e-15)break
            val theta=(m[q*3+q]-m[p*3+p])/(2*m[p*3+q])
            val t=if(theta==0.0)1.0 else sign(theta)/(abs(theta)+sqrt(theta*theta+1))
            val c=1/sqrt(1+t*t);val z=t*c
            for(k in 0..2){ val a=m[k*3+p];val b=m[k*3+q];m[k*3+p]=c*a-z*b;m[k*3+q]=z*a+c*b }
            for(k in 0..2){ val a=m[p*3+k];val b=m[q*3+k];m[p*3+k]=c*a-z*b;m[q*3+k]=z*a+c*b
                val x=v[k*3+p];val y=v[k*3+q];v[k*3+p]=c*x-z*y;v[k*3+q]=z*x+c*y
            }
        }
        val i=(0..2).minBy{m[it*3+it]}
        return norm(DoubleArray(3){v[it*3+i]})
    }

    // Gradient-driven region growing, then a weighted PCA line. No scene-specific parameters.
    internal fun detect(lum:FloatArray,w:Int,h:Int):List<WSegment> {
        if(w<16||h<16)return emptyList()
        val n=w*h;val tmp=FloatArray(n);val a=FloatArray(n)
        val g=DoubleArray(7){exp(-((it-3)*(it-3))/(2*.8*.8))};val sum=g.sum()
        for(y in 0 until h)for(x in 0 until w){var v=0.0;for(k in -3..3)v+=lum[y*w+(x+k).coerceIn(0,w-1)]*g[k+3];tmp[y*w+x]=(v/sum).toFloat()}
        for(y in 0 until h)for(x in 0 until w){var v=0.0;for(k in -3..3)v+=tmp[(y+k).coerceIn(0,h-1)*w+x]*g[k+3];a[y*w+x]=(v/sum).toFloat()}
        val mag=FloatArray(n);val ang=FloatArray(n);val positive=FloatArray(n);var np=0
        for(y in 1 until h-1)for(x in 1 until w-1){
            val i=y*w+x
            val gx=a[i-w+1]+2*a[i+1]+a[i+w+1]-a[i-w-1]-2*a[i-1]-a[i+w-1]
            val gy=a[i+w-1]+2*a[i+w]+a[i+w+1]-a[i-w-1]-2*a[i-w]-a[i-w+1]
            val m=hypot(gx,gy)/8
            mag[i]=m;ang[i]=((atan2(gy.toDouble(),gx.toDouble())+PI/2+PI)%PI).toFloat()
            if(m>1e-4f)positive[np++]=m
        }
        if(np<32)return emptyList()
        java.util.Arrays.sort(positive,0,np)
        val thr=max(.008f,positive[np*9/10]*.35f)
        val order=LongArray(np);var count=0
        for(i in mag.indices)if(mag[i]>thr)order[count++]=((0x7f800000L-mag[i].toRawBits()) shl 32) or i.toLong()
        java.util.Arrays.sort(order,0,count)
        val found=ArrayList<WSegment>();val used=BooleanArray(n);val region=IntArray(count);val stack=IntArray(count)
        val half=max(w,h)*.5
        for(si in 0 until count){
            val seed=order[si].toInt();if(used[seed])continue
            used[seed]=true;region[0]=seed;stack[0]=seed;var nr=1;var ns=1
            var c=cos(2.0*ang[seed]);var s=sin(2.0*ang[seed])
            while(ns>0){
                val i=stack[--ns];val y=i/w;val x=i%w;val ma=atan2(s,c)*.5
                for(dy in -1..1)for(dx in -1..1){
                    val yy=y+dy;val xx=x+dx;if((dx==0&&dy==0)||yy !in 1 until h-1||xx !in 1 until w-1)continue
                    val j=yy*w+xx;if(used[j]||mag[j]<=thr)continue
                    val d=abs(ang[j]-ma)%PI
                    if(min(d,PI-d)>22.5*degree)continue
                    used[j]=true;region[nr++]=j;stack[ns++]=j;c+=cos(2.0*ang[j]);s+=sin(2.0*ang[j])
                }
            }
            if(nr<12)continue
            var sw=0.0;var mx=0.0;var my=0.0
            for(j in 0 until nr){val i=region[j];val m=mag[i].toDouble();sw+=m;mx+=m*(i%w);my+=m*(i/w)}
            mx/=sw;my/=sw
            var xx=0.0;var yy=0.0;var xy=0.0
            for(j in 0 until nr){val i=region[j];val m=mag[i];val x=i%w-mx;val y=i/w-my;xx+=m*x*x;yy+=m*y*y;xy+=m*x*y}
            val theta=.5*atan2(2*xy,xx-yy);val ux=cos(theta);val uy=sin(theta)
            var lo=Double.POSITIVE_INFINITY;var hi=-lo;var wl=lo;var wh=hi
            for(j in 0 until nr){val i=region[j];val x=i%w-mx;val y=i/w-my;val t=x*ux+y*uy;val u=-x*uy+y*ux;lo=min(lo,t);hi=max(hi,t);wl=min(wl,u);wh=max(wh,u)}
            if(hi-lo<.08*half || (hi-lo)/max(1.0,wh-wl)<5)continue
            fun pt(t:Double)=WPoint((mx+.5+ux*t-w*.5)/half,(my+.5+uy*t-h*.5)/half)
            found.add(WSegment(pt(lo),pt(hi)))
        }
        return found
    }
}
