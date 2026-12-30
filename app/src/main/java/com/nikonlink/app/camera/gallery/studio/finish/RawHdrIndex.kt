package com.nikonlink.app.camera.gallery.studio.finish

/** Exact threshold index, not a histogram or sampling approximation. Each positive gain preserves
 * channel order. If a channel alone supplies eight over-white pixels its top eight prove that
 * result; otherwise every over-white pixel from that channel is represented. Union distinct pixel
 * IDs to avoid counting an RGB pixel three times. The seed max of each channel is in the union. */
internal class RawHdrIndex private constructor(private val candidates:FloatArray) {
    fun eligible(r:Double,g:Double,b:Double):Boolean {
        require(r.isFinite()&&g.isFinite()&&b.isFinite()&&r>0&&g>0&&b>0)
        var n=0;var maximum=Double.NEGATIVE_INFINITY
        for(i in candidates.indices step 3){
            val v=maxOf(candidates[i]*r,candidates[i+1]*g,candidates[i+2]*b)
            if(v>1.0)n++
            if(v>maximum)maximum=v
        }
        return n>=8&&maximum>=1.01
    }
    fun maximum(r:Double,g:Double,b:Double):Double {
        var m=Double.NEGATIVE_INFINITY
        for(i in candidates.indices step 3)m=maxOf(m,candidates[i]*r,candidates[i+1]*g,candidates[i+2]*b)
        return m
    }
    companion object {
        private fun invalid(v:Float)=v.isNaN()||v==Float.POSITIVE_INFINITY
        fun build(rgb:FloatArray,checkpoint:()->Unit={}):RawHdrIndex{
            require(rgb.isNotEmpty()&&rgb.size%3==0)
            val high=Array(3){FloatArray(8){Float.NEGATIVE_INFINITY}}
            val ids=Array(3){IntArray(8){-1}}
            for(at in rgb.indices step 3){
                if(at%6144==0)checkpoint()
                if(invalid(rgb[at])||invalid(rgb[at+1])||invalid(rgb[at+2])||
                    (rgb[at]==Float.NEGATIVE_INFINITY&&rgb[at+1]==Float.NEGATIVE_INFINITY&&rgb[at+2]==Float.NEGATIVE_INFINITY))continue
                for(c in 0..2){
                    val v=rgb[at+c]
                    val t=high[c];val ix=ids[c]
                    if(v<=t[7])continue
                    var j=7
                    while(j>0&&v>t[j-1]){t[j]=t[j-1];ix[j]=ix[j-1];j--}
                    t[j]=v;ix[j]=at
                }
            }
            val a=ids.asSequence().flatMap{it.asSequence()}.filter{it>=0}.distinct().toList()
            return RawHdrIndex(FloatArray(a.size*3){i->rgb[a[i/3]+i%3]})
        }
    }
}
