package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.*

/**
 * An output-to-input field in upright normalized coordinates. No source copy or model in the mesh.
 * One face per field, combined on a common grid for multi-person edits. Keep this immutable snapshot with the exact picture that was analyzed.
 */
internal object Reshape24 {
    data class Point(val x:Float,val y:Float) {
        init { require(x.isFinite() && y.isFinite()) }
    }
    data class Face(
        val left:Float,val top:Float,val right:Float,val bottom:Float,
        val eyeL:Point,val eyeR:Point,val nose:Point,val lipL:Point,val lipR:Point,
        val confidence:Float
    ) {
        init {
            require(left>=-.5f && top>=-.5f && right<=1.5f && bottom<=1.5f &&
                left<right && top<bottom && confidence in 0f..1f)
        }
        fun overlap(o:Face):Float {
            val a=max(0f,min(right,o.right)-max(left,o.left))*max(0f,min(bottom,o.bottom)-max(top,o.top))
            return a/((right-left)*(bottom-top)+(o.right-o.left)*(o.bottom-o.top)-a).coerceAtLeast(1e-10f)
        }
    }
    data class Edit(val face:Int=0,val slim:Int=0,val eyes:Int=0,val chin:Int=0,val waist:Int=0,
        val nose:Int=0,val mouth:Int=0,val taper:Int=0) {
        init { require(face in 0..15 && slim in -100..100 && eyes in -100..100 &&
            chin in -100..100 && waist in -100..100 && nose in -100..100 && mouth in -100..100 && taper in -100..100) }
        val activeFace get()=slim!=0 || eyes!=0 || chin!=0 || nose!=0 || mouth!=0
        val activeBody get()=waist!=0 || taper!=0
    }

