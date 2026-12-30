package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut

/** One immutable prediction for the upright source. Never run the student on a viewport. */
internal class ColorOriginal55 private constructor(
    private val aes:AesLook?,private val params:AesCoefficients?,private val lut:CubeLut?,
    private val curveGrade:OriginalCurveGradeP1?=null
) {
    /** Request identities are intentionally referential. Re-entering identical settings
     * after A -> B -> A does not make a suspended first A valid again. */
    internal class Request(val uri:String,val sha:String,val width:Int,val height:Int,val orientation:Int,val recipe:FinishRecipe) {
        init {
            require(uri.isNotBlank()&&digest.matches(sha)&&width>0&&height>0&&orientation in 1..8&&accepts(recipe))
        }
        fun requireSource(uri:String,sha:String?,width:Int,height:Int,orientation:Int){
            require(this.uri==uri&&this.sha==sha&&this.width==width&&this.height==height&&this.orientation==orientation){
                "原图方向、尺寸或版本已改变，请重新打开照片"
            }
        }
        fun requireCurrent(current:Request?){
            if(this!==current)throw java.util.concurrent.CancellationException("old original color request")
        }
        fun resolve(current:()->Request?,predict:()->AesCoefficients?):ColorOriginal55 {
            requireCurrent(current())
            return prepare(recipe,predict).also { requireCurrent(current()) }
        }
    }
    companion object {
        private val digest=Regex("[0-9a-fA-F]{64}")
        fun accepts(r:FinishRecipe):Boolean {
            if(!r.photoCrop.isIdentity || !r.photoLocal.neutral || r.automaticMasks.isNotEmpty() ||
                r.layout!=LayoutLayer() || r.marks!=MarksLayer() || r.export.ultraHdr)return false
            val c=r.color
            if(r.version==FinishRecipe.CURRENT_VERSION && OriginalCurveGradeP1.accepts(c))return true
            if(c.copy(source=ColorSource.NONE,cubePath=null,cubeSha256="",crossModel=false,aes=null)!=ColorLayer())return false
            if(c.aes!=null&&(c.aes.style==null||c.aes.strength !in 0f..1f||c.aes.localStrength !in 0f..1f))return false
            return when(c.source){
                ColorSource.NONE -> c.aes?.active==true
                ColorSource.CUBE -> !c.cubePath.isNullOrBlank()&&digest.matches(c.cubeSha256)
                else -> false
            }
        }
        fun supported(input:FinishIo.Decoded?,r:FinishRecipe):Boolean {
            val d=input?:return false
            return !d.editorOffline&&d.sourceUri?.scheme=="content"&&d.rawPreview==null&&
                !d.rawDeveloped&&d.editorRawInfo==null&&d.originalOrientation in 1..8&&d.sourceWidth>0&&d.sourceHeight>0&&
                (d.photo.filename.endsWith(".jpg",true)||d.photo.filename.endsWith(".jpeg",true))&&
                d.editorSourceSha?.let(digest::matches)==true&&d.bitmap.colorSpace?.isSrgb==true&&
                (android.os.Build.VERSION.SDK_INT<34||!d.bitmap.hasGainmap())&&accepts(r)
        }

        fun prepare(r:FinishRecipe,predict:()->AesCoefficients?):ColorOriginal55 {
            require(accepts(r))
            val c=r.color
            if(OriginalCurveGradeP1.accepts(c))return ColorOriginal55(null,null,null,OriginalCurveGradeP1.prepare(c))
            val style=c.aes?.takeIf{it.active}
            val lut=if(c.source==ColorSource.CUBE)ColorPipeline.readCube(c)else null
            val params=if(style!=null)requireNotNull(predict()){"缺少整图智能底色参数，保留编辑代理"}else null
            return ColorOriginal55(style,params,lut)
        }
    }

    /** Source tile is borrowed. One output plus one row, no full-size intermediate. */
    fun render(tile:EditorJpegOriginal.Tile,check:()->Unit):EditorJpegOriginal.Tile {
        check()
        val src=tile.bitmap
        val box=tile.plan.uprightHalo
        val w=requireNotNull(tile.fullWidth)
        val h=requireNotNull(tile.fullHeight)
        require(src.width==box.width&&src.height==box.height&&box.r<=w&&box.b<=h)
        require(src.colorSpace?.isSrgb==true&&src.config==Bitmap.Config.ARGB_8888)
        val row=IntArray(box.width)
        val exact=if(aes!=null)AesRender.QuantizedBoundaryRepair(requireNotNull(params),aes,box.l,w,h,row.size)else null
        val dst=Bitmap.createBitmap(box.width,box.height,Bitmap.Config.ARGB_8888)
        try {
            dst.setHasAlpha(false)
            for(y in 0 until box.height){
                check()
                src.getPixels(row,0,row.size,0,y,row.size,1)
                for(x in row.indices){
                    val code=exact?.pixelAt(row[x],x,box.t+y)?:row[x]
                    row[x]=curveGrade?.pixel(code)?:lut?.packedExact(code)?:code
                }
                dst.setPixels(row,0,row.size,0,y,row.size,1)
            }
            check()
            return tile.copy(bitmap=dst)
        }catch(t:Throwable){
            dst.recycle()
            throw t
        }
    }
}
