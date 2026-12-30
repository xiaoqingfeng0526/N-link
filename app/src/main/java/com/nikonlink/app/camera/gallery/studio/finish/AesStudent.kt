
package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

internal object AesPreprocess {
    internal data class View(val width:Int,val height:Int,val nchw:FloatArray,val summary:FloatArray)
    private class Tap(val first:Int,val weights:FloatArray)
    private fun axis(source:Int,target:Int):Array<Tap> {
        val scale=source.toFloat()/target
        val support=maxOf(1f,scale)
        val inv=1f/support
        return Array(target){d->
            val center=(d+.5f)*scale
            val lo=(center-support+.5f).toInt().coerceAtLeast(0)
            val hi=(center+support+.5f).toInt().coerceAtMost(source)
            require(hi>lo)
            var sum=0f
            val taps=FloatArray(hi-lo){i->
                val weight=(1f-abs(((lo+i).toFloat()-center+.5f)*inv)).coerceAtLeast(0f)
                sum+=weight
                weight
            }
            require(sum>0f)
            for(i in taps.indices)taps[i]/=sum
            Tap(lo,taps)
        }
    }
    internal fun make(w:Int,h:Int,checkpoint:()->Unit={},source:(Int,IntArray)->Unit):View {
        require(w in 1..2048&&h in 1..2048)
        val scale=256.0/maxOf(w,h)
        val ow=maxOf(32,round(w*scale).toInt());val oh=maxOf(32,round(h*scale).toInt())
        val horizontal=axis(w,ow);val vertical=axis(h,oh)
        val mid=FloatArray(3*h*ow);val src=IntArray(w)
        for(y in 0 until h) {
            checkpoint();source(y,src)
            for(x in 0 until ow) {
                val a=horizontal[x]
                var r=0f;var g=0f;var b=0f
                for(i in a.weights.indices){
                    val v=src[a.first+i];val z=a.weights[i]
                    r+=((v ushr 16 and 255)/255f)*z;g+=((v ushr 8 and 255)/255f)*z;b+=((v and 255)/255f)*z
                }
                val off=y*ow+x
                mid[off]=r;mid[h*ow+off]=g;mid[2*h*ow+off]=b
            }
        }
        val n=ow*oh;val dst=FloatArray(3*n);val sum=FloatArray(54)
        for(c in 0..2) {
            var total=0.0
            val hist=IntArray(16)
            for(y in 0 until oh) {
                checkpoint()
                val b=vertical[y]
                for(x in 0 until ow) {
                    var v=0f
                    for(i in b.weights.indices)v+=mid[(c*h+b.first+i)*ow+x]*b.weights[i]
                    dst[c*n+y*ow+x]=v;total+=v
                    hist[(v.coerceIn(0f,1f)*16f).toInt().coerceAtMost(15)]++
                }
            }
            val mean=(total/n).toFloat()
            sum[c]=mean
            var varSum=0.0
            for(i in 0 until n) { val delta=dst[c*n+i]-mean;varSum+=delta*delta }
            sum[3+c]=sqrt((varSum/n).toFloat()+1e-8f)
            for(i in hist.indices)sum[6+c*16+i]=hist[i].toFloat()/n
        }
        return View(ow,oh,dst,sum)
    }
    fun make(bitmap:Bitmap,checkpoint:()->Unit):View {
        require(bitmap.colorSpace?.isSrgb==true&&bitmap.config==Bitmap.Config.ARGB_8888)
        return make(bitmap.width,bitmap.height,checkpoint){y,row->bitmap.getPixels(row,0,row.size,0,y,row.size,1)}
    }
}