    /** The user selects the height. PERSON supplies a contour, not an anatomical waist location. */
    class Body private constructor(val left:Float,val right:Float,val cy:Float,
        private val weights:FloatArray,private val w:Int,private val h:Int,
        private val support:BooleanArray) {
        // PERSON is a class mask, not an instance map. Outside the seven anchor
        // rows a second arm/person can enter the taper. Freeze both grid rows
        // adjoining any split contour (including the mask interpolation halo).
        internal fun protectedRows(ny:Int):BooleanArray {
            val axis=((left+right)*.5f*w).toInt().coerceIn(0,w-1)
            val extent=ceil((right-left)*w*.78f).toInt()
            val protected=BooleanArray(ny+1)
            for(y in 0 until h){
                var ambiguous=!support[y*w+axis]
                for(dir in intArrayOf(-1,1)){
                    var gap=0
                    for(n in 1..extent){
                        val x=axis+dir*n
                        if(x !in 0 until w)break
                        if(!support[y*w+x])gap++ else {
                            if(gap>=2){ambiguous=true;break}
                            gap=0
                        }
                    }
                }
                if(ambiguous){
                    val start=floor((y-.5)*ny/h).toInt().coerceAtLeast(0)
                    val end=ceil((y+1.5)*ny/h).toInt().coerceAtMost(ny)
                    for(j in start..end)protected[j]=true
                }
            }
            return protected
        }

        // A vertex influences four adjacent cells. Include the mask sampler's own
        // bilinear footprint too. Do not attenuate a vertex touching any subject pixel.
        internal fun touches(i:Int,j:Int,nx:Int,ny:Int):Boolean {
            val x0=max(0,floor((i-1)*w.toDouble()/nx-.501).toInt())
            val x1=min(w-1,ceil((i+1)*w.toDouble()/nx-.499).toInt())
            val y0=max(0,floor((j-1)*h.toDouble()/ny-.501).toInt())
            val y1=min(h-1,ceil((j+1)*h.toDouble()/ny-.499).toInt())
            for(y in y0..y1)for(x in x0..x1)if(support[y*w+x])return true
            return false
        }
        // Fade rapidly beyond the actual silhouette, even on rows above and below the chosen level.
        internal fun protection(u:Float,v:Float):Float {
            val x=(u*w-.5f).coerceIn(0f,w-1f)
            val y=(v*h-.5f).coerceIn(0f,h-1f)
            val i=x.toInt();val j=y.toInt();val k=min(w-1,i+1);val l=min(h-1,j+1)
            val s=x-i;val t=y-j
            val a=weights[j*w+i]*(1f-s)+weights[j*w+k]*s
            val b=weights[l*w+i]*(1f-s)+weights[l*w+k]*s
            return a*(1f-t)+b*t
        }
        companion object {
            fun fromPerson(mask:ByteArray,w:Int,h:Int,x:Float,y:Float):Body? {
                require(w in 32..1024 && h in 32..1024 && mask.size==w*h)
                if(x !in .02f.. .98f || y !in .05f.. .95f)return null
                val cx=(x*w).toInt()
                val cy=(y*h).toInt()
                fun at(i:Int,j:Int)=mask[j*w+i].toInt() and 255
                val edges=ArrayList<Pair<Int,Int>>()
                for(k in -3..3) {
                    val j=cy+k*max(1,h/160)
                    if(j !in 0 until h || at(cx,j)<185)continue
                    var a=cx;var b=cx
                    while(a>0 && at(a-1,j)>=128)a--
                    while(b<w-1 && at(b+1,j)>=128)b++
                    val span=b-a+1
                    if(span<max(14,w/22) || span>w*.80f || abs(cx-(a+b)*.5f)>span*.30f)continue
                    // Require visible background at both sides. Never merge two nearby limbs.
                    val pad=max(3,(span*.22f).roundToInt())
                    if(a<=pad || b+pad>=w-1)continue
                    if((2..pad).any{at(a-it,j)>=128 || at(b+it,j)>=128})continue
                    edges.add(a to b+1)
                }
                if(edges.size<5)return null
                val a=edges.map{it.first}.sorted()[edges.size/2]
                val b=edges.map{it.second}.sorted()[edges.size/2]
                if(edges.count{abs(it.first-a)+abs(it.second-b)<(b-a)*.15f}<5)return null
                val radius=max(3f,(b-a)*.061f)
                val dy=w.toFloat()/h
                val diag=hypot(1f,dy)
                val distance=FloatArray(w*h){if((mask[it].toInt() and 255)>=128)0f else radius}
                for(direction in intArrayOf(1,-1)){
                    val rows=if(direction==1)0 until h else h-1 downTo 0
                    val cols=if(direction==1)0 until w else w-1 downTo 0
                    for(j in rows)for(i in cols) {
                        val pos=j*w+i
                        if(distance[pos]==0f)continue
                        val prior=j-direction
                        if(i-direction in 0 until w)
                            distance[pos]=min(distance[pos],distance[pos-direction]+1f)
                        if(prior in 0 until h){
                            val above=prior*w+i
                            distance[pos]=min(distance[pos],distance[above]+dy)
                            if(i>0)distance[pos]=min(distance[pos],distance[above-1]+diag)
                            if(i<w-1)distance[pos]=min(distance[pos],distance[above+1]+diag)
                        }
                    }
                }
                for(i in distance.indices){
                    val t=(distance[i]/radius).coerceIn(0f,1f)
                    distance[i]=1f-t*t*(3f-2f*t)
                }
                return Body(a.toFloat()/w,b.toFloat()/w,y,distance,w,h,
                    BooleanArray(mask.size){(mask[it].toInt() and 255)>=26})
            }
        }
    }

    /** Pure YuNet decoder for the existing 640-square BGR / bottom-right padded input. */
    class Decoder(val tw:Int,val th:Int) {
        init { require(max(tw,th)==640 && min(tw,th)>0) }
        private val hits=ArrayList<Face>()
        fun append(stride:Int,cls:FloatArray,obj:FloatArray,bb:FloatArray,kp:FloatArray) {
            require(stride==8 || stride==16 || stride==32)
            val cols=640/stride
            require(cls.size==cols*cols && obj.size==cls.size && bb.size==4*cls.size && kp.size==10*cls.size)
            for(i in cls.indices) {
                val conf=sqrt(cls[i].coerceIn(0f,1f)*obj[i].coerceIn(0f,1f))
                if(conf !in .85f..1f)continue
                val gx=i%cols;val gy=i/cols
                val cx=(gx+bb[4*i])*stride;val cy=(gy+bb[4*i+1])*stride
                val w=exp(bb[4*i+2])*stride;val h=exp(bb[4*i+3])*stride
                if(cx !in 0f..tw.toFloat() || cy !in 0f..th.toFloat() ||
                    w !in 14f..tw.toFloat() || h !in 14f..th.toFloat())continue
                fun p(k:Int)=Point((gx+kp[i*10+k*2])*stride/tw,(gy+kp[i*10+k*2+1])*stride/th)
                hits.add(Face((cx-w/2)/tw,(cy-h/2)/th,(cx+w/2)/tw,(cy+h/2)/th,p(0),p(1),p(2),p(3),p(4),conf))
            }
        }
        fun result():List<Face> {
            val out=ArrayList<Face>()
            for(f in hits.sortedByDescending{it.confidence}) {
                if(out.none{it.overlap(f)>.3f})out.add(f)
                require(out.size<=16){"画面人物过多，暂不进行塑形"}
            }
            return out.sortedBy{it.eyeL.x+it.eyeR.x}
        }
    }

