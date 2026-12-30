package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class Seek182Test {
    private val w=25
    private val h=37
    private val pixels=ByteArray(w*h*6){(it*17+it%127).toByte()}
    private val header="P6\n25 37\n65535\n".toByteArray()
    private fun read(p6:ByteArray=header+pixels,limit:Int=Int.MAX_VALUE,seek:Boolean=true,top:Int=h-3,
                     width:Int=w,height:Int=h,matrix:FloatArray?=null,check:()->Unit={}):FloatArray {
        val stream=object:ByteArrayInputStream(p6) {
            override fun skip(n:Long):Long=super.skip(minOf(n,limit.toLong()))
        }
        return DataInputStream(stream).use { data ->
            val head=NikonRaw::class.java.declaredClasses.single{it.simpleName=="Ppm"}.declaredConstructors.single()
            val klass=NikonRaw::class.java.declaredClasses.single{it.simpleName=="LinearRows"}
            val ctor=klass.declaredConstructors.single()
            head.isAccessible=true
            ctor.isAccessible=true
            val reader=ctor.newInstance(data, head.newInstance(data),width,height,matrix,check)
            val seekMethod=klass.getDeclaredMethod("seekFull182",Int::class.javaPrimitiveType).apply{isAccessible=true}
            val row=klass.getDeclaredMethod("row",Int::class.javaPrimitiveType,FloatArray::class.java).apply{isAccessible=true}
            val result=FloatArray(3*width*(height-top))
            val line=FloatArray(3*width)
            try {
                if(seek)seekMethod.invoke(reader,top)
                for(i in top until height){
                    row.invoke(reader,i,line)
                    line.copyInto(result,(i-top)*3*width)
                }
                result
            } catch(e:java.lang.reflect.InvocationTargetException){throw e.targetException}
        }
    }
    @Test fun readExactlyFromEachUprightTail() {
        val m=floatArrayOf(.75f,.02f,.11f,-.2f,.97f,.18f,.12f,.4f,.88f)
        for(a in listOf(null,m)) for(y in listOf(0,1,h/2,h-1)){
            val base=read(seek=false,top=y,matrix=a)
            for(n in listOf(Int.MAX_VALUE,61,0))
                assertArrayEquals(base,read(top=y,limit=n,matrix=a),0f)
        }
        // Scaled rows retain their full overlap arithmetic.
        assertArrayEquals(read(seek=false,width=w-4,height=h-6,top=20),read(width=w-4,height=h-6,top=20),0f)
    }
    @Test fun stopAndShortReadMustNotYieldPixels() {
        for(count in listOf(1,pixels.size/2,pixels.size-1))
            assertThrows(EOFException::class.java){read(header+pixels.copyOf(count))}
        var checked=0
        assertThrows(CancellationException::class.java){read(limit=17){
            if(++checked==3)throw CancellationException("paused")
        }}
        assertEquals(3,checked)
    }
}
