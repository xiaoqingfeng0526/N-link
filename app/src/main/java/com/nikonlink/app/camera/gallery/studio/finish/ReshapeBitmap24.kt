package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import org.nlink.portrait.FacePoints24
import kotlinx.coroutines.async
import kotlinx.coroutines.delay

/** CPU reference for upright, opaque SDR. The caller owns both source and returned independent copy. */
internal object ReshapeBitmap24 {
    fun acceptsLocal(local:PhotoLocal)=local.optics.neutral && local.repairs.isEmpty() &&
        local.masks.none{it.spatial || (it.kind.requiresRaster && it.raster==null)}

    fun detect(context:Context,neutralBitmap:Bitmap,checkpoint:()->Unit={}):List<Reshape24.Face> =
        FacePoints24.analyze(PortraitHost.root(context),neutralBitmap,checkpoint)

    fun band(raster:LocalRaster,x:Float,y:Float):Reshape24.Body? =
        Reshape24.Body.fromPerson(raster.decode(),raster.w,raster.h,x,y)

    fun reproject(raster:LocalRaster,mesh:Reshape24.Mesh,checkpoint:()->Unit={}):LocalRaster {
        checkpoint()
        return LocalRaster.of(raster.w,raster.h,mesh.reproject(raster.decode(),raster.w,raster.h,checkpoint))
    }

    /** Invocation is synchronous on an IO/compute thread. Segmentation owns its input copy. */
    fun resolve(context:Context,neutralBitmap:Bitmap,recipe:String,sourceSha:String?=null,
        checkpoint:()->Unit={}):Reshape24.Mesh {
        checkpoint()
        val state=ReshapeHistory48.decode(recipe)
        require(!state.blocked){"自动塑形仅限单人面部，请逐张确认多人或身体选区"}
        val faces=detect(context,neutralBitmap,checkpoint)
        state.checkFaces(faces,sourceSha)
        val body=state.anchor?.let { anchor ->
            checkpoint()
            val mask=kotlinx.coroutines.runBlocking {
                val pending=async {
                    LocalSemanticSelection.detectOwned(context,LocalSemanticSelection.Mode.PERSON,
                        checkNotNull(neutralBitmap.copy(Bitmap.Config.ARGB_8888,false))).raster
                }
                // The caller may run outside a coroutine. Cancellation propagates
                // to detectOwned and terminates any in-flight ORT RunOptions.
                while(!pending.isCompleted){checkpoint();delay(24)}
                pending.await()
            }
            checkpoint()
            requireNotNull(mask?.let{band(it,anchor.x,anchor.y)}){"人物轮廓不再可靠，请重新选择躯干"}
        }
        return Reshape24.combine(neutralBitmap.width,neutralBitmap.height,faces,state.edits,body,checkpoint)
    }

    fun apply(bitmap:Bitmap,mesh:Reshape24.Mesh,checkpoint:()->Unit={}):Bitmap {
        val w=bitmap.width;val h=bitmap.height
        require(bitmap.config==Bitmap.Config.ARGB_8888 && bitmap.colorSpace?.isSrgb==true &&
            (Build.VERSION.SDK_INT<34 || !bitmap.hasGainmap())){"塑形试验仅支持 SDR sRGB 位图"}
        require(w in 32..4096 && h in 32..4096 && w.toLong()*h<=8_000_000L){"请使用条带接口处理大图"}
        val op=ReshapeRows31(mesh,w,h,96,checkpoint)
        val dst=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            op.run(op.scratchBytes,checkpoint,{top,bottom,scan,offset->
                bitmap.getPixels(scan,offset,w,0,top,w,bottom-top)
                for(i in offset until offset+(bottom-top)*w)
                    require((scan[i] ushr 24)==255){"塑形试验暂不接受透明图层"}
            },{top,out->
                dst.setPixels(out,0,w,0,top,w,out.size/w)
            })
            return dst
        } catch(t:Throwable){dst.recycle();throw t}
    }
}
