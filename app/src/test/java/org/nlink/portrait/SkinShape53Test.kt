package org.nlink.portrait

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import java.util.BitSet
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class SkinShape53Test {
    private val sha="c".repeat(64)
    private val shape="R48;$sha;2;-;0,0.23,0.33,0.1;0,70,60,0,0,0,0,0"
    private val right=SkinProtection(1f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,sha,listOf(1))
    private val aes=AesLook(AesStyle.FLUX.wireId)
    private val cube=ColorLayer(reshape=shape,skinGuard=right,source=ColorSource.CUBE,
        cubePath="photo.cube",cubeSha256="a".repeat(64))
    private val frame=FrameKey(sha,161,113,6,"optics-off",PortraitHost.ANALYSIS)
    private val source=ExportLayer(sizeMode=SizeMode.SOURCE)
    private val epoch get()=PortraitHost.exportModelGeneration12()
    private fun recipe(c:ColorLayer)=FinishRecipe(color=c,export=source)

    @Test fun ordinaryShapeProtectionNeedsAValidGradeAndSameImageButIndependentTarget() {
        val ai=ColorLayer(reshape=shape,skinGuard=right,aes=aes)
        for(color in listOf(cube,ai,cube.copy(aes=aes))){
            val r=recipe(color)
            assertNull(SkinProtection.reason(r))
            assertNull(SkinProtection.reason(r.copy(export=ExportLayer())))
            SkinGrade44.checkRecipe(r)
            assertNotNull(SkinProtection.reason(r.copy(export=source.copy(ultraHdr=true))))
            assertNotNull(SkinProtection.reason(r.copy(photoCrop=PhotoCrop(turns=1))))
            assertNotNull(SkinProtection.reason(r.copy(color=color.copy(
                skinGuard=right.copy(selectedSource="b".repeat(64))))))
        }
        val native=PortraitLayer("neutral_gray","r","b".repeat(64),.45f,nativeTexture=true)
        val guarded=recipe(cube.copy(portrait=native))
        assertNull(SkinProtection.reason(guarded))
        assertNotNull(SkinProtection.reason(guarded.copy(export=ExportLayer())))
        for(invalid in listOf(cube.copy(cubePath=""),cube.copy(cubeSha256="a"),
            cube.copy(reshape="R48;blocked"),cube.copy(reshape="bad"),cube.copy(adjust=Adjust(contrast=.2f)),
            ai.copy(aes=null),ai.copy(aes=aes.copy(strength=0f)),ai.copy(aes=aes.copy(styleId="bad")),
            ai.copy(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM),ai.copy(source=ColorSource.NP3))){
            assertNotNull(SkinProtection.reason(recipe(invalid)))
        }
    }

    @Test fun shapeInputRowsAreNotOverlappingJpegHaloStrips() {
        val ledger=SkinShapeRows53(161,113)
        fun invalid(top:Int,count:Int,width:Int=161,height:Int=113,cols:Int=161) {
            assertThrows(IllegalArgumentException::class.java) { ledger.record(0,top,cols,count,width,height) }
        }
        invalid(1,112)
        invalid(0,56,80,56,80)
        invalid(0,113,cols=160)
        ledger.record(0,0,161,96,161,113)
        invalid(0,96)
        invalid(95,18)
        invalid(97,16)
        invalid(96,18)
        assertFalse(ledger.complete())
        ledger.record(0,96,161,17,161,113)
        assertTrue(ledger.complete())
        ledger.clear()
        assertFalse(ledger.complete())
        ledger.record(0,0,161,113,161,113)
        assertTrue(ledger.complete())
    }

    private fun region(id:Int,box:Rect,alpha:Int=255)=
        Faces.Region(box,ByteArray(box.width()*box.height()){alpha.toByte()},.98f,id)
    private fun skin(g:SkinProtection,regions:List<Faces.Region>,veto:BitSet=BitSet())=
        SkinGrade44.fromRegions53(Uri.EMPTY,frame,epoch,80,56,regions,veto,g,CancelSignal{false},true)
    private fun bitmap(w:Int,h:Int,color:Int)=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{eraseColor(color)}

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun emptySupportInUnselectedFaceAndASeparateDarkHairRemainExcludedAcrossBands() {
        val left=region(0,Rect(6,5,39,51),0)
        val selected=region(1,Rect(33,9,72,47))
        val veto=BitSet().apply{set(27*80+50)}
        val skin=skin(right,listOf(left,selected),veto)
        val posed=0xffc67245.toInt()
        val graded=0xff315782.toInt()
        for((top,count) in listOf(0 to 55,55 to 58)) {
            val a=bitmap(161,count,posed)
            val b=bitmap(161,count,graded)
            try {
                skin.apply(right,a,b,0,top,161,113){}
                val y=if(top==0)count-1 else 0
                assertEquals(graded,b.getPixel(72,y))
                assertEquals(graded,b.getPixel(101,y))
                assertEquals(posed,b.getPixel(118,y))
                assertEquals(graded,b.getPixel(152,y))
                assertEquals(posed,a.getPixel(101,y))
                if(top==0)assertThrows(IllegalStateException::class.java){skin.checkCoverage53()}
            } finally {a.recycle();b.recycle()}
        }
        skin.checkCoverage53()
        skin.restart()
        assertThrows(IllegalStateException::class.java){skin.checkCoverage53()}
        assertThrows(IllegalArgumentException::class.java){skin(right.copy(selected=listOf(2)),listOf(left,selected))}
        assertThrows(IllegalArgumentException::class.java){
            skin(right.copy(selectedSource="a".repeat(64)),listOf(left,selected))
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun mainUsesFullFrameProjectedAreaAndCannotReuseAChangedTargetOrCanceledPass() {
        val main=SkinProtection(1f,SkinProtectionMode.RESTORE)
        val small=region(0,Rect(3,8,28,39))
        val large=region(1,Rect(42,4,78,42))
        val skin=skin(main,listOf(small,large))
        assertEquals(1,skin.info.second.maxBy{it.bounds.width.toLong()*it.bounds.height}.id)
        val a=bitmap(161,113,0xffa97b66.toInt())
        val b=bitmap(161,113,0xff4433aa.toInt())
        try {
            assertThrows(IllegalArgumentException::class.java){skin.apply(right,a,b,0,0,161,113){}}
            assertThrows(IllegalArgumentException::class.java){skin.apply(main,a,a,0,0,161,113){}}
            var checkpoints=0
            assertThrows(InterruptedException::class.java){
                skin.apply(main,a,b,0,0,161,113){if(++checkpoints==4)throw InterruptedException()}
            }
            assertThrows(IllegalStateException::class.java){skin.checkCoverage53()}
            skin.apply(main,a,b,0,0,161,113){}
            skin.checkCoverage53()
            assertEquals(a.getPixel(120,40),b.getPixel(120,40))
            assertNotEquals(a.getPixel(30,40),b.getPixel(30,40))
            val empty=skin(main,emptyList())
            b.eraseColor(0xff4433aa.toInt())
            empty.apply(main,a,b,0,0,161,113){}
            empty.checkCoverage53()
            assertEquals(0xff4433aa.toInt(),b.getPixel(120,40))
        } finally {a.recycle();b.recycle()}
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun borrowedProxyRequiresExportShapeExactSourceAndUprightSrgbExtent() {
        val uri=Uri.parse("content://nlink/52")
        val photo=FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","pair.jpeg")
        val b=bitmap(80,56,0xff987655.toInt())
        val input=FinishIo.Decoded(b,photo,null,.5f,"",1280,sourceUri=uri,sourceWidth=161,
            sourceHeight=113,originalOrientation=6,editorSourceSha=sha)
        try {
            SkinGrade44.checkBorrowed53(input,uri,sha,true,true)
            for(invalid in listOf(input.copy(sourceUri=Uri.EMPTY),input.copy(editorSourceSha="d".repeat(64)),
                input.copy(sourceWidth=113,sourceHeight=161),input.copy(rawDeveloped=true),
                input.copy(editorOffline=true),input.copy(originalOrientation=0),
                input.copy(photo=photo.copy(filename="pair.nef")))) {
                assertThrows(IllegalArgumentException::class.java){
                    SkinGrade44.checkBorrowed53(invalid,uri,sha,true,true)
                }
            }
            assertThrows(IllegalArgumentException::class.java){SkinGrade44.checkBorrowed53(input,uri,sha,false,true)}
            assertThrows(IllegalArgumentException::class.java){SkinGrade44.checkBorrowed53(input,uri,sha,true,false)}
            assertFalse(b.isRecycled)
        } finally { b.recycle() }
        assertThrows(IllegalArgumentException::class.java){SkinGrade44.checkBorrowed53(input,uri,sha,true,true)}
    }
}
