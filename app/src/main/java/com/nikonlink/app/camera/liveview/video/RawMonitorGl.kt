package com.nikonlink.app.camera.liveview.video

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30.*
import android.os.SystemClock
import android.view.Surface
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Bounded client upload; Y, interleaved UV and optional high-bit P010 integer textures. */
internal object RawMonitorGl {
    private data class Raw(val data:ByteBuffer,var time:Long=0)
    fun play(context:android.content.Context,source:ShootingVideoSource.RawFrames,surface:Surface,policy:VideoOutputPolicy,metrics:VideoMetrics,
        stopped:()->Boolean,status:(VideoFrameStats,String?)->Unit,
        auxiliary:()->VideoAux,auxSink:(VideoAuxSample)->Unit) {
        val q=ArrayBlockingQueue<Raw>(3)
        repeat(3){q.add(Raw(ByteBuffer.allocateDirect(source.format.byteSize).order(ByteOrder.nativeOrder())))}
        val latest=AtomicReference<Raw?>(null)
        val end=AtomicInteger(0)
        val fault=AtomicReference<Exception?>(null)
        val opened=AtomicReference<java.io.InputStream?>(null)
        val reader=Thread({
            try{
                val read=ByteArray(source.format.byteSize)
                val frameNs=1_000_000_000L/source.fps
                var target=System.nanoTime()
                do{
                    source.input.open().use { input->
                        opened.set(input)
                        while(!stopped()&&!Thread.currentThread().isInterrupted){
                            var n=0
                            while(n<read.size){
                                val p=input.read(read,n,read.size-n)
                                if(p<=0)break
                                n+=p
                            }
                            if(n==0)break
                            if(n!=read.size)throw EOFException("Truncated raw frame")
                            metrics.bytes.addAndGet(n.toLong())
                            if(source.replay){
                                val delay=target-System.nanoTime()
                                if(delay>0)Thread.sleep(delay/1_000_000,(delay%1_000_000).toInt())
                                target=maxOf(target+frameNs,System.nanoTime()-frameNs)
                            }
                            val frame=q.poll()
                            if(frame==null){metrics.rejected.incrementAndGet();continue}
                            frame.data.clear();frame.data.put(read);frame.data.position(0);frame.time=System.nanoTime()
                            metrics.offered.incrementAndGet()
                            latest.getAndSet(frame)?.let{metrics.rejected.incrementAndGet();q.offer(it)}
                        }
                    }
                }while(source.loop&&!stopped()&&!Thread.currentThread().isInterrupted)
            }catch(e:Exception){if(!stopped()&&e !is InterruptedException)fault.set(e)}
            finally{opened.set(null);end.set(1)}
        },"nlink-raw-reader")
        val renderer=Window(surface,source.format,policy)
        val hints=MonitorWorkHints(context,surface,"raw-gles",source.fps)
        try{
            metrics.backend="GLES3 "+renderer.renderer;metrics.hardware=!renderer.renderer.contains("swiftshader",true)&&
                !renderer.renderer.contains("llvmpipe",true)
            metrics.output=renderer.output
            reader.start()
            var last=0L;var lastAux=0L
            while(!stopped()){
                fault.get()?.let{throw it}
                val frame=latest.getAndSet(null)
                if(frame==null){
                    if(end.get()!=0)break
                    Thread.sleep(3)
                    continue
                }
                try{
                    hints.observed(0)
                    hints.frame({renderer.render(frame.data)},{renderer.present()})
                    metrics.presented(frame.time,System.nanoTime())
                    val request=auxiliary()
                    val tick=SystemClock.elapsedRealtime()
                    if(request.active&&tick-lastAux>=350){lastAux=tick;auxSink(RawVideoAssist.sample(frame.data,source.format,request))}
                }finally{q.offer(frame)}
                val now=SystemClock.elapsedRealtime()
                if(now-last>=300){last=now;status(metrics.read(),null)}
            }
        }finally{
            hints.close()
            reader.interrupt();runCatching{opened.get()?.close()};// Keep the serialized lease until the actual reader has left, even across interruption.
            var interrupted=false
            while(reader.isAlive)try{reader.join()}catch(_:InterruptedException){interrupted=true}
            if(interrupted)Thread.currentThread().interrupt()
            renderer.close()
        }
    }
    internal class Window(native:Surface,private val s:YuvSpec,private val pref:VideoOutputPolicy):AutoCloseable {
        private val d=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private var e=EGL14.EGL_NO_SURFACE
        private var ctx=EGL14.EGL_NO_CONTEXT
        private var program=0
        private val tex=IntArray(2)
        val renderer:String
        val output:String
        init {
            if(s.color.transfer==MonitorTransfer.HLG||s.color.transfer==MonitorTransfer.PQ)
                require(s.format==YuvFormat.P010&&s.color.primaries==MonitorPrimaries.BT2020&&s.color.matrix==MonitorMatrix.BT2020_NCL){"HDR 标记与实际源不一致"}
            require(s.color.transfer!=MonitorTransfer.VENDOR_LOG){"Unsupported Log curve; no HDR guess"}
            require(EGL14.eglInitialize(d,IntArray(1),0,IntArray(1),0)){"EGL init"}
            try{
                val hdrWanted=pref.hdr&&s.color.transfer==MonitorTransfer.HLG&&s.format==YuvFormat.P010&&
                    s.color.primaries==MonitorPrimaries.BT2020&&s.color.matrix==MonitorMatrix.BT2020_NCL
                val ext=(EGL14.eglQueryString(d,EGL14.EGL_EXTENSIONS)?:"").split(' ')
                val isHdr=hdrWanted&&"EGL_EXT_gl_colorspace_bt2020_hlg" in ext&&create(native,10,true)
                if(!isHdr){deleteWindow();check(create(native,8,false)){"No GLES3 Surface config"}}
                renderer=glGetString(GL_RENDERER)?:"unknown"
                output=if(isHdr) "BT.2020 HLG EGL tagged RGB10A2 Surface"
                else if(s.color.transfer in setOf(MonitorTransfer.HLG,MonitorTransfer.PQ)) "High-precision YUV, experimental SDR tone map to RGB8"
                else if(s.color.transfer==MonitorTransfer.UNKNOWN) "RGB8, transfer unknown (not an HDR claim)"
                else "SDR RGB8"
                val vertex=shader(GL_VERTEX_SHADER,vertexSource)
                val fragment=shader(GL_FRAGMENT_SHADER,fragmentSource(s.format==YuvFormat.P010,isHdr,s.color.transfer))
                program=glCreateProgram()
                glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program)
                val ok=IntArray(1);glGetProgramiv(program,GL_LINK_STATUS,ok,0)
                val log=glGetProgramInfoLog(program);glDeleteShader(vertex);glDeleteShader(fragment)
                check(ok[0]==1){"Raw program: "+log}
                glUseProgram(program);glGenTextures(2,tex,0)
                val ten=s.format==YuvFormat.P010
                setup(0,s.width,s.height,if(ten)GL_R16UI else GL_R8)
                setup(1,(s.width+1)/2,(s.height+1)/2,if(ten)GL_RG16UI else GL_RG8)
                glUniform1i(location("luma"),0);glUniform1i(location("chroma"),1)
                glUniform2i(location("origin"),s.crop.x,s.crop.y);glUniform2i(location("extent"),s.crop.width,s.crop.height)
                glUniform1i(location("turns"),s.turns);glUniform1i(location("mirror"),if(s.mirrorX)1 else 0)
                glUniform1i(location("vu"),if(s.format==YuvFormat.NV21)1 else 0)
                glUniform1i(location("rangeLimited"),if(s.color.range==MonitorRange.LIMITED)1 else 0)
                if(location("convert2020")>=0)glUniform1i(location("convert2020"),if(s.color.primaries==MonitorPrimaries.BT2020)1 else 0)
                val bd=s.color.matrix==MonitorMatrix.BT2020_NCL
                glUniform2f(location("coeff"),if(bd).2627f else .2126f,if(bd).0593f else .0722f)
                glPixelStorei(GL_UNPACK_ALIGNMENT,1)
                check(glGetError()==0){"Raw GL initialization"}
            }catch(t:Throwable){close();throw t}
        }
        private fun location(key:String)=glGetUniformLocation(program,key)
        private fun create(that:Surface,depth:Int,hdr:Boolean):Boolean {
            val attrs=intArrayOf(EGL14.EGL_RENDERABLE_TYPE,0x40,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE,depth,EGL14.EGL_GREEN_SIZE,depth,EGL14.EGL_BLUE_SIZE,depth,
                EGL14.EGL_ALPHA_SIZE,if(hdr)2 else 8,EGL14.EGL_NONE)
            val configs=arrayOfNulls<EGLConfig>(16);val count=IntArray(1);val v=IntArray(1)
            if(!EGL14.eglChooseConfig(d,attrs,0,configs,0,configs.size,count,0)||count[0]==0)return false
            val cfg=configs.take(minOf(count[0],configs.size)).filterNotNull().firstOrNull {
                EGL14.eglGetConfigAttrib(d,it,EGL14.EGL_RED_SIZE,v,0)&&v[0]==depth
            }?:return false
            ctx=EGL14.eglCreateContext(d,cfg,EGL14.EGL_NO_CONTEXT,intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE),0)
            if(ctx==EGL14.EGL_NO_CONTEXT)return false
            val win=if(hdr)intArrayOf(0x309d,0x3540,EGL14.EGL_NONE) else intArrayOf(EGL14.EGL_NONE)
            e=EGL14.eglCreateWindowSurface(d,cfg,that,win,0)
            return e!=EGL14.EGL_NO_SURFACE&&EGL14.eglMakeCurrent(d,e,e,ctx)
        }
        private fun setup(i:Int,w:Int,h:Int,internal:Int) {
            glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,tex[i])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexStorage2D(GL_TEXTURE_2D,1,internal,w,h)
        }
        private fun upload(i:Int,w:Int,h:Int,p:Plane,bytes:ByteBuffer){
            val ten=s.format==YuvFormat.P010
            glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,tex[i])
            glPixelStorei(GL_UNPACK_ROW_LENGTH,p.rowStride/p.pixelStride)
            bytes.position(p.offset)
            val format=if(ten){if(i==0)GL_RED_INTEGER else GL_RG_INTEGER}else if(i==0)GL_RED else GL_RG
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,format,if(ten)GL_UNSIGNED_SHORT else GL_UNSIGNED_BYTE,bytes)
            glPixelStorei(GL_UNPACK_ROW_LENGTH,0)
        }
        fun draw(input:ByteBuffer){render(input);present()}
        fun render(input:ByteBuffer) {
            upload(0,s.width,s.height,s.y,input)
            upload(1,(s.width+1)/2,(s.height+1)/2,s.uv,input)
            glViewport(0,0,s.crop.width,s.crop.height)
            // Use the actual backing buffer after rotation/rebuild; viewport describes all pixels.
            val sizes=IntArray(2)
            EGL14.eglQuerySurface(d,e,EGL14.EGL_WIDTH,sizes,0)
            EGL14.eglQuerySurface(d,e,EGL14.EGL_HEIGHT,sizes,1)
            glViewport(0,0,sizes[0],sizes[1]);glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        }
        fun present(){check(glGetError()==0&&EGL14.eglSwapBuffers(d,e)){"Raw surface queue failed"}}
        private fun deleteWindow(){
            EGL14.eglMakeCurrent(d,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            if(e!=EGL14.EGL_NO_SURFACE){EGL14.eglDestroySurface(d,e);e=EGL14.EGL_NO_SURFACE}
            if(ctx!=EGL14.EGL_NO_CONTEXT){EGL14.eglDestroyContext(d,ctx);ctx=EGL14.EGL_NO_CONTEXT}
        }
        override fun close(){
            if(e!=EGL14.EGL_NO_SURFACE){if(program!=0)glDeleteProgram(program);glDeleteTextures(2,tex,0)}
            deleteWindow()
            // Android uses a process-shared default EGL display; do not terminate another renderer's EGL.
            EGL14.eglReleaseThread()
        }
    }
    private fun shader(kind:Int,src:String):Int {
        val p=glCreateShader(kind);glShaderSource(p,src);glCompileShader(p)
        val ok=IntArray(1);glGetShaderiv(p,GL_COMPILE_STATUS,ok,0)
        val log=glGetShaderInfoLog(p);check(ok[0]==1){"Raw shader: "+log};return p
    }
    private val vertexSource="""
        #version 300 es
        out vec2 uv;
        void main(){ vec2 p=vec2(float(gl_VertexID & 1),float(gl_VertexID >> 1));
        uv=vec2(p.x,1.0-p.y);gl_Position=vec4(p*2.0-1.0,0.,1.); }
    """.trimIndent()
    private fun fragmentSource(ten:Boolean,hdr:Boolean,transfer:MonitorTransfer):String {
        val sample=if(ten)"""uniform highp usampler2D luma,chroma;
            float lum(ivec2 p){return float(texelFetch(luma,p,0).r >> 6u);}
            vec2 col(ivec2 p){return vec2(texelFetch(chroma,p/2,0).rg >> uvec2(6));}
        """ else """uniform sampler2D luma,chroma;
            float lum(ivec2 p){return texelFetch(luma,p,0).r*255.;}
            vec2 col(ivec2 p){return texelFetch(chroma,p/2,0).rg*255.;}
        """
        val map=when{
            hdr->"return rgb;"
            transfer==MonitorTransfer.HLG->"vec3 scene=vec3(hlg(rgb.r),hlg(rgb.g),hlg(rgb.b));return compress(scene);"
            transfer==MonitorTransfer.PQ->"vec3 scene=vec3(pq(rgb.r),pq(rgb.g),pq(rgb.b))*8.;return compress(scene);"
            else->"return rgb;"
        }
        return """
            #version 300 es
            precision highp float; precision highp int;
            in vec2 uv;out vec4 o;uniform ivec2 origin,extent;uniform int turns,mirror,vu,rangeLimited,convert2020;
            uniform vec2 coeff;
            $sample
            float hlg(float v){v=clamp(v,0.,1.);return v<=.5?v*v/3.:(exp((v-.55991073)/.17883277)+.28466892)/12.;}
            float pq(float v){v=pow(clamp(v,0.,1.),1./78.84375);return pow(max(v-.8359375,0.)/(18.8515625-18.6875*v),1./.15930176);}
            vec3 compress(vec3 scene){
                if(convert2020!=0)scene=mat3(1.660491,-.12455,-.01815,-.587641,1.1329,-.10058,-.07285,-.00835,1.11873)*scene;
                scene=max(scene,vec3(0.));float lum=dot(scene,vec3(.2126,.7152,.0722));
                scene=scene/(lum+.32);return pow(clamp(scene,0.,1.),vec3(.454545));
            }
            vec3 policy(vec3 rgb){ $map }
            void main(){
                vec2 q=uv;
                if(turns==1)q=vec2(uv.y,1.-uv.x);
                else if(turns==2)q=vec2(1.)-uv;
                else if(turns==3)q=vec2(1.-uv.y,uv.x);
                if(mirror!=0)q.x=1.-q.x;
                ivec2 p=origin+clamp(ivec2(q*vec2(extent)),ivec2(0),extent-ivec2(1));
                float y=lum(p);vec2 c=col(p);if(vu!=0)c=c.gr;
                if(rangeLimited!=0){y=(y-${if(ten)"64." else "16."})/${if(ten)"876." else "219."};
                    c=(c-vec2(${if(ten)"512." else "128."}))/${if(ten)"896." else "224."};}
                else {y=y/${if(ten)"1023." else "255."};c=(c-vec2(${if(ten)"512." else "128."}))/${if(ten)"1023." else "255."};}
                float kr=coeff.x,kb=coeff.y,kg=1.-kr-kb;
                float red=y+2.*(1.-kr)*c.y,blue=y+2.*(1.-kb)*c.x;
                float green=(y-kr*red-kb*blue)/kg;
                o=vec4(clamp(policy(vec3(red,green,blue)),0.,1.),1.);
            }
        """.trimIndent()
    }
}

