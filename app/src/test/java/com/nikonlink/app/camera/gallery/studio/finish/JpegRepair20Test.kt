package com.nikonlink.app.camera.gallery.studio.finish
import java.util.concurrent.*
import org.junit.Test

class JpegRepair20Test {
    @Test fun orderedCoverageAndNoDuplicateFeeds(){
        var total=0
        for(rows in listOf(8,64,96,128))for(h in listOf(7,191,1279,4000,8256,8271))for(pad in listOf(0,9,97,253,345)){
            fun needed(y:Int)=ExactJpegRows11.needed(maxOf(y-pad,0),minOf(y+rows+pad,h),h,rows).toList()
            val cache=mutableSetOf<Int>()
            val fed=mutableListOf<Int>()
            var issued=0
            JpegRepair20<Int>({}, {error("unconsumed")}).use{slot->
                for(y in 0 until h step rows){
                    val now=needed(y)
                    cache.retainAll(now.toSet())
                    for(k in now)if(cache.add(k)){
                        val n=minOf(rows,h-k)
                        val got=slot.take(k,n)?:k
                        check(got==k)
                        fed.add(got)
                    }
                    if(y+rows<h){
                        val k=needed(y+rows).singleOrNull{it !in cache}
                        if(k!=null){
                            slot.offer(k,minOf(h-k,rows),true){k}
                            check(k !in cache)
                            issued++
                        }
                    }
                    check(slot.post{true})
                }
                check(slot.empty)
            }
            check(fed==(0 until h step rows).toList())
            if(h==8256&&rows==96&&pad==253)check(issued==82&&fed.size==86)
            total++
        }
        check(total==120)
    }

    @Test fun overlappingFailureInterruptAndCancellation(){
        val owner=Thread.currentThread()
        val lane=Executors.newSingleThreadExecutor()
        var disposed=0
        val begun=CountDownLatch(1)
        val complete=CountDownLatch(1)
        try{
            JpegRepair20<Int>({}, {disposed++}).use{q->
                q.offer(384,96,true){
                    val worker=Thread.currentThread()
                    check(worker!==owner)
                    begun.countDown()
                    check(complete.await(2,TimeUnit.SECONDS))
                    lane.submit(Callable{
                        check(Thread.currentThread()!==worker)
                        123
                    }).get(2,TimeUnit.SECONDS)
                }
                check(!q.post{check(begun.await(2,TimeUnit.SECONDS));complete.countDown();false})
                check(runCatching{q.offer(480,96,true){0}}.isFailure)
                check(runCatching{q.take(480,96)}.isFailure)
                check(q.take(384,96)==123&&q.overlapNs>0L)
                q.offer(480,31,false){check(Thread.currentThread()===owner);42}
                check(q.take(480,31)==42&&q.overlapNs==0L)
                q.offer(576,96,true){throw IllegalArgumentException("worker")}
                check(runCatching{q.take(576,96)}.exceptionOrNull() is IllegalArgumentException)
                q.offer(672,96,true){Thread.sleep(20);9}
                owner.interrupt()
                check(runCatching{q.take(672,96)}.exceptionOrNull() is InterruptedException)
            }
            check(Thread.interrupted()&&disposed==1)
            var cancelled=false
            JpegRepair20<Int>({if(cancelled)throw CancellationException()},{disposed++}).use{q->
                q.offer(0,1,true){Thread.sleep(8);5}
                cancelled=true
                check(runCatching{q.take(0,1)}.exceptionOrNull() is CancellationException)
            }
            check(disposed==2)
        }finally{lane.shutdownNow()}
    }

    @Test fun pressureDefersOnlyOneBandAndMissingGpuIsTerminal(){
        val decisions=listOf(true,false,true).map { ok->
            RepairDisposition20.afterEvaluate(true){ok}
        }
        check(decisions==listOf(RepairDisposition20.OVERLAP,RepairDisposition20.SERIAL,RepairDisposition20.OVERLAP))
        check(RepairDisposition20.afterEvaluate(false){error("must not poll pressure")}==RepairDisposition20.STOP)
        val worker=Thread.currentThread()
        JpegRepair20<Int>({}, {error("unexpected unreleased work")}).use { slot->
            for((i,mode) in decisions.withIndex()){
                val parallel=mode==RepairDisposition20.OVERLAP
                slot.offer(i,1,parallel){
                    check((Thread.currentThread()!==worker)==parallel)
                    i
                }
                check(slot.post{true})
                check(slot.take(i,1)==i)
            }
        }
    }
}
