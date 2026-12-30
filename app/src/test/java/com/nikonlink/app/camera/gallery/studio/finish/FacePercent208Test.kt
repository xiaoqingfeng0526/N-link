package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class FacePercent208Test {
    private val steps=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify").map{
        PortraitLayer(it,"r1","a".repeat(64),.52f,Target.MAIN_FACE)
    }
    private val stack=checkNotNull(PortraitLayer.combine(steps))
    private fun recipe(p:PortraitLayer)=FinishRecipe(color=ColorLayer(portrait=p))
    private fun read(r:FinishRecipe)=FinishJson.fromJson(JSONObject(FinishJson.toJson(r).toString()))
    private fun doc(p:PortraitLayer)=FinishJson.toJson(recipe(p))
    private fun fingerprint(p:PortraitLayer)=FinishJson.fingerprintSha256(recipe(p))

    @Test fun oldSingleAndFiveStepTicketsAreUnchanged(){
        for(p in listOf(steps.first(),stack)){
            check(!doc(p).toString().contains("minFacePercent"))
            check(read(recipe(p))==recipe(p))
            check(fingerprint(p)==fingerprint(p.copy(minFacePercent=0)))
        }
        check(fingerprint(steps.first())=="5e5f660b67ff03c00bb1f257f2c379fe8d6e8a60cc76b6e995dc5f717dd72e63")
        check(fingerprint(stack)=="b44b3e382b9634e4ba46c7435b5cfa3dee304f744db5644d621fa77c8145b231")
    }

    @Test fun thresholdSurvivesSlotReplacementAndAnalysis(){
        val p=stack.copy(minFacePercent=17)
        check(p.steps.all{it.minFacePercent==17})
        check(PortraitLayer.combine(p.steps)==p)
        check(p.forAuto()==p && p.forOtherPhoto()==p)
        check(p.analysisKey()!=stack.analysisKey())
        check(p.analysisKey()==p.atFullStrength().analysisKey())
        check(p.removeStep199(p.steps.first())?.minFacePercent==17)
        val replace=steps.first().copy(algorithm="neutral_gray")
        check(PortraitLayer.combine(listOf(p.steps.first(),replace))==replace.copy(minFacePercent=17))
        check(runCatching{PortraitLayer.combine(p.steps+replace.copy(minFacePercent=9))}.isFailure)
        check(p.copy(minFacePercent=0)==stack)
        for(q in listOf(steps.first(),stack)) {
            val fingerprints=(0..30).map{
                val next=q.copy(minFacePercent=it)
                check(read(recipe(next))==recipe(next))
                fingerprint(next)
            }
            check(fingerprints.toSet().size==31)
        }
    }

    @Test fun strictEnvelopeRejectsWrongTypeAndChildOverride(){
        fun rejects(change:(JSONObject)->Unit){
            val root=doc(stack.copy(minFacePercent=9))
            change(root.getJSONObject("color").getJSONObject("portrait"))
            check(runCatching{FinishJson.fromJson(root)}.isFailure)
        }
        for(v in listOf(-1,31,.01,"8",true,JSONObject.NULL))rejects{it.put("minFacePercent",v)}
        rejects{it.remove("minFacePercent")}
        rejects{it.getJSONObject("stack").getJSONArray("steps").getJSONObject(0).put("minFacePercent",17)}
        rejects{it.getJSONObject("stack").put("schema",4)}
        rejects{it.put("target","MAIN_FACE")}
        check(runCatching {stack.copy(minFacePercent=-1)}.isFailure)
        check(runCatching {stack.copy(minFacePercent=31)}.isFailure)
    }

    @Test fun selectedFaceAndPortablePresetHaveIndependentKeys(){
        val app=RuntimeEnvironment.getApplication()
        val x=steps.first().copy(target=Target.SELECTED_THIS_IMAGE,selectedSource="b".repeat(64),selected=listOf(1))
        val p=checkNotNull(PortraitLayer.combine(listOf(x)+steps.drop(1))).copy(minFacePercent=14)
        check(p.forOtherPhoto()?.minFacePercent==14)
        check(p.forAuto().steps.all{it.target==Target.MAIN_FACE&&it.selected.isEmpty()&&it.minFacePercent==14})
        check(read(recipe(p))==recipe(p))
        val blocks=ManualBlocks202(app)
        val key="content://media/external/file/208"
        blocks.record(key,recipe(p),true)
        check(blocks.pending(key,recipe(p.atFullStrength())))
        check(!blocks.pending(key,recipe(p.copy(minFacePercent=15))))
        check(!blocks.pending(key,recipe(p.copy(selected=listOf(2)))))
        val gate=PortraitGate202{1L}
        gate.observe(recipe(p));gate.observe(recipe(p.copy(minFacePercent=15)))
        check(gate.pending.value)
        val store=FinishStore(app,AppSettings(app))
        try{store.savePreset("threshold",recipe(p))}
        finally{store.editorScope.cancel()}
        val reopened=FinishStore(app,AppSettings(app))
        try{
            val preset=reopened.presets.value.single{it.meta.displayName=="threshold"}
            check(preset.color.portrait?.minFacePercent==14)
            for(mode in StudioSource.values()){
                val auto=checkNotNull(AutoStudio(true,mode,preset).recipe(preset,preset))
                if(mode==StudioSource.ORIGINAL)check(read(auto).color.portrait==null) else check(read(auto).color.portrait?.minFacePercent==14)
            }
        }finally{reopened.editorScope.cancel()}
    }
}
