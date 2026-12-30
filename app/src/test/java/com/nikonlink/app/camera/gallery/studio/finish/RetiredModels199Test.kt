package com.nikonlink.app.camera.gallery.studio.finish
import android.app.Application
import android.content.Context
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class RetiredModels199Test {
 private val ctx=RuntimeEnvironment.getApplication()
 private val pref=ctx.getSharedPreferences("studio",Context.MODE_PRIVATE)
 private val current=PortraitHost.algorithms.single{it.id=="textured"}.let{
    PortraitLayer(it.id,it.revision,it.modelPackSha256,.65f,Target.MAIN_FACE)
 }
 private val normal=FinishRecipe(color=ColorLayer(portrait=current))
 private fun fixture()=FinishJson.toJson(normal).apply{put("version",1);remove("jpegTone")}
 private fun open(row:JSONObject,source:String="CURRENT"):FinishStore{
    check(pref.edit().putBoolean("studio_enabled",true).putString("studio_source",source)
     .putString("recipe",row.toString()).putString("studio_fixed",row.toString()).commit())
    return FinishStore(ctx,AppSettings(ctx))
 }
 @Test fun stalePackAndRevisionCannotOpenAsCurrent()=runBlocking {
   for(wrong in listOf(current.copy(models="a".repeat(64)),current.copy(revision="r2-retired"))){
     val row=FinishJson.toJson(normal.copy(color=ColorLayer(portrait=wrong)))
     val store=open(row)
     check(store.recipe.value.color.portrait==wrong)
     val frozen=requireNotNull(store.automaticRecipe())
     val stale=runCatching{PortraitQueue48.verify53(ctx,frozen)}.exceptionOrNull() as PortraitHost.Unavailable
     check(stale.outcome==Outcome.UNSUPPORTED&&PortraitQueue48.reason(stale)==null)
     check(early(wrong).outcome==Outcome.UNSUPPORTED)
     println("stale pinned "+wrong.revision+" = "+stale.outcome+" failed without network")
   }
 }
 private fun early(layer:PortraitLayer):PortraitHost.Unavailable{
    var touched=false
    val error=runCatching { PortraitHost.prepare(ctx,android.net.Uri.EMPTY,32,32,1,layer,
         {touched=true;error("neutral read")},{},{}) }.exceptionOrNull()
    check(!touched)
    return error as PortraitHost.Unavailable
 }
 @Test fun knownCurrentMissingModelPauses()=runBlocking {
    val saved=open(fixture())
    val recipe=requireNotNull(saved.automaticRecipe())
    check(recipe.color.portrait==current)
    val x=early(current)
    check(x.outcome==Outcome.MODEL_MISSING && PortraitQueue48.reason(x)?.startsWith(PortraitQueue48.PREFIX)==true)
    check(FinishJson.fromJson(FinishJson.toJson(recipe))==recipe)
 }
 @Test fun aliasReopenSliderAndIntake()=runBlocking{
   // The V4 name is now registered, but an old RGB revision under that name must still fail closed.
   for((id,reason) in listOf("face_textured_smooth" to "算法版本","unregistered_smoothing" to "无法识别")){
   val input=fixture().apply{getJSONObject("color").getJSONObject("portrait").put("algorithm",id)}
   val reader=open(input)
   val layer=reader.recipe.value.color.portrait
     check(layer!=null&&reader.automaticRecipe()?.color?.portrait==layer)
     val issue=checkNotNull(layer.incompatible199(PortraitHost.algorithms))
     check(issue.first==layer && reason in issue.second && layer.removeStep199(issue.first)==null)
     check(reader.updateAutoPortrait(ColorLayer(portrait=layer))!=null)
     check(early(layer).outcome==Outcome.UNSUPPORTED)
   check(pref.getString("recipe",null)==input.toString())
   }
 }
 @Test fun removeOnlyRejectedAndKeepKnownWithoutInstalledWeights(){
    val valid=PortraitHost.algorithms.single{it.id=="face_skin_unify"}.let{
       PortraitLayer(it.id,it.revision,it.modelPackSha256,.65f,Target.MAIN_FACE)
    }
    val cases=listOf(current.copy(models="0".repeat(64)),current.copy(revision="legacy-r2"))
    for(old in cases){
       val mixed=current.copy(additional=listOf(valid))
       check(mixed.incompatible199(PortraitHost.algorithms)==null)
       val rejected=old.copy(additional=listOf(valid))
       val (step,reason)=checkNotNull(rejected.incompatible199(PortraitHost.algorithms))
       check(step==old && (if(old.revision==current.revision)"模型版本" else "算法版本") in reason)
       check(rejected.removeStep199(step)==valid)
       val store=open(FinishJson.toJson(normal))
       val saved=pref.getString("recipe",null)
       check(store.updateAutoPortrait(ColorLayer(portrait=rejected))!=null)
       check(pref.getString("recipe",null)==saved && store.recipe.value.color.portrait==current)
       check(store.updateAutoPortrait(ColorLayer(portrait=mixed))==null)
       check(store.recipe.value.color.portrait==mixed)
       check(early(mixed).outcome==Outcome.MODEL_MISSING)
    }
 }
 @Test fun malformedPortraitCannotBecomeCleanAutomatic()=runBlocking{
    for(source in listOf("CURRENT","FIXED"))for(example in listOf("explicit_null","underflow")){
      val input=fixture().apply{ val c=getJSONObject("color")
         if(example=="explicit_null")c.put("portrait",JSONObject.NULL)
         else c.getJSONObject("portrait").put("strength",1.0e-55)
      }
      val store=open(input,source)
      val task=store.automaticRecipe()
      check(task==null)
      check(store.captureSnapshot11().second?.first==null)
      check(pref.getString("recipe",null)==input.toString())
    }
 }

 @Test fun offlineCorruptDoesNotRetireAnOtherwiseValidAdapter() {
    val root=PortraitHost.root(ctx)
    check(root.isDirectory||root.mkdirs())
    val names=listOf("textured","segformer_b0","yunet_2023mar")
    for(id in names) {
       val f=java.io.File(root,"$id.onnx")
       check(f.createNewFile())
       f.writeBytes(byteArrayOf(0,1,2))
    }
    val stored=open(fixture()).recipe.value
    check(stored.color.portrait==current && current.incompatible199(PortraitHost.algorithms)==null)
    val blocked=runCatching{ PortraitQueue48.verify53(ctx,stored) }.exceptionOrNull() as PortraitHost.Unavailable
    check(blocked.outcome==Outcome.MODEL_CORRUPT && PortraitQueue48.reason(blocked)?.startsWith(PortraitQueue48.PREFIX)==true)
    check(open(fixture()).recipe.value.color.portrait==current)
 }
 @Test fun disabledIsNotMalformedAndSmallestLegalPositiveSurvives(){
    val zero=fixture().apply{ getJSONObject("color").getJSONObject("portrait").put("strength",0) }
    check(FinishJson.fromJson(zero).color.portrait?.active==false)
    check(FinishJson.readColorLayer(JSONObject()).portrait==null)
    val tiny=fixture().apply{ getJSONObject("color").getJSONObject("portrait").put("strength",Float.MIN_VALUE) }
    check(FinishJson.fromJson(JSONObject(tiny.toString())).color.portrait?.active==true)
 }
}
