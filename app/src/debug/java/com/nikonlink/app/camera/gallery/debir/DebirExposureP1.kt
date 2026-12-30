package com.nikonlink.app.camera.gallery.debir

import kotlin.math.ln

/** Diagnostics on a caller-identified static target only. No gain correction or pass threshold. */
internal object DebirExposureP1 {
    data class Roi(val x: Int, val y: Int, val width: Int, val height: Int)
    data class Sample(val product: Double?, val means: List<Double?>, val evFromReference: List<Double?>,
                      val below: List<Int>, val saturated: List<Int>)
    data class Report(val commonCounts: List<Int>,val samples: List<Sample>)
    fun measure(input: DebirReceive54.Input, roi: Roi): Report {
        val (x,y,w,h) = roi
        require(w in 2..8192 && h in 2..8192 && x in 0..input.burst.width-w && y in 0..input.burst.height-h)
        val rows = Array(4) { IntArray(w) }
        val sums = Array(4) { DoubleArray(4) }
        val below = Array(4) { IntArray(4) }
        val sat = Array(4) { IntArray(4) }
        val count = IntArray(4)
        val records = input.batch.ordered.map { it.record }
        for (j in y until y+h) {
            input.guard()
            for (f in 0..3) check(input.reader.read(records[f].frame,x,j,w,rows[f]) == w)
            for (i in 0 until w) {
                val phase = j%2*2+(x+i)%2
                var common = true
                for (f in 0..3) {
                    val v = rows[f][i]
                    val l = records[f].frame.levels[phase]
                    if (v < l.black) below[f][phase]++
                    if (v >= l.white) sat[f][phase]++
                    if (v <= l.black || v >= l.white) common = false
                }
                if (common) {
                    count[phase]++
                    for (f in 0..3) {
                        val l = records[f].frame.levels[phase]
                        sums[f][phase] += (rows[f][i]-l.black.toDouble())/(l.white.toDouble()-l.black)
                    }
                }
            }
        }
        input.guard()
        return Report(count.toList(),List(4) { f ->
            val means = List(4) { c -> if (count[c]==0) null else sums[f][c]/count[c] }
            val ev = List(4) { c -> if (count[c]==0) null else ln(sums[f][c]/sums[0][c])/ln(2.0) }
            Sample(input.batch.products[f],means,ev,below[f].toList(),sat[f].toList())
        })
    }
}