    private fun falloff(r2:Float):Float {
        if(r2>=1f)return 0f
        val t=1f-r2
        return t*t*(1f+2f*r2)
    }
    private fun square(x:Float)=x*x

    /** Reject unreliable pose, occluded/degenerate landmarks and unsupported edits explicitly. */
    fun build(width:Int,height:Int,faces:List<Face>,edit:Edit,body:Body?=null,
        checkpoint:()->Unit={}):Mesh = buildGrid(width,height,faces,edit,body,0,checkpoint)

    private fun buildGrid(width:Int,height:Int,faces:List<Face>,edit:Edit,body:Body?,grid:Int,
        checkpoint:()->Unit):Mesh {
        require(width in 32..65535 && height in 32..65535 && faces.size<=16)
        val w=width.toFloat();val h=height.toFloat()
        val f=if(edit.activeFace)requireNotNull(faces.getOrNull(edit.face)){"请先选择检测到的人脸"}else null
        if(f==null && !edit.activeBody)return Mesh(width,height,1,1,FloatArray(8),1f,0f)
        val bx=if(!edit.activeBody)null else requireNotNull(body){"请在人物躯干中心点选需要调整的位置"}
        var ox=0f;var oy=0f;var ux=1f;var uy=0f;var gap=1f;var lipX=0f;var lipY=1f;var gain=1f;var noseX=0f;var noseY=0f;var lipWidth=1f
        if(f!=null){
            val dx=(f.eyeR.x-f.eyeL.x)*w;val dy=(f.eyeR.y-f.eyeL.y)*h
            gap=hypot(dx,dy)
            require(gap>=max(10f,max(w,h)/55f) && dx>.78f*gap && f.confidence>=.85f &&
                gap/((f.right-f.left)*w) in .24f.. .72f){"人脸过小或偏转过大，请换一张正脸照片"}
            ux=dx/gap;uy=dy/gap
            ox=(f.eyeL.x+f.eyeR.x)*.5f*w;oy=(f.eyeL.y+f.eyeR.y)*.5f*h
            fun u(p:Point)=((p.x*w-ox)*ux+(p.y*h-oy)*uy)/gap
            fun v(p:Point)=((p.y*h-oy)*ux-(p.x*w-ox)*uy)/gap
            lipX=(u(f.lipL)+u(f.lipR))*.5f
            lipY=(v(f.lipL)+v(f.lipR))*.5f
            noseX=u(f.nose);noseY=v(f.nose);lipWidth=u(f.lipR)-u(f.lipL)
            val yaw=abs(noseX)
            require(yaw<.41f && abs(lipX)<.47f && lipY in .48f..1.48f &&
                v(f.nose) in .11f..(lipY-.04f) && u(f.lipR)-u(f.lipL) in .27f..1.1f &&
                listOf(f.eyeL,f.eyeR,f.nose,f.lipL,f.lipR).all{it.x in 0f..1f && it.y in 0f..1f}){
                "五点定位不稳定，已保留原图"
            }
            gain=1f-.55f*(yaw/.41f).pow(2)
        }
        val size=if(grid>0)grid else if(f==null)256 else (max(w,h)*11f/gap).roundToInt().coerceIn(160,600)
        val nx=max(8,(size*w/max(w,h)).roundToInt())
        val ny=max(8,(size*h/max(w,h)).roundToInt())
        val sx=w/nx;val sy=h/ny
        // The first cell isolates the face box from mesh interpolation. Keep
        // another cell (at least one reference pixel) fixed so the RGB/alpha
        // bilinear sampler outside the box cannot pull its edge into the edit.
        val guardX=sx*1.01f+max(sx,1f)
        val guardY=sy*1.01f+max(sy,1f)
        val data=FloatArray((nx+1)*(ny+1)*2)
        val torso=if(bx!=null && f!=null)FloatArray(data.size/2)else null
        val pitch=2*(nx+1)
        val span=if(bx!=null)(bx.right-bx.left)*w else 0f
        val midX=if(bx!=null)(bx.left+bx.right)*.5f*w else 0f
        val midY=if(bx!=null)bx.cy*h else 0f
        val ry=min(h*.18f,span*.6f)
        if(bx!=null)require(faces.none{midY>it.top*h-ry && midY<it.bottom*h+ry &&
            midX>it.left*w-span*.7f && midX<it.right*w+span*.7f}){"请将美体选区移离人脸"}
        val locked=bx?.protectedRows(ny)
        var activeFace=false;var activeBody=false
        var peak=0f
        for(j in 1 until ny){
            checkpoint()
            val y=j*sy
            for(i in 1 until nx){
                val x=i*sx
                var du=0f;var dv=0f
                if(f!=null && abs(x-ox)<gap*3f && abs(y-oy)<gap*3f) {
                    val u=((x-ox)*ux+(y-oy)*uy)/gap
                    val v=((y-oy)*ux-(x-ox)*uy)/gap
                    val eye=u-.50f*sign(u)
                    val eyeWeight=falloff((eye*eye+v*v)/(.42f*.42f))
                    val protectLip=1f-falloff(square((u-lipX)/.64f)+square((v-lipY)/.33f))
                    val jaw=falloff(square((abs(u)-.91f)/.62f)+square((v-.66f)/.80f))
                    val chin=falloff(square((u-lipX)/.95f)+square((v-lipY-.54f)/.58f))
                    // Compact, face-axis aligned supports. Neither change reaches the other feature's centre.
                    val nosePull=if(edit.nose==0)0f else edit.nose*.0021f*(u-noseX)*
                        falloff(square((u-noseX)/.39f)+square((v-noseY)/min(.34f,lipY-noseY)))
                    val mouthPull=if(edit.mouth==0)0f else edit.mouth*.0017f*(u-lipX)*
                        falloff(square((u-lipX)/(lipWidth*.87f))+square((v-lipY)/min(.30f,lipY-noseY)))
                    val a=(nosePull+mouthPull+edit.slim*.00128f*sign(u)*jaw*protectLip-
                        edit.eyes*.0035f*eye*eyeWeight)*gain*gap
                    val b=(edit.chin*.00130f*chin*protectLip-
                        edit.eyes*.0035f*v*eyeWeight)*gain*gap
                    du=ux*a-uy*b
                    dv=uy*a+ux*b
                }
                var bodyDx=0f
                if(bx!=null && abs(y-midY)<ry && locked?.get(j)!=true) {
                    val x0=(x-midX)/span
                    val q=square((abs(x0)-.43f)/.29f)+square((y-midY)/ry)
                    // Opposite gradients above/below the anchor change taper without moving the centre.
                    val strength=edit.waist+edit.taper*1.5f*(midY-y)/ry
                    bodyDx=sign(x0)*strength*.00048f*span*falloff(q)*bx.protection(x/w,y/h)
                }
                if(du==0f && dv==0f && bodyDx==0f)continue
                var protect=min(1f,min(min(x,w-x)/(sx*3),min(y,h-y)/(sy*3)))
                for(k in faces.indices) {
                    if(f!=null && k==edit.face)continue
                    val z=faces[k]
                    val dx=max(0f,max(z.left*w-x,x-z.right*w)-guardX)
                    val dy=max(0f,max(z.top*h-y,y-z.bottom*h)-guardY)
                    protect=min(protect,hypot(dx,dy)/max(3f*sx,(z.right-z.left)*w*.19f))
                }
                if(protect<=0f)continue
                if(du!=0f || dv!=0f)activeFace=true
                if(bodyDx!=0f)activeBody=true
                val idx=j*pitch+i*2
                if(torso==null)data[idx]=(du+bodyDx)*protect else {
                    data[idx]=du*protect
                    torso[idx/2]=bodyDx*protect
                }
                data[idx+1]=dv*protect
                peak=max(peak,hypot(data[idx],data[idx+1]))
            }
        }
        require((f==null || activeFace) && (bx==null || activeBody)){"保护区遮挡了当前调整，请重新选区"}
        // Each derivative of a bilinear cell lies between its edge derivatives.
        // Bound Frobenius norm on every cell; a displacement Lipschitz constant <1 prevents folds.
        var norm=0f
        fun grad(p:Int,q:Int,s:Float)=(square(data[p]-data[q])+square(data[p+1]-data[q+1]))/(s*s)
        for(j in 0 until ny){
            checkpoint()
            for(i in 0 until nx) {
                val p=j*pitch+i*2
                val a=max(grad(p,p+2,sx),grad(p+pitch,p+pitch+2,sx))
                val b=max(grad(p,p+pitch,sy),grad(p+2,p+pitch+2,sy))
                norm=max(norm,a+b)
            }
        }
        val scale=if(norm>.36f).60f/sqrt(norm) else 1f
        // Reduce only the outer tail after the original global safety gain. Each
        // changed vertex is horizontal. Its four cells must still obey the same
        // derivative bound, including the two opposite edges in each cell.
        fun trimTail26(band:Body){
            val row=nx+1
            val candidates=ArrayList<Int>()
            for(j in 1 until ny){
                checkpoint()
                for(i in 1 until nx){
                    val v=j*row+i
                    if(data[2*v]!=0f&&data[2*v+1]==0f&&(torso==null||torso[v]!=0f)&&
                        !band.touches(i,j,nx,ny))candidates.add(v)
                }
            }
            fun fits(v:Int,x:Float):Boolean{
                for(dy in -row..row step 2*row)for(dx in -1..1 step 2){
                    val a=2*(v+dx);val b=2*(v+dy);val c=2*(v+dx+dy)
                    if(data[a+1]!=0f||data[b+1]!=0f||data[c+1]!=0f)return false
                    val gx=max(abs(x-data[a]),abs(data[b]-data[c]))*w/sx
                    val gy=max(abs(x-data[b]),abs(data[a]-data[c]))*w/sy
                    if(gx*gx+gy*gy>.35f)return false
                }
                return true
            }
            // A second, reverse sweep also gives both sides a tight transition.
            for(pass in 0..1){
                for(k in candidates.indices){
                    if(k%128==0)checkpoint()
                    val v=candidates[if(pass==0)k else candidates.lastIndex-k]
                    var near=data[2*v]
                    if(fits(v,0f))near=0f else{
                        var far=0f
                        repeat(8){
                            val mid=(near+far)*.5f
                            if(fits(v,mid))near=mid else far=mid
                        }
                    }
                    data[2*v]=near
                }
            }
        }
        if(torso==null){
            for(i in data.indices)data[i]=data[i]*scale/(if(i%2==0)w else h)
            if(bx!=null)trimTail26(bx)
            return Mesh(width,height,nx,ny,data,scale,peak*scale)
        }
        // Keep the face mesh unchanged. Only the additional horizontal field consumes the
        // remaining derivative budget in each cell. When no budget is left, reject that placement.
        var bodyScale=1f
        fun torsoGrad(p:Int,q:Int,s:Float)=abs(torso[p/2]-torso[q/2])/s
        for(j in 0 until ny){
            checkpoint()
            for(i in 0 until nx) {
                val p=j*pitch+i*2
                val x=max(torsoGrad(p,p+2,sx),torsoGrad(p+pitch,p+pitch+2,sx))
                val y=max(torsoGrad(p,p+pitch,sy),torsoGrad(p+2,p+pitch+2,sy))
                if(x==0f && y==0f)continue
                val a=max(grad(p,p+2,sx),grad(p+pitch,p+pitch+2,sx))
                val b=max(grad(p,p+pitch,sy),grad(p+2,p+pitch+2,sy))
                bodyScale=min(bodyScale,(.60f-sqrt(a+b)*scale)/sqrt(x*x+y*y))
            }
        }
        require(bodyScale>=.08f){"美体与面部形变间距过小，请移动美体选区"}
        peak=0f
        for(i in torso.indices){
            val x=data[2*i]*scale+torso[i]*bodyScale
            // A pre-existing face vertex must never be mistaken for a body-only tail.
            if(data[2*i]!=0f||data[2*i+1]!=0f)torso[i]=0f
            val y=data[2*i+1]*scale
            peak=max(peak,hypot(x,y))
            data[2*i]=x/w
            data[2*i+1]=y/h
        }
        trimTail26(requireNotNull(bx))
        return Mesh(width,height,nx,ny,data,min(scale,bodyScale),peak)
    }

