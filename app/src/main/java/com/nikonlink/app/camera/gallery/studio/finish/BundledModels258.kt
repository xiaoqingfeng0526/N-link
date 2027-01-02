package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.nlink.portrait.Body46
import org.nlink.portrait.OrtOps

/** Stage verified bundled or downloaded models for file-based engines once per digest. */
internal object BundledModels258 {
    private val pending = MutableStateFlow(false)
    val preparing = pending.asStateFlow()
    private val serial = Mutex()
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private const val DIR = "ai-default"

    fun start(app:Context) {
        if (DirectModels283.enabled && !DirectModels283.complete(app)) return
        if (!pending.compareAndSet(false,true)) return
        scope.launch {
            try { install(app) }
            catch (e:CancellationException) { throw e }
            catch (e:Exception) { Log.e("NLinkModels","Offline setup incomplete",e) }
            finally { pending.value=false }
        }
    }

    internal fun seedOnce(markers:File,hash:String,restore:Boolean,action:()->Unit) {
        val marker=File(markers,hash)
        if (!restore && marker.isFile) return
        action()
        check(markers.isDirectory || markers.mkdirs() || markers.isDirectory)
        check(marker.createNewFile() || marker.isFile)
    }

    suspend fun install(c:Context,restorePortrait:Boolean=false):Int = withContext(Dispatchers.IO) {
        serial.withLock {
            val markers=File(c.noBackupFilesDir,"bundled-models-258")
            val home=File(c.noBackupFilesDir,"portrait-models-v01")
            var count=0
            var failure:Exception?=null
            val task=currentCoroutineContext()
            val portrait=OrtOps.IDS.zip(OrtOps.HASH).toMap()+("selfie6_v1" to Body46.SELFIE_SHA)
            val rows=c.assets.open("$DIR/index.tsv").bufferedReader().use { it.readLines() }
            for (line in rows) {
                task.ensureActive()
                val (id,size,hash)=line.split('\t')
                if(DirectModels283.enabled && !restorePortrait && !DirectModels283.present(c,id))continue
                try {
                    val mask=MaskModel.entries.firstOrNull { it.id==id }
                    if(mask!=null){
                        check(mask!=MaskModel.SUBJECT && mask.hash==hash && mask.bytes==size.toLong())
                        if(!restorePortrait && !File(markers,hash).isFile){
                            MaskModels.restoreBundled258(c,mask,onlyMissing=true)
                            seedOnce(markers,hash,false){}
                        }
                        continue
                    }
                    check(portrait[id]==hash)
                    seedOnce(markers,hash,restorePortrait){
                        val dest=File(home,"$id.onnx")
                        if(!dest.exists()){
                            DirectModels283.open(c,"$DIR/$id.onnx").use{ stream ->
                                VerifiedModelFile.install(dest,size.toLong(),hash,stream,{task.ensureActive()},{},
                                    commit={activate->
                                        PortraitHost.withModelMutation12{
                                            task.ensureActive()
                                            if(!dest.exists()){
                                                activate()
                                                PortraitHost.modelFilesChanged()
                                                count++
                                            }
                                        }
                                    })
                            }
                        }
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    Log.e("NLinkModels","Unable to stage $id",e)
                    failure=e
                }
            }
            failure?.let { throw it }
            count
        }
    }
}
