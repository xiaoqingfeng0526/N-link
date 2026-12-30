package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class Acceleration253Test {
    private val layer=PortraitLayer("textured","1","0".repeat(64),.7f)
    private val active=FinishRecipe(color=ColorLayer(portrait=layer))
    private val none=FinishRecipe()
    private val on=AutoStudio(enabled=true)

    @Test fun gpuDefaultHonorsLab(){
        assertTrue(LiveColorPreview.default253(false,false))
        assertTrue(LiveColorPreview.default253(false,true))
        assertFalse(LiveColorPreview.default253(true,false))
        assertTrue(LiveColorPreview.default253(true,true))
    }
    @Test fun npuRequiresRuntimeAndSupportedHardware(){
        val common=listOf("libQnnHtp.so","libQnnSystem.so","libQnnHtpPrepare.so",
            "libonnxruntime.so","libonnxruntime4j_jni.so")
        fun pair(rev:Int)=listOf("libQnnHtpV"+rev+"Skel.so","libQnnHtpV"+rev+"Stub.so")
        fun check(names:List<String>,vendor:String?="Qualcomm",hardware:String?=null,rpc:Boolean=false)=
            org.nlink.portrait.Htp14.candidate255(vendor,hardware,rpc,names.toTypedArray())
        val full=common+listOf(68,69,73,75,79,81).flatMap(::pair)
        assertTrue(check(full.reversed()))
        assertTrue(check(common+pair(73),vendor=null,rpc=true))
        assertTrue(check(common+pair(99),vendor=null,hardware="qcom"))
        assertTrue(check(full,vendor="Qualcomm Technologies, Inc."))
        assertFalse(check(full,vendor="other"))
        assertFalse(check(common))
        assertFalse(check(full-"libonnxruntime.so"))
        assertFalse(check(full-"libQnnHtpV69Stub.so"))
        assertFalse(check(common+pair(75).first()+pair(79).last()))
        assertFalse(check(common+listOf("libQnnDspV66Skel.so","libQnnDspV66Stub.so")))
        assertFalse(check(common+pair(69).map{"../"+it}))
    }
    @Test fun disabledAutoAndOriginalCannotWarmSavedPortrait(){
        val cases=listOf(on.copy(enabled=false),on.copy(source=StudioSource.ORIGINAL),
            on.copy(source=StudioSource.FIXED,fixed=none),on.copy(unresolvedSource197=true))
        cases.forEach { assertTrue(PortraitDaily249.wanted253(true,active,it,listOf("textured")).isEmpty()) }
        assertTrue(PortraitDaily249.wanted253(false,active,on,listOf("textured")).isEmpty())
    }
    @Test fun resolvesActualRecipe(){
        val ids=listOf("textured")
        assertEquals(ids,PortraitDaily249.wanted253(true,active,on,emptyList()))
        assertEquals(ids,PortraitDaily249.wanted253(true,none,on.copy(source=StudioSource.FIXED,fixed=active),emptyList()))
        assertEquals(ids,PortraitDaily249.wanted253(true,none,on.copy(source=StudioSource.PREVIOUS),ids))
        assertTrue(PortraitDaily249.wanted253(false,none,on.copy(source=StudioSource.PREVIOUS),ids).isEmpty())
    }
    @Test fun beautyAndBaseAreIndependent(){
        for(face in listOf(null,layer.copy(strength=0f),layer)){
            for(aes in listOf(null,AesLook("firered_edit_v1p1",0f),AesLook("firered_edit_v1p1"))){
                val c=ColorLayer(portrait=face,aes=aes)
                assertEquals(face==layer,PortraitDaily249.eligible("test.NEF",FinishRecipe(color=c)))
                assertEquals(aes?.active==true,BaseColorRuntime.needs(c))
            }
        }
    }
}
