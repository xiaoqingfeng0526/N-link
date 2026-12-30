package com.nikonlink.app

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.gallery.studio.finish.ModelState
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target as PortraitTarget
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Worker thread, upright opaque SDR bitmap. All three operations start at the same input.
 * No app storage writes. The source binding is SHA-256 over packed RGB, not the file digest. */
internal object AiShape103 {
    private fun now() = SystemClock.elapsedRealtimeNanos()
    private fun checkpoint() {
        if (Thread.currentThread().isInterrupted) throw CancellationException("shape103 interrupted")
    }
    private fun rgb(b:Bitmap):ByteArray {
        val row=IntArray(b.width)
        val a=ByteArray(b.width*b.height*3)
        var i=0
        for (y in 0 until b.height) {
            b.getPixels(row,0,row.size,0,y,row.size,1)
            for (v in row) {
                a[i++]=(v ushr 16).toByte()
                a[i++]=(v ushr 8).toByte()
                a[i++]=v.toByte()
            }
        }
        return a
    }
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private inline fun <T> JSONObject.time(key:String, block:()->T):T {
        val t=now()
        return try { block() } finally { put(key,now()-t) }
    }
    private fun JSONObject.stop(status:String, detail:String):Nothing? {
        put("status",status).put("reason",detail.take(300))
        return null
    }
    private fun measure(input:ByteArray, block:(JSONObject)->ByteArray?):JSONObject {
        val row=JSONObject()
        val t=now()
        val pixels=try {
            checkpoint()
            block(row)
        } catch (e:CancellationException) { throw e }
        catch (e:PortraitHost.Unavailable) { row.stop(e.outcome.name,e.message.orEmpty()) }
        catch (e:FileNotFoundException) { row.stop("MODEL_MISSING",e.message.orEmpty()) }
        catch (e:IllegalArgumentException) { row.stop("REJECTED",e.message.orEmpty()) }
        catch (e:LinkageError) { row.stop("NATIVE_UNAVAILABLE",e.toString()) }
        catch (e:Exception) { row.stop("FAILED",e.toString()) }
        val readNs=row.optLong("readRgbNs",0L)
        row.put("elapsedNs",now()-t-readNs)
        if (pixels==null) return row
        check(input.size==pixels.size)
        row.time("auditNs") {
            var count=0
            var peak=0
            var i=0
            while (i<input.size) {
                if (input[i]!=pixels[i] || input[i+1]!=pixels[i+1] || input[i+2]!=pixels[i+2]) {
                    count++
                    for (k in i..i+2) peak=maxOf(peak,kotlin.math.abs((input[k].toInt() and 255)-(pixels[k].toInt() and 255)))
                }
                i+=3
            }
            row.put("changedPixels",count).put("maxRgbDiff",peak).put("outputSha256",digest(pixels))
                .put("status",if(count>0)"CHANGED" else "NO_CHANGE")
        }
        return row
    }

    fun run(context:Context,source:Bitmap):JSONObject {
        require(source.config==Bitmap.Config.ARGB_8888 && source.colorSpace?.isSrgb==true)
        val w=source.width
        val h=source.height
        val result=JSONObject().put("width",w).put("height",h)
        val input=result.time("packNs"){rgb(source)}
        val sha=digest(input)
        result.put("inputSha256",sha).put("digestFormat","RGB8 row-major")
        result.put("faceShape",measure(input){shape(context,source,sha,false,it)})
        result.put("bodyShape",measure(input){shape(context,source,sha,true,it)})
        result.put("bodySkinUnify",measure(input){j->
            j.put("strength",65)
            val key=FrameKey(sha,w,h,1,"identity","upright-srgb-bitmap103")
            val mapped=MappedRgb8(Rgb8(input,w,h,3*w),key.bounds)
            val stop=CancelSignal{Thread.currentThread().isInterrupted}
            PixelMasterEngine().use { engine ->
                val algorithm=engine.capabilities().single{it.id=="body_skin_unify"}
                val prepared=j.time("prepareNs"){
                    engine.prepare(PortraitHost.root(context),AnalysisRequest(key,mapped,algorithm,stop))
                }
                if(prepared.outcome==Outcome.CANCELED) throw CancellationException()
                val effect=prepared.prepared ?: return@measure j.stop(prepared.outcome.name,prepared.diagnostic)
                effect.use {
                    val warning=(it as? BodyStep46)?.warning
                    if (warning!=null) j.put("warning",warning)
                    val dst=Rgb8(ByteArray(input.size),w,h,3*w)
                    val status=j.time("renderNs"){
                        it.render(RenderRequest(key,mapped,key.bounds,dst,.65f,Selection(PortraitTarget.MAIN_FACE),stop))
                    }
                    if(status.outcome==Outcome.CANCELED) throw CancellationException()
                    if(status.outcome==Outcome.READY) dst.data
                    else j.stop(status.outcome.name,warning ?: status.diagnostic)
                }
            }
        })
        return result
    }

