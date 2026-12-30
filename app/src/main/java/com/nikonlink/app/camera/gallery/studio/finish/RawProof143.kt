package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.atomic.AtomicLong

/**
 * One synchronous publish attempt, anonymous and Preview-only. Not ExportPerf.Trace:
 * installing a Trace would change production render eligibility and warmup policy.
 * No task, image, name, URI, model, exception or hash is ever passed to the logger.
 */
internal class RawProof143 {
    private val ordinal=counter.incrementAndGet()
    private val start=System.nanoTime()
    private var prepareNs=0L
    private var bindStart=0L
    private var bindNs=0L
    private var requested=false
    private var hot=-1
    private var seed=0
    private var transfer=0
    private var admit=0
    private var kept=0
    private var bind=0
    private var reuse=0
    private var empty=0
    private var fresh=0
    private var retry=0

    fun supplier(){requested=true}
    fun seed(){seed++}
    fun transfer(){transfer++}
    fun admit(){admit++}
    fun prepared(held:Boolean){
        hot=if(requested)0 else 1
        kept=if(held)1 else 0
        prepareNs=System.nanoTime()-start
    }
    fun beginBind(){bind++;bindStart=System.nanoTime()}
    private fun finishBind(){bindNs+=System.nanoTime()-bindStart}
    fun borrowed(){reuse++;finishBind()}
    fun copiedEmpty(){empty++;finishBind()}
    fun preparedAgain(){fresh++;finishBind()}
    fun retry(){retry++}

    fun summary(done:Boolean):String {
        val refused=if(seed>0)fresh else 0
        return "PROOF143 v=1 ordinal=$ordinal done="+(if(done)1 else 0)+
            " hot=$hot seed=$seed transfer=$transfer admit=$admit kept=$kept bind=$bind"+
            " reuse=$reuse empty=$empty fresh=$fresh refused=$refused retry=$retry"+
            " prepareNs=$prepareNs bindNs=$bindNs totalNs="+(System.nanoTime()-start)
    }
    private companion object { val counter=AtomicLong() }
}