    /** Accumulate normalized offsets on a shared grid, then sample source pixels only once.
     * Unselected faces retain the one-cell protection margin of buildGrid. */
    fun combine(w:Int,h:Int,faces:List<Face>,edits:List<Edit>,body:Body?,checkpoint:()->Unit={}):Mesh {
        require(edits.size<=16 && edits.map{it.face}.distinct().size==edits.size && edits.count{it.activeBody}<=1)
        if(edits.size<=1)return build(w,h,faces,edits.firstOrNull()?:Edit(),body,checkpoint)
        val grid=edits.maxOf { e ->
            val f=if(e.activeFace)requireNotNull(faces.getOrNull(e.face))else null
            if(f==null)256 else {
                val gap=hypot((f.eyeR.x-f.eyeL.x)*w,(f.eyeR.y-f.eyeL.y)*h)
                (max(w,h)*11f/max(1f,gap)).roundToInt().coerceIn(160,600)
            }
        }
        var sum:Mesh?=null
        for(e in edits.sortedBy{it.face}){
            checkpoint()
            if(!e.activeFace && !e.activeBody)continue
            val next=buildGrid(w,h,faces,e,body,grid,checkpoint)
            sum=sum?.plusChecked(next,checkpoint)?:next
        }
        return requireNotNull(sum)
    }

