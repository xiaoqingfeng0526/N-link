package org.nlink.portrait

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.studio.finish.Reshape24
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** Reuse the installed YuNet, with the complete five-point graph output. No SegFormer dependency. */
internal object FacePoints24 {
    fun analyze(modelRoot:File,image:Bitmap,checkpoint:()->Unit):List<Reshape24.Face> {
        checkpoint()
        val scale=640.0/maxOf(image.width,image.height)
        val w=(image.width*scale).roundToInt().coerceAtLeast(1)
        val h=(image.height*scale).roundToInt().coerceAtLeast(1)
        val scaled=Bitmap.createScaledBitmap(image,w,h,true)
        val px=try{Faces.pixels(scaled)}finally{if(scaled!==image)scaled.recycle()}
        val tensor=FloatArray(3*640*640)
        for(y in 0 until h)for(x in 0 until w) {
            val p=px[y*w+x]
            val i=y*640+x
            tensor[i]=(p and 255).toFloat()
            tensor[i+409600]=((p ushr 8) and 255).toFloat()
            tensor[i+819200]=((p ushr 16) and 255).toFloat()
        }
        checkpoint()
        val decoder=Reshape24.Decoder(w,h)
        OrtOps(modelRoot).use{ops->
            val id=ops.detectorId185()
            val model=ops.session(id)
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(tensor),
                longArrayOf(1,3,640,640)).use{input->
                checkpoint()
                ops.runModel(id,model,mapOf(model.inputNames.single() to input)).use{out->
                    for(s in intArrayOf(8,16,32)){
                        checkpoint()
                        decoder.append(s,YuNet.arr(out,"cls_$s"),YuNet.arr(out,"obj_$s"),
                            YuNet.arr(out,"bbox_$s"),YuNet.arr(out,"kps_$s"))
                    }
                }
            }
        }
        return decoder.result()
    }
}
