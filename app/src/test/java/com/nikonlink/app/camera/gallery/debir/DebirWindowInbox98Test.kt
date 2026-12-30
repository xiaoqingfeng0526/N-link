package com.nikonlink.app.camera.gallery.debir

import com.nikonlink.app.camera.gallery.debir.DebirWindowInbox98.*
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DebirWindowInbox98Test {
    private var time = 1000L
    private val box = DebirWindowInbox98 { time }
    private val key = Binding(4, "TEST-98", 100, 200, 8, ULong.MAX_VALUE)
    private val plan = Plan(key, Mode.FIXED, Purpose.SYNTHETIC_ONLY, 0, 0, 0, 262144, 100)
    private data class Part(val record: Record, val bytes: ByteArray)
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun make(i: Int, width: Int = 64, height: Int = 64, turn: Int = 6): Part {
        val stride = width * 2 + 3
        val bytes = ByteArray(stride * height - if (i == 2) 3 else 0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (r in 0 until height) {
            for (x in 0 until width) bb.putShort((100 + i * 512 + r * 2 + x % 100).toShort())
            if (bb.hasRemaining()) bb.put(0xff.toByte()).put(55.toByte()).put(11.toByte())
        }
        val frame = DebirFrame(key.groupId, i, hash(bytes), i * 2000L, 2000, 100,
            width, height, "RGGB", turn, List(4) { DebirFrame.Level(64f, 4095f) })
        return Part(Record(key, 51L+i, 77uL+i.toULong(), 5uL+i.toULong(), frame,
            4, 8, 12, stride, bytes.size.toLong(), "U16LE", nativeSequence = 71L+i), bytes)
    }
    private val parts by lazy { List(4) { make(it) } }
    private fun confirm(ps: List<Part> = parts, p: Plan = plan) = Confirmation(p, ps.map { it.record }, true)
    private fun put(t: Token, part: Part) = box.offer(t, part.record) { part.bytes.inputStream() }
    private fun feed(t: Token, ps: List<Part> = parts) {
        for ((k, i) in listOf(2, 0, 3, 1).withIndex())
            assertEquals(if (k == 3) State.AWAITING_CONFIRMATION else State.RECEIVING, put(t,ps[i]))
    }

    @Test fun reorderAndVerifyBothDirectAndReflectedWindows() {
        for (turn in 1..8) {
            val p = plan.copy(x = 4, y = 8)
            val ps = List(4) { make(it, 66, 66, turn) }
            val burst = DebirBurst(ps.map { it.record.frame })
            val r = DebirU16Reader(ps.map { DebirU16Reader.Plane(
                it.record.frame, ByteBuffer.wrap(it.bytes), it.record.strideBytes) })
            val expected = FloatArray(16384)
            burst.pack(p.x, p.y, 64, 64, expected, r)
            val t = box.begin(p)
            feed(t, ps)
            val restored = checkNotNull(box.take(t, confirm(ps.reversed(), p)))
            ps.forEach { it.bytes.fill(0) }
            val actual = FloatArray(16384)
            restored.pack(actual)
            assertArrayEquals(expected, actual, 0f)
            assertEquals(turn, restored.burst.orientation)
            assertNull(box.take(t, confirm(ps, p)))
            assertThrows(IllegalArgumentException::class.java) {
                restored.reader.read(ps[0].record.frame, 0, 8, 1, IntArray(1))
            }
        }
    }

    @Test fun duplicateMixedClockAndBadGeometryNeverRead() {
        val t = box.begin(plan)
        val row = parts.first().record
        assertEquals(State.RECEIVING, put(t, parts.first()))
        assertNull(box.take(t, confirm()))
        assertEquals(State.DUPLICATE, box.offer(t,row) { error("duplicate opened") })
        assertEquals(State.DUPLICATE, put(t,parts[1]))
        for (bad in listOf(
            row.copy(binding=key.copy(session=3)), row.copy(binding=key.copy(request=201)),
            row.copy(binding=key.copy(clockId=9)), row.copy(binding=key.copy(mediaEpoch=3uL)),
            row.copy(binding=key.copy(grant=10)), row.copy(frame=row.frame.copy(index=4)),
            row.copy(frame=row.frame.copy(groupId="stale")), row.copy(frame=row.frame.copy(cfa="BGGR")),
            row.copy(frame=row.frame.copy(timestampNs=Long.MAX_VALUE)), row.copy(storage="RAW12"),
            row.copy(strideBytes=1), row.copy(frameBytes=Long.MAX_VALUE), row.copy(validBits=10)
        )) {
            assertEquals(State.INVALID_RECORD,box.offer(box.begin(plan),bad) { error("invalid file opened") })
        }
        assertEquals(State.WINDOW_UNAVAILABLE, box.offer(box.begin(plan),make(0,height=48).record) { error("short field") })
        assertThrows(IllegalArgumentException::class.java) { box.begin(plan.copy(x=1)) }
        assertThrows(IllegalArgumentException::class.java) { box.begin(plan.copy(referenceIndex=1)) }
        val second = parts[1].record
        for (bad in listOf(
            second.copy(cropY=18),second.copy(ticket=47),second.copy(nativeSequence=2),
            second.copy(frame=second.frame.copy(exifOrientation=8)),second.copy(frame=second.frame.copy(iso=110)),
            second.copy(frame=second.frame.copy(timestampNs=1999))
        )) {
            val next = box.begin(plan)
            put(next,parts.first())
            assertEquals(State.INCONSISTENT,box.offer(next,bad) { error("inconsistent") })
        }
    }

    @Test fun badPaddingIdentityTailBitDepthAndReadFailuresAreTerminal() {
        val part = parts.first()
        val row = part.record
        val bad = part.bytes.copyOf().also { it[129]++ }
        assertEquals(State.BAD_DIGEST,box.offer(box.begin(plan),row) { bad.inputStream() })
        val t = box.begin(plan)
        put(t,part)
        val revised=parts[1].record.copy(frame=parts[1].record.frame.copy(sourceSha256=hash(bad)))
        assertEquals(State.DUPLICATE,box.offer(t,revised) { bad.inputStream() })
        for (bytes in listOf(part.bytes+1.toByte(),part.bytes.dropLast(1).toByteArray(),
            part.bytes.copyOf().also { it[1]=0x40 })) {
            assertEquals(State.INVALID_PLANE,box.offer(box.begin(plan),row) { bytes.inputStream() })
        }
        assertEquals(State.READ_FAILED,box.offer(box.begin(plan),row) { throw IOException() })
        val t2=box.begin(plan)
        assertThrows(CancellationException::class.java) { box.offer(t2,row) { throw CancellationException() } }
        assertEquals(State.CANCELLED,box.state(t2))
    }

    @Test fun noPublicationFromMissingRestoreMismatchedProofOrStaleTake(){
        for(c in listOf(
            confirm().copy(readyAndRestored=false),confirm().copy(records=confirm().records.drop(1)),
            confirm().copy(plan=plan.copy(purpose=Purpose.CAPTURE_REVIEW)),
            confirm().copy(records=confirm().records.map{it.copy(objectId=321uL)})
        )) {
            val t=box.begin(plan)
            feed(t)
            assertNull(box.take(t,c))
            assertEquals(State.UNCONFIRMED,box.state(t))
        }
        val complete=box.begin(plan)
        feed(complete)
        assertEquals(State.DUPLICATE,put(complete,parts[2]))
        assertNull(box.take(complete,confirm()))
        val good=box.begin(plan)
        feed(good)
        val win=checkNotNull(box.take(good,confirm()))
        val next=box.begin(plan)
        assertThrows(CancellationException::class.java){win.pack(FloatArray(16384))}
        assertEquals(State.STALE,box.cancel(good))
        assertEquals(State.RECEIVING,box.state(next))
    }

    @Test fun staleCallbackDuringReadCannotAlterReboundSession() {
        val old=box.begin(plan)
        val entered=CountDownLatch(1)
        val resume=CountDownLatch(1)
        val executor=Executors.newSingleThreadExecutor()
        try {
            val reply=executor.submit<State>{
                box.offer(old,parts[0].record) {
                    entered.countDown()
                    check(resume.await(5,TimeUnit.SECONDS))
                    parts[0].bytes.inputStream()
                }
            }
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            val next=box.begin(plan)
            resume.countDown()
            assertEquals(State.STALE,reply.get(5,TimeUnit.SECONDS))
            assertEquals(State.STALE,box.offer(old,parts[3].record){ error("stale opened") })
            feed(next)
            assertNotNull(box.take(next,confirm()))
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun expiresBeforeAtAndDuringProcessingAndRespectsExplicitCancel(){
        val t=box.begin(plan)
        feed(t)
        time+=99
        assertEquals(State.AWAITING_CONFIRMATION,box.state(t))
        time++
        assertNull(box.take(t,confirm()))
        assertEquals(State.TIMED_OUT,box.state(t))
        val old=box.begin(plan)
        var closed=false
        assertEquals(State.TIMED_OUT,box.offer(old,parts[0].record){
            object:ByteArrayInputStream(parts[0].bytes){
                override fun read(b:ByteArray,offset:Int,len:Int):Int{
                    time+=100
                    return super.read(b,offset,minOf(3,len))
                }
                override fun close(){closed=true;super.close()}
            }
        })
        assertTrue(closed)
        val fresh=box.begin(plan)
        feed(fresh)
        val win=checkNotNull(box.take(fresh,confirm()))
        time+=100
        assertThrows(CancellationException::class.java) { win.checkActive() }
        val next=box.begin(plan)
        assertEquals(State.CANCELLED,box.cancel(next))
        assertEquals(State.CANCELLED,box.offer(next,parts[1].record){error("opened after cancel")})
    }

    @Test fun shortAndLongRowsMatchAcrossThe64KiBBoundary() {
        val w=32780
        val p=plan.copy(x=w-64,maxFrameBytes=6L*1024*1024)
        val ps=List(4){i->
            val a=make(i,width=w)
            if(i%2==0) a else {
                val packed=ByteArray(w*2*64)
                for(y in 0 until 64) a.bytes.copyInto(packed,2*w*y,a.record.strideBytes*y,a.record.strideBytes*y+2*w)
                Part(a.record.copy(frame=a.record.frame.copy(sourceSha256=hash(packed)),
                    strideBytes=2*w,frameBytes=packed.size.toLong()),packed)
            }
        }
        val expected=FloatArray(16384)
        val r=DebirU16Reader(ps.map{DebirU16Reader.Plane(it.record.frame,ByteBuffer.wrap(it.bytes),it.record.strideBytes)})
        DebirBurst(ps.map{it.record.frame}).pack(p.x,0,64,64,expected,r)
        val t=box.begin(p)
        feed(t,ps)
        val actual=FloatArray(16384)
        checkNotNull(box.take(t,confirm(ps,p))).pack(actual)
        assertArrayEquals(expected,actual,0f)
        val bad=ps[3]
        bad.bytes[1]=0x10
        assertEquals(State.INVALID_PLANE,put(box.begin(p),bad))
    }

    @Test fun duplicateWhileInFlightAndLateExpiryCloseTheWholeGroup() {
        val t=box.begin(plan)
        assertEquals(State.DUPLICATE,box.offer(t,parts[0].record){
            assertEquals(State.DUPLICATE,box.offer(t,parts[0].record){error("duplicate reader")})
            parts[0].bytes.inputStream()
        })
        assertNull(box.take(t,confirm()))
        val t2=box.begin(plan)
        time+=10
        assertEquals(State.RECEIVING,put(t2,parts[0]))
        time--
        assertEquals(State.TIMED_OUT,box.state(t2))
        val t3=box.begin(plan)
        assertEquals(State.TIMED_OUT,box.offer(t3,parts[0].record){
            object:ByteArrayInputStream(parts[0].bytes) {
                override fun close() { time+=100;super.close() }
            }
        })
    }

    @Test fun signedStorageAndLowBitDepthBoundsAreIndependentOfBlackLevel() {
        for(bits in listOf(7,8,16)){
            val bytes=ByteArray(8192)
            val max=(1 shl bits)-1
            val bb=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            repeat(4096){bb.putShort(max.toShort())}
            val a=parts[0].record
            val row=a.copy(frame=a.frame.copy(sourceSha256=hash(bytes), levels=List(4){DebirFrame.Level(0f,max.toFloat())}),
                strideBytes=128,frameBytes=8192,validBits=bits)
            assertEquals(State.RECEIVING,box.offer(box.begin(plan),row){bytes.inputStream()})
            if(bits<16){
                bb.putShort(0,(max+1).toShort())
                assertEquals(State.INVALID_PLANE,box.offer(box.begin(plan),row){bytes.inputStream()})
            }
        }
    }

    @Test fun compensationNeedsMeasuredGainAndSupportsShortReads() {
        val p=plan.copy(mode=Mode.COMPENSATED)
        val ps=parts.mapIndexed { i,a->a.copy(record=a.record.copy(effectiveGain=1.1+i,
            frame=a.record.frame.copy(iso=100+200*i))) }
        assertEquals(State.INVALID_RECORD,put(box.begin(p),parts[0]))
        assertEquals(State.INVALID_RECORD,put(box.begin(p),ps[0].copy(record=ps[0].record.copy(effectiveGain=Double.NaN))))
        val t=box.begin(p)
        for(a in ps) box.offer(t,a.record){
            object:ByteArrayInputStream(a.bytes){
                override fun read(b:ByteArray,offset:Int,len:Int)=super.read(b,offset,minOf(len,17))
            }
        }
        assertNotNull(box.take(t,confirm(ps,p)))
    }
}