    internal class Mesh internal constructor(
        val refWidth:Int,val refHeight:Int,val nx:Int,val ny:Int,
        private val field:FloatArray,val scale:Float,val peakPx:Float
    ) {
        private val pitch=(nx+1)*2
        internal fun plusChecked(other:Mesh,checkpoint:()->Unit):Mesh {
            require(nx==other.nx && ny==other.ny && refWidth==other.refWidth && refHeight==other.refHeight)
            val values=FloatArray(field.size){field[it]+other.field[it]}
            val w=refWidth.toFloat();val h=refHeight.toFloat()
            fun delta(a:Int,b:Int)=square((values[a]-values[b])*w)+square((values[a+1]-values[b+1])*h)
            var peak=0f
            for(j in 0 until ny){
                checkpoint()
                for(i in 0 until nx){
                    val p=j*pitch+i*2;val q=p+pitch
                    val gx=max(delta(p,p+2),delta(q,q+2))/square(w/nx)
                    val gy=max(delta(p,q),delta(p+2,q+2))/square(h/ny)
                    require(gx+gy<=.361f){"人物重叠，请降低强度或仅调整一人"}
                    peak=max(peak,square(values[p]*w)+square(values[p+1]*h))
                }
            }
            return Mesh(refWidth,refHeight,nx,ny,values,min(scale,other.scale),sqrt(peak))
        }

        /** Source alpha is upright, full-frame, and may have a different resolution from RGB. */
        fun reproject(mask:ByteArray,w:Int,h:Int,checkpoint:()->Unit={}):ByteArray {
            require(w>0 && h>0 && w.toLong()*h==mask.size.toLong())
            checkpoint()
            val output=ByteArray(mask.size)
            val d=FloatArray(2)
            fun alpha(i:Int)=mask[i].toInt() and 255
            for(y in 0 until h){
                if(y%16==0)checkpoint()
                for(x in 0 until w){
                    val index=y*w+x
                    displacement((x+.5f)/w,(y+.5f)/h,d)
                    if(d[0]==0f && d[1]==0f){output[index]=mask[index];continue}
                    val a=(x+d[0]*w).coerceIn(0f,w-1f);val b=(y+d[1]*h).coerceIn(0f,h-1f)
                    val l=a.toInt();val t=b.toInt();val r=min(l+1,w-1);val bottom=min(t+1,h-1)
                    val fx=a-l;val fy=b-t
                    val u=alpha(t*w+l);val v=alpha(bottom*w+l)
                    output[index]=((u+(alpha(t*w+r)-u)*fx)*(1f-fy)+(v+(alpha(bottom*w+r)-v)*fx)*fy).roundToInt().toByte()
                }
            }
            checkpoint()
            return output
        }

        /** Output pixel centers normalized to [0,1]. The returned offset is normalized too. */
        fun displacement(u:Float,v:Float,xy:FloatArray) {
            val x=u*nx;val y=v*ny
            val i=x.toInt().coerceIn(0,nx-1);val j=y.toInt().coerceIn(0,ny-1)
            val p=j*pitch+2*i;val fx=x-i;val fy=y-j
            for(c in 0..1){
                val a=field[p+c];val b=field[p+2+c];val m=field[p+pitch+c];val n=field[p+pitch+2+c]
                xy[c]=(a+(b-a)*fx)*(1f-fy)+(m+(n-m)*fx)*fy
            }
        }
        fun halo(width:Int,height:Int)=ceil(peakPx*max(width.toDouble()/refWidth,height.toDouble()/refHeight)).toInt()+2

        // Same bilinear field and row-to-cell rounding as displacement(). Horizontal
        // motion alone needs only the neighbouring row read by renderRows, not a
        // two-sided buffer as tall as the greatest lateral displacement.
        internal fun stripeSupport31(height:Int,checkpoint:()->Unit):Pair<BooleanArray,Int> {
            val active=BooleanArray(ny)
            var peakY=0f
            for(j in 0..ny) {
                checkpoint()
                for(i in 0..nx) {
                    val k=j*pitch+i*2
                    if(field[k]==0f && field[k+1]==0f)continue
                    if(j>0)active[j-1]=true
                    if(j<ny)active[j]=true
                    peakY=max(peakY,abs(field[k+1]))
                }
            }
            val rows=BooleanArray(height){y->active[(((y+.5f)/height)*ny).toInt().coerceIn(0,ny-1)]}
            val halo=if(peakY==0f)1 else ceil(peakY.toDouble()*height).toInt()+2
            return rows to halo
        }

        /** Full-width source stripe [inputTop,inputTop + input.size/w), with halo. Output is tightly packed. */
        fun renderRows(input:IntArray,w:Int,h:Int,inputTop:Int,top:Int,out:IntArray,checkpoint:()->Unit={}) {
            require(w in 32..65535 && h in 32..65535 && input!==out && input.size%w==0 && out.size%w==0)
            require(abs(w.toDouble()*refHeight-h.toDouble()*refWidth)<=max(w,h)*1.01)
            val end=top+out.size/w
            val srcEnd=inputTop+input.size/w
            require(inputTop in 0..h && top in inputTop..h && end in top..srcEnd && srcEnd<=h)
            val uv=FloatArray(2)
            for(y in top until end){
                if((y-top)%16==0)checkpoint()
                val dst=(y-top)*w;val src=(y-inputTop)*w
                for(x in 0 until w){
                    displacement((x+.5f)/w,(y+.5f)/h,uv)
                    if(uv[0]==0f && uv[1]==0f){out[dst+x]=input[src+x];continue}
                    val a=(x+uv[0]*w).coerceIn(0f,w-1f)
                    val b=(y+uv[1]*h).coerceIn(0f,h-1f)
                    val l=a.toInt();val t=b.toInt()
                    val r=min(l+1,w-1);val bottom=min(t+1,h-1)
                    require(t>=inputTop && bottom<srcEnd){"形变条带缺少上下文"}
                    val off=(t-inputTop)*w;val off2=(bottom-inputTop)*w
                    val v00=input[off+l];val v01=input[off+r];val v10=input[off2+l];val v11=input[off2+r]
                    val fx=a-l;val fy=b-t
                    var value=0
                    for(k in 0..3){
                        val sh=k*8
                        val p=(v00 ushr sh) and 255;val q=(v01 ushr sh) and 255
                        val m=(v10 ushr sh) and 255;val n=(v11 ushr sh) and 255
                        val z=((p+(q-p)*fx)*(1-fy)+(m+(n-m)*fx)*fy).roundToInt()
                        value=value or (z shl sh)
                    }
                    out[dst+x]=value
                }
            }
        }
    }
}