    private fun shape(c:Context,b:Bitmap,sha:String,body:Boolean,j:JSONObject):ByteArray? {
        val faces=j.time("detectNs"){
            try { ReshapeBitmap24.detect(c,b,::checkpoint) }
            catch(e:FileNotFoundException){throw e}
            catch(e:IOException){if(e.message?.contains("MODEL_CORRUPT")==true)
                throw PortraitHost.Unavailable(Outcome.MODEL_CORRUPT,e.message.orEmpty()) else throw e}
        }
        j.put("faceCount",faces.size)
        val index=faces.indices.maxByOrNull { i->faces[i].let{(it.right-it.left)*(it.bottom-it.top)} }
        if(index==null && !body) return j.stop("NO_FACE","YuNet returned no reliable face")
        val face=index?.let{faces[it]}
        val edit=if(body) Reshape24.Edit(face=index?:0,waist=20,taper=10)
                 else Reshape24.Edit(face=checkNotNull(index),slim=25,eyes=15,chin=8)
        j.put("edit",edit.toString())
        val band=if(body) {
            val state=j.time("personCheckNs"){MaskModels.state(c,MaskModel.PERSON,true)}
            j.put("personModel",state.name)
            if (state!=ModelState.INSTALLED) return j.stop("MODEL_"+state.name,"PERSON")
            val person=j.time("personNs"){
                runBlocking {
                    LocalSemanticSelection.detectOwned(c,LocalSemanticSelection.Mode.PERSON,
                        checkNotNull(b.copy(Bitmap.Config.ARGB_8888,false)))
                }
            }
            j.put("personNetMs",person.timing.netMs).put("personLoadMs",person.timing.loadMs)
                .put("personFraction",person.fraction.toDouble())
            val mask=person.raster ?: return j.stop("UNSAFE_MASK","PERSON rejected this image")
            // One synthetic tap below the largest face, never search for a passing row.
            val x=if(b.width==1280 && b.height==800).475f else face?.let{(it.left+it.right)*.5f} ?: .5f
            val y=if(b.width==1280 && b.height==800).54f else face?.let{(it.bottom+maxOf(.20f,1.65f*(it.bottom-it.top))).coerceAtMost(.84f)} ?: .70f
            j.put("simulatedTapX",x.toDouble()).put("simulatedTapY",y.toDouble())
            j.time("bandNs"){ReshapeBitmap24.band(mask,x,y)}
                ?: return j.stop("UNSAFE_MASK","No distinct two-sided torso contour at simulated tap")
        } else null
        val record=ReshapeHistory48.capture(listOf(edit),faces,band,sha)
        val recipe=FinishRecipe(color=ColorLayer(reshape=record))
        j.time("preflightNs"){ShapeRender48.preflight(c,recipe)}
        val saved=ReshapeHistory48.decode(record)
        saved.checkFaces(faces,sha)
        val mesh=j.time("meshNs"){Reshape24.combine(b.width,b.height,faces,saved.edits,band,::checkpoint)}
        val out=j.time("renderNs"){ShapeRender48.apply(b,mesh,null,recipe,::checkpoint)}
        return try { j.time("readRgbNs"){rgb(out)} } finally { if(out!==b) out.recycle() }
    }
}
