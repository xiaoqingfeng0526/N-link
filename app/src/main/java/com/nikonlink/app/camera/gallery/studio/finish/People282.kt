package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.Target
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in, single device. No originals, image URIs or identity metadata in job rows. */
internal object People282 {
    private const val ALIAS="nlink-people-282"
    private const val MAGIC=0x504c0101
    private val update=MutableStateFlow(0L)
    val changes:StateFlow<Long> get()=update
    data class Profile(val id:String,val name:String,val enabled:Boolean,val portrait:PortraitLayer)
    data class State(val enabled:Boolean,val profiles:List<Profile>)
    internal class Record(val info:Profile,val vector:FloatArray)
    internal class Book(val token:String?,val records:List<Record>):AutoCloseable {
        override fun close(){ records.forEach{it.vector.fill(0f)} }
    }
    class Sample internal constructor(val bitmap:Bitmap, private val entries:List<Pair<Face,FloatArray>>):AutoCloseable {
        val faces=entries.map{it.first}
        @Synchronized internal fun get(id:Int):FloatArray {
            check(!bitmap.isRecycled){"请重新选择照片"}
            return entries.single{it.first.id==id}.second.copyOf()
        }
        @Synchronized override fun close(){
            entries.forEach{it.second.fill(0f)}
            if(!bitmap.isRecycled)bitmap.recycle()
        }
    }
    fun detect(context:Context,uri:Uri):Sample {
        val io=FinishIo(context.applicationContext)
        val d=io.previewSource(uri,uri.lastPathSegment.orEmpty(),FinishRecipe())
        try{
            val faces=FaceEncoder282.encode(context,d.bitmap){check(!Thread.currentThread().isInterrupted)}
            return Sample(d.bitmap,faces)
        }catch(e:Throwable){d.bitmap.recycle();throw e}
    }
    private fun nonce()=UUID.randomUUID().toString().replace("-","")
    private fun file(c:Context)=AtomicFile(File(c.noBackupFilesDir,"people282.v1"))
    private fun key(create:Boolean):SecretKey {
        val s=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (s.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        check(create){"人物档案密钥不可用，请清空并重新录入"}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized internal fun book(c:Context):Book {
        val store=file(c)
        if(!store.baseFile.exists())return Book(null,emptyList())
        check(store.baseFile.length() in 30..2_097_152L){"人物档案损坏"}
        val raw=store.readFully()
        val input=java.nio.ByteBuffer.wrap(raw)
        check(input.int==MAGIC)
        val nonce=ByteArray(12).also{input.get(it)}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,nonce))
        cipher.updateAAD(raw,0,4)
        val bytes=cipher.doFinal(raw,16,raw.size-16)
        try{
            val root=JSONObject(bytes.toString(Charsets.UTF_8))
            check(root.getString("model")==FaceEncoder282.MODEL){"识别模型版本改变，请重新录入人物"}
            val data=root.getJSONArray("profiles")
            require(data.length()<=64)
            val list=List(data.length()){i->
                val o=data.getJSONObject(i)
                val p=Profile(o.getString("id"),o.getString("name"),o.getBoolean("enabled"),
                    requireNotNull(FinishJson.readColorLayer(o.getJSONObject("effects")).portrait))
                val v=o.getJSONArray("vector")
                require(v.length()==128)
                Record(p,FloatArray(128){v.getDouble(it).toFloat()}.also{PeopleMatch282.checkVector(it)})
            }
            return Book(root.optString("token","").ifBlank{null},list)
        }finally{bytes.fill(0)}
    }
    // Cache only an opaque generation, never a biometric or a name.
    @Volatile private var cached:Pair<String,String?>?=null
    @Synchronized fun revision(c:Context):String? {
        val key=c.noBackupFilesDir.absolutePath
        cached?.takeIf{it.first==key}?.let{return it.second}
        return book(c).use{b->cached=key to b.token;b.token}
    }
    private fun save(c:Context,active:Boolean,records:List<Record>){
        require(records.size<=64){"本机最多保存 64 位人物"}
        val token=if(active)nonce() else null
        val list=JSONArray()
        for(r in records)list.put(JSONObject().put("id",r.info.id).put("name",r.info.name)
            .put("enabled",r.info.enabled).put("effects",FinishJson.toJson(ColorLayer(portrait=r.info.portrait)))
            .put("vector",JSONArray(r.vector.toList())))
        val plain=JSONObject().put("model",FaceEncoder282.MODEL).put("profiles",list)
            .put("token",token?:"").toString().toByteArray()
        val bytes=try{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key(true))
            require(cipher.iv.size==12)
            val header=java.nio.ByteBuffer.allocate(4).putInt(MAGIC).array()
            cipher.updateAAD(header)
            header+cipher.iv+cipher.doFinal(plain)
        }finally{plain.fill(0)}
        val store=file(c)
        val stream=store.startWrite()
        try{stream.write(bytes);store.finishWrite(stream)}
        catch(e:Throwable){store.failWrite(stream);throw e}
        cached=null
        check(store.readFully().contentEquals(bytes)){"人物保存失败"}
        cached=c.noBackupFilesDir.absolutePath to token
        update.value++
    }
    fun state(context:Context)=book(context).use{b->State(b.token!=null,b.records.map{it.info})}
    fun validate(portrait:PortraitLayer) {
        require(portrait.active && !portrait.personBound282){"请选择常规面部预设"}
        require(portrait.steps.none{it.nativeTexture||PortraitLayer.slot(it.algorithm)>=4}){
            "专属预设仅支持标准面部精修，请关闭原尺度磨皮和身体匀肤"}
        require(portrait.incompatible199(PortraitHost.algorithms)==null){"预设中的美颜模型与当前版本不兼容"}
    }
    private fun normalized(p:PortraitLayer):PortraitLayer {
        validate(p)
        return requireNotNull(PortraitLayer.combine(p.steps.map{
            it.copy(target=Target.ALL_RELIABLE,selectedSource="",selected=emptyList(),anchor183=null)
        }))
    }
    private fun name(text:String,records:List<Record>,except:String?=null):String {
        val name=text.trim()
        require(name.length in 1..32 && name.none{it.isISOControl()}){"请填写 1 至 32 字的人物名称"}
        require(records.none{it.info.id!=except&&it.info.name.equals(name,true)}){"已有同名人物"}
        return name
    }
    @Synchronized fun enroll(context:Context,name:String,sample:Sample,faceId:Int,portrait:PortraitLayer,consent:Boolean){
        require(consent){"请先取得本人同意"}
        val vector=sample.get(faceId)
        try {
            PeopleMatch282.checkVector(vector)
            book(context).use{b->
                require(b.records.none{PeopleMatch282.score(vector,it.vector)>=PeopleMatch282.THRESHOLD}){
                    "此人可能已经录入，请检查已有档案"}
                val info=Profile(nonce(),name(name,b.records),true,normalized(portrait))
                save(context,b.token!=null,b.records+Record(info,vector))
            }
        }finally{vector.fill(0f)}
    }
    @Synchronized fun enable(context:Context,on:Boolean)=book(context).use{b->
        require(!on||b.records.any{it.info.enabled}){"请先录入并启用至少一位人物"}
        if((b.token!=null)!=on)save(context,on,b.records)
    }
    @Synchronized private fun edit(context:Context,id:String,op:(Profile,List<Record>)->Profile?){
        book(context).use{b->
            val old=b.records.singleOrNull{it.info.id==id}?:error("人物已删除")
            val next=op(old.info,b.records)
            if(next==old.info)return
            val records=b.records.mapNotNull{ item ->
                if(item!==old)item else next?.let{Record(it,old.vector)}
            }
            if(records.isEmpty() && b.token==null)clear(context) else save(context,b.token!=null,records)
        }
    }
    fun enablePerson(context:Context,id:String,on:Boolean)=edit(context,id){p,_->p.copy(enabled=on)}
    fun update(context:Context,id:String,name:String,portrait:PortraitLayer)=edit(context,id){p,list->
        p.copy(name=name(name,list,id),portrait=normalized(portrait))}
    fun remove(context:Context,id:String)=edit(context,id){_,_->null}
    @Synchronized fun clear(context:Context){
        val store=file(context)
        store.delete()
        cached=null
        check(!store.baseFile.exists()){"未能移除人物档案"}
        update.value++
        KeyStore.getInstance("AndroidKeyStore").apply{load(null);if(containsAlias(ALIAS))deleteEntry(ALIAS)}
    }
}
