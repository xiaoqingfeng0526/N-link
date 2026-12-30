package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.CameraJpeg49
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Owns only this app's newly copied originals. Nothing here modifies camera/user originals. */
internal class CaptureSourceJournal11(private val root:File,private val quota:Long=2L shl 30,
    private val completedPaths:(()->Set<String>)?=null) {
    internal data class Entry(val dir:File,val receipt:String,val sha:String,val bytes:Long,val name:String,
        val recipe:String,val publicOriginal:Boolean,val destination:String?,val receivedNs:Long,val delivery:AutoDelivery11=AutoDelivery11.LEGACY,val pairedGroup:String?=null) {
        val raw get()=name.endsWith(".nef",true)
        val source get()=File(dir,if(raw)"origin.nef" else "origin.jpg")
        val queued get()=File(dir,"queued")
    }
    private fun rootReady(){
        require(quota>0)
        check((root.isDirectory||root.mkdirs())&&!Files.isSymbolicLink(root.toPath())){"自动出片的私有原件目录不可用"}
    }
    private fun safeName(s:String)=s.isNotBlank()&&s.length<=128&&s.none{it=='/'||it=='\\'||it.isISOControl()}&&
        (s.endsWith(".jpg",true)||s.endsWith(".jpeg",true)||s.endsWith(".nef",true))
    private fun bytes(file:File,action:(ByteArray,Int)->Unit,checkpoint:()->Unit):Long {
        var total=0L
        file.inputStream().use { input ->
            val a=ByteArray(128*1024)
            while(true){
                checkpoint();val n=input.read(a)
                if(n<0)break
                if(n==0)throw IOException("自动出片原件读取停滞")
                action(a,n);total+=n
            }
        }
        return total
    }
    private fun digest(d:MessageDigest) = d.digest().joinToString(""){ "%02x".format(it.toInt() and 255) }
    private fun metadata(e:Entry,rootDir:File) {
        val text=e.recipe.encodeToByteArray()
        require(text.size in 2..MAX_RECIPE)
        FileOutputStream(File(rootDir,"source-v1")).use { file ->
            val out=DataOutputStream(file)
            out.writeInt(MAGIC_V3);out.writeUTF(e.receipt);out.writeUTF(e.sha);out.writeLong(e.bytes);out.writeUTF(e.name)
            out.writeBoolean(e.publicOriginal);out.writeUTF(e.destination.orEmpty());out.writeLong(e.receivedNs)
            out.writeInt(text.size);out.write(text);out.writeUTF(e.delivery.name);out.writeUTF(e.pairedGroup.orEmpty());out.flush();file.fd.sync()
        }
    }
    private fun read(dir:File):Entry {
        check(dir.parentFile==root&&HEX.matches(dir.name)&&dir.isDirectory&&!Files.isSymbolicLink(dir.toPath()))
        val data=File(dir,"source-v1")
        check(data.isFile&&!Files.isSymbolicLink(data.toPath())&&data.length() in 2L..(MAX_RECIPE+2048L))
        return DataInputStream(data.inputStream().buffered()).use { f ->
            val format=f.readInt();check(format in setOf(MAGIC,MAGIC_V2,MAGIC_V3))
            val key=f.readUTF();val sha=f.readUTF();val length=f.readLong();val name=f.readUTF()
            val pub=f.readBoolean();val dest=f.readUTF().takeIf{it.isNotEmpty()};val stamp=f.readLong()
            val n=f.readInt()
            check(key==dir.name&&HEX.matches(sha)&&safeName(name)&&length in 1..quota&&n in 2..MAX_RECIPE)
            val recipe=ByteArray(n).also{f.readFully(it)}.decodeToString()
            val delivery=if(format!=MAGIC)AutoDelivery11.valueOf(f.readUTF()) else AutoDelivery11.LEGACY
            val group=if(format==MAGIC_V3)f.readUTF().takeIf(String::isNotEmpty) else null
            check(group==null||HEX.matches(group))
            check(f.read()==-1)
            Entry(dir,key,sha,length,name,recipe,pub,dest,stamp,delivery,group)
        }
    }
    // Multiple Journal objects (and Android processes) can refer to this same private root.
    // A crashed writer releases the OS lock; only its well-formed uncommitted children are reclaimable.
    private fun <T> owned(reclaim:Boolean=true,action:()->T):T = synchronized(PROCESS_LOCK) {
        rootReady()
        val lockFile=File(root,".writer-lock")
        FileChannel.open(lockFile.toPath(),StandardOpenOption.CREATE,StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS).use { channel ->
            val lease=channel.tryLock() ?: throw IOException("自动出片原件尚在写入，请稍后重试")
            lease.use { 
                if(reclaim)root.listFiles()?.filter{STAGED.matches(it.name)&&it.isDirectory &&
                    !Files.isSymbolicLink(it.toPath())}?.forEach { child ->
                    val files=child.listFiles() ?: return@forEach
                    if(files.all{(it.name in STAGING_FILES||SPLIT196.matches(it.name))&&!it.isDirectory&&
                            !Files.isSymbolicLink(it.toPath())}) {
                        files.forEach{it.delete()}
                        child.delete()
                    }
                }
                action()
            }
        }
    }

    fun prepare(original:File,name:String,recipe:String,publicOriginal:Boolean,
        destination:String?,receivedNs:Long,keyForSha:(String)->String,checkpoint:()->Unit,delivery:AutoDelivery11=AutoDelivery11.LEGACY,pairedGroup:String?=null,
        camera49:CameraJpeg49?=null,part186:OwnedPart186?=null):Entry = owned {
        require(safeName(name))
        require(pairedGroup==null||HEX.matches(pairedGroup)&&delivery in setOf(AutoDelivery11.QUICK,AutoDelivery11.FULL))
        val length=original.length()
        if(length<=0||length>quota)throw IOException("自动出片原件大小不受支持")
        val entries=root.listFiles()?:throw IOException("无法核对自动出片原件占用")
        val originals=entries.asSequence().filter { it.isDirectory&&!Files.isSymbolicLink(it.toPath()) }
            .flatMap { dir->STAGING_PIXELS.asSequence().map { File(dir,it) } }
            .filter { Files.isRegularFile(it.toPath(),LinkOption.NOFOLLOW_LINKS) }
            .map { it to it.length() }.toList()
        val total=originals.sumOf{it.second}
        // 2 GiB bounds the outstanding intake. Only committed, published versions with
        // a matching journal acknowledgement belong to the permanent editing library.
        // Retain the actual original, metadata, ticket and ability to re-edit in both cases.
        val over=total>quota-length
        val kept=if(over && completedPaths!=null) {
            val done=completedPaths.invoke()
            originals.sumOf { (file,size)->
                val dir=file.parentFile!!
                val ack=File(dir,"queued")
                if(file.absolutePath in done && HEX.matches(dir.name) &&
                    Files.isRegularFile(ack.toPath(),LinkOption.NOFOLLOW_LINKS) && ack.length()==1L) 0L else size
            }
        } else total
        val reserve=if(over && kept<total) (root.totalSpace/50).coerceIn(512L shl 20,4L shl 30) else 128L shl 20
        val physicalEnough=root.usableSpace>=length+reserve
        fun key(digest:String)=keyForSha(digest).also{require(HEX.matches(it))}
        fun matching(sha:String):Entry? {
            val target=File(root,key(sha))
            if(!target.exists())return null
            return read(target).also {
                if(it.sha!=sha||it.bytes!=length||it.raw!=name.endsWith(".nef",true))
                    throw IOException("已有自动出片记录与本次原件不符")
            }
        }
        // A repeated known ticket does not consume another logical quota reservation.
        val low=kept>quota-length||!physicalEnough
        val seek=if(low){
            val h=MessageDigest.getInstance("SHA-256")
            if(bytes(original,{a,n->h.update(a,0,n)},checkpoint)!=length)
                throw IOException("自动出片原件在接收后变化")
            matching(digest(h)) ?: throw IOException(if(!physicalEnough)
                "设备可用空间不足，原件未删，请释放空间后重试"
                else "待处理原件暂存已满，原件未删，请完成或恢复已有出片后重试")
        }else null
        if(seek!=null&&verify(seek,checkpoint))return@owned seek
        // Do not overwrite an unverified old original if there isn't space for an atomic repair.
        if(!physicalEnough)throw IOException("没有修复私有原件的临时空间，原件未删")
        val staging=Files.createTempDirectory(root.toPath(),".new-").toFile()
        val raw=File(staging,if(name.endsWith(".nef",true))"origin.nef" else "origin.jpg")
        val meta=File(staging,"source-v1")
        val collision=pairedGroup?.let { File(staging,"split196-$it") }
        try {
            val d=MessageDigest.getInstance("SHA-256")
            val lease=part186?.takeIf { name.endsWith(".nef",true) && camera49==null }
            if(lease?.stage(original,raw)==true){
                if(bytes(raw,{buf,n->d.update(buf,0,n)},checkpoint)!=length)
                    throw IOException("自动出片原件在接收后变化")
            }else FileOutputStream(raw).use { out ->
                val copied=bytes(original,{buf,n->d.update(buf,0,n);out.write(buf,0,n)},checkpoint)
                if(copied!=length)throw IOException("自动出片原件在接收后变化")
                out.fd.sync()
            }
            lease?.checkStable(raw)
            val sha=digest(d)
            if(seek!=null&&seek.sha!=sha)throw IOException("重交原件在修复期间发生变化")
            val previous=seek?:matching(sha)
            if(previous!=null){
                if(!verify(previous,checkpoint)){
                    checkpoint()
                    lease?.checkStable(raw)
                    Files.move(raw.toPath(),previous.source.toPath(),StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                    lease?.committed(previous.source)
                }
                return@owned previous // retain the captured recipe and existing version URIs
            }
            val receipt=key(sha)
            val target=File(root,receipt)
            // A reused camera identity is not proof of equal bytes after reconnect.
            // The same receipt was already handled above. A second original of the
            // same role must not be acknowledged against an older pair's output.
            var group=pairedGroup
            var first:Entry?=null
            if(pairedGroup!=null)for(prior in records()) {
                checkpoint()
                val split=prior.pairedGroup==null &&
                    (prior.delivery==AutoDelivery11.QUICK || prior.delivery==AutoDelivery11.FULL) &&
                    !Files.notExists(File(prior.dir,"split196-$pairedGroup").toPath(), LinkOption.NOFOLLOW_LINKS)
                if(!split && prior.pairedGroup!=pairedGroup)continue
                if(split || prior.delivery==delivery && prior.sha!=sha) {
                    // Carry only the old group digest, in the new directory. A
                    // late peer must not attach to an older orphan after restart.
                    FileOutputStream(checkNotNull(collision)).use { it.write(1);it.fd.sync() }
                    first=null
                    group=null
                    break
                }
                if(first==null)first=prior
            }
            val e=Entry(target,receipt,sha,length,name,first?.recipe?:recipe,publicOriginal,
                first?.destination?:destination,receivedNs,delivery,group)
            metadata(e,staging)
            camera49?.stage(staging,e)
            checkpoint()
            lease?.checkStable(raw)
            Files.move(staging.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE)
            lease?.committed(e.source)
            e
        } finally {
            raw.delete();meta.delete();collision?.delete();File(staging,CameraJpeg49.NAME).delete();staging.delete()
        }
    }
    private fun records():Sequence<Entry> = (root.listFiles()?.asSequence()?:emptySequence())
        .filter{HEX.matches(it.name)&&it.isDirectory&&!Files.isSymbolicLink(it.toPath())}
        .mapNotNull{ runCatching{read(it)}.getOrNull() }
    /** Require the exact one-byte acknowledgement written by acknowledge().
     * Only a malformed regular file in this private slot is eligible for repair. */
    private fun acknowledged49(marker:File):Boolean {
        val path=marker.toPath()
        if(Files.notExists(path, LinkOption.NOFOLLOW_LINKS))return false
        check(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)){"自动收片确认标志异常，请检查任务"}
        return marker.length()==1L && marker.inputStream().use{it.read()==1 && it.read()==-1}
    }
    fun admitted49(entry:Entry)=acknowledged49(entry.queued)

    /** Keep one directory cursor, at most sixteen decoded recipes, and no writer
     * lock across suspension. A bad record cannot pin the cursor at page one. */
    suspend fun recoverPages49(
        acknowledged:Boolean,
        onError:(String,Exception)->Unit,
        consume:suspend (Entry)->Unit
    ) {
        if(!acknowledged)owned { Unit } else rootReady()
        Files.newDirectoryStream(root.toPath()).use { stream ->
            for(page in stream.asSequence().filter { path ->
                HEX.matches(path.fileName.toString()) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
            }.chunked(16)) {
                currentCoroutineContext().ensureActive()
                val errors=mutableListOf<Pair<String,Exception>>()
                val entries=owned(reclaim=false) {
                    page.mapNotNull { path ->
                        val dir=path.toFile()
                        try {
                            if(acknowledged49(File(dir,"queued"))!=acknowledged)return@mapNotNull null
                            read(dir).takeIf { !acknowledged || it.pairedGroup!=null }
                        } catch(e:CancellationException){throw e}
                        catch(e:Exception){
                            errors.add(dir.name to e)
                            null
                        }
                    }
                }
                for((name,error) in errors)onError(name,error)
                for(entry in entries){
                    currentCoroutineContext().ensureActive()
                    consume(entry)
                }
            }
        }
    }

    /** Do not retain a whole recipe during the grace period. */
    fun companion49(receipt:String):Entry?=owned(reclaim=false) {
        require(HEX.matches(receipt))
        val dir=File(root,receipt)
        check(Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS))
        if(!acknowledged49(File(dir,"queued")))null
        else read(dir).takeIf{it.pairedGroup!=null}
    }


    // Bounded inspection helpers only. Full startup recovery uses recoverPages49.
    fun capturedPairs():List<Entry> = owned { records().filter{it.pairedGroup!=null}.take(256).toList() }
    fun pending(onError:(String,Exception)->Unit = {_,_->}):List<Entry> = owned {
        (root.listFiles()?.asSequence()?:emptySequence()).filter{HEX.matches(it.name) && it.isDirectory &&
            !Files.isSymbolicLink(it.toPath())&&!File(it,"queued").exists()}.take(256).mapNotNull { dir->
                try{read(dir)}catch(t:Exception){onError(dir.name,t);null}
            }.toList()
    }
    // Read only the one requested durable, app-owned metadata record. No journal sweep
    // here; copy later binds the actual opened inode to this byte count plus SHA.
    // This is only an in-call proof for AesSeed. The capture journal atomically
    // publishes directories and can only repair an original by atomically replacing
    // it with the SAME digest. Never wait for a concurrent intake writer to finish.
    // The caller still hashes the bytes both before and after neutral decoding.
    internal class Seed135(
        private val sha:String, private val raw:File, private val record:File,
        private val origin:Stamp135, private val receipt:Stamp135
    ) {
        fun matches(actualSha:String?)=actualSha==sha && origin==stamp135(raw) && receipt==stamp135(record)
    }
    internal data class Stamp135(val key:Any,val bytes:Long,val modified:java.nio.file.attribute.FileTime)
    internal fun pinSeed135(raw:File,sha:String):Seed135? {
        val dir=raw.parentFile?:return null
        if(raw.name!="origin.nef" || dir.parentFile!=root || !HEX.matches(dir.name) ||
            !HEX.matches(sha) || !root.isAbsolute || Files.isSymbolicLink(root.toPath()))return null
        val record=File(dir,"source-v1")
        val receipt=stamp135(record)?:return null
        val origin=stamp135(raw)?:return null
        val e=try { read(dir) }
            catch(_:IOException){return null}
            catch(_:IllegalStateException){return null}
            catch(_:IllegalArgumentException){return null}
            catch(_:SecurityException){return null}
        if(!e.raw || e.source!=raw || e.bytes!=origin.bytes || e.sha!=sha)return null
        return Seed135(sha,raw,record,origin,receipt).takeIf{it.matches(sha)}
    }
    fun rawSnapshotEntry12(file:File):Entry? {
        val dir=file.parentFile?:return null
        if(file.name!="origin.nef"||dir.parentFile!=root||!HEX.matches(dir.name)||
            !Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))return null
        return owned(reclaim=false) {
            read(dir).takeIf { it.raw&&it.source==file&&usable(it) }
        }
    }
    // Validate already admitted camera originals too. The queued flag can lag Room
    // by one scheduling turn, so require the durable source receipt, not that flag.
    internal fun guard170(file:File,ticket:String,checkpoint:()->Unit):(() -> Unit)? {
        val path=file.toPath()
        if(!path.startsWith(root.toPath()) && !path.normalize().startsWith(root.toPath()))return null
        val message="自动出片原件或收据已变化，未生成副本。请重新获取原件后重试。"
        fun record():Entry {
            checkpoint()
            check(root.isAbsolute && !Files.isSymbolicLink(root.toPath()) &&
                path==path.normalize() && file.parentFile?.parentFile==root){message}
            val e=try{read(file.parentFile!!)}
                catch(c:CancellationException){throw c}
                catch(e:Exception){throw IllegalStateException(message,e)}
            check(e.source==file && usable(e)){message}
            return e
        }
        val e=record()
        if(e.delivery==AutoDelivery11.LEGACY) {
            check(ticket=="auto:bytes:"+e.receipt || ticket=="auto:png129:bytes:"+e.receipt ||
                ticket=="auto:held154:bytes:"+e.receipt){message}
        }else{
            val quick=CaptureVersions11.quick(ticket)
            check(ticket==CaptureVersions11.id(e.pairedGroup?:e.receipt,CaptureVersions11.hash(e.recipe),
                quick,e.pairedGroup!=null && !quick)){message}
        }

        // An app-owned source can be repaired by atomic replacement. Timestamps
        // and inode equality cannot prove its bytes, even in a warm process.
        fun confirm() {
            check(verify(e,checkpoint) && record()==e){message}
        }
        confirm()
        // After encoding but before opening a new or borrowed pending row.
        return { confirm() }
    }

    internal fun pending200(receipt:String):Entry = owned(reclaim=false) {
        require(HEX.matches(receipt))
        read(File(root,receipt)).also { check(!admitted49(it)){"收据已入队，请刷新队列。"} }
    }

    fun usable(e:Entry)=e.source.isFile&&!Files.isSymbolicLink(e.source.toPath())&&e.source.length()==e.bytes
    fun verify(e:Entry,checkpoint:()->Unit):Boolean {
        if(!usable(e))return false
        val digest=MessageDigest.getInstance("SHA-256")
        return bytes(e.source,{a,n->digest.update(a,0,n)},checkpoint)==e.bytes&&digest(digest)==e.sha
    }
    fun acknowledge(e:Entry) = owned(reclaim = false) {
        val record=read(e.dir)
        check(record.receipt==e.receipt&&record.sha==e.sha)
        if(admitted49(e))return@owned
        val temporary=File(e.dir,".queued-part")
        try{
            FileOutputStream(temporary).use{ it.write(1);it.fd.sync() }
            Files.move(temporary.toPath(),e.queued.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        }finally{temporary.delete()}
    }
    companion object {
        private fun stamp135(f:File):Stamp135? {
            val a=try { Files.readAttributes(f.toPath(),java.nio.file.attribute.BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS) }
                catch(_:IOException){return null}
                catch(_:SecurityException){return null}
                catch(_:UnsupportedOperationException){return null}
            if(!a.isRegularFile || a.size()<=0)return null
            return Stamp135(a.fileKey()?:return null,a.size(),a.lastModifiedTime())
        }
        const val DIRECTORY="capture-source-v11"
        private val PROCESS_LOCK=Any()
        private val STAGED=Regex("\\.new-[0-9]{1,32}")
        private val SPLIT196=Regex("split196-[0-9a-f]{64}")
        private val STAGING_PIXELS=setOf("origin.nef","origin.jpg")
        private val STAGING_FILES=STAGING_PIXELS+"source-v1"+CameraJpeg49.NAME
        private val HEX=Regex("[0-9a-f]{64}")
        private const val MAGIC=0x4e4c3131
        private const val MAGIC_V2=0x4e4c3132
        private const val MAGIC_V3=0x4e4c3133
        private const val MAX_RECIPE=512*1024
    }
}
