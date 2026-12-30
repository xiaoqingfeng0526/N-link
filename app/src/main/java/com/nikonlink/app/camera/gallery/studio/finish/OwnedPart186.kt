package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.*
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.WRITE
import java.util.concurrent.atomic.AtomicBoolean

/** Single-use lease, only for completed private USB NEFs. Never adopt a public path or a recipe source. */
internal class OwnedPart186 private constructor(
    private val owner:TransferTask, private val part:File, private val original:Stamp,
    private val valid:()->Boolean, private val fs:Fs
) {
    internal data class Stamp(val dev:Long,val ino:Long,val n:Long,val size:Long,
        val sec:Long,val ns:Long,val changeSec:Long,val changeNs:Long)
    internal open class Fs {
        open fun stamp(file:File):Stamp? {
            val s=android.system.Os.lstat(file.path)
            if(!android.system.OsConstants.S_ISREG(s.st_mode) || s.st_ino==0L)return null
            return Stamp(s.st_dev,s.st_ino,s.st_nlink,s.st_size,s.st_mtim.tv_sec,s.st_mtim.tv_nsec,
                s.st_ctim.tv_sec,s.st_ctim.tv_nsec)
        }
        open fun link(target:File,src:File){Files.createLink(target.toPath(),src.toPath())}
    }

    private val reservation=owner.part185
    private fun detach() {
        if(owner.tempFile===part && owner.part185===reservation){
            owner.part185=null
            owner.tempFile=null
        }
    }
    private inline fun verifyBytes(test:()->Boolean) {
        try { check(test()){"USB 收片在移交时变化，请重试"} }
        catch(e:Exception) {
            // Never let runTask's retry treat a rejected full-length path as complete.
            // A mismatched inode does not belong to us. Leave the file untouched.
            detach()
            throw e
        }
    }
    private val used=AtomicBoolean()
    private var linked:Stamp?=null
    var retired=false
        private set

    /** Never open an existing caller-supplied destination. EXDEV/EPERM still use journal copy + sync. */
    internal fun stage(input:File,out:File):Boolean {
        check(input===part && used.compareAndSet(false,true)){"USB 分段凭据无效"}
        verifyBytes { fs.stamp(part)==original }
        check(valid()){"USB 收片在移交前变化"}
        try { fs.link(out,part) }
        catch (e:Exception) {
            if(e !is IOException && e !is SecurityException && e !is UnsupportedOperationException)throw e
            if(!Files.notExists(out.toPath(),NOFOLLOW_LINKS))throw e
            return false
        }
        // Linking legitimately changes ctime and link count, never identity, size or mtime.
        verifyBytes {
            val second=checkNotNull(fs.stamp(out))
            linked=second
            second.n==2L && second.copy(n=1,changeSec=original.changeSec,changeNs=original.changeNs)==original
        }
        checkStable(out)
        FileChannel.open(out.toPath(),WRITE,NOFOLLOW_LINKS).use{it.force(true)}
        return true
    }

    internal fun checkStable(out:File) {
        verifyBytes {
            fs.stamp(part)==(linked?:original) &&
                (linked==null || fs.stamp(out)==linked && Files.isSameFile(out.toPath(),part.toPath()))
        }
        check(valid()){"USB 收片在移交时变化，请重试"}
    }

    /** Run only after an atomic journal commit. Never re-open a committed alias as a writable part. */
    internal fun committed(target:File) {
        val tag=linked?:return
        retired=true
        detach()
        try {
            val now=fs.stamp(part)
            // Repair rename can touch ctime. Check the committed inode as well.
            if(now?.dev==tag.dev && now.ino==tag.ino && now.n==2L &&
                Files.isSameFile(part.toPath(),target.toPath()))Files.deleteIfExists(part.toPath())
        } catch(_:IOException) { /* orphaned private UUID, not resumable */ }
          catch(_:SecurityException) { }
          catch(_:android.system.ErrnoException) { }
    }

    companion object {
        fun offer(root:File,task:TransferTask,session:UsbEpoch185,current:()->Boolean,fs:Fs=Fs()):OwnedPart186? {
            val plan=task.automatic?:return null
            val path=task.tempFile?:return null
            val f=task.file
            if(!plan.studioQueue || plan.preserveOriginal || plan.manualCopy || plan.recipe==null ||
                plan.usbSession45==null || plan.captureFingerprint==null || f.format!=CameraFileFormat.RAW ||
                !f.fileName.endsWith(".nef",true) || f.size<=0L || !root.isAbsolute ||
                root.name!="n-link_transfer" || path.parentFile!=root || !UsbEpoch185.partName.matches(path.name))return null
            fun bound()=task.automatic===plan && task.tempFile===path && task.ownsPart185() &&
                task.part185?.second==session && current()
            if(!bound())return null
            val tag=try{
                if(!Files.isDirectory(root.toPath(),NOFOLLOW_LINKS))return null
                fs.stamp(path)
            }catch(_:IOException){null}
             catch(_:android.system.ErrnoException){null}
             catch(_:SecurityException){null}
             catch(_:UnsupportedOperationException){null}
            if(tag==null || tag.n!=1L || tag.ino==0L || tag.size!=f.size)return null
            return OwnedPart186(task,path,tag,::bound,fs)
        }
    }
}
