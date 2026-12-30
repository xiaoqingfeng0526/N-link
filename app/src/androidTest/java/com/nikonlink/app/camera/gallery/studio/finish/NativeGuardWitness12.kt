package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal object NativeGuardWitness12 {
    private fun digest(a:ByteArray)=MessageDigest.getInstance("SHA-256").digest(a)
        .joinToString(""){ "%02x".format(it.toInt() and 255) }
    private fun bytes(ctx:Context,name:String)=ctx.assets.open("guard12/"+name).use{it.readBytes()}
    private fun f32(ctx:Context,name:String,n:Int):FloatArray {
        val b=bytes(ctx,name)
        check(b.size==4*n)
        return FloatArray(n).also{ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)}
    }
    private fun direct(n:Int)=ByteBuffer.allocateDirect(4*n).order(ByteOrder.nativeOrder())
    fun run(ctx:Context):String{
        val source=bytes(ctx,"glover.png")
        check(digest(source)=="6a55774d8c3e8935cf6899aa947bbdeb662defc3092c08ac3763019dc0794b1b")
        val full=checkNotNull(BitmapFactory.decodeByteArray(source,0,source.size,BitmapFactory.Options().apply{inScaled=false}))
        val result=JSONArray()
        try {
            check(full.width>=384&&full.height>=256&&full.colorSpace?.isSrgb==true)
            val fw=full.width;val fh=full.height
            for(m in intArrayOf(0,3)){
                val params=AesCoefficients(f32(ctx,"$m.curves.f32le",99),f32(ctx,"$m.global_affine.f32le",12),
                    f32(ctx,"$m.coefficient_grid.f32le",24576))
                val cfg=if(m==0)AesLook("flux2_dev",.5f,.5f)else AesLook("firered_edit_v1p1",.70f,.85f)
                val vector=params.curves+params.affine+params.grid
                for((which,top) in listOf("start" to 0,"inner" to 113,"edge" to (fh-61))){
                    val bw=193;val rows=61;val left=if(which=="edge")fw-bw else if(which=="inner")137 else 0
                    val px=IntArray(bw*rows)
                    full.getPixels(px,0,bw,left,top,bw,rows)
                    if(which=="inner")for(i in px.indices step 29){
                        val v=(i*1103515245+12345)
                        px[i]=0xff000000.toInt() or (v and 0xffffff)
                    }
                    val idx=px.indices.filter{it%5!=1&&it%9!=3}.toIntArray()
                    val input=direct(px.size)
                    input.asIntBuffer().put(px)
                    val indices=direct(idx.size)
                    val indexWords=indices.asIntBuffer()
                    indexWords.put(idx)
                    val dst=direct(idx.size)
                    val output=dst.asIntBuffer()
                    val oracle=AesRender.QuantizedBoundaryRepair(params,cfg,left,fw,fh,bw)
                    val expected=IntArray(idx.size)
                    val c0=System.nanoTime()
                    for(k in idx.indices){
                        val i=idx[k];expected[k]=oracle.pixelAt(px[i],i%bw,top+i/bw)
                    }
                    val cref=System.nanoTime()-c0
                    fun native(y:Int):Int=Raw12ExactNative.repair(vector,params.knots,params.width,params.height,params.depth,
                        input,indices,dst,idx.size,left,y,bw,rows,fw,fh,cfg.strength,cfg.localStrength)
                    val t0=System.nanoTime()
                    check(native(top)==idx.size)
                    val elapsed=System.nanoTime()-t0
                    val actual=IntArray(idx.size)
                    output.get(actual)
                    val bad=actual.indices.count{actual[it]!=expected[it]}
                    val changed=actual.indices.count{actual[it]!=px[idx[it]]}
                    var shifted=0
                    if(which=="inner"){
                        check(native(top+37)==idx.size)
                        shifted=actual.indices.count{output.get(it)!=expected[it]}
                        check(shifted>0)
                        val a0=output.get(0)
                        indexWords.put(1,indexWords.get(0))
                        check(native(top)==-4&&output.get(0)==a0)
                    }
                    var max=0
                    for(i in actual.indices)for(b in 0..16 step 8)
                        max=maxOf(max,kotlin.math.abs((actual[i] ushr b and 255)-(expected[i] ushr b and 255)))
                    result.put(JSONObject().put("style",m).put("slot",which).put("left",left).put("top",top)
                        .put("pixels",idx.size).put("pixelMismatch",bad).put("actualChanges",changed)
                        .put("maxRgbError",max).put("displacedOriginMismatch",shifted).put("cpuOracleNs",cref).put("nativeShadowNs",elapsed))
                }
            }
        }finally{full.recycle()}
        return JSONObject().put("cases",result).put("scope","isolated native exact-sparse candidate; no product outputs or timings").toString()
    }
}
