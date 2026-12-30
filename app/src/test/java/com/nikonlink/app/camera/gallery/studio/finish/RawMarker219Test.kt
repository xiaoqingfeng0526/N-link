package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawMarker219Test {
    @Test fun columnsAndCountsMatchReference(){
        for(w in intArrayOf(1,2,9,63,64,65,511,512,513,6064,8280,8288)){
            for((top,n) in listOf(0 to 1,0 to 64,1 to 2,32 to 96,192 to 128,5440 to 80,5519 to 1)){
                val a=IntArray(w*n+1){i->when((i*13+top)%23){
                    0,1 -> 0
                    2 -> 0x01000000 or (i and 0xffffff)
                    else -> -16777216 or i
                }}
                a[w*n]=0x02000000 // allocated capacity beyond the last short band
                val sparse=BooleanArray(w*n)
                var basic=0;var late=0
                for(i in sparse.indices){
                    val x=i%w;val y=i/w
                    if(a[i]==0)basic++ else if(a[i] ushr 24==1)late++
                    sparse[i]=a[i]!=0 && RawGpu194.sample215(x,y,w,top,n)
                }
                for(full in listOf(false,true)){
                    val visits=BooleanArray(w*n)
                    var last=-1;var checks=0
                    val count=RawGpu194.scan219(a,w,top,n,full,{row->assertEquals(checks++*8,row)}){i,x,y,v->
                        check(i>last && i%w==x && y==top+i/w && v==a[i]);last=i
                        visits[i]=true
                    }
                    assertEquals((n+7)/8,checks)
                    assertEquals(basic.toLong(),count ushr 32)
                    assertEquals(late.toLong(),count and 0xffffffffL)
                    if(full)assertArrayEquals(BooleanArray(w*n){a[it]!=0},visits)
                    else assertArrayEquals(sparse,visits)
                }
            }
        }
    }
    @Test fun rejectUnselectedInvalidMarkersBeforeLaterSamples(){
        val w=701
        for(bad in intArrayOf(0,1,31,63,512,700,1155,1401)){
            for(mask in intArrayOf(2,0x02000000,0x7fffffff,0xfeffffff.toInt())){
                val a=IntArray(w*2){-1};a[bad]=mask
                for(full in listOf(false,true)){
                    val counts=RawGpu194.scan219(a,w,64,2,full,{}){i,_,_,_->check(i<bad)}
                    assertEquals(-1L,counts)
                }
            }
        }
    }
    @Test fun canceledRowStopsImmediately(){
        var last=-1
        try{
            RawGpu194.scan219(IntArray(17*255){-1},255,128,17,false,{
                if(it==8)throw InterruptedException()
            }){_,_,y,_->last=y}
            fail()
        }catch(_:InterruptedException){assertEquals(135,last)}
    }
}
