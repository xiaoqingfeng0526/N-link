package com.nikonlink.app

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt

/** Call from the instrumentation worker. No picker, model installation, download or file export.
 * Ownership of source remains with the caller. All masks use the upright display coordinates. */
internal object AiMasks103 {
    private fun now() = SystemClock.elapsedRealtimeNanos()
    private fun ms(start: Long) = (now() - start) / 1_000_000.0

    fun run(context: Context, source: Bitmap): JSONObject {
        require(!source.isRecycled)
        val start = now()
        val log = JSONObject().put("sourceWidth",source.width).put("sourceHeight",source.height)
        // Same long-edge clamp as the three owned production entries. Keep memory bounded on 45MP.
        val s = minOf(1f,768f / maxOf(source.width,source.height))
        val w = (s * source.width).roundToInt().coerceAtLeast(1)
        val h = (s * source.height).roundToInt().coerceAtLeast(1)
        val preview = if (w == source.width && h == source.height) source
            else Bitmap.createScaledBitmap(source,w,h,true)
        try {
            log.put("width",w).put("height",h).put("resizeMs",ms(start))
            fun owned() = checkNotNull(preview.copy(Bitmap.Config.ARGB_8888,false)).also {
                check(it !== preview && it !== source)
            }
            val models = JSONObject()
            log.put("models",models)
            val ready = mutableSetOf<MaskModel>()
            for (m in MaskModel.entries) {
                val info = JSONObject().put("expectedSha256",m.hash).put("bytes",m.bytes)
                val t = now()
                try {
                    val state = MaskModels.state(context,m,true)
                    info.put("state",state.name)
                    if (state == ModelState.INSTALLED || state == ModelState.BUILT_IN) ready += m
                } catch (e: Exception) {
                    if (e is CancellationException || e is InterruptedException) throw e
                    info.put("state","CHECK_ERROR").put("error",e.javaClass.name)
                }
                models.put(m.id,info.put("verifyMs",ms(t)))
            }

            fun measure(key:String,group:MaskModelGroup,
                        work:suspend (JSONObject)->LocalRaster?):LocalRaster? {
                val row=JSONObject()
                log.put(key,row)
                val missing=group.parts.filterNot{it in ready}.map{it.id}
                if(missing.isNotEmpty()){
                    row.put("status","RESOURCE_UNAVAILABLE").put("unavailable",JSONArray(missing))
                    return null
                }
                val t=now()
                try {
                    val raster=runBlocking { work(row) }
                    row.put("elapsedMs",ms(t))
                    if(raster==null){
                        row.put("status","EMPTY")
                        return null
                    }
                    val stats=now()
                    check(raster.w==w && raster.h==h)
                    val a=raster.decode()
                    var nz=0
                    var half=0
                    var sum=0L
                    for (b in a) {
                        val v=b.toInt() and 255
                        if(v>0) nz++
                        if(v>=128) half++
                        sum+=v
                    }
                    val sha=MessageDigest.getInstance("SHA-256").digest(a).joinToString("") {
                        (it.toInt() and 255).toString(16).padStart(2,'0')
                    }
                    row.put("w",w).put("h",h).put("pixels",a.size)
                        .put("nonzero",nz).put("ge128",half).put("alphaSum",sum).put("alphaSha256",sha)
                        .put("status",if(nz==0)"ZERO_MASK" else if(sum==a.size*255L)"FULL_MASK" else "MASK")
                        .put("statsMs",ms(stats))
                    return raster
                } catch(e:Throwable) {
                    if(e !is Exception && e !is LinkageError) throw e
                    if(e is CancellationException || e is InterruptedException) throw e
                    if(!row.has("elapsedMs"))row.put("elapsedMs",ms(t))
                    row.put("status","ERROR").put("error",e.javaClass.name)
                    return null
                }
            }
            val subject=measure("subject",MaskModelGroup.SUBJECT){ row->
                val t=now()
                var at=0L
                val mask=SubjectSelection.detectOwned(context,owned()){at=now()}
                if(at!=0L)row.put("beforeRunMs",(at-t)/1_000_000.0)
                mask
            }
            val back=measure("background",MaskModelGroup.SUBJECT){ row->
                row.put("derivedFrom","subject")
                LocalRaster.background(subject)
            }
            if(subject==null && log.getJSONObject("subject").optString("status")=="ERROR")
                log.getJSONObject("background").put("status","UPSTREAM_ERROR")
            if(subject!=null && back!=null){
                val a=subject.decode()
                val b=back.decode()
                val errors=a.indices.count{(a[it].toInt() and 255)+(b[it].toInt() and 255)!=255}
                log.getJSONObject("background").put("complementErrors",errors).also {
                    if(errors!=0)it.put("status","COMPLEMENT_ERROR")
                }
            }
            for(mode in listOf(LocalSemanticSelection.Mode.PERSON,LocalSemanticSelection.Mode.SKY)) {
                val group=if(mode==LocalSemanticSelection.Mode.PERSON)MaskModelGroup.PERSON else MaskModelGroup.SKY
                measure(mode.id,group){ row->
                    val result=LocalSemanticSelection.detectOwned(context,mode,owned())
                    val t=result.timing
                    row.put("prepareMs",t.prepareMs).put("loadMs",t.loadMs).put("netMs",t.netMs)
                        .put("refineMs",t.refineMs).put("confidence",result.confidence.toDouble())
                        .put("fraction",result.fraction.toDouble())
                    result.raster
                }
            }
            val imageKey=Any() // fresh identity per source; second prompt must not reuse another image
            val positive=LocalObjectSelection.Prompt(LocalPoint(.51f,.46f),true)
            val negative=LocalObjectSelection.Prompt(LocalPoint(.1f,.14f),false)
            for(refine in listOf(false,true)){
                measure(if(refine)"objectRefine" else "object",MaskModelGroup.OBJECT){ row->
                    val points=if(refine)listOf(positive,negative) else listOf(positive)
                    row.put("prompts",if(refine)"+(.51,.46) -(.10,.14)" else "+(.51,.46)")
                    val result=LocalObjectSelection.detectOwned(context,imageKey,owned(),points)
                    val t=result.timing
                    row.put("encodeMs",t.encodeMs).put("decoderLoadMs",t.decoderLoadMs)
                        .put("decodeMs",t.decodeMs).put("refineMs",t.refineMs).put("reused",t.reused)
                    result.raster
                }
            }
            return log.put("totalWithChecksMs",ms(start))
        } finally {
            if(preview !== source)preview.recycle()
        }
    }
}
