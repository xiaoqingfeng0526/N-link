package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class Reshape48Test {
    private fun face(x:Float)=Reshape24.Face(x-.125f,.08f,x+.125f,.45f,
        Reshape24.Point(x-.05f,.21f),Reshape24.Point(x+.05f,.21f),
        Reshape24.Point(x,.264f),Reshape24.Point(x-.04f,.305f),Reshape24.Point(x+.04f,.305f),.96f)
    private val faces=listOf(face(.2f),face(.5f),face(.8f))
    private val edits=listOf(Reshape24.Edit(0,95,90,80,nose=100,mouth=90),Reshape24.Edit(2,-95,-90,-80,nose=-100,mouth=-90))
    private val sha="a".repeat(64)

    @Test fun editedFacesMoveInOppositeDirectionsUnselectedCentreFixed(){
        val m=Reshape24.combine(400,400,faces,edits,null)
        val d=FloatArray(2)
        for((x,y) in listOf(.018f to .264f,.033f to .305f)){
            m.displacement(.2f+x,y,d);assertTrue(d[0]>0)
            m.displacement(.8f+x,y,d);assertTrue(d[0]<0)
        }
        for(y in 0..400)for(x in 0..400){
            if(x !in 150..250 && x in 1..399 && y in 1..399)continue
            m.displacement(x/400f,y/400f,d)
            assertEquals(0f,d[0],1e-7f);assertEquals(0f,d[1],1e-7f)
        }
    }

    @Test fun historyChecksGeometryAndIdentityAndFailsClosedForBatch(){
        val v=ReshapeHistory48.capture(edits,faces,null,sha)
        val state=ReshapeHistory48.decode(v)
        assertEquals(edits,state.edits)
        state.checkFaces(faces,sha)
        assertThrows(IllegalArgumentException::class.java){state.checkFaces(faces.reversed(),sha)}
        assertThrows(IllegalArgumentException::class.java){state.checkFaces(faces,"b".repeat(64))}
        for(bad in listOf("",v,v+";",v.replace("100","500"),"a".repeat(4097))){
            assertTrue(ReshapeHistory48.decode(ReshapeHistory48.forAuto(bad)).blocked)
        }
        val single=ReshapeHistory48.capture(edits.take(1),faces.take(1),null,sha)
        val auto=ReshapeHistory48.forAuto(single)
        assertEquals(auto,ReshapeHistory48.forAuto(auto))
        assertFalse(auto.contains(sha))
        ReshapeHistory48.decode(auto).checkFaces(faces.takeLast(1),null)
        assertThrows(IllegalArgumentException::class.java){ReshapeHistory48.decode(auto).checkFaces(faces,null)}
        assertThrows(IllegalArgumentException::class.java){ReshapeHistory48.decode(auto).checkFaces(emptyList(),null)}
    }

    @Test fun maskMatchesRedChannelAtPreviewAndFullResolutionAndCancellationIsAtomic(){
        val mesh=Reshape24.combine(360,360,faces,edits,null)
        for(w in listOf(180,360,1080)){
            val a=ByteArray(w*w){(it*37+it/w*19).toByte()}
            val original=a.copyOf()
            val rgb=IntArray(a.size){(a[it].toInt() and 255) shl 16}
            val out=IntArray(rgb.size)
            mesh.renderRows(rgb,w,w,0,0,out)
            val result=mesh.reproject(a,w,w)
            assertArrayEquals(ByteArray(out.size){(out[it] ushr 16).toByte()},result)
            assertFalse(result.contentEquals(a))
            var n=0
            assertThrows(InterruptedException::class.java){mesh.reproject(a,w,w){if(++n>3)throw InterruptedException()}}
            assertArrayEquals(original,a)
        }
    }

    @Test fun taperDoesNotMoveDistantBackgroundAndCannotBeAutoCopied(){
        val mask=ByteArray(256*256){if(it%256 in 81..174)255.toByte() else 0}
        val band=checkNotNull(Reshape24.Body.fromPerson(mask,256,256,.5f,.74f))
        val edit=Reshape24.Edit(taper=100)
        val m=Reshape24.build(400,400,faces,edit,band)
        val d=FloatArray(2)
        m.displacement(.665f,.68f,d);assertTrue(d[0]>0)
        m.displacement(.665f,.80f,d);assertTrue(d[0]<0)
        for(y in 0..400)for(x in 0..400){
            if(abs(x-200)<96)continue
            m.displacement(x/400f,y/400f,d)
            assertEquals(0f,d[0],0f)
        }
        val snapshot=ReshapeHistory48.capture(listOf(edit),faces.take(1),band,sha)
        assertTrue(ReshapeHistory48.needsPerson(snapshot))
        assertTrue(ReshapeHistory48.decode(ReshapeHistory48.forAuto(snapshot)).blocked)
    }

    @Test fun neighbourEntersAboveAnchorWithoutMovingItsPixels(){
        val mask=ByteArray(256*256){
            val x=it%256;val y=it/256
            if(x in 81..174 || (y in 159..172 && x in 182..201))255.toByte() else 0
        }
        val band=checkNotNull(Reshape24.Body.fromPerson(mask,256,256,.5f,.74f))
        val mesh=Reshape24.build(512,512,faces,Reshape24.Edit(waist=100,taper=100),band)
        val d=FloatArray(2)
        for(y in 318..345)for(x in 364..403){
            mesh.displacement((x+.5f)/512,(y+.5f)/512,d)
            assertEquals(0f,d[0],0f)
        }
        mesh.displacement(.67f,.74f,d)
        assertTrue(d[0]>0f)
    }

    @Test fun full24MpReadsEachRowOnceAndPreservesOuterEdges(){
        val mesh=Reshape24.combine(1200,800,faces,edits,null)
        val w=6000;val h=4000
        val op=ReshapeRows31(mesh,w,h,96)
        assertTrue(op.scratchBytes<12L*1024*1024)
        var read=0;var written=0;var changed=0
        fun source(x:Int,y:Int)=(x*9097+y*257) or -0x1000000
        op.run(op.scratchBytes,{}, {a,b,dst,offset->
            assertEquals(read,a)
            for(y in a until b)for(x in 0 until w)dst[offset+(y-a)*w+x]=source(x,y)
            read=b
        },{top,out->
            assertEquals(written,top)
            for(i in out.indices){
                val x=i%w;val y=top+i/w
                if(source(x,y)!=out[i]){
                    changed++
                    assertTrue(x in 1 until w-1 && y in 1 until h-1 && x !in 2250..3749)
                }
            }
            written+=out.size/w
        })
        assertEquals(h,read)
        assertEquals(h,written)
        assertTrue(changed>1000)
    }

    @Test fun portraitIsAppliedExactlyOnceBeforeWarpRegardlessOfHaloOrPartition(){
        val w=997
        val mesh=Reshape24.combine(360,360,faces,edits,null)
        val expected=IntArray(w*w)
        val src=IntArray(w*w){it*195639}
        mesh.renderRows(IntArray(src.size){src[it] xor 0xff88},w,w,0,0,expected)
        for(lines in listOf(8,29,96,128)){
            val op=ReshapeRows31(mesh,w,w,lines)
            val actual=IntArray(src.size)
            var count=0
            val reader=op.portraitReader({},{pixels,top,rows->
                assertEquals(count,top)
                assertEquals(minOf(lines,w-top),rows)
                assertEquals(w*rows,pixels.size)
                for(i in pixels.indices)pixels[i]=pixels[i] xor 0xff88
                count+=rows
            }){a,b,pixels,pos->src.copyInto(pixels,pos,a*w,b*w)}
            op.run(op.scratchBytes,{},reader){top,pixels->pixels.copyInto(actual,top*w)}
            assertEquals(w,count)
            assertArrayEquals(expected,actual)
        }
    }
}