internal object AesStudent {
    const val MODEL_SHA="5b056c996358fc05f9be08cda1b5308552a64292d1444aa70dcd9aef105d6c47"
    const val PREPROCESS="aesdistill-314f59f-aa-bilinear-summary-v1"
    const val ASSET="aesdistill/aesdistill_predict.onnx"
    private val teachers=listOf(AesStyle.FLUX,AesStyle.STEP,AesStyle.HUNYUAN,AesStyle.FIRERED)
    private val loadLock=Any()
    @Volatile private var loaded:OrtSession?=null
    private val open127=AesOpen127()
    internal fun openReceipt127()=open127.receipt()
    internal fun request127(context:Context,style:AesLook,admit:()->Boolean,schedule:(()->Unit)->Unit){
        if(!style.active || style.style !in teachers || testMissingAsset)return
        open127.submit({loaded!=null},admit,schedule){engine(context,true)}
    }
    private const val MAX_MODEL=16*1024*1024
    private fun modelFile(context:Context)=java.io.File(java.io.File(context.noBackupFilesDir,"aesdistill-verified"),"student.onnx")
    private var verifiedImport:Pair<Long,Long>?=null
    private val env by lazy{OrtEnvironment.getEnvironment()}
    internal var testMissingAsset=false
    internal var analyses=java.util.concurrent.atomic.AtomicLong()
    private fun missing(problem:String)=BaseColorUnavailable(BaseColorUnavailable.Reason.MODEL,
        "AesDistill 模型不可用：$problem。已保留配方与票据；未生成省略底色的副本。")
    private fun readChecked(stream:java.io.InputStream):ByteArray {
        val out=java.io.ByteArrayOutputStream()
        val buffer=ByteArray(65536)
        while(true){
            val n=stream.read(buffer)
            if(n<0)break
            if(out.size()+n>MAX_MODEL)throw missing("模型过大")
            out.write(buffer,0,n)
        }
        val bytes=out.toByteArray()
        if(bytes.isEmpty()||FinishJson.sha256(bytes)!=MODEL_SHA)throw missing("模型摘要未匹配当前版本")
        return bytes
    }

    internal fun importVerified(context:Context,input:java.io.InputStream){
        val data=readChecked(input)
        synchronized(loadLock){
            val f=modelFile(context)
            val directory=requireNotNull(f.parentFile)
            require(directory.isDirectory||directory.mkdirs())
            val tmp=java.io.File.createTempFile("aes-",".tmp",directory)
            try{
                tmp.outputStream().use{it.write(data);it.fd.sync()}
                android.system.Os.rename(tmp.path,f.path)
                verifiedImport=f.length() to f.lastModified()
            }finally{tmp.delete()}
        }
    }

