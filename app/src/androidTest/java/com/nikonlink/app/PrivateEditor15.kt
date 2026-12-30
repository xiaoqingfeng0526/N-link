package com.nikonlink.app

import android.app.Instrumentation
import android.hardware.display.DisplayManager
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.processing.RecipeHistory
import com.nikonlink.app.ui.processing.StudioImage
import com.nikonlink.app.ui.processing.StudioPreview
import com.nikonlink.app.ui.processing.rememberPreview
import com.nikonlink.app.ui.theme.NLinkTheme
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.CRC32
import kotlin.math.roundToInt

/** Synthetic private View events -> production preview -> PTS-matched latch -> owned display pixels.
 * The presentation never has window focus or global input. Does not measure physical touch latency. */
internal object PrivateEditor15 {
    private const val APP = "com.nikonlink.app.p12raw42051"
    private const val KOCH = "11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1"
    private const val Z8 = "f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private const val STEPS = 36

    private fun hash(f:File):String {
        val digest=MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val buf=ByteArray(131072)
            while(true) {
                val n=input.read(buf)
                if(n<0)break
                digest.update(buf,0,n)
            }
        }
        return digest.digest().joinToString(""){"%02x".format(it)}
    }

    // ROI inside the photo only, away from all slider pixels. No display screenshots saved.
    private fun sample(im:Image, ns:Long):String {
        check(im.width==780 && im.height==1688)
        val plane=im.planes[0]
        val buf=plane.buffer
        val crc=CRC32()
        var sum=0L
        for(y in 658..838 step 6)for(x in 170..610 step 8){
            val start=y*plane.rowStride+x*plane.pixelStride
            for(i in 0..2){
                val c=buf.get(start+i).toInt() and 255
                crc.update(c)
                sum+=c
            }
        }
        return "screen\t$ns\t${im.timestamp}\t${crc.value}\t$sum"
    }

    fun run(host:Instrumentation,args:Bundle,result:Bundle,openStore:()->FinishStore) {
        val app=host.targetContext
        check(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 && BuildConfig.NLINK_GPU_CANDIDATE &&
            app.packageName==APP && host.context.packageName=="$APP.test")
        check(Build.VERSION.SDK_INT>=31 && Build.DEVICE=="TB324ZC" && Build.MODEL=="TB324ZC" &&
            Build.SOC_MODEL.equals("SM8850",true) && Build.MANUFACTURER.equals("LENOVO",true))
        val tag=requireNotNull(args.getString("privateEditor15"))
        require(tag.matches(Regex("editor15-[a-f0-9]{12}")))
        val raw=when(args.getString("source15")) { "jpeg"->false; "raw"->true; else->error("source15") }
        val source=File(app.filesDir,if(raw)"nlink-gpu-fixtures/aes-z8-portrait.NEF" else "nlink-gpu-fixtures/$tag.jpg")
        val pin=if(raw)Z8 else KOCH
        val trusted = File(app.filesDir.canonicalFile, "nlink-gpu-fixtures")
        check(source.canonicalFile.parentFile==trusted && source.canonicalFile.name==source.name &&
            java.nio.file.Files.isRegularFile(source.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)){
            "Unexpected fixture location: ${source.absoluteFile} -> ${source.canonicalFile}, expected ${trusted.path}"
        }
        val actualDigest=hash(source)
        check(actualDigest==pin){"Source digest mismatch: $actualDigest"}
        check(LiveColorPreview.enabled(app)){"GPU preview disabled for this installation"}
        check(RapidPreviewLab.probe==null)
        val out=File(app.cacheDir,"$tag.tsv")
        check(out.createNewFile())
        val uri=Uri.fromFile(source)
        val store=openStore()
        val lines=ConcurrentLinkedQueue<String>()
        val dms=checkNotNull(app.getSystemService(DisplayManager::class.java))
        var panel:PrivateMonitorDisplay?=null
        var displayId=-1
        lateinit var view:ComposeView
        var rect=Rect.Zero
        var active:StudioImage?=null
        var value by mutableFloatStateOf(0f)
        var dragging by mutableStateOf(false)
        var down=0L
        var seq=0
        var sweep=0
        var pressNs=0L
        val oldClock=RapidPreviewLab.eventNs
        check(!RapidPreviewLab.directDispatch15 && RapidPreviewLab.stageObserver15==null)
        val mode=args.getString("editorDispatch15")?:"A"
        require(mode=="A"||mode=="B"||mode=="C"||mode=="D")
        val early89=mode=="C"||mode=="D"
        val trace=args.getString("editorStages15")=="1"
        val timeline=ConcurrentLinkedQueue<String>()
        result.putString("editorDispatch15",mode)
        result.putBoolean("editorStages15",trace)
        fun main(block:()->Unit) {
            var failed:Throwable?=null
            host.runOnMainSync { try{block()}catch(t:Throwable){failed=t} }
            failed?.let{throw it}
        }
        fun dispatch(action:Int,index:Int) {
            main {
                check(displayId>0 && view.display?.displayId==displayId && view.isAttachedToWindow)
                val start=SystemClock.uptimeMillis()
                if(action==MotionEvent.ACTION_DOWN)down=start
                seq=index
                val x=if(index<0)rect.center.x else rect.left+(.12f+.76f*index/STEPS)*rect.width
                val event=MotionEvent.obtain(down,start,action,x,rect.center.y,0)
                event.source=InputDevice.SOURCE_TOUCHSCREEN
                try {
                    pressNs=System.nanoTime()
                    check(view.dispatchTouchEvent(event)){"private view rejected $action"}
                    lines.add("motion\t$pressNs\t$sweep\t$index\t$action\t${System.nanoTime()}")
                } finally {event.recycle()}
            }
        }
        try {
            lines.add("pin\t$pin")
            RapidPreviewLab.directDispatch15=(mode=="B")
            if(trace)RapidPreviewLab.stageObserver15={name,clock,at->
                timeline.add("$name\t$clock\t$at")
            }
            RapidPreviewLab.eventNs=0L
            RapidPreviewLab.probe={f->
                if(f.origin==uri.toString() && f.kind=="private15") {
                    val ev=f.observedRecipe?.color?.adjust?.basic?.exposure
                    lines.add("probe\t${f.nowNs}\t${f.eventNs}\t${f.route}\t$ev\t${f.width}\t${f.height}")
                }
            }
            main {
                val monitor=PrivateMonitorDisplay(app) { image,at ->
                    runCatching { sample(image,at) }.onSuccess{lines.add(it)}
                        .onFailure{lines.add("sample-error\t$at")}
                }
                panel=monitor
                displayId=monitor.displayId
                check(displayId>0)
                view=ComposeView(monitor.presenter.context)
                view.setContent {
                    NLinkTheme(darkTheme=true) {
                        val recipe=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=value))))
                        val image=rememberPreview(store,uri,recipe,dragging,kind="private15",trial89=early89,handlerTrial91=mode=="D")
                        SideEffect { active=image }
                        Column(Modifier.fillMaxSize()){
                            StudioPreview(image,Modifier.weight(1f).fillMaxWidth(),recipe,false,
                                RecipeHistory(recipe),{}, {}, {_,_->}, editor=true)
                            Slider(value=value, valueRange=-2.5f..2.5f, modifier=Modifier.fillMaxWidth()
                                .height(88.dp).onGloballyPositioned{rect=it.boundsInRoot()},
                                onValueChange={next->
                                    val ev=(next*100f).roundToInt()/100f
                                    if(value!=ev || !dragging) {
                                        val at=System.nanoTime()
                                        RapidPreviewLab.eventNs=pressNs
                                        dragging=true
                                        value=ev
                                        lines.add("edit\t$at\t$pressNs\t$sweep\t$seq\t$ev")
                                        if(early89)active?.touchExposure89(
                                            FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=ev)))),pressNs)
                                    }
                                },
                                onValueChangeFinished={
                                    RapidPreviewLab.eventNs=pressNs
                                    dragging=false
                                    if(early89)active?.stopExposure89()
                                    lines.add("up\t${System.nanoTime()}\t$pressNs\t$sweep\t$value")
                                })
                        }
                    }
                }
                monitor.show(view)
            }
            val timeout=SystemClock.elapsedRealtime()+60000
            var ready=false
            while(!ready && SystemClock.elapsedRealtime()<timeout){
                Thread.sleep(60)
                main {
                    val image=active
                    check(image?.error.isNullOrBlank()){image?.error.orEmpty()}
                    ready=image?.liveVisible==true && image.lastLatch>0 && rect.width>0f &&
                        view.isHardwareAccelerated && image.liveTarget?.display?.display?.displayId==displayId
                }
            }
            main {
                val image=active
                val decoded=image?.input
                lines.add("ready\t$ready\t$displayId\t${view.isHardwareAccelerated}\t${image?.lastLatch}\t${image?.debugSends}\t${image?.debugUpdates}\t${decoded?.rawPreview!=null}\t${decoded?.bitmap?.width}\t${decoded?.bitmap?.height}")
                check((image?.dispatch15!=null)==(mode=="B")){"wrong preview queue"}
                check((image?.exposure89!=null)==early89){"wrong exposure lane"}
                check((image?.handler91==true)==(mode=="D")){"wrong preview dispatcher"}
                check(ready && decoded!=null && (decoded.rawPreview!=null)==raw){"GPU latch or source not ready"}
            }
            Thread.sleep(280)
            for(period in listOf(175,17,33,17)){
                main {
                    value=0f
                    RapidPreviewLab.eventNs=System.nanoTime()
                }
                Thread.sleep(380)
                lines.add("start\t${System.nanoTime()}\t$sweep\t$period")
                dispatch(MotionEvent.ACTION_DOWN,-1)
                Thread.sleep(35)
                dispatch(MotionEvent.ACTION_MOVE,0)
                Thread.sleep(280)
                for(index in 1..STEPS) {
                    val sent=System.nanoTime()
                    dispatch(MotionEvent.ACTION_MOVE,index)
                    val wait=period*1000000L-(System.nanoTime()-sent)
                    if(wait>0)Thread.sleep(wait/1000000L,(wait%1000000L).toInt())
                }
                Thread.sleep(350)
                dispatch(MotionEvent.ACTION_UP,STEPS)
                Thread.sleep(500)
                main {
                    check(!dragging)
                    lines.add("end\t${System.nanoTime()}\t$sweep\t$value\t${active?.liveVisible}\t${active?.error.isNullOrEmpty()}")
                    sweep++
                }
            }
        } finally {
            try {
                main {
                    try { panel?.close() } finally {
                        RapidPreviewLab.probe=null
                        RapidPreviewLab.stageObserver15=null
                        RapidPreviewLab.directDispatch15=false
                        RapidPreviewLab.eventNs=oldClock
                    }
                }
                repeat(40){if(displayId>0&&dms.getDisplay(displayId)!=null)Thread.sleep(25)}
                val removed=displayId>0&&dms.getDisplay(displayId)==null
                lines.add("removed\t$displayId\t$removed")
                result.putBoolean("editor15DisplayRemoved",removed)
                check(removed)
            }finally{
                out.bufferedWriter().use{w->lines.forEach{w.appendLine(it)}}
                if(trace){
                    val evidence=File(app.cacheDir,"$tag-stages.tsv")
                    check(evidence.createNewFile())
                    evidence.bufferedWriter().use{w->timeline.forEach{w.appendLine(it)}}
                }
            }
        }
        result.putString("editor15","$tag actual StudioPreview / private synthetic drag")
    }
}
