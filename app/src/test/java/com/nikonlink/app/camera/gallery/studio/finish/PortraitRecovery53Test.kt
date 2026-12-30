package com.nikonlink.app.camera.gallery.studio.finish
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.*
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.app.camera.gallery.rawHash47
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitRecovery53Test {
    private val recipe=FinishRecipe(color=ColorLayer(portrait=PortraitLayer("textured","1","b".repeat(64),0.61f)))
    private val cause=checkNotNull(PortraitQueue48.reason(PortraitHost.Unavailable(Outcome.MODEL_MISSING,"textured missing")))
    private lateinit var db:NLinkDatabase
    private val dao get()=db.studioDao()
    val app:Context get()=org.robolectric.RuntimeEnvironment.getApplication()
    fun openDB(){ db=Room.databaseBuilder(app,NLinkDatabase::class.java,"pending-models.db").allowMainThreadQueries().build() }
    fun reopen(){db.close();openDB()}
    fun commit(which:String,key:String,r:FinishRecipe=recipe):StudioJob{
        val name=if(which=="QUICK")"p.jpg" else "p.NEF"
        return dao.enqueueCaptureVersions("file:///private/"+key+"/"+name,name,rawHash47(key),
            FinishJson.toJson(r).toString(),r,which,true).single()
    }
    fun ready():String?=dao.next()?.ticket
    private fun parked(q:StudioJob,f:StudioJob) {
        assertEquals("blocked_base",dao.job(q.ticket)!!.state)
        assertEquals("queued",dao.job(f.ticket)!!.state)
        assertNull(ready())
        assertNull(dao.nextExcluding(listOf("unrelated")))
        assertEquals("blocked_pair",dao.pendingProgress47().single{it.ticket==f.ticket}.hold)
    }
    private fun finishJob(j:StudioJob){
        val a=checkNotNull(dao.next())
        assertEquals(j.ticket,a.ticket)
        dao.publishing(a.ticket,"content://media/receipt")
        dao.finish(a,"content://media/destination/"+a.ticket)
    }

    @Test fun interruptedPortraitInstallPreservesQueues()=runBlocking {
        openDB()
        try {
            val f=commit("FULL","a")
            assertNull(ready())
            val q=commit("QUICK","a")
            assertEquals(q.ticket,ready())
            dao.publishing(q.ticket,"")
            dao.blockedBase(q.ticket,cause)
            val other=commit("QUICK","b")
            dao.blockedBase(other.ticket,"底色待处理")
            parked(q,f)
            reopen()
            val lane=Dispatchers.IO.limitedParallelism(1)
            var wakes=0
            PortraitQueue48.resumeReady53(dao,lane,{true},{
                throw PortraitHost.Unavailable(Outcome.MODEL_MISSING,"missing")
            },{wakes++})
            var epoch=1
            PortraitQueue48.resumeReady53(dao,lane,{epoch==1},{epoch++},{wakes++})
            assertEquals(0,wakes)
            parked(q,f)
            reopen()
            repeat(2){
                PortraitQueue48.resumeReady53(dao,lane,{true},{
                    assertEquals("textured",it.color.portrait?.algorithm)
                },{wakes++})
            }
            assertEquals(1,wakes)
            assertEquals(q.ticket,ready())
            val reserved="content://media/images/42"
            dao.publishing(q.ticket,reserved)
            repeat(50){ dao.retry(q.ticket) }
            assertNull(dao.nextExcluding(listOf(q.ticket)))
            reopen()
            assertEquals(reserved,dao.next()!!.destination)
            finishJob(q)
            repeat(50){ dao.retry(q.ticket) }
            finishJob(f)
            reopen()
            commit("QUICK","a")
            commit("FULL","a")
            assertNull(ready())
            assertEquals("blocked_base",dao.job(other.ticket)!!.state)
            assertEquals(2,dao.queueRows47().first().count{it.state=="done"})
        }finally{db.close()}
    }
    @Test fun eachModelSetIncludingStandaloneShapeAndSkin()=runBlocking{
        openDB()
        try{
            val shape="R48;auto;1;-;;0,28,11,2,0,8,4,0"
            val body="R48;"+"a".repeat(64)+";1;0.50,0.65;;0,0,0,0,18,0,0,0"
            val skin=ColorLayer(aes=AesLook(AesStyle.STEP.wireId,.8f,.9f),skinGuard=SkinProtection(.5f))
            val layers=listOf(ColorLayer(reshape=shape),skin,ColorLayer(reshape=body),
                recipe.color.copy(reshape=shape),skin.copy(portrait=recipe.color.portrait))
            val items=layers.mapIndexed{i,layer->
                val job=commit("QUICK","solo"+i,FinishRecipe(color=layer))
                dao.blockedBase(job.ticket,cause)
                job
            }
            reopen()
            var seen=0
            var wakes=0
            PortraitQueue48.resumeReady53(dao,Dispatchers.IO,{true},{ actual->
                seen++
                PortraitQueue48.verify53(app,actual)
            },{wakes++})
            assertEquals(5,seen)
            assertEquals(0,wakes)
            assertNull(ready())
            // YuNet alone. Skin still needs SegFormer, body still needs PERSON.
            PortraitQueue48.resumeReady53(dao,Dispatchers.IO,{true},{ r->
                if(r.color.portrait!=null || r.color.skinGuard!=null || r.color.reshape?.let(ReshapeHistory48::needsPerson)==true)error("partial")
            },{wakes++})
            assertEquals(1,wakes)
            assertEquals(items[0].ticket,ready())
            dao.publishing(items[0].ticket,"content://media/one")
            PortraitQueue48.resumeReady53(dao,Dispatchers.IO,{true},{ r->
                if(r.color.portrait!=null)error("no beauty")
            },{wakes++})
            assertEquals(3,wakes)
            assertEquals("running",dao.job(items[0].ticket)!!.state)
            assertEquals("queued",dao.job(items[1].ticket)!!.state)
            assertEquals("queued",dao.job(items[2].ticket)!!.state)
            assertTrue(items.takeLast(2).all{dao.job(it.ticket)!!.state=="blocked_base"})
            PortraitQueue48.resumeReady53(dao,Dispatchers.IO,{true},{},{wakes++})
            assertEquals(5,wakes)
        }finally{db.close()}
    }
    @Test fun singleWatcherAndCancellation()=runBlocking{
        val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
        val one=kotlinx.coroutines.flow.MutableStateFlow(0L)
        val two=kotlinx.coroutines.flow.MutableStateFlow(0L)
        val n=java.util.concurrent.atomic.AtomicInteger()
        val watch=PortraitQueue48.watch53(scope,one,two){ n.incrementAndGet() }
        suspend fun reached(k:Int){withTimeout(4000L){while(n.get()<k)delay(10)}}
        repeat(100){watch.start()}
        reached(1)
        assertEquals(1,one.subscriptionCount.value)
        assertEquals(1,two.subscriptionCount.value)
        one.value++
        repeat(100){watch.start()}
        reached(2)
        two.value++
        reached(3)
        scope.coroutineContext.job.cancelAndJoin()
        one.value++;two.value++
        assertFalse(watch.start())
        assertEquals(0,one.subscriptionCount.value)
        assertEquals(0,two.subscriptionCount.value)
        assertEquals(3,n.get())
    }
}
