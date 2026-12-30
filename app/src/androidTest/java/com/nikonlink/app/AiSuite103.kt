package com.nikonlink.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import android.os.Bundle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Target
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.nio.ByteBuffer

/** Offline benchmark. Only pinned public samples in an isolated app-private directory. */
internal object AiSuite103 {
    private val pins = mapOf(
        "rubio" to "bee0ab5950708342355ac27b88e37343f5e0ad4996989c9e6745183266cf9a84",
        "williams" to "70e75f837c938a162693ea7c932b191ba57b33e5e3f8d66aab489779d6173467",
        "beach" to "d328e01275bd263a8df5d9ed8fff466a89d925b44f3939de81bae9e0e9136f80",
        "branches" to "39a332eede2984998691b9941c4181fc140122d7cfac9a93b3d0c2aff79815b2")
    private fun sha(v:ByteArray)=MessageDigest.getInstance("SHA-256").digest(v).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun now()=android.os.SystemClock.elapsedRealtimeNanos()
    private fun ms(t:Long)=(now()-t)/1000000.0
    private fun clone(b:Bitmap)=requireNotNull(b.copy(Bitmap.Config.ARGB_8888,false))
    private fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
    private fun fingerprint(data:IntArray):String {
        val bytes=ByteBuffer.allocate(data.size*4)
        bytes.asIntBuffer().put(data)
        return sha(bytes.array())
    }
    fun run(base:Context,args:Bundle,result:Bundle){
        check(BuildConfig.DEBUG && base.packageName=="com.nikonlink.app.p12raw42051")
        val token=requireNotNull(args.getString("ai103"))
        require(token.matches(Regex("[a-f0-9]{20}")))
        val dir=File(base.cacheDir,"ai103-"+token)
        check(dir.isDirectory && dir.canonicalFile.parentFile==base.cacheDir.canonicalFile)
        val context=object:ContextWrapper(base){
            override fun getApplicationContext():Context=this
            override fun getNoBackupFilesDir():File=dir
            override fun getFilesDir():File=dir
        }
        if(args.getString("mode103")=="qnn110")return batch110(base,context,dir,args,result,token)
        val name=requireNotNull(args.getString("sample"))
        val pin=pins.getValue(name)
        val qMode=args.getString("mode103").orEmpty()
        if(qMode=="qnn-purge"){
            val receipt=File(dir,"$name-$qMode.json")
            check(receipt.createNewFile())
            org.nlink.portrait.QnnContext107.purge(base,token)
            receipt.writeText(JSONObject().put("sample",name).put("mode",qMode).put("fileHash",pin)
                .put("purged",true).put("finished",true).toString(2))
            result.putString("ai103",receipt.name)
            return
        }
        val file=File(dir,name+".jpg")
        check(sha(file.readBytes())==pin)
        val mode=requireNotNull(args.getString("mode103"))
        val qnn107=mode in setOf("qnn-profile","qnn-build","qnn-load","qnn-damage","qnn-absent")
        require(qnn107 || mode in listOf("all","negative","ab","aux","combo","htp","body108"))
        val challenger=if(mode=="body108")args.getString("arm108")?:"reuse" else ""
        if(mode=="body108")require(challenger in listOf("reuse","four","arena","fourArena","poll","parallel"))
        val report=File(dir,if(mode=="body108")"$name-$mode-$challenger.json" else "$name-$mode.json")
        check(report.createNewFile())
        val opts=BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
            inSampleSize=when(name){"rubio","beach"->4;"williams"->2;else->1}
        }
        val b=requireNotNull(BitmapFactory.decodeFile(file.path,opts))
        check(b.config==Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb==true)
        val w=b.width;val h=b.height;val original=pixels(b)
        val rows=JSONArray()
        val doc=JSONObject().put("sample",name).put("mode",mode).put("fileHash",pin)
            .put("w",w).put("h",h).put("pixelHash",fingerprint(original)).put("rows",rows)
        fun save(){report.writeText(doc.toString(2))}
        fun task(id:String,action:(JSONObject)->Unit){
            val row=JSONObject().put("id",id)
            val start=now()
            try{action(row); row.put("status","done")}
            catch(e:Exception){row.put("status","error").put("error",e.stackTraceToString().take(1100))}
            row.put("withAuditMs",ms(start))
            check(pixels(b).contentEquals(original))
            rows.put(row);save()
        }
        var reference:IntArray?=null
        fun audit(row:JSONObject,out:Bitmap){
            check(out.width==w && out.height==h)
            val values=pixels(out)
            row.put("changed",values.indices.count{values[it]!=original[it]}).put("output",fingerprint(values))
            if(mode=="htp"||qnn107){
                val ref=reference
                if(ref==null)reference=values else {
                    var max=0;var diff=0;var over=0;var total=0L;var outside=0;var touched=0
                    for(i in ref.indices){
                        if(ref[i]!=original[i] || values[i]!=original[i])touched++
                        if(values[i]!=ref[i]){
                            diff++
                            if(ref[i]==original[i])outside++
                            var peak=0
                            for(shift in 0..16 step 8){
                                val e=kotlin.math.abs(((values[i] ushr shift) and 255)-((ref[i] ushr shift) and 255))
                                total+=e;peak=maxOf(peak,e)
                            }
                            if(peak>1)over++
                            max=maxOf(max,peak)
                        }
                    }
                    row.put("union",touched).put("absSum",total).put("max",max)
                        .put("different",diff).put("overOne",over).put("newlyChanged",outside)
                }
            }
            if(out!==b)out.recycle()
        }
        val algorithms=PortraitHost.algorithms.associateBy{it.id}
        fun effect(id:String)=algorithms.getValue(id).let{PortraitLayer(it.id,it.revision,it.modelPackSha256,.65f,Target.MAIN_FACE)}
        fun face(ids:List<String>,bound:Boolean,hardware:Boolean=false){
            task(ids.joinToString("+")){ row->
                row.put("bound",bound)
                val stack=requireNotNull(PortraitLayer.combine(ids.map(::effect)))
                val trace=ExportPerf.Trace("F")
                val warnings=JSONArray()
                row.put("htp104",hardware)
                val probe=if(!hardware)null else if(qnn107)
                    org.nlink.portrait.Htp14.begin107(base,ids.single(),mode.removePrefix("qnn-"),token)
                    else org.nlink.portrait.Htp14.begin104(*ids.toTypedArray())
                try {
                val start=now()
                val out=ExportPerf.record(trace){
                    PortraitHost.prepare(context,Uri.fromFile(file),w,h,1,stack,{clone(b)},
                      {warnings.put(it)},{},"AI103",boundSeg12=bound).use{session->
                        row.put("prepareMs",ms(start))
                        val t=now()
                        val rendered=session.render(b,RectPx(0,0,w,h),stack){}
                        row.put("applyMs",ms(t))
                        rendered
                    }
                }
                row.put("computeMs",ms(start)).put("trace",trace.describe()).put("warnings",warnings)
                audit(row,out)
                } finally {
                    if(probe!=null){
                        probe.close()
                        row.put("context107",JSONObject(probe.contextInfo107()))
                        row.put("events",JSONArray(probe.events())).put("stats",JSONObject(probe.stats()))
                    }
                }
            }
        }
        val groups=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
        val main=listOf("textured")
        when(mode){
            "body108" -> {
                val reference=if(challenger=="reuse")"base" else "reuse"
                val sequence=listOf(reference,reference,challenger,challenger,reference)
                for((index,arm) in sequence.withIndex()){
                    com.nikonlink.app.camera.liveview.video.Review04Avc.event("body108-begin $index $arm")
                    com.nikonlink.portrait.pixelmaster.PixelMasterEngine.experiment108(arm) {
                        face(groups,false)
                    }
                    com.nikonlink.app.camera.liveview.video.Review04Avc.event("body108-end $index $arm")
                    rows.getJSONObject(index).put("arm108",arm).put("warmup",index==0)
                    save()
                }
            }
            "qnn-profile","qnn-build","qnn-load","qnn-damage","qnn-absent" -> {
                org.nlink.portrait.Htp14.configure(base)
                for(id in groups.takeLast(3)){
                    reference=null
                    face(listOf(id),false)
                    if(reference==null)continue
                    face(listOf(id),false,true)
                }
            }
            "htp" -> {
                org.nlink.portrait.Htp14.configure(context)
                for(id in groups.takeLast(3)){
                    reference=null
                    face(listOf(id),false)
                    if(reference==null) continue
                    face(listOf(id),false,true)
                    if(rows.getJSONObject(rows.length()-1).optString("status")=="done"){
                        face(listOf(id),false,true)
                        face(listOf(id),false,true)
                    }
                    face(listOf(id),false)
                }
            }
            "ab" -> for(bound in listOf(false,true,true,false,false,true,true,false,false,true))face(main,bound)
            "combo" -> for(bound in listOf(false,true,true,false))face(groups,bound)
            "all","negative" -> {
                for(id in groups+"neutral_gray")face(listOf(id),false)
                face(groups,false)
                if(mode=="all")face(groups,false)
            }
        }
        if(mode in listOf("all","aux","negative")){
            task("shape"){it.put("result",AiShape103.run(context,b))}
            task("masks"){it.put("result",AiMasks103.run(context,b))}
            if(mode!="negative"){
                for(style in AesStyle.entries)task("aes-"+style.wireId){row->
                    val trace=ExportPerf.Trace("F")
                    val look=AesLook(style.wireId,.7f,.85f)
                    val a=ExportPerf.record(trace){
                        val t=now()
                        val pred=AesStudent.prepare(context,pin,"bench103-$w-$h",look,{}){clone(b)}
                        row.put("prepareMs",ms(t))
                        val t2=now()
                        val cached=AesStudent.prepare(context,pin,"bench103-$w-$h",look.copy(strength=.4f),{}){clone(b)}
                        row.put("reuseMs",ms(t2)).put("same",pred===cached)
                        pred
                    }
                    val t=now()
                    val out=AesRender.apply(b,a,look,0,0,w,h){}
                    row.put("oracleMs",ms(t)).put("trace",trace.describe())
                    audit(row,out)
                }
            }
        }
        if(mode=="ab" || mode=="combo"){
            val steps=if(mode=="ab")main else groups
            val stack=requireNotNull(PortraitLayer.combine(steps.map(::effect)))
            val cost=JSONArray()
            repeat(8){
                val t=now()
                PortraitHost.preflight(context,stack)
                cost.put(ms(t))
            }
            doc.put("extraFullCheckMs",cost)
        }
        doc.put("finished",true);save()
        b.recycle()
        result.putString("ai103",report.name)
    }
    private val fixture110=linkedMapOf(
        "rubio" to ("bee0ab5950708342355ac27b88e37343f5e0ad4996989c9e6745183266cf9a84" to 4),
        "williams" to ("70e75f837c938a162693ea7c932b191ba57b33e5e3f8d66aab489779d6173467" to 2),
        "glover" to ("99df35026020072bd4e8abdecea056bd84f5ed30ffa15f5c5b9d52b483449b47" to 4),
        "lindgren" to ("1cf0b421d0b4dc20e6aa76bdd1448953f5f1a80abe1895e943e6f64828ef1f88" to 4),
        "barron" to ("a65bd851460c96cde5d7d3edfee5290de4f82fdb7108424da15d6f8a4fe3d965" to 4),
        "p2" to ("33126baed3009dd27f359d4785e27f43d113fd27d9310ab3aed9f619aded894f" to 1),
        "p4" to ("59cb9be7016f791584bcaefc1774b124476a2a27c8ab2f0288e545b3e31872fe" to 2),
        "p10" to ("18814c5a1fcba3cb1d6cfb02f2dac3dba056f2b3cb302aab4cd77b51a31f84e3" to 2),
        "hopper" to ("a8ca6d734765703b09728ab47fe59f473d93ae3967fc24c7c0288c3c7adb7130" to 1),
        "p3" to ("ba9e95793003f3422a44800c9226ad080678e157635321f070524d069d3936b6" to 2),
        "hopkins" to ("a156ed403af84d1d0d35ca52dfd8e65743497f51d8ca9ba47fd8aaf4203a3da0" to 4),
        "koch" to ("11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1" to 4),
        "luca" to ("d4f433a4dfdf5403809a70370160fa5fcdff029de17858d154681802e850b3fc" to 8),
        "crew" to ("7c61772e42143a0462470ea361321f30a7ab2bc373954a4f350462634fe5ce7a" to 8),
        "collins" to ("f886429caa83900a227ccdfd560c69bbb82c28abc61b532d4d9c742e7f81d3d4" to 1)
    )
    private val ids110=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
    private fun batch110(base:Context,context:Context,dir:File,args:Bundle,result:Bundle,token:String){
        check(BuildConfig.NLINK_HTP14)
        val first=requireNotNull(args.getString("sample"))
        val total=(args.getString("count110")?:"1").toInt()
        val order=fixture110.keys.toList()
        val pos=order.indexOf(first)
        require(pos>=0 && total in 1..order.size-pos)
        val selected=order.subList(pos,pos+total)
        val report=File(dir,"$first-qnn110.json")
        check(report.createNewFile())
        val rows=JSONArray()
        val doc=JSONObject().put("mode","qnn110").put("sample",first)
            .put("fileHash",fixture110.getValue(first).first).put("count",total)
            .put("order",JSONArray(selected)).put("rows",rows).put("finished",false)
        // Commit each complete photo independently. If killed in a later photo the prior file survives.
        fun save(){
            val bytes=doc.toString(2).toByteArray(Charsets.UTF_8)
            val tmp=File(dir,report.name+".tmp")
            check(tmp.createNewFile())
            tmp.outputStream().use{it.write(bytes);it.fd.sync()}
            java.nio.file.Files.move(tmp.toPath(),report.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        save()
        org.nlink.portrait.Htp14.configure(base)
        val oneArm=args.getString("steady113")=="1"
        if(oneArm){
            check(total==10 && first=="rubio")
            val warm=JSONObject()
            photo110(base,context,dir,token,first,warm,0,true){}
            doc.put("warmup113",warm)
            save()
            com.nikonlink.app.camera.liveview.video.Review04Avc.event("steady113-begin")
        }
        val batchStart=now()
        for((index,name) in selected.withIndex()){
            val row=JSONObject().put("id",name).put("index",index)
            rows.put(row);save()
            val t=now()
            try {
                photo110(base,context,dir,token,name,row,index,oneArm,::save)
                row.put("status","done")
            } catch(e:Exception){
                row.put("status","error").put("error",e.stackTraceToString().take(1300))
            }
            row.put("withAuditMs",ms(t))
            doc.put("completed",index+1)
            save()
        }
        if(oneArm)com.nikonlink.app.camera.liveview.video.Review04Avc.event("steady113-end")
        doc.put("withAuditMs",ms(batchStart)).put("finished",true);save()
        result.putString("ai103",report.name)
    }
    private fun photo110(base:Context,context:Context,dir:File,token:String,name:String,row:JSONObject,index:Int,oneArm:Boolean,save:()->Unit){
        val (pin,sample)=fixture110.getValue(name)
        val file=File(dir.canonicalFile,name+".jpg")
        require(file.canonicalFile==file && file.isFile && file.length() in 1L..32L*1024*1024)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input->
            val chunk=ByteArray(65536)
            while(true){val n=input.read(chunk);if(n<0)break;digest.update(chunk,0,n)}
        }
        check(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==pin)
        val t=now()
        val b=requireNotNull(BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
            inSampleSize=sample
        }))
        try{
            val w=b.width;val h=b.height
            check(b.config==Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb==true && maxOf(w,h)<=2048)
            row.put("decodeMs",ms(t)).put("sampleSize",sample).put("fileHash",pin).put("w",w).put("h",h)
            val orig=pixels(b)
            row.put("pixelHash",fingerprint(orig))
            val stack=requireNotNull(PortraitLayer.combine(ids110.map{id->
                PortraitHost.algorithms.first{it.id==id}.let{PortraitLayer(id,it.revision,it.modelPackSha256,.65f,Target.MAIN_FACE)}
            }))
            val rect=RectPx(0,0,w,h)
            fun runArm(loaded:Boolean):IntArray{
                val arm=JSONObject()
                val warnings=JSONArray()
                row.put(if(loaded)"loaded" else "ordinary",arm)
                arm.put("warnings",warnings)
                val trace=ExportPerf.Trace("F")
                val begin=now()
                val probe=if(loaded)org.nlink.portrait.Htp14.begin110(base,token) else null
                var ns=0L
                var auditNs=0L
                try {
                    val active=now()
                    arm.put("beginMs",(active-begin)*1e-6)
                    return ExportPerf.record(trace) {
                        PortraitHost.prepare(context,Uri.fromFile(file),w,h,1,stack,{clone(b)},
                            {warnings.put(it)},{},"AI103",boundSeg12=false).use { session->
                            val prepared=now()
                            val out=session.render(b,rect,stack){}
                            val rendered=now()
                            ns=rendered-active
                            try{
                                arm.put("prepareMs",(prepared-active)*1e-6).put("applyMs",(rendered-prepared)*1e-6)
                                    .put("computeMs",ns*1e-6).put("outcome",session.outcome.name)
                                val values=pixels(out)
                                arm.put("changed",values.indices.count{values[it]!=orig[it]}).put("output",fingerprint(values))
                                if(!oneArm){
                                val replay=ExportPerf.Trace("F")
                                replay.count("observe110",1)
                                val checkFrame=ExportPerf.record(replay){session.render(b,rect,stack){}}
                                try {check(pixels(checkFrame).contentEquals(values)){"replay mismatch"}}
                                finally{if(checkFrame!==out&&checkFrame!==b)checkFrame.recycle()}
                                val steps=JSONObject()
                                for(id in ids110){
                                    val k="step110"+id
                                    steps.put(id,JSONObject().put("ready",replay.value(k+"Ready"))
                                       .put("bypass",replay.value(k+"Bypass")).put("pixels",replay.value(k+"Changes")))
                                }
                                arm.put("steps",steps).put("repeatMatch",true)
                                }
                                check(pixels(b).contentEquals(orig)){"neutral modified"}
                                values
                            } finally {
                                if(out!==b)out.recycle()
                                auditNs=now()-rendered
                            }
                        }
                    }
                } finally {
                    probe?.close()
                    val elapsed=now()-begin
                    arm.put("auxAuditMs",auditNs*1e-6).put("netMs",(elapsed-auditNs)*1e-6).put("trace",trace.describe())
                    val runCounts=JSONObject()
                    for(id in ids110){
                        val counts=JSONObject()
                        for(k in listOf("InferenceSuccess","HtpReturned","HtpCpuFallback","HtpReferenceCpu",
                            "HtpSessionOpened","HtpWarmHit","HtpPrefetchHit"))counts.put(k,trace.value("portrait12AI103"+id+k))
                        if(id!="body_skin_unify")runCounts.put(id,counts)
                    }
                    arm.put("counts",runCounts).put("faces",trace.value("portraitReliableFaces"))
                    if(probe!=null)arm.put("contexts",JSONObject(probe.contexts110())).put("stats",JSONObject(probe.stats())).put("events",JSONArray(probe.events()))
                }
            }
            if(oneArm){
                row.put("order","B")
                runArm(true)
                return
            }
            val ref:IntArray
            val got:IntArray
            row.put("order",if(index%2==0)"AB" else "BA")
            if(index%2==0){ref=runArm(false);save();got=runArm(true)}
            else{got=runArm(true);save();ref=runArm(false)}
            var max=0;var diff=0;var over=0;var total=0L;var added=0;var lost=0;var touched=0
            for(i in orig.indices){
                if(ref[i]!=orig[i]||got[i]!=orig[i])touched++
                if(ref[i]==got[i])continue
                check((got[i] ushr 24)==(ref[i] ushr 24))
                diff++
                if(ref[i]==orig[i])added++
                if(got[i]==orig[i])lost++
                var peak=0
                for(s in 0..16 step 8){
                    val e=kotlin.math.abs(((got[i] ushr s) and 255)-((ref[i] ushr s) and 255))
                    peak=maxOf(e,peak);total+=e
                }
                if(peak>1)over++
                max=maxOf(max,peak)
            }
            row.put("union",touched).put("max",max).put("different",diff).put("absSum",total)
                .put("overOne",over).put("newlyChanged",added).put("lost",lost)
        }finally{b.recycle()}
    }
}
