package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import android.net.Uri
import com.nikonlink.app.camera.gallery.PhotoOrientation

/** Open/hold one physical JPEG region decoder per active photo. Native NEF output is already
 * oriented and must not enter this encoded-raster transform. */
internal class EditorJpegOriginal private constructor(
    private val decoder:BitmapRegionDecoder,
    private val descriptor:android.os.ParcelFileDescriptor,
    private val orientation:Int
):AutoCloseable{
    val width get()=if(orientation>=5)decoder.height else decoder.width
    val height get()=if(orientation>=5)decoder.width else decoder.height
    private var dead=false
    internal data class Tile(val bitmap:Bitmap,val plan:EditorRegionGeometry.Plan,
        val fullWidth:Int?=null,val fullHeight:Int?=null):AutoCloseable{
        override fun close(){bitmap.recycle()}
    }
    @Synchronized fun read(view:EditorRegionGeometry.Box,halo:Int,checkpoint:()->Unit):Tile{
        check(!dead);checkpoint()
        val plan=EditorRegionGeometry.plan(decoder.width,decoder.height,orientation,view,halo)
        val r=plan.sensor
        require(r.width.toLong()*r.height<=4L*1024*1024){"细节视窗超出安全内存预算"}
        val raw=requireNotNull(decoder.decodeRegion(Rect(r.l,r.t,r.r,r.b),BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
        }))
        try{
            checkpoint()
            val upright=PhotoOrientation.apply(raw,orientation)
            try{
                checkpoint()
                require(upright.width==plan.uprightHalo.width&&upright.height==plan.uprightHalo.height)
                return Tile(upright,plan,width,height)
            }catch(t:Throwable){if(upright!==raw)upright.recycle();throw t}
            finally{if(upright!==raw)raw.recycle()}
        }catch(t:Throwable){if(!raw.isRecycled)raw.recycle();throw t}
    }
    @Synchronized override fun close(){if(dead)return;dead=true;try{decoder.recycle()}finally{descriptor.close()}}
    companion object{
        // The private JPEG is already upright. Never apply the source EXIF twice.
        fun openStaged54(resolver:ContentResolver,file:java.io.File,width:Int,height:Int,
                         checkpoint:()->Unit):EditorJpegOriginal {
            val reader=open(resolver,Uri.fromFile(file),1)
            try {
                require(reader.width==width && reader.height==height){"原尺寸预览不匹配"}
                checkpoint()
                return reader
            } catch(t:Throwable){ reader.close();throw t }
        }
        fun open(resolver:ContentResolver,uri:Uri,orientation:Int):EditorJpegOriginal{
            require(orientation in 1..8)
            val file=requireNotNull(resolver.openFileDescriptor(uri,"r"))
            try{
                val decoder=requireNotNull(BitmapRegionDecoder.newInstance(file.fileDescriptor,false))
                return EditorJpegOriginal(decoder,file,orientation)
            }catch(t:Throwable){file.close();throw t}
        }
    }
}
