package com.nikonlink.app.camera.liveview.video

import java.io.File

/** QA-only observation of actual AVC callback arrival, on the Android monotonic clock. */
internal object Review04Avc {
    @Volatile private var live:Run?=null
    fun begin(){check(live==null);live=Run(System.nanoTime())}
    fun pending()=live!=null
    fun offer(id:Long){live?.source(0,id,System.nanoTime())}
    fun accept(id:Long,n:Long){live?.source(1,id,n)}
    fun decoded(id:Long){live?.source(2,id,System.nanoTime())}
    fun reject(id:Long,sourceSequence:Long,why:String){live?.reject(id,sourceSequence,System.nanoTime(),why)}
    fun queueReturned(id:Long,success:Boolean){live?.queue(id,System.nanoTime(),success)}
    fun drawn(id:Long,accepted:Long,n:Long,phase:String){live?.callback(id,accepted,n,phase)}
    fun event(name:String){live?.marker(System.nanoTime(),name)}
    fun end(file:File):String {
        val active=live?:return "no-window"
        live=null
        return active.finish(file)
    }
    private data class Gap(val at:Long,val prior:Long,val id:Long,val oldId:Long,
        val offered:Long,val accepted:Long,val decoded:Long,val pts0:Long,val pts1:Long,val pts2:Long,val phase:String,
        val sameAccepted:Long,val sameDecoded:Long,val priorAccepted:Long,val priorDecoded:Long)
    private data class Reject(val pts:Long,val sourceSequence:Long,val now:Long,val reason:String)
    private class Run(val zero:Long) {
        private val buckets=Array(2500){IntArray(5)}
        private val gaps=ArrayList<Gap>()
        private val marks=ArrayList<Pair<Long,String>>()
        private val boundaries=ArrayList<Pair<Long,String>>()
        private var markerOverflow=0
        private var boundaryOverflow=0
        private fun orderedMarks()=(marks+boundaries).sortedBy{it.first}
        private val rejects=ArrayList<Reject>()
        private var rejectedCount=0
        private val latency=LongArray(86_000)
        private val intervals=LongArray(86_000)
        private val sequences=Array(6){LongArray(86_000)}
        private val sequenceNanos=Array(6){LongArray(86_000)}
        private val reportedAccept=LongArray(86_000)
        private val reportedDequeue=LongArray(86_000)
        private val itemCounts=IntArray(6)
        private var intervalCount=0
        private var at100=0L;private var at200=0L;private var at1000=0L
        private fun sequence(kind:Int,id:Long,now:Long):Int{
            val i=itemCounts[kind]++
            if(i<sequences[kind].size){sequences[kind][i]=id;sequenceNanos[kind][i]=now}
            return i
        }
        private val seen=LongArray(3);private val pts=LongArray(3){Long.MIN_VALUE}
        // Callback already carries the exact accepted timestamp before this observer.
        // Pair it with the exact output dequeue ID. Collisions/unknowns stay explicitly missing.
        private val outputKeys=LongArray(2048){Long.MIN_VALUE}
        private val outputNs=LongArray(outputKeys.size)
        private fun outputSlot(id:Long) = ((id xor (id ushr 32)).toInt() * -1640531527).ushr(21)
        private var paired=0
        private var oldAccepted=0L
        private var oldDecoded=0L
        private var size=0;private var unmatched=0;private var dropped=0;private var outOfRange=0
        private var first=0L;private var previous=0L;private var priorId=Long.MIN_VALUE;private var worst=0L
        private var closed=false
        private fun count(now:Long,kind:Int){
            val sec=(now-zero)/1_000_000_000L
            if(sec in 0 until buckets.size.toLong())buckets[sec.toInt()][kind]++ else outOfRange++
        }
        @Synchronized fun source(kind:Int,id:Long,now:Long){
            if(closed)return
            pts[kind]=id;seen[kind]=now;count(now,kind);sequence(kind,id,now)
            if(kind==2){
                val slot=outputSlot(id)
                outputKeys[slot]=id;outputNs[slot]=now
            }
        }
        @Synchronized fun queue(id:Long,now:Long,success:Boolean){
            if(!closed)sequence(if(success)4 else 5,id,now)
        }
        @Synchronized fun reject(pts:Long,seq:Long,now:Long,why:String){
            if(closed)return
            rejectedCount++
            if(rejects.size<4096)rejects.add(Reject(pts,seq,now,why))
        }
        @Synchronized fun marker(now:Long,name:String){
            if(closed)return
            val clean=name.replace('\t',' ').replace('\n',' ').take(340)
            val important=clean.startsWith("timed-")||clean.startsWith("timing09Bridge")||clean.startsWith("workload-")
            if(important){
                if(boundaries.size<128)boundaries.add(now to clean) else boundaryOverflow++
            }else if(marks.size<256)marks.add(now to clean) else markerOverflow++
        }
        @Synchronized fun callback(id:Long,accepted:Long,now:Long,phase:String){
            if(closed)return
            if(first==0L)first=now
            count(now,3);val index=sequence(3,id,now)
            val sameAccepted=accepted.takeIf{it in 1..now}?:0L
            val slot=outputSlot(id)
            val sameDecoded=if(outputKeys[slot]==id){
                outputKeys[slot]=Long.MIN_VALUE
                outputNs[slot].takeIf{it in zero..now&&(sameAccepted==0L||it>=sameAccepted)}?:0L
            }else 0L
            if(index<reportedAccept.size){reportedAccept[index]=sameAccepted;reportedDequeue[index]=sameDecoded}
            if(sameAccepted!=0L&&sameDecoded!=0L)paired++
            if(sameAccepted!=0L) { if(size<latency.size)latency[size]=now-sameAccepted;size++ } else unmatched++
            if(previous!=0L&&now>=previous){
                val span=now-previous
                worst=maxOf(worst,span)
                if(intervalCount<intervals.size)intervals[intervalCount]=span
                intervalCount++
                if(span>=200_000_000)at200++
                if(span>=1_000_000_000)at1000++
                if(span>=100_000_000){
                    at100++
                    count(now,4)
                    if(gaps.size<25_000)gaps.add(Gap(now,previous,id,priorId,seen[0],seen[1],seen[2],
                        pts[0],pts[1],pts[2],phase,sameAccepted,sameDecoded,oldAccepted,oldDecoded))else dropped++
                }
            }
            previous=now;priorId=id;oldAccepted=sameAccepted;oldDecoded=sameDecoded
        }
        @Synchronized fun finish(file:File):String{
            closed=true;val ending=System.nanoTime()
            val sorted=latency.copyOf(minOf(size,latency.size)).also{it.sort()}
            val gapSorted=intervals.copyOf(minOf(intervalCount,intervals.size)).also{it.sort()}
            fun q(a:LongArray,p:Double)=if(a.isEmpty())0.0 else a[(a.lastIndex*p).toInt()]/1e6
            fun unique(i:Int):LongArray{
                val seq=sequences[i].copyOf(minOf(itemCounts[i],sequences[i].size)).also{it.sort()}
                var n=0
                for(k in seq.indices)if(k==0||seq[k]!=seq[k-1])seq[n++]=seq[k]
                return seq.copyOf(n)
            }
            fun notIn(left:LongArray,right:LongArray):Int{
                var j=0;var missing=0
                for(id in left){while(j<right.size&&right[j]<id)j++;if(j>=right.size||right[j]!=id)missing++}
                return missing
            }
            val u=Array(6,::unique)
            fun rel(x:Long)=if(x==0L)"" else ((x-zero)/1e6).toString()
            file.bufferedWriter().use{out->
                out.appendLine("gap columns: now_ms, gap_ms, callback_pts, prior_pts, offer_ms, accept_ms, dequeue_ms, offer_pts, accept_pts, dequeue_pts, sampled_phase, matched_accept_ms, matched_dequeue_ms, prior_matched_accept_ms, prior_matched_dequeue_ms")
                out.appendLine("second columns: index, offered, accepted, dequeued, callbacks, gaps >=100ms")
                for(g in gaps)out.appendLine(listOf("gap",rel(g.at),(g.at-g.prior)/1e6,g.id,g.oldId,rel(g.offered),
                    rel(g.accepted),rel(g.decoded),g.pts0,g.pts1,g.pts2,g.phase,rel(g.sameAccepted),rel(g.sameDecoded),
                    rel(g.priorAccepted),rel(g.priorDecoded)).joinToString("\t"))
                for((at,label) in orderedMarks())out.appendLine("event\t"+rel(at)+"\t"+label)
                for(i in 0..minOf(((ending-zero)/1_000_000_000L).toInt(),buckets.lastIndex))
                    out.appendLine("second\t"+i+"\t"+buckets[i].joinToString("\t"))
            }
            val frameFile=File(file.parentFile,file.nameWithoutExtension+"-frames.tsv")
            // Full raw events, but no row formatting or writing ever on the video thread.
            frameFile.bufferedWriter(bufferSize=65536).use {out->
                out.appendLine("clock\tSystem.nanoTime\tzero_ns\t"+zero+"\tend_ns\t"+ending)
                out.appendLine("columns\ttype\tsequence_index\tpts_us\tmonotonic_ns\tmatched_accepted_ns\tmatched_dequeued_ns")
                // A=pre-call submission attempt (existing latency anchor);
                // Q=queueInputBuffer really returned success; F=it threw before acceptance.
                val events=arrayOf("O","A","D","C","Q","F")
                for(kind in events.indices){
                    out.appendLine("count\t"+events[kind]+"\t"+itemCounts[kind]+"\t"+minOf(itemCounts[kind],sequences[kind].size))
                    for(i in 0 until minOf(itemCounts[kind],sequences[kind].size)){
                        out.append(events[kind]).append('\t').append(i.toString()).append('\t')
                            .append(sequences[kind][i].toString()).append('\t').append(sequenceNanos[kind][i].toString())
                        if(kind==3)out.append('\t').append(reportedAccept[i].toString()).append('\t')
                            .append(reportedDequeue[i].toString())
                        out.appendLine()
                    }
                }
                out.appendLine("drop-columns\tpts_us\tsource_seq_or_zero\tmonotonic_ns\treason")
                for(row in rejects)out.appendLine("drop\t"+row.pts+"\t"+row.sourceSequence+"\t"+row.now+"\t"+row.reason)
                for((at,label) in orderedMarks())out.appendLine("marker\t"+at+"\t"+label)
            }
            val active=if(first!=0L&&previous>=first)(previous-first)/1e6 else 0.0
            return "timeline="+file.name+" frameTimeline="+frameFile.name+" activeCallbackSpanMs="+active+" totalWallMs="+(ending-zero)/1e6+
                " markerOverflow="+markerOverflow+" boundaryOverflow="+boundaryOverflow+
                " gaps="+gaps.size+" gapOverflow="+dropped+" bucketOverflow="+outOfRange+" unmatchedCallback="+unmatched+
                " acceptedToCallbackP95Ms="+q(sorted,.95)+" acceptedToCallbackP99Ms="+q(sorted,.99)+
                " latencyOverflow="+(size-sorted.size)+" worstGapMs="+worst/1e6+
                " gapP95Ms="+q(gapSorted,.95)+" gapP99Ms="+q(gapSorted,.99)+" gapSampleOverflow="+(intervalCount-gapSorted.size)+
                " gaps100="+at100+" gaps200="+at200+" gaps1000="+at1000+
                " uniqueOffered="+u[0].size+" uniqueAccepted="+u[1].size+" uniqueDequeued="+u[2].size+" uniqueRendered="+u[3].size+
                " offeredNotAccepted="+notIn(u[0],u[1])+" acceptedWithoutCallback="+notIn(u[1],u[3])+
                " callbackWithoutInWindowAccept="+notIn(u[3],u[1])+
                " uniqueCodecQueueReturned="+u[4].size+" uniqueCodecQueueFailed="+u[5].size+
                " codecQueuedWithoutCallback="+notIn(u[4],u[3])+
                " preCallWithoutQueueReturn="+notIn(u[1],u[4])+
                " ptsCapacityOverflow="+itemCounts.indices.sumOf{(itemCounts[it]-sequences[it].size).coerceAtLeast(0)}+
                " dropDiagnostic="+rejectedCount+" dropDiagnosticOverflow="+(rejectedCount-rejects.size)+
                " samePtsAcceptedDequeuedRendered="+paired
        }
    }
}
