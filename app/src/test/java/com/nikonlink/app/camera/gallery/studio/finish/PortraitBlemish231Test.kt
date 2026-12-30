package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Target
import org.nlink.portrait.Blemish231
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.robolectric.RuntimeEnvironment
import android.graphics.Bitmap
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Outcome

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class PortraitBlemish231Test {
    private val prior="blemish_multihead"
    private fun recipe(p:PortraitLayer)=FinishRecipe(color=ColorLayer(portrait=p))
    private fun reopen(p:PortraitLayer)=FinishJson.fromJson(JSONObject(FinishJson.toJson(recipe(p)).toString())).color.portrait
    @Test fun selectionPersistsAndCannotChangeAnExistingTicket() {
        val old=PortraitBlemish231.choose(null,prior).copy(strength=.53f,target=Target.SELECTED_THIS_IMAGE,
            selectedSource="1".repeat(64),selected=listOf(3),minFacePercent=9)
        val next=PortraitBlemish231.choose(old,Blemish231.ID)
        check(old.models=="7e9de14fe2a3009acf8706b58ddc90a6bf36c5b05d2d13a0ffdff4322867118e")
        check(next==old.copy(algorithm=Blemish231.ID,revision=Blemish231.REV,models=Blemish231.SHA))
        check(digest(old)!=digest(next) && old.analysisKey()!=next.analysisKey())
        check(reopen(old)==old && reopen(next)==next && PortraitBlemish231.choose(next,prior)==old)
        check(next.forOtherPhoto()==null)
        val auto=next.forAuto()
        check(auto.target==Target.MAIN_FACE && auto.selected.isEmpty() && auto.selectedSource.isEmpty())
        check(reopen(auto)==auto && auto.algorithm==Blemish231.ID && auto.models==Blemish231.SHA)
        check(PortraitRoute190.blemish216("Z8.NEF",recipe(old)))
        check(!PortraitRoute190.blemish216("Z8.NEF",recipe(next)) && !PortraitRoute190.eligible("Z8.NEF",recipe(next)))
    }

    @Test fun stackKeepsOneBlemishSlotAndAllOtherSteps() {
        val old=PortraitBlemish231.choose(null,prior)
        val smooth=PortraitHost.algorithms.single{it.id=="textured"}.let{
            PortraitLayer(it.id,it.revision,it.modelPackSha256,.2f,minFacePercent=7)
        }
        val stack=PortraitLayer.combine(listOf(smooth,old))!!
        val next=PortraitBlemish231.choose(stack,Blemish231.ID)
        check(next.steps.size==2 && next.steps.first()==smooth && next.steps.last().minFacePercent==7)
        check(next.steps.last().algorithm==Blemish231.ID && reopen(next)==next)
        check(PortraitBlemish231.choose(next,prior)==stack)
        check(runCatching{old.copy(additional=listOf(next.steps.last().copy(minFacePercent=0)))}.isFailure)
    }

    @Test fun noRebindingUnknownRevisionOrWrongPack() {
        val next=PortraitBlemish231.choose(null,Blemish231.ID)
        val bad=listOf(next.copy(revision="wrong"),next.copy(models="0".repeat(64)),next.copy(algorithm=prior))
        bad.forEach {
            check(it.incompatible199(PortraitHost.algorithms)!=null)
            check(runCatching{PortraitBlemish231.choose(it,Blemish231.ID)}.isFailure)
        }
        check(runCatching{PortraitBlemish231.choose(null,"textured")}.isFailure)
    }
    private fun digest(p:PortraitLayer)=FinishJson.fingerprintSha256(recipe(p))

    @Test fun separateQuickAndOriginalTicketsKeepPinnedVersionsAfterRestart() {
        val context=RuntimeEnvironment.getApplication()
        val name="portrait-231.db"
        fun db()=Room.databaseBuilder(context,NLinkDatabase::class.java,name).allowMainThreadQueries().build()
        val pinned=linkedMapOf<String,PortraitLayer>()
        try {
            val first=db()
            try {
                val dao=first.studioDao()
                for((index,id) in listOf(prior,Blemish231.ID).withIndex()){
                    val effect=PortraitBlemish231.choose(null,id).copy(strength=.7f,minFacePercent=8)
                    val recipe=recipe(effect.forAuto())
                    val tickets=dao.enqueueCaptureVersions("content://media/external/file/"+(91+index),"same.NEF",
                        (index+1).toString().repeat(64),FinishJson.toJson(recipe).toString(),recipe,AutoDelivery11.BOTH.name)
                    check(tickets.size==2 && tickets.map{it.value().export.sizeMode}.toSet()==setOf(SizeMode.SOCIAL,SizeMode.SOURCE))
                    for(job in tickets){
                        check(job.value().color.portrait==effect)
                        check(pinned.put(job.ticket,effect)==null)
                        dao.blockedBase(job.ticket,"missing model")
                    }
                }
            }finally{first.close()}
            val second=db()
            try{
                val dao=second.studioDao()
                check(pinned.size==4)
                for((id,effect) in pinned){
                    check(dao.job(id)?.state=="blocked_base")
                    dao.retry(id)
                    val job=requireNotNull(dao.job(id))
                    check(job.state=="queued" && job.value().color.portrait==effect)
                }
            }finally{second.close()}
        }finally{context.deleteDatabase(name)}
    }

    @Test fun stalePreviewSessionCannotServeAReinstalledModel(){
        val layer=PortraitBlemish231.choose(null,Blemish231.ID)
        val frame=FrameKey("a".repeat(64),64,48,1,"none","neutral")
        val bitmap=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
        try {
            val live=PortraitHost.exportModelGeneration12()
            fun frameAt(epoch:Long)=PortraitHost.Session(null,null,frame,Outcome.NO_FACE,modelEpoch12=epoch)
            frameAt(live).use { check(it.renderPreview(bitmap,frame.bounds,layer){}===bitmap) }
            frameAt(live-1).use { stale->
                check(runCatching{stale.renderPreview(bitmap,frame.bounds,layer){}}.exceptionOrNull() is PortraitHost.Unavailable)
            }
            check(!bitmap.isRecycled)
        }finally{bitmap.recycle()}
    }
}
