package com.nikonlink.app.camera.gallery.debir

import kotlin.math.abs
import kotlin.math.sin

/** Sensor coordinates throughout. 64 packed cells = 128 Bayer photosites.
 * One owner per spatial statistic. Every member of a Bayer quartet shares one weight.
 * Consumer must finish a row immediately and keep the whole transaction private until success.
 */
internal class DebirBandsP1(private val width: Int, private val height: Int) {
    companion object {
        const val WORDS = 443136
        private const val TILE = 64
        private const val STEP = 32
    }
    init {
        require(width in 122..65536 && height in 122..65536 && width%2==0 && height%2==0)
    }
    internal class Axis(n: Int) {
        val end = ((n+7)/8)*4 - TILE
        val steps = (end + STEP-1)/STEP
        val offset = IntArray(steps+1) { if (steps==0) 0 else 4*((it*(end/4)+steps/2)/steps) }
        val weight = Array(offset.size) { DoubleArray(TILE) }
        init {
            val sum = DoubleArray(end+TILE)
            fun fade(v: Double): Double {
                val a = sin(minOf(v,STEP.toDouble())*Math.PI/(2*STEP))
                return a*a
            }
            for ((i,start) in offset.withIndex()) for (k in 0 until TILE) {
                val a = (if (start==0) 1.0 else fade(k+.5)) *
                    (if (start==end) 1.0 else fade(TILE-k-.5))
                sum[start+k] += a
                weight[i][k] = a
            }
            for ((i,start) in offset.withIndex()) for (k in 0 until TILE)
                weight[i][k] /= sum[start+k]
        }
    }
    private val xs = Axis(width)
    private val ys = Axis(height)
    val windows = xs.offset.size * ys.offset.size
    val ringBytes = 4L*TILE*5*(width/2)
    data class Report(val calls: Int,val rows: Int,val ringBytes: Long,val maxWeightError: Float)
    /** Mutable arrays are borrowed only for the duration of the callback. Write every output. */
    fun interface Infer {
        fun predict(pass: Int,x: Int,y: Int,weight: FloatArray,history: FloatArray,
                    restored: FloatArray,moments: FloatArray)
    }
    fun run(passes: Int, guard: () -> Unit, infer: Infer, emit: (Int,FloatArray) -> Unit): Report {
        require(passes in 1..3)
        guard()
        val half = width/2
        val band = FloatArray(TILE*half*4)
        val cover = FloatArray(TILE*half)
        val line = FloatArray(width)
        val mask = FloatArray(TILE*TILE)
        val out = FloatArray(TILE*TILE*4)
        val history = FloatArray(WORDS)
        val sums = DoubleArray(WORDS)
        val stats = FloatArray(WORDS)
        var calls = 0
        var next = 0
        var worst = 0f
        repeat(passes) { pass ->
            val last = pass+1 == passes
            if (!last) sums.fill(0.0)
            for ((iy,y) in ys.offset.withIndex()) {
                for ((ix,x) in xs.offset.withIndex()) {
                    guard()
                    for (j in 0 until TILE) for (i in 0 until TILE)
                        mask[j*TILE+i] = (xs.weight[ix][i]*ys.weight[iy][j]).toFloat()
                    if (!last) stats.fill(Float.NaN)
                    out.fill(Float.NaN)
                    infer.predict(pass,2*x,2*y,mask,history,out,stats)
                    calls++
                    guard()
                    require(out.all { it.isFinite() })
                    if (!last) {
                        for (k in stats.indices) {
                            val v = stats[k]
                            require(v.isFinite())
                            sums[k] += v.toDouble()
                        }
                        continue
                    }
                    for (j in 0 until minOf(TILE,height/2-y)) {
                        guard()
                        val start = ((y+j)%TILE)*half+x
                        for (i in 0 until minOf(TILE,half-x)) {
                            val k = j*TILE+i
                            val f = mask[k]
                            val cell = start+i
                            cover[cell] += f
                            for (c in 0..3) band[cell*4+c] += f*out[c*TILE*TILE+k].coerceIn(0f,1f)
                        }
                    }
                }
                if (!last) continue
                val stop = if (iy==ys.offset.lastIndex) height/2 else ys.offset[iy+1]
                while (next < stop) {
                    val pos = next%TILE*half
                    for (i in 0 until half) {
                        val err = abs(cover[pos+i]-1f)
                        check(err < 1e-6f)
                        worst = maxOf(worst,err)
                    }
                    for (parity in 0..1) {
                        guard()
                        for (i in 0 until half) {
                            val cell = pos+i
                            val base = 4*cell+2*parity
                            line[2*i] = (band[base]/cover[cell]).coerceIn(0f,1f)
                            line[2*i+1] = (band[base+1]/cover[cell]).coerceIn(0f,1f)
                        }
                        emit(2*next+parity,line)
                    }
                    cover.fill(0f,pos,pos+half)
                    band.fill(0f,4*pos,4*(pos+half))
                    next++
                }
            }
            if (!last) for (i in history.indices)
                history[i] = sums[i].toFloat().also { require(it.isFinite()) }
        }
        guard()
        check(next*2==height && calls==windows*passes && cover.all { it==0f })
        return Report(calls,next*2,ringBytes,worst)
    }
}