    private fun engine(context:Context,ahead:Boolean=false):OrtSession = synchronized(loadLock) {
        val locked127=if(loaded==null)System.nanoTime()else 0L
        // Diagnostic flag can suppress only the APK asset. Verified installation/recovery remains real.
        val disablePackageAsset=testMissingAsset&&RapidPreviewLab.available(context)
        val f=modelFile(context)
        val verified=f.takeIf{it.isFile&&it.length() in 1..MAX_MODEL.toLong()}?.let{it.length() to it.lastModified()}
        if(disablePackageAsset&&verified==null)throw missing("未提供经校验的模型")
        if(loaded!=null&&(!disablePackageAsset||verified!=null&&verifiedImport==verified))return@synchronized requireNotNull(loaded)
        val read127=System.nanoTime()
        val bytes=if(disablePackageAsset) {
            f.inputStream().use(::readChecked).also{verifiedImport=verified}
        } else {
            try{context.assets.open(ASSET).use(::readChecked)}
            catch(e:java.io.IOException){
                if(verified==null)throw missing("未提供经校验的模型")
                f.inputStream().use(::readChecked).also{verifiedImport=verified}
            }
        }
        loaded?.let{return@synchronized it}
        try {
            val verified127=System.nanoTime()
            var ort127:Long
            val session=OrtSession.SessionOptions().use{opt->
                opt.setIntraOpNumThreads(2)
                opt.setInterOpNumThreads(1)
                val environment=env
                ort127=System.nanoTime()
                environment.createSession(bytes,opt)
            }
            val created127=System.nanoTime()
            if(session.inputNames!=setOf("encoder_view","color_summary","teacher")||
                session.outputNames!=setOf("curves","global_affine","coefficient_grid")){
                session.close()
                throw missing("输入输出契约不符")
            }
            open127.opened(ahead,locked127,read127,verified127,ort127,created127,System.nanoTime())
            loaded=session
            session
        }catch(e:ai.onnxruntime.OrtException){throw missing("ONNX 运行环境无法装载")}
    }
    internal fun verify(context:Context, style:AesLook) {
        if(style.style !in teachers)throw BaseColorUnavailable(BaseColorUnavailable.Reason.STYLE,
            "保存的 AesDistill 风格无法识别。请手动重选；票据未出片。")
        engine(context)
    }
    internal fun installed(context:Context)=try{engine(context);true}catch(_:BaseColorUnavailable){false}
    private data class Key(val source:String,val upstream:Any,val style:String,val checkpoint:String=MODEL_SHA,val resize:String=PREPROCESS)
    private val cache=AesPredictionMemo12<Key,AesCoefficients>()
    internal fun cached139(source:String,upstream:Any,look:AesLook):AesCoefficients? {
        if(loaded==null || testMissingAsset || look.style !in teachers)return null
        return cache.cached139(Key(source,upstream,look.styleId))
    }
    fun prepare(context:Context,source:String,upstream:Any,style:AesLook,checkpoint:()->Unit,
                bitmap:()->Bitmap):AesCoefficients {
        verify(context,style)
        val id=Key(source,upstream,style.styleId)
        return cache.obtain(id,Runnable{checkpoint()},java.util.function.Supplier {
            val frame=bitmap()
            try {
                val view=ExportPerf.measure(ExportPerf.current(),"aesResizeAndSummary"){AesPreprocess.make(frame,checkpoint)}
                val value=ExportPerf.wallAndOwnerCpu(ExportPerf.current(),"aesPredict"){
                    infer(engine(context),view,teachers.indexOf(requireNotNull(style.style)),checkpoint)
                }
                if(com.nikonlink.app.BuildConfig.DEBUG)PortraitHost.tracePrediction119(source,view,value)
                analyses.incrementAndGet()
                ExportPerf.current()?.count("aesAnalysis",1)
                value
            }finally{frame.recycle()}
        },Runnable{ExportPerf.current()?.count("aesAnalysisCacheHit",1)})
    }
    internal fun predictReference(context:Context,view:AesPreprocess.View,style:AesStyle,
                                  checkpoint:()->Unit={}):AesCoefficients =
        infer(engine(context),view,teachers.indexOf(style),checkpoint)
    private fun infer(session:OrtSession,view:AesPreprocess.View,teacher:Int,checkpoint:()->Unit):AesCoefficients {
        require(teacher in teachers.indices)
        try {
            OnnxTensor.createTensor(env,FloatBuffer.wrap(view.nchw),
                longArrayOf(1,3,view.height.toLong(),view.width.toLong())).use { a->
                OnnxTensor.createTensor(env,FloatBuffer.wrap(view.summary),longArrayOf(1,54)).use { b->
                    OnnxTensor.createTensor(env,LongBuffer.wrap(longArrayOf(teacher.toLong())),longArrayOf(1)).use { t->
                        checkpoint()
                        session.run(mapOf("encoder_view" to a,"color_summary" to b,"teacher" to t)).use { result->
                            checkpoint()
                            fun tensor(name:String,vararg dims:Long):FloatArray {
                                val value=result.get(name).orElseThrow() as OnnxTensor
                                if(!(value.info as TensorInfo).shape.contentEquals(dims))
                                    throw missing("预测张量尺寸不符")
                                val data=value.floatBuffer
                                return FloatArray(data.remaining()).also{data.get(it)}
                            }
                            return AesCoefficients(tensor("curves",1,3,33),tensor("global_affine",1,3,4),
                                tensor("coefficient_grid",1,12,8,16,16))
                        }
                    }
                }
            }
        }catch(e:ai.onnxruntime.OrtException){throw missing("本机无法完成预测")}
    }
}

