package com.nikonlink.app.camera.liveview.video

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** An independent GPU-only preview. Only a 96x54 diagnostic raster is read once per 350ms. */
internal class EncodedPreviewGpu(private val context:android.content.Context,target:Surface,val width:Int,val height:Int,private val aux:()->VideoAux,
    private val sink:(VideoAuxSample)->Unit,private val show:(Long)->Unit):Closeable {
    private val worker=HandlerThread("nlink-monitor-gl").apply{start()}
    private val clock=Handler(worker.looper)
    @Volatile var input:Surface?=null
        private set
    @Volatile var attempted94=aux().lookEpoch94
        private set
    private var lastShown94:Long?=null
    @Volatile var failure:String?=null
        private set
    private var gl:Window?=null
    private var hint:MonitorWorkHints?=null
    @Volatile private var closed=false
    val frames=AtomicLong()
    init{clock.post{
        try{if(!closed){
            val win=Window(target,width,height);gl=win;input=win.input
            val work=MonitorWorkHints(context,target,"codec-gles-assist");hint=work
            win.texture.setOnFrameAvailableListener({
                if(!closed&&failure==null)try{
                    val settings=aux()
                    attempted94=settings.lookEpoch94
                    var presented=false
                    work.frame({win.render(settings)},{
                        // If a LUT changed while uploading or rendering, discard this unposted frame.
                        val current=aux()
                        if(!closed&&settings.stillApplies94(current)){
                            win.present()
                            presented=true
                        }
                    })
                    if(presented){
                        work.observed(win.texture.timestamp)
                        frames.incrementAndGet()
                        val sample=win.diagnostic(settings)
                        if(!closed&&settings.stillApplies94(aux())){
                            sample?.let(sink)
                            if(lastShown94!=settings.lookEpoch94){
                                lastShown94=settings.lookEpoch94
                                show(settings.lookEpoch94)
                            }
                        }
                    }
                }catch(t:Exception){work.close();hint=null;failure=t.message?:"GLES rendering"}
            },clock)
        }}catch(t:Exception){failure=t.message?:"GLES startup"}
    }}
    override fun close(){
        closed=true
        clock.post{hint?.close();hint=null;gl?.close();gl=null;input=null;worker.quitSafely()}
        var wasInterrupted=false
        while(worker.isAlive)try{worker.join()}catch(_:InterruptedException){wasInterrupted=true}
        if(wasInterrupted)Thread.currentThread().interrupt()
    }
    private class Window(private val target:Surface,val width:Int,val height:Int):Closeable{
        private val display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private var egl=EGL14.EGL_NO_SURFACE
        private var ctx=EGL14.EGL_NO_CONTEXT
        private val tex=IntArray(4)
        private var loaded47:MonitorLut47?=null
        private val fbo=IntArray(1)
        private val matrix=FloatArray(16)
        private val size=IntArray(2)
        private var program=0
        private val mini=ByteBuffer.allocateDirect(96*54*4)
        private var lastSample=0L
        private var ownedTexture:SurfaceTexture?=null
        private var ownedSurface:Surface?=null
        val texture get()=checkNotNull(ownedTexture)
        val input get()=checkNotNull(ownedSurface)
        init {
            try{
                check(EGL14.eglInitialize(display,IntArray(1),0,IntArray(1),0)){"GPU preview EGL init"}
                val attr=intArrayOf(0x3040,0x40,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_NONE)
                val cfg=arrayOfNulls<android.opengl.EGLConfig>(1);val n=IntArray(1)
                check(EGL14.eglChooseConfig(display,attr,0,cfg,0,1,n,0)&&n[0]>0)
                val c=checkNotNull(cfg[0])
                ctx=EGL14.eglCreateContext(display,c,EGL14.EGL_NO_CONTEXT,intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE),0)
                egl=EGL14.eglCreateWindowSurface(display,c,target,intArrayOf(EGL14.EGL_NONE),0)
                check(egl!=EGL14.EGL_NO_SURFACE&&ctx!=EGL14.EGL_NO_CONTEXT&&EGL14.eglMakeCurrent(display,egl,egl,ctx)){"GPU preview surface"}
                program=glCreateProgram()
                val v=shader(GL_VERTEX_SHADER,VERT);val f=shader(GL_FRAGMENT_SHADER,FRAG)
                glAttachShader(program,v);glAttachShader(program,f);glLinkProgram(program)
                glDeleteShader(v);glDeleteShader(f);glGetProgramiv(program,GL_LINK_STATUS,n,0)
                check(n[0]==1){glGetProgramInfoLog(program)}
                glGenTextures(4,tex,0)
                glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[0]);params(GL_TEXTURE_EXTERNAL_OES)
                ownedTexture=SurfaceTexture(tex[0]);texture.setDefaultBufferSize(width,height);ownedSurface=Surface(texture)
                // Eight RGB lattice entries, red index fastest (ordinary .cube convention).
                val rgb=byteArrayOf(0,0,4, 255.toByte(),35,6, 18,241.toByte(),0, 255.toByte(),251.toByte(),4,
                    10,0,222.toByte(), 255.toByte(),30,225.toByte(), 26,239.toByte(),227.toByte(), 255.toByte(),250.toByte(),234.toByte())
                glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_3D,tex[1]);params(GL_TEXTURE_3D)
                glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_WRAP_R,GL_CLAMP_TO_EDGE)
                glPixelStorei(GL_UNPACK_ALIGNMENT,1)
                glTexImage3D(GL_TEXTURE_3D,0,GL_RGB8,2,2,2,0,GL_RGB,GL_UNSIGNED_BYTE,
                    ByteBuffer.allocateDirect(rgb.size).apply{put(rgb);flip()})
                glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,tex[2])
                glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,96,54)
                glGenFramebuffers(1,fbo,0);glBindFramebuffer(GL_FRAMEBUFFER,fbo[0])
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[2],0)
                check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE)
                glBindFramebuffer(GL_FRAMEBUFFER,0)
                glUseProgram(program)
                glUniform1i(glGetUniformLocation(program,"image"),0)
                glUniform1i(glGetUniformLocation(program,"lut"),1)
                check(glGetError()==GL_NO_ERROR){"GPU texture setup"}
            }catch(t:Throwable){close();throw t}
        }
        fun render(a:VideoAux){
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[0])
            texture.updateTexImage();texture.getTransformMatrix(matrix)
            glActiveTexture(GL_TEXTURE1)
            val table=if(a.look)a.photoLut47 else null
            if(table!=null) {
                glBindTexture(GL_TEXTURE_3D,tex[3])
                if(table!==loaded47) {
                    params(GL_TEXTURE_3D)
                    glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_WRAP_R,GL_CLAMP_TO_EDGE)
                    check(table.edge<=maxTextureSize47()){"设备不支持此尺寸监看 LUT"}
                    glTexImage3D(GL_TEXTURE_3D,0,GL_RGB16F,table.edge,table.edge,table.edge,0,GL_RGB,GL_FLOAT,table.uploadView())
                    check(glGetError()==GL_NO_ERROR){"无法上传监看 LUT"}
                    loaded47=table
                }
            }else{
                glBindTexture(GL_TEXTURE_3D,tex[1])
                if(loaded47!=null){
                    glDeleteTextures(1,tex,3)
                    glGenTextures(1,tex,3)
                    loaded47=null
                }
            }
            glUseProgram(program)
            glUniformMatrix4fv(glGetUniformLocation(program,"transform"),1,false,matrix,0)
            val filter=glGetUniformLocation(program,"styled")
            EGL14.eglQuerySurface(display,egl,EGL14.EGL_WIDTH,size,0)
            EGL14.eglQuerySurface(display,egl,EGL14.EGL_HEIGHT,size,1)
            glViewport(0,0,size[0],size[1])
            glUniform1i(filter,if(a.look)1 else 0);glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        }
        private fun maxTextureSize47():Int{
            val limit=IntArray(1)
            glGetIntegerv(GL_MAX_3D_TEXTURE_SIZE,limit,0)
            return limit[0]
        }
        fun present(){check(glGetError()==GL_NO_ERROR&&EGL14.eglSwapBuffers(display,egl)){"GPU preview swap"}}
        fun diagnostic(a:VideoAux):VideoAuxSample?{
            val filter=glGetUniformLocation(program,"styled")
            val now=android.os.SystemClock.elapsedRealtime()
            if(!a.measure||now-lastSample<350)return null
            lastSample=now
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);glViewport(0,0,96,54);glUniform1i(filter,0)
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
            mini.clear();glReadPixels(0,0,96,54,GL_RGBA,GL_UNSIGNED_BYTE,mini)
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            check(glGetError()==GL_NO_ERROR){"GPU sample pass"}
            val pixels=IntArray(96*54)
            for(y in 0 until 54)for(x in 0 until 96){
                val i=((53-y)*96+x)*4
                pixels[y*96+x]=(0xff000000).toInt() or ((mini.get(i).toInt() and 255) shl 16) or
                    ((mini.get(i+1).toInt() and 255) shl 8) or (mini.get(i+2).toInt() and 255)
            }
            return RawVideoAssist.analyze(pixels,96,54,a)
        }
        private fun params(t:Int){
            glTexParameteri(t,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(t,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(t,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(t,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        }
        override fun close(){
            ownedSurface?.release();ownedTexture?.release()
            if(egl!=EGL14.EGL_NO_SURFACE&&ctx!=EGL14.EGL_NO_CONTEXT){
                glDeleteTextures(4,tex,0);glDeleteFramebuffers(1,fbo,0);if(program!=0)glDeleteProgram(program)
            }
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            if(egl!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,egl)
            if(ctx!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,ctx)
            EGL14.eglReleaseThread()
        }
        private fun shader(type:Int,s:String):Int{
            val sh=glCreateShader(type);glShaderSource(sh,s);glCompileShader(sh)
            val ok=IntArray(1);glGetShaderiv(sh,GL_COMPILE_STATUS,ok,0)
            check(ok[0]==1){glGetShaderInfoLog(sh)}
            return sh
        }
        companion object{
            private val VERT="""
                #version 300 es
                out vec2 uv; uniform mat4 transform;
                void main(){vec2 p=vec2(float(gl_VertexID&1),float(gl_VertexID>>1));
                    uv=(transform*vec4(p,0.,1.)).xy;gl_Position=vec4(p*2.-1.,0.,1.);}
            """.trimIndent()
            private val FRAG="""
                #version 300 es
                #extension GL_OES_EGL_image_external_essl3 : require
                precision highp float;in vec2 uv;out vec4 outColor;
                uniform samplerExternalOES image;uniform highp sampler3D lut;uniform int styled;
                void main(){
                    vec3 c=texture(image,uv).rgb;
                    if(styled!=0){
                        float n=float(textureSize(lut,0).x);
                        c=texture(lut,(clamp(c,0.,1.)*(n-1.)+.5)/n).rgb;
                    }
                    outColor=vec4(c,1.);
                }
            """.trimIndent()
        }
    }
}

