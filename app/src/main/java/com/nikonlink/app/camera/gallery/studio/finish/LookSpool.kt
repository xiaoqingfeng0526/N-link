package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.zip.CRC32
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*

/**
 * Proof only: a job-scoped spool for lossless opaque, upright post-look ARGB.
 * No full-frame bitmap and no substitute recipe. Launch via storage budget;
 * the caller retains an exact source route for a chunk that cannot be read.
 * No file signed or cached across jobs.
 */
internal class LookSpool private constructor(
    private val file:Path,private val channel:FileChannel,
    private val lock:FileLock,private val width:Int,private val height:Int,private val bandRows:Int,
    private val checkpoint:()->Unit,
):Closeable {
    private val owner=Thread.currentThread()
    private val capacity=Math.multiplyExact(Math.multiplyExact(width,minOf(bandRows,height)),4)
    private val data=ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN)
    private val checksums=IntArray(height)
    // Detached from the file, channel, direct band and all user data. Existing LE row CRCs
    // only. The witness lives for this one guide even if the backing store is discarded.
    internal class Rows148(private val width:Int,private val checksums:IntArray) {
        private var required=0
        private var complete=0
        fun expect(top:Int,end:Int) {
            if(top!=required || end<=top || end>checksums.size)throw AesRetryWholeImage()
            required=end
        }
        fun recorded(end:Int){complete=end}
        fun verify(w:Int,h:Int,top:Int,count:Int,checkpoint:()->Unit,read:(Int,IntArray)->Unit) {
            if(w!=width || h!=checksums.size || count<=0 || top !in 0..h-count)
                throw AesRetryWholeImage()
            val end=minOf(top+count,required)
            if(top>=end)return
            if(complete<end)throw AesRetryWholeImage()
            // Recovery only, at most two rows. Never retain an image or the abandoned spool.
            val line=IntArray(w)
            val bytes=ByteBuffer.allocate(Math.multiplyExact(w,4)).order(ByteOrder.LITTLE_ENDIAN)
            val words=bytes.asIntBuffer()
            val crc=CRC32()
            for(row in top until end) {
                checkpoint()
                read(row-top,line)
                words.clear()
                words.put(line)
                crc.reset()
                crc.update(bytes.array())
                if(crc.value.toInt()!=checksums[row])throw AesRetryWholeImage()
            }
        }
    }
    private var witness148:Rows148?=null
    fun expect148(top:Int,end:Int):Rows148 {
        requireOwner()
        if(sealed || top!=appended)throw AesRetryWholeImage()
        return (witness148?:Rows148(width,checksums).also{witness148=it}).also{it.expect(top,end)}
    }
    internal var span192:RawSpan192?=null
    private val checksum=CRC32()
    private fun integrity(top:Int,rows:Int,write:Boolean) {
        val start192=span192?.clock()?:0L
        val view=data.asReadOnlyBuffer()
        val stride=Math.multiplyExact(width,4)
        for(row in 0 until rows){
            checkpoint()
            val at=Math.multiplyExact(row,stride)
            view.limit(at+stride);view.position(at)
            checksum.reset();checksum.update(view)
            val got=checksum.value.toInt()
            if(write)checksums[top+row]=got
            else if(checksums[top+row]!=got)throw IOException("post-look spool checksum mismatch")
        }
        // The entire band's CRCs exist before the first channel write, even on ENOSPC.
        if(write)witness148?.recorded(top+rows)
        span192?.crc(start192,write,rows)
    }
    private var appended=0
    private var sealed=false
    private var closed=false
    var writeBytes:Long=0L;private set
    var readBytes:Long=0L;private set
    var writeBands:Int=0;private set
    var readBands:Int=0;private set
    fun append(top:Int,rows:Int,argb:IntArray) {
        requireOwner()
        check(!sealed&&top==appended)
        val n=valid(top,rows,argb)
        checkpoint()
        data.clear();data.limit(n)
        data.asIntBuffer().put(argb,0,n/4)
        integrity(top,rows,true)
        val start192=span192?.clock()?:0L
        while(data.hasRemaining()){
            checkpoint()
            val z=channel.write(data)
            if(z<=0)throw IOException("zero-progress post-look temp file write")
        }
        span192?.io(start192,true)
        writeBytes+=n;writeBands++;appended+=rows
    }
    /** Fill one direct buffer using a single reusable Java row, without a whole Java band copy. */
    fun appendRows(top:Int,rows:Int,line:IntArray,rowAt:(Int,IntArray)->Unit){
        requireOwner()
        check(!sealed&&top==appended)
        val n=validPayload(top,rows)
        require(line.size>=width)
        data.clear();data.limit(n)
        val view=data.asIntBuffer()
        for(i in 0 until rows){checkpoint();rowAt(i,line);view.put(line,0,width)}
        integrity(top,rows,true)
        val start192=span192?.clock()?:0L
        while(data.hasRemaining()){
            checkpoint()
            if(channel.write(data)<=0)throw IOException("zero-progress post-look temp file write")
        }
        span192?.io(start192,true)
        writeBytes+=n;writeBands++;appended+=rows
    }
    fun finish() {
        requireOwner();check(appended==height&&!sealed)
        checkpoint()
        if(channel.size()!=width.toLong()*height*4)throw EOFException("incomplete post-look spool")
        sealed=true
    }
    // A sealed spool lends its single direct buffer, CRC and the retired packed
    // array to one worker. Only the owner touches pending18. Join before reuse.
    private class Pending18(val top:Int,val rows:Int,val out:IntArray,val raw:Boolean,
                            val task:java.util.concurrent.Future<Boolean>)
    private var pending18:Pending18?=null
    fun queue18(pool:java.util.concurrent.ExecutorService,top:Int,rows:Int,out:IntArray,
                timed:(Long,Long)->Unit) = enqueue(pool,top,rows,out,true,timed)

    // The lossless JPEG reader previously used read(), which verifies the bytes
    // and per-row CRC without the RAW route's extra scan for opaque alpha.
    fun queueJpeg76(pool:java.util.concurrent.ExecutorService,top:Int,rows:Int,out:IntArray,
                    timed:(Long)->Unit) = enqueue(pool,top,rows,out,false){elapsed,_->timed(elapsed)}

    private fun enqueue(pool:java.util.concurrent.ExecutorService,top:Int,rows:Int,out:IntArray,raw:Boolean,
                        timed:(Long,Long)->Unit) {
        requireOwner();check(sealed&&pending18==null)
        valid(top,rows,out)
        pending18=Pending18(top,rows,out,raw,pool.submit(java.util.concurrent.Callable {
            val start=System.nanoTime()
            readVerified(top,rows,out)
            val mark=System.nanoTime()
            // No RAW caller can consume a JPEG request as an opacity result.
            val opaque=raw && opaque18(out,width*rows)
            timed(mark-start,if(raw)System.nanoTime()-mark else 0L)
            opaque
        }))
    }
    fun take18(top:Int,rows:Int,out:IntArray):Boolean? {
        requireOwner()
        val p=pending18?:return null
        val opaque=join18(p,false)
        return opaque.takeIf{p.raw&&top==p.top&&rows==p.rows&&out===p.out}
    }
    fun takeJpeg76(top:Int,rows:Int,out:IntArray):Boolean {
        requireOwner()
        val p=pending18?:return false
        join18(p,false)
        return !p.raw&&top==p.top&&rows==p.rows&&out===p.out
    }
    fun drain18(){
        requireOwner()
        pending18?.let{join18(it,true)}
    }
    private fun join18(p:Pending18,discard:Boolean):Boolean {
        var interrupted=false
        try {
            while(true)try {
                val result=p.task.get()
                if(!discard&&interrupted)throw java.util.concurrent.CancellationException("spool wait interrupted")
                return result
            }catch(e:InterruptedException){interrupted=true}
            catch(e:java.util.concurrent.ExecutionException){
                if(discard)return false
                if(interrupted)throw java.util.concurrent.CancellationException("spool wait interrupted")
                throw (e.cause?:e)
            }
        }finally{
            pending18=null
            if(interrupted)Thread.currentThread().interrupt()
        }
    }
    fun read(top:Int,rows:Int,out:IntArray) {
        requireOwner();check(sealed)
        drain18()
        readVerified(top,rows,out)
    }
    private fun readVerified(top:Int,rows:Int,out:IntArray) {
        val n=valid(top,rows,out)
        data.clear();data.limit(n)
        val start192=span192?.clock()?:0L
        var at=top.toLong()*width*4
        while(data.hasRemaining()) {
            checkpoint()
            val z=channel.read(data,at)
            if(z<=0)throw EOFException("unavailable post-look band")
            at+=z
        }
        checkpoint()
        // Don't mutate caller's buffer on an unfinished transfer.
        span192?.io(start192,false)
        data.flip();integrity(top,rows,false);data.asIntBuffer().get(out,0,n/4)
        readBytes+=n;readBands++
    }
    fun readRows(top:Int,rows:Int,line:IntArray,rowAt:(Int,IntArray)->Unit){
        drain18()
        requireOwner();check(sealed)
        val n=validPayload(top,rows)
        require(line.size>=width)
        data.clear();data.limit(n)
        val start192=span192?.clock()?:0L
        var at=top.toLong()*width*4L
        while(data.hasRemaining()){
            checkpoint()
            val z=channel.read(data,at)
            if(z<=0)throw EOFException("unavailable post-look band")
            at+=z
        }
        checkpoint()
        span192?.io(start192,false)
        data.flip();integrity(top,rows,false)
        val view=data.asIntBuffer()
        for(i in 0 until rows){checkpoint();view.get(line,0,width);rowAt(i,line)}
        readBytes+=n;readBands++
    }
    private fun validPayload(top:Int,rows:Int):Int{
        require(rows in 1..bandRows&&top in 0..(height-rows))
        return Math.multiplyExact(Math.multiplyExact(width,rows),4)
    }
    private fun valid(top:Int,rows:Int,buf:IntArray):Int {
        val n=validPayload(top,rows)
        require(buf.size>=n/4)
        return n
    }
    private fun requireOwner(){check(!closed&&owner===Thread.currentThread())}
    override fun close(){
        check(owner===Thread.currentThread())
        if(closed)return
        drain18()
        closed=true
        synchronized(filesLock) {
            active145.remove(file.toAbsolutePath().normalize())
            try{try{lock.close()}finally{channel.close()}}finally{Files.deleteIfExists(file)}
        }
    }
    companion object {
        internal fun opaque18(raw:IntArray,end:Int):Boolean {
            var alpha=-1
            var i=0
            while(i<end){alpha=alpha and raw[i];i++}
            return (alpha ushr 24)==255
        }
        private const val PREFIX="nlink-ephemeral-look-v3-"
        private val filesLock=Any()
        private val name=Regex("nlink-ephemeral-look-v3-[0-9]+[.]argb")
        // Reopening a live POSIX lock's inode and closing that fd can drop process locks.
        private val active145=HashSet<Path>()
        @Volatile private var recovered145:Path?=null
        fun recoverOnce145(root:Path){
            if(recovered145==root)return
            synchronized(filesLock){
                if(recovered145==root)return
                ShareTemp156.sweep(root)
                removeAbandoned(root)
                recovered145=root
            }
        }
        /** Only this app-owned temp schema; never remove active files or recurse. */
        fun removeAbandoned(root:Path):Int=scan145(root){Files.newDirectoryStream(root,PREFIX+"*.argb")}
        private fun scan145(root:Path,list:()->java.nio.file.DirectoryStream<Path>):Int=synchronized(filesLock){
            if(!Files.isDirectory(root,NOFOLLOW_LINKS))return@synchronized 0
            var removed=0
            try{
                list().use { all ->
                    for(path in all){
                        if(path.parent!=root||!name.matches(path.fileName.toString())||
                            path.toAbsolutePath().normalize() in active145||!Files.isRegularFile(path,NOFOLLOW_LINKS))continue
                        try{
                            val free=FileChannel.open(path,READ,WRITE).use { f ->
                                f.tryLock()?.use{true}?:false
                            }
                            if(free&&Files.deleteIfExists(path))removed++
                        }catch(_:OverlappingFileLockException){ /* live in this process */ }
                        catch(_:IOException){ /* unsupported lock or already gone: leave */ }
                    }
                }
            }catch(_:java.nio.file.DirectoryIteratorException){ /* optional sweep failed mid-list */ }
            catch(_:IOException){ /* existing pipeline remains available */ }
            removed
        }
        // App callers reserve aggregate space for concurrent RAW spools too.
        fun open(root:Path,w:Int,h:Int,band:Int,availableBudget:Long,checkpoint:()->Unit):LookSpool?{
            require(w>0&&h>0&&band>0)
            val total=Math.multiplyExact(Math.multiplyExact(w.toLong(),h.toLong()),4L)
            require(w.toLong()*minOf(h,band)*4<=Int.MAX_VALUE)
            if(total>availableBudget)return null
            checkpoint()
            return synchronized(filesLock){
                val p=Files.createTempFile(root,PREFIX,".argb")
                try {
                    val file=FileChannel.open(p,READ,WRITE)
                    try {
                        val lock=file.tryLock() ?: throw IOException("could not lock private post-look file")
                        LookSpool(p,file,lock,w,h,band,checkpoint).also{active145.add(p.toAbsolutePath().normalize())}
                    }catch(t:Throwable){file.close();throw t}
                }catch(t:Throwable){Files.deleteIfExists(p);throw t}
            }
        }
    }
}
