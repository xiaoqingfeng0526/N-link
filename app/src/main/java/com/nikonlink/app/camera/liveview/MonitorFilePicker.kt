package com.nikonlink.app.camera.liveview

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.liveview.video.*
import com.nikonlink.app.shared.ui.NlFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Explicit SAF documents only, never watches Downloads or probes USB. */
internal class MonitorFilePicker(private val fragment:Fragment,private val session:()->PickerSession62?){
    private class Pick(val route:ShootingVideoInput.Route95,val session:PickerSession62,val view:android.view.View,val owner:Any)
    private var owner = Any()
    fun covered62(){
        // Keep SAF requests reserved until their result is consumed; never give it to a new pick.
        owner=Any()
        active=null
        descriptor=null
    }
    private var active:Pick?=null
    private var awaitingConfig:Pick?=null
    private var awaitingSample:Pick?=null
    private fun current(p:Pick)=active===p&&p.route===ShootingVideoInput.route.value&&
        p.owner===owner&&p.session.accepts(session())&&fragment.isAdded&&!fragment.isHidden&&fragment.view===p.view
    private fun begin(){
        if(awaitingConfig!=null||awaitingSample!=null||!fragment.isAdded||fragment.isHidden)return
        val pick=Pick(ShootingVideoInput.route.value,session()?:return,fragment.view?:return,owner)
        active=pick;descriptor=null;awaitingConfig=pick
        try{config.launch(arrayOf("*/*"))}
        catch(e:Exception){
            awaitingConfig=null;active=null
            fragment.context?.let{NlFeedback.show(it,"无法打开文件选择器")}
        }
    }
    private var descriptor:JSONObject?=null
    private val sample=fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()){u->
        val pick=awaitingSample?:return@registerForActivityResult
        awaitingSample=null
        if(u!=null&&current(pick))open(u,pick)
        else if(active===pick){descriptor=null;active=null}
    }
    private val config=fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()){u->
        val pick=awaitingConfig?:return@registerForActivityResult
        awaitingConfig=null
        if(u==null||!current(pick)){
            if(active===pick)active=null
            return@registerForActivityResult
        }
        fragment.lifecycleScope.launch{
            try{
                val resolver=fragment.requireContext().contentResolver
                val parsed=withContext(Dispatchers.IO){
                    require(u.scheme=="content")
                    resolver.openInputStream(u)!!.use {
                        val b=ByteArray(8193);var n=0
                        while(n<b.size){val k=it.read(b,n,b.size-n);if(k<1)break;n+=k}
                        require(n in 2..8192){"监看描述须小于8 KiB"}
                        JSONObject(String(b,0,n,Charsets.UTF_8))
                    }
                }
                if(!current(pick))return@launch
                descriptor=parsed;awaitingSample=pick
                sample.launch(arrayOf("*/*"))
            }catch(e:Exception){
                if(e is CancellationException)throw e
                if(awaitingSample===pick)awaitingSample=null
                if(current(pick))fragment.context?.let{NlFeedback.show(it,"视频描述失败："+e.message)}
            }finally{
                if(active===pick&&awaitingSample!==pick)active=null
            }
        }
    }
    fun menu(){
        val ctx=fragment.requireContext()
        val lab=ctx.getSharedPreferences("nlink_video_lab",0)
        val resume=lab.getBoolean("resume_resident",false)
        val menu=Pick(ShootingVideoInput.route.value,session()?:return,fragment.view?:return,owner)
        AlertDialog.Builder(ctx).setTitle("视频来源")
            .setItems(arrayOf("选择本地描述和视频样本","回普通 JPEG / 相机来源",
                if(resume)"实验：关闭掉速后恢复 GPU 出片" else "实验：开启掉速后恢复 GPU 出片")){_,i->
                if(menu.view!==fragment.view||menu.route!==ShootingVideoInput.route.value||
                    menu.owner!==owner||!menu.session.accepts(session())||!fragment.isAdded||fragment.isHidden)return@setItems
                when(i){
                    0->begin()
                    1->{covered62();ShootingVideoInput.resetIfCurrent62(menu.route)}
                    2->{lab.edit().putBoolean("resume_resident",!resume).apply()
                        NlFeedback.show(ctx,if(resume)"已关闭出片恢复实验" else "已开启出片恢复实验，仅影响下一次复杂出片")}
                }
            }.setNegativeButton("取消",null).show()
    }
    private fun open(uri:Uri,pick:Pick){
        val doc=descriptor?:return
        descriptor=null
        val context=fragment.requireContext()
        fragment.lifecycleScope.launch{
            var orphan:File?=null
            var published=false
            try{
                val fitted=withContext(Dispatchers.IO){
                    require(uri.scheme=="content"&&doc.getInt("version")==1){"未知本地描述版本"}
                    val w=doc.getInt("width");val h=doc.getInt("height");val fps=doc.optInt("fps",30)
                    require(w in 1..4096&&h in 1..4096&&fps in 1..60)
                    val c=MonitorColor(
                        MonitorTransfer.valueOf(doc.optString("transfer","UNKNOWN")),
                        MonitorPrimaries.valueOf(doc.optString("primaries","UNKNOWN")),
                        MonitorMatrix.valueOf(doc.optString("matrix","UNKNOWN")),
                        MonitorRange.valueOf(doc.optString("range","UNKNOWN")))
                    val old=File(context.cacheDir,"nlink-user-monitor-"+java.util.UUID.randomUUID()+".dat").also{orphan=it}
                    try{
                        context.contentResolver.openInputStream(uri)!!.use { src ->
                            old.outputStream().use { out->
                                val buf=ByteArray(64*1024);var total=0L
                                while(true){val n=src.read(buf);if(n<1)break
                                    total+=n;require(total<=256L*1024*1024){"样本超过256 MiB"};out.write(buf,0,n)
                                }
                                require(total>0L){"空视频样本"}
                            }
                        }
                        when(val type=doc.getString("format")){
                            "AVC_NLV1"->ShootingVideoSource.Nlv1Stream(ByteInput{old.inputStream()},
                                Nlv1Descriptor(doc.getInt("session"),doc.getInt("epoch"),doc.optInt("maxSubmit",65536)),
                                w,h,true,c,"AVC · 本地文件")
                            "HEVC","HEVC_MAIN10","AVC_MP4"->ShootingVideoSource.EncodedFile(old,
                                if(type=="AVC_MP4")VideoCodec.AVC else VideoCodec.valueOf(type),w,h,c,true)
                            "JPEG_SEQUENCE"->ShootingVideoSource.JpegCycle(old,w,h,fps)
                            "NV12","NV21","P010"->{
                                fun plane(n:String):Plane{
                                    val p=doc.getJSONObject(n);return Plane(p.getInt("offset"),p.getInt("rowStride"),p.getInt("pixelStride"))
                                }
                                val crop=doc.optJSONObject("crop")
                                val f=YuvSpec(w,h,YuvFormat.valueOf(type),plane("y"),plane("uv"),
                                    VisibleCrop(crop?.getInt("x")?:0,crop?.getInt("y")?:0,crop?.getInt("width")?:w,crop?.getInt("height")?:h),
                                    doc.getInt("bytesPerFrame"),c,doc.optInt("turns",0),doc.optBoolean("mirrorX"))
                                require(old.length()%f.byteSize==0L){"原始帧长度与描述不符"}
                                ShootingVideoSource.RawFrames(ByteInput{old.inputStream()},f,fps,true,true)
                            }
                            else->error("未知监看格式：$type")
                        }
                    }catch(t:Throwable){old.delete();throw t}
                }
                if(current(pick))published=ShootingVideoInput.selectIfCurrent96(pick.route,fitted)
            }catch(e:Exception){
                if(e is CancellationException)throw e
                if(current(pick))NlFeedback.show(context,"视频来源失败："+e.message)
            }finally{
                if(active===pick)active=null
                if(!published)withContext(kotlinx.coroutines.NonCancellable+Dispatchers.IO){orphan?.delete()}
            }
        }
    }
}

