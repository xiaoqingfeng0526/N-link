package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.DataInputStream
import org.junit.Assert.*
import org.junit.Test

class ReshapeCombo52Test {
    private val aes=AesLook(AesStyle.FLUX.wireId,.82f,.67f)
    private val cube=ColorLayer(source=ColorSource.CUBE,cubePath="photo.cube",cubeSha256="a".repeat(64))
    private val both=cube.copy(aes=aes)
    private val output=ExportLayer(sizeMode=SizeMode.SOURCE)
    private val r=FinishRecipe(color=both,export=output)

    @Test fun colourRequiresOperatorAndAcceptsOnlyTheSupportedLayers(){
        val ordinary=PortraitLayer("textured","test","a".repeat(64),.7f)
        val stale=both.copy(filter=BuiltinFilter.WARM_FILM,filterIntensity=.4f)
        for(c in listOf(cube,ColorLayer(aes=aes),both,stale,both.copy(portrait=ordinary))){
            assertTrue(ReshapeJpeg31.acceptsStage52(r.copy(color=c),true))
            assertFalse(ReshapeJpeg31.acceptsStage52(r.copy(color=c),false))
        }
        assertTrue(ReshapeJpeg31.acceptsStage52(r.copy(color=ColorLayer()),false))
        for(c in listOf(both.copy(source=ColorSource.NONE),both.copy(cubePath=" "),both.copy(cubeSha256=""),
                both.copy(source=ColorSource.BUILTIN),both.copy(source=ColorSource.NP3),
                both.copy(adjust=Adjust(brightness=.001f)),both.copy(skinGuard=SkinProtection(.2f)),
                both.copy(portrait=ordinary.copy(nativeTexture=true)),both.copy(aes=aes.copy(strength=Float.NaN)),
                both.copy(aes=aes.copy(localStrength=1.2f)),both.copy(aes=aes.copy(styleId="unavailable")),
                both.copy(staticBase=StaticColorBase("test","b".repeat(64),"",1f,StaticBaseScope.PORTABLE)))){
            assertFalse(ReshapeJpeg31.acceptsStage52(r.copy(color=c),true))
        }
        assertFalse(ReshapeJpeg31.acceptsStage52(r.copy(export=output.copy(ultraHdr=true)),true))
        assertFalse(ReshapeJpeg31.acceptsStage52(r.copy(export=output.copy(sizeMode=SizeMode.SOCIAL)),true))
        fun mask(m:LocalMask)=ReshapeJpeg31.acceptsStage52(r.copy(photoLocal=PhotoLocal(masks=listOf(m))),true)
        assertTrue(mask(LocalMask(LocalMaskKind.LINEAR,exposure=.3f)))
        assertFalse(mask(LocalMask(LocalMaskKind.PERSON,exposure=.3f)))
        assertFalse(mask(LocalMask(LocalMaskKind.LINEAR,clarity=1f)))
    }

    @Test fun gainMapAndMpfAreRejectedEvenAfterExifOrWithPadding(){
        fun inspect(mark:Int,tag:String){
            val bytes=tag.toByteArray()
            val header=byteArrayOf(-1,-40,-1,-31,0,6,69,120,105,102,-1,-1,mark.toByte(),0,(bytes.size+2).toByte())+
                bytes+byteArrayOf(-1,-38)
            ReshapeJpeg31.checkSdrHeader(DataInputStream(header.inputStream()))
        }
        inspect(0xe1,"ordinary XMP Semantic=Portrait")
        inspect(0xe2,"ICC_PROFILE")
        for(mark in listOf(0xe1,0xe2))for(tag in listOf("MPF\u0000","XMP hdrgm:Version=1",
                "XMP http://ns.adobe.com/hdr-gain-map/1.0/","Item:Semantic='GainMap'",
                "XMP urn:iso:std:iso:ts:21496:-1"))
            assertThrows(IllegalArgumentException::class.java){inspect(mark,tag)}
    }

    private fun mesh(w:Int,h:Int):Reshape24.Mesh {
        val face=Reshape24.Face(.22f,.09f,.58f,.54f,Reshape24.Point(.32f,.25f),Reshape24.Point(.48f,.25f),
            Reshape24.Point(.4f,.324f),Reshape24.Point(.34f,.401f),Reshape24.Point(.46f,.401f),.97f)
        return Reshape24.build(w,h,listOf(face),Reshape24.Edit(eyes=90,slim=80,chin=-100))
    }

    @Test fun spatialAesThenPhotographyCubeMatchesWholeFrameBeforeWarp(){
        val w=259;val h=293
        val m=mesh(w,h)
        val source=IntArray(w*h){0xff000000.toInt() or ((it*1371157) and 0xffffff)}
        val lut=requireNotNull(CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n0 1 0\n0 0 .8\n0 1 .8\n1 0 0\n1 1 0\n1 0 .8\n1 1 .8\n"))
        val model=AesCoefficients(FloatArray(99){(it%33)/32f},FloatArray(12),
            FloatArray(12*8*16*16){if(it/(8*16*16)==3)(it/16%16-8)*.25f else 0f})
        for(mode in 1..3){
            fun process(p:IntArray,top:Int,rows:Int){
                assertEquals(w*rows,p.size)
                if(mode and 1!=0)for(j in 0 until rows){
                    val line=p.copyOfRange(j*w,(j+1)*w)
                    AesRender.row(line,model,aes,0,top+j,w,h)
                    line.copyInto(p,j*w)
                }
                if(mode and 2!=0)for(i in p.indices)p[i]=lut.packedExact(p[i])
            }
            val full=source.copyOf()
            process(full,0,h)
            val ref=IntArray(w*h)
            m.renderRows(full,w,h,0,0,ref)
            assertFalse(ref.contentEquals(source))
            assertFalse(ref.contentEquals(full))
            if(mode==3){
                val reversed=IntArray(w*h)
                m.renderRows(source,w,h,0,0,reversed)
                process(reversed,0,h)
                assertFalse(ref.contentEquals(reversed))
            }
            for(lines in listOf(8,37,96,128)){
                val op=ReshapeRows31(m,w,h,lines)
                var consumed=0
                val stream=op.portraitReader({},{p,y,n->
                    assertEquals(consumed,y)
                    process(p,y,n)
                    consumed+=n
                }){a,b,p,offset->source.copyInto(p,offset,a*w,b*w)}
                val actual=IntArray(w*h)
                op.run(op.scratchBytes,{},stream){top,p->p.copyInto(actual,top*w)}
                assertEquals(h,consumed)
                assertArrayEquals(ref,actual)
            }
        }
    }

    @Test fun cancellationInsidePrefixDoesNotPublishPartialOutputAndBudgetIncludesTail(){
        val w=259;val h=293
        val op=ReshapeRows31(mesh(w,h),w,h,96)
        val plain=op.preprocessBytes52(false,false)
        assertEquals(4L*w*(96+h%96)+32L*w*96,plain)
        assertEquals(plain+16L*w*96+64L*w,op.preprocessBytes52(true,true))
        var stop=false
        val checkpoint={if(stop)throw InterruptedException()}
        val stream=op.portraitReader(checkpoint,{p,_,_->p.fill(123);stop=true}){_,_,_,_->}
        assertThrows(InterruptedException::class.java){op.run(op.scratchBytes,checkpoint,stream){_,_->fail()}}
        var read=false
        val invalid=op.portraitReader({},{_,_,_->fail()}){_,_,_,_->read=true}
        assertThrows(IllegalArgumentException::class.java){invalid(0,2,IntArray(w),0)}
        assertFalse(read)
    }
}

