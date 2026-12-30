package com.nikonlink.app.camera.liveview.video

/** V1 uses one reference slice and in-band parameter sets, progressive constrained baseline.
 * This validates the transport contract; MediaCodec remains responsible for AVC decoding. */
internal class LxSets private constructor(val sps:ByteArray,val pps:ByteArray,val ppsId:Int,val frameBits:Int,val qp:Int,val deblock:Boolean){
    private var frame=0
    companion object {
        fun inspect(m:LxMode,a:LxPacket,old:LxSets?,waiting:Boolean):LxSets? {
            val d=a.data
            var next=prefix(d,0,a.length)
            require(next in 3..4)
            var sets=old;var start=true;var frameBits=0
            var sps:ByteArray?=null
            var spsId=-1
            var expect=if(a.key) 7 else 1
            while(next>=0) {
                val pos=next
                next=prefix(d,pos,a.length)
                var end=if(next<0) a.length else next-3
                while(end>pos && d[end-1].toInt()==0) end--
                require(end-pos>=2)
                val unit=d[pos].toInt() and 255
                if(start && unit==9) {
                    require(end-pos==2 && d[pos+1].toInt() and 31 == 16)
                    start=false
                    continue
                }
                start=false
                require(unit in 32..127 && (unit and 31)==expect) {"unexpected NAL"}
                val r=Bits(d,pos+1,end)
                when(expect) {
                    7->{
                        require(end-pos<=257 && r.read(8)==66 && (r.read(8) and 0x43)==0x40 && r.read(8)==m.levelIdc)
                        spsId=r.ue(31)
                        frameBits=4+r.ue(12)
                        require(r.ue()==2 && r.ue()==1 && r.read(1)==0)
                        val w=(1+r.ue(239))*16
                        val h=(1+r.ue(134))*16
                        require(r.read(1)==1) {"interlaced"}
                        r.read(1)
                        var right=0;var bottom=0
                        if(r.read(1)==1){
                            require(r.ue()==0);right=2*r.ue(7)
                            require(r.ue()==0);bottom=2*r.ue(7)
                        }
                        require(w==m.codedWidth && h==m.codedHeight && w-right==m.width && h-bottom==m.height){"SPS size"}
                        r.vui()
                        r.tail()
                        sps=d.copyOfRange(pos,end)
                        expect=8
                    }
                    8->{
                        val ppsId=r.ue(255)
                        require(end-pos<=257 && r.ue(31)==spsId && r.read(2)==0)
                        require(r.ue()==0 && r.ue()==0 && r.ue()==0 && r.read(3)==0)
                        val qp=26+r.se()
                        require(qp in 0..51 && (26+r.se()) in 0..51 && r.se() in -12..12)
                        val deblock=r.read(1)!=0
                        r.read(1);require(r.read(1)==0)
                        r.tail()
                        val pps=d.copyOfRange(pos,end)
                        require(old==null || (sps.contentEquals(old.sps) && pps.contentEquals(old.pps))){"parameter sets changed"}
                        sets=LxSets(checkNotNull(sps),pps,ppsId,frameBits,qp,deblock)
                        expect=5
                    }
                    1,5->{
                        require(r.ue()==0 && r.ue(9)%5==if(a.key) 2 else 0){"expected single I/P slice"}
                        val id=r.ue(255)
                        require(sets==null || sets.ppsId==id)
                        if(sets!=null && (!waiting || a.key)) {
                            val frame=r.read(sets.frameBits)
                            if(a.key) {
                                require(frame==0);r.ue(65535)
                                r.read(1);require(r.read(1)==0)
                            } else {
                                require(frame==((sets.frame+1) and ((1 shl sets.frameBits)-1)))
                                if(r.read(1)!=0)require(r.ue()==0)
                                require(r.read(2)==0)
                            }
                            sets.frame=frame
                            require((sets.qp+r.se()) in 0..51)
                            if(sets.deblock && r.ue(2)!=1)require(r.se() in -6..6 && r.se() in -6..6)
                            require(r.remaining()>8)
                        }
                        expect=-1
                    }
                }
            }
            require(expect==-1)
            return sets
        }
        private fun prefix(d:ByteArray,start:Int,n:Int):Int {
            var i=start+2
            while(i<n){
                if(d[i].toInt()==1 && d[i-1].toInt()==0 && d[i-2].toInt()==0)return i+1
                i++
            }
            return -1
        }
    }
    private class Bits(private val bytes:ByteArray,private var p:Int,private val end:Int) {
        private var zeros=0;private var x=0;private var left=0
        fun read(n:Int):Int{
            var code=0
            repeat(n){
                if(left==0){
                    require(p<end)
                    if(zeros>=2 && bytes[p].toInt()==3) {p++;require(p<end);zeros=0}
                    x=bytes[p++].toInt() and 255
                    zeros=if(x==0) zeros+1 else 0;left=8
                }
                code=(code shl 1) or ((x ushr --left) and 1)
            }
            return code
        }
        fun se():Int { val n=ue(2048);return if(n%2==1)(n+1)/2 else -n/2 }
        fun remaining()=left+(end-p)*8
        fun tail(){val n=remaining();require(n in 1..8 && read(n)==(1 shl (n-1)))}
        fun vui(){
            require(read(1)==1)
            if(read(1)==1) {
                val sar=read(8)
                if(sar==255) { val w=read(16);require(w>0 && w==read(16)) }
                else require(sar in 0..1)
            }
            if(read(1)==1) read(1)
            if(read(1)==1) {read(4);if(read(1)==1) read(24)}
            if(read(1)==1){ue(5);ue(5)}
            if(read(1)==1){require(read(32)!=0 && read(32)!=0);read(1)}
            require(read(2)==0)
            read(1);require(read(1)==1)
            read(1);repeat(4){ue(16)}
            require(ue()==0 && ue()==1)
        }
        fun ue(limit:Int=Int.MAX_VALUE):Int{
            var n=0
            while(read(1)==0){n++;require(n<=30)}
            return ((1 shl n)-1+read(n)).also{require(it<=limit)}
        }
    }
}
