package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest

/** A decoder may repeatedly open and close the NEF. Never rely on a POSIX lock
 * on that same inode. Hold one independent, shared gate fd per process/directory.
 * Only creation and release use our monitor; streams and renders run concurrently. */
internal class RawLease157 private constructor(
    val file:File, private val group:Group
):Closeable {
    @Volatile private var closed=false
    val isOpen get()=!closed && group.lock.isValid
    override fun close() {
        synchronized(groups) {
            if(closed)return
            closed=true
            try { file.delete() } finally { group.release() }
        }
    }

    /** One non-buffered write per bucket, even if a provider returns tiny reads. */
    fun copy(cache:File,input:InputStream,limit:Long,hash:MessageDigest,checkpoint:()->Unit):Long {
        require(limit in 1..MAX_BYTES)
        check(isOpen)
        var total=0L
        val data=ByteArray(128*1024)
        val bytes=ByteBuffer.wrap(data)
        FileChannel.open(file.toPath(),WRITE,NOFOLLOW_LINKS).use { sink ->
            check(sink.size()==0L)
            while(true){
                var count=0
                while(count<data.size){
                    checkpoint()
                    val n=input.read(data,count,data.size-count)
                    if(n==-1)break
                    if(n !in 1..data.size-count)throw IOException("source copy made no progress")
                    count+=n
                    if(total+count>limit)throw IOException("stable RAW copy exceeds current bounded scratch budget")
                }
                if(count==0)break
                checkpoint()
                GuidedBandTone.claimRaw157(cache,count)
                try {
                    bytes.clear();bytes.limit(count)
                    while(bytes.hasRemaining()){
                        if(sink.write(bytes)<=0)throw IOException("owned RAW snapshot write made no progress")
                    }
                }finally{ GuidedBandTone.releaseShare156(count.toLong()) }
                hash.update(data,0,count)
                total+=count
                if(count<data.size)break
            }
        }
        checkpoint()
        if(GuidedBandTone.rawRoom157(cache)<0L)throw IOException("insufficient RAW reserve")
        return total
    }

    private class Group(val root:Path,val channel:FileChannel,val lock:FileLock){
        var owners=0
        fun release(){
            if(--owners==0){
                groups.remove(root)
                channel.close()
            }
        }
    }

    companion object {
        const val MAX_BYTES=256L*1024*1024
        private val groups=mutableMapOf<Path,Group>()
        private var swept:Path?=null
        private val owned=Regex("nlink-job-immutable-[0-9]+[.]nef")

        // Legacy snapshots may only have a data lock. Preserve that check and
        // keep exactly the old root, pattern and no-symlink requirement.
        private fun reclaim(root:Path):Int {
            var removed=0
            try{
                Files.newDirectoryStream(root,"nlink-job-immutable-*.nef").use { files ->
                    for(path in files){
                        if(!owned.matches(path.fileName.toString())||!Files.isRegularFile(path,NOFOLLOW_LINKS))continue
                        try {
                            FileChannel.open(path,WRITE,NOFOLLOW_LINKS).use{ ch->
                                ch.tryLock()?.use { if(Files.deleteIfExists(path))removed++ }
                            }
                        }catch(_:IOException){}catch(_:OverlappingFileLockException){}
                    }
                }
            }catch(_:DirectoryIteratorException){}catch(_:IOException){}
            return removed
        }

        // Caller holds groups. Never even open the gate inode twice in one process:
        // closing the spare descriptor could release every other ticket's locks.
        private fun first(root:Path,onClean:(Int)->Unit):Group? {
            val gate=root.resolve(".nlink-job-snapshot12.guard")
            val channel=FileChannel.open(gate,CREATE,READ,WRITE,NOFOLLOW_LINKS)
            var retained=false
            try{
                if(swept!=root)channel.tryLock()?.use {
                    val removed=reclaim(root)
                    swept=root
                    if(removed>0)onClean(removed)
                }
                val lock=channel.tryLock(0L,Long.MAX_VALUE,true)?:return null
                val result=Group(root,channel,lock)
                groups[root]=result
                retained=true
                return result
            }finally{if(!retained)channel.close()}
        }

        fun open(cache:File,onClean:(Int)->Unit):RawLease157?=synchronized(groups) {
            try{
                if(!Files.isDirectory(cache.toPath(),NOFOLLOW_LINKS))return@synchronized null
                val root=cache.canonicalFile.toPath()
                val group=groups[root]?:first(root,onClean)?:return@synchronized null
                group.owners++
                var keep=false
                try{
                    if(!group.lock.isValid)return@synchronized null
                    val file=File.createTempFile("nlink-job-immutable-",".nef",root.toFile())
                    val result=RawLease157(file,group)
                    keep=true
                    result
                }finally{if(!keep)group.release()}
            }catch(_:IOException){null}
            catch(_:OverlappingFileLockException){null}
        }
    }
}
