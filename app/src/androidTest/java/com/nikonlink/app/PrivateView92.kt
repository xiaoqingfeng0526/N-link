@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.*
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.*
import com.nikonlink.app.ui.processing.*
import com.nikonlink.app.ui.theme.NLinkTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

/** Real app UI on a private virtual display. Only a synthetic cache JPEG and
 * in-memory Room transitions. No MediaStore write, camera, external UI or export. */
internal object PrivateView92 {
    private class Host(private val owner:LifecycleOwner) : OnBackPressedDispatcherOwner, ActivityResultRegistryOwner {
        override val lifecycle: Lifecycle get()=owner.lifecycle
        override val onBackPressedDispatcher=OnBackPressedDispatcher()
        override val activityResultRegistry=object:ActivityResultRegistry() {
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
                error("external actions must remain idle")
            }
        }
    }
    fun run(test:Instrumentation,out:Bundle) {
        val ctx=test.targetContext
        check(BuildConfig.DEBUG && ctx.packageName=="com.nikonlink.app.p12raw42051")
        val dir=File(ctx.cacheDir,"studio-source")
        check((dir.isDirectory || dir.mkdirs()) && dir.canonicalFile==File(ctx.cacheDir.canonicalFile,dir.name))
        val name=UUID.randomUUID().toString().replace("-","").repeat(2)
        val file=File(dir,"unpaired47-$name.jpg")
        check(file.createNewFile())
        val db=Room.inMemoryDatabaseBuilder(ctx,NLinkDatabase::class.java).build()
        val store=FinishStore(ctx,AppSettings(ctx)).also { it.database=db }
        val dao=db.studioDao()
        var panel:PrivateMonitorDisplay?=null
        var root:RootForTest?=null
        fun main(block:()->Unit){
            val ok=runCatching { var failure:Throwable?=null
                test.runOnMainSync{try{block()}catch(t:Throwable){failure=t}}
                failure?.let{throw it}
            }
            ok.getOrThrow()
        }
        fun collect(n:SemanticsNode,dst:MutableList<SemanticsNode>) {
            dst.add(n)
            n.children.forEach{collect(it,dst)}
        }
        fun until(phase:String,condition:(List<SemanticsNode>)->Boolean) {
            var last="no UI"
            repeat(140){
                var ok=false
                main {
                    val nodes=mutableListOf<SemanticsNode>()
                    root?.semanticsOwner?.unmergedRootSemanticsNode?.let{collect(it,nodes)}
                    last=nodes.mapNotNull{it.config.getOrNull(SemanticsProperties.TestTag)}.joinToString()
                    ok=condition(nodes)
                }
                if(ok){out.putString(phase,"ok");return}
                Thread.sleep(70)
            }
            error("missing $phase: $last")
        }
        fun List<SemanticsNode>.has(tag:String)=any{it.config.getOrNull(SemanticsProperties.TestTag)==tag}
        fun List<SemanticsNode>.label(text:String)=any { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any {it.text==text}==true ||
                text in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
        try {
            val bmp=Bitmap.createBitmap(2400,1600,Bitmap.Config.ARGB_8888)
            try{
                bmp.eraseColor(0xff3a93af.toInt())
                file.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.JPEG,94,it)) }
            }finally{bmp.recycle()}
            val photo=StudioPhoto(Uri.fromFile(file),"duplicate.jpg")
            val other=dao.enqueue("content://invalid/older","duplicate.jpg",FinishRecipe.fresh63(),true)
            val j=dao.enqueue(photo.source,photo.name,FinishRecipe.fresh63(),true)
            check(store.nextForView92(emptyList())?.ticket==other.ticket)
            store.seedFilm(listOf(photo),photo)
            main {
                val display=PrivateMonitorDisplay(ctx){_,_->}
                panel=display
                check(display.displayId>0)
                out.putInt("display",display.displayId)
                val view=ComposeView(display.presenter.context)
                view.setContent {
                    root=LocalView.current as RootForTest
                    val owner=LocalLifecycleOwner.current
                    val host=remember(owner){Host(owner)}
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides host,
                        LocalOnBackPressedDispatcherOwner provides host) {
                        NLinkTheme(darkTheme=true) {
                            ProcessingScreen(ProcessingUiState(photoEditor=true),ProcessingCallbacks({},{},{},{},{},{},{},{}),store)
                        }
                    }
                }
                display.show(view)
            }
            until("queued92"){ ns->
                val tools=ns.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("WaitingDisabled92-")==true }
                ns.has("WaitingImage92") && ns.has("WaitingSpin92") && ns.label("正在排队") && tools.size==6 &&
                    tools.all{SemanticsProperties.Disabled in it.config && SemanticsActions.OnClick !in it.config}
            }
            val stop=SystemClock.elapsedRealtime()+4000
            while(store.nextForView92(emptyList())?.ticket!=j.ticket && SystemClock.elapsedRealtime()<stop)Thread.sleep(30)
            check(store.nextForView92(emptyList())?.ticket==j.ticket)
            out.putString("priority92","older-then-viewed")
            dao.publishing(j.ticket,"")
            until("running92"){ it.has("WaitingImage92") && it.has("WaitingSpin92") && it.label("正在出片") }
            dao.failed(j.ticket,"test failure")
            until("failure92"){ it.has("WaitingRetry92") && !it.has("WaitingSpin92") }
            dao.retry(j.ticket)
            until("retry92"){ it.has("WaitingSpin92") && it.label("正在排队") }
            dao.finish(j,"content://invalid/test-only")
            until("editor92"){ !it.has("WaitingPhoto92") && it.label("编辑") && it.label("裁剪") }
            check(store.nextForView92(emptyList())?.ticket==other.ticket)
            check(dao.job(other.ticket)?.state=="queued")
            check(dao.get(photo.source)?.value()==j.value())
            out.putString("view92","PASS")
        } finally {
            main { panel?.close() }
            runBlocking { store.editorScope.coroutineContext.job.cancelAndJoin() }
            db.close()
            check(file.delete())
            out.putString("privateCleanup92","ok")
        }
    }
}
