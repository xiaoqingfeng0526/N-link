package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.pow
import kotlin.math.roundToInt

internal object Raw12ArgbDirectWitness15 {
    private const val expected="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private fun mark(name:String){
        android.util.Log.i("Raw12Direct15",name+" bootNs="+android.os.SystemClock.elapsedRealtimeNanos()+
            " threadCpuNs="+android.os.Debug.threadCpuTimeNanos()+" pid="+android.os.Process.myPid())
    }
    fun smoke(c:android.content.Context,out:Bundle){
        check(c.packageName=="com.nikonlink.app.p24masklab"&&Build.DEVICE=="xuanyuan"&&Build.SUPPORTED_ABIS[0]=="arm64-v8a")
        fun buffer(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
        val rgb=buffer(12).put(byteArrayOf(-1,-1,0,0,0,0,0,0,-1,-1,-1,-1)).apply{rewind()}
        val dst=buffer(8)
        val gain=buffer(32).also{it.asDoubleBuffer().put(doubleArrayOf(1.0,1.0,1.0,1.0))}
        val table=buffer(4*65537).also{val t=it.asIntBuffer();for(i in 0..65536)t.put((i*255+32768)/65536)}
        mark("smoke-native-begin")
        check(Raw12ArgbDirect15.convert(rgb,2,1,12,dst,null,gain,table)==2)
        check(dst.getInt(0)==0xffff0000.toInt()&&dst.getInt(4)==0xff00ffff.toInt())
        val opposite=if(ByteOrder.nativeOrder()==ByteOrder.LITTLE_ENDIAN)ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val wrong=buffer(32).order(opposite).also{it.asDoubleBuffer().put(doubleArrayOf(1.0,1.0,1.0,1.0))}
        check(Raw12ArgbDirect15.convert(rgb,2,1,12,dst,null,wrong,table)<0&&dst.getInt(0)==0xffff0000.toInt())
        mark("smoke-native-end")
        out.putString("direct12Smoke15","twoKnownWords=2 rejectedWrongGainEndian=1 nativeJni=true")
    }
    fun run(c:android.content.Context,out:Bundle){
        mark("entered")
        check(c.packageName in setOf("com.nikonlink.app.p12raw42051","com.nikonlink.app.p24masklab")&&Build.DEVICE=="xuanyuan"&&Build.SUPPORTED_ABIS[0]=="arm64-v8a")
        val raw=File(c.filesDir,"nlink-gpu-fixtures/aes-z8-portrait.NEF")
        val digest=MessageDigest.getInstance("SHA-256")
        raw.inputStream().use{i->
            val x=ByteArray(65536)
            while(true){val n=i.read(x);if(n<0)break;check(n>0);digest.update(x,0,n)}
        }
        check(raw.length()==51232548L&&digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==expected)
        mark("fixture-exact")
        val table=IntArray(65537) {
            val x=it/65536.0
            ((if(x<=.0031308)x*12.92 else 1.055*x.pow(1.0/2.4)-.055)*255).roundToInt()
        }
        fun bytes(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
        val g=BasicTone.gains(BasicAdjust(temperature=14f,tint=-9f,exposure=.18f))
        val gains=doubleArrayOf(g.r,g.g,g.b,2.0.pow(.18f.toDouble()))
        val gb=bytes(32).also{it.asDoubleBuffer().put(gains)}
        val tb=bytes(4*table.size).also{it.asIntBuffer().put(table)}
        var count=0L;var endianDiff=0L;var positives=0
        mark("p6-prepare-begin")
        NikonRaw.prepareFullGraphP6(c,Uri.fromFile(raw),{}).use { p6->
            mark("p6-prepare-returned")
            val shape=p6.layout
            check(shape.width==8280&&shape.height==5520&&shape.bytes==274233619L)
            val matrix=checkNotNull(p6.info.matrix)
            val mb=bytes(36).also{it.asFloatBuffer().put(matrix)}
            val native=checkNotNull(ExportRawBands.open(p6.file,shape.width,shape.height,table,matrix,gains))
            native.use{ref->RandomAccessFile(p6.file,"r").use{input->
                val w=shape.width
                for((y,rows)in listOf(0 to 4,787 to 5,2400 to 4,5517 to 3)){
                    val rgb=bytes(w*rows*6)
                    var pos=shape.rowOffset(y)
                    while(rgb.hasRemaining()){
                        val got=input.channel.read(rgb,pos);check(got>0);pos+=got
                    }
                    rgb.flip()
                    val actual=bytes(w*rows*4)
                    val control=Bitmap.createBitmap(w,rows,Bitmap.Config.ARGB_8888).apply{setHasAlpha(false)}
                    try{
                        mark("stock-read-begin-y"+y)
                        check(ref.read(y,control))
                        mark("stock-read-end-y"+y)
                        val gt=IntArray(w*rows).also{control.getPixels(it,0,w,0,0,w,rows)}
                        mark("direct-convert-begin-y"+y)
                        check(Raw12ArgbDirect15.convert(rgb,w,rows,w*6,actual,mb,gb,tb)==gt.size)
                        mark("direct-convert-end-y"+y)
                        val colors=actual.asIntBuffer()
                        for(j in gt.indices)check(gt[j]==colors.get(j)){"ARGB differs absolute x="+(j%w)+" y="+(y+j/w)}
                        count+=gt.size
                        positives++
                        if(y==787){
                            val wrong=bytes(rgb.remaining())
                            for(i in 0 until rgb.remaining() step 2){wrong.put(i,rgb.get(i+1));wrong.put(i+1,rgb.get(i))}
                            check(Raw12ArgbDirect15.convert(wrong,w,rows,w*6,actual,mb,gb,tb)==gt.size)
                            for(j in gt.indices)if(gt[j]!=colors.get(j))endianDiff++
                            actual.putInt(0,0x11223344)
                            val short=rgb.duplicate().apply{limit(16)}
                            check(Raw12ArgbDirect15.convert(short,w,rows,w*6,actual,mb,gb,tb)<0&&actual.getInt(0)==0x11223344)
                            check(Raw12ArgbDirect15.convert(rgb,w,rows,w*6,rgb,mb,gb,tb)<0)
                            val opposite=if(ByteOrder.nativeOrder()==ByteOrder.LITTLE_ENDIAN)ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
                            val wrongGain=bytes(32).order(opposite).also{it.asDoubleBuffer().put(gains)}
                            check(Raw12ArgbDirect15.convert(rgb,w,rows,w*6,actual,mb,wrongGain,tb)<0&&actual.getInt(0)==0x11223344)
                        }
                    }finally{control.recycle()}
                }
            }}
            out.putString("direct12Witness15","source=$expected p6="+shape.bytes+" matrix="+matrix.joinToString(",")+
                " width="+shape.width+" height="+shape.height+" active="+positives+" packedExact="+count+
                " wrongEndiannessDifferent="+endianDiff+" zeroMismatch=true stockBitmap=true JNI=true GPU=false")
        }
        check(count==132480L&&endianDiff>30000)
    }
}