package com.nikonlink.app

import android.app.Instrumentation
import android.media.Image
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.processing.*
import com.nikonlink.app.ui.theme.NLinkTheme
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.CRC32

/** Real slider, gallery preview worker and composable. Test shell owns history only. */
internal object ActualAes27 {
    private fun signature(im:Image,ns:Long):String {
        check(im.width==780&&im.height==1688)
        val pl=im.planes[0]
        check(pl.pixelStride==4)
        val b=pl.buffer.duplicate()
        val a=CRC32()
        val d=CRC32()
        // Private display at density 2. First 760 px are exclusively StudioPreview.
        // A fitted 7200 x 6000 image occupies x=0..779,y=55..704. No controls sampled.
        for(y in 96 until 660 step 2){
            val offset=y*pl.rowStride+24*4
            b.limit(offset+732*4)
            b.position(offset)
            if(y<378)a.update(b) else d.update(b)
        }
        return "screen\t"+ns+"\t"+im.timestamp+"\t"+a.value+"\t"+d.value
    }

    fun run(host:Instrumentation,store:FinishStore,args:Bundle,result:Bundle,photo:File,seed:FinishRecipe){
        val app=host.targetContext
        val sparse=args.getString("portrait24")=="sparse109"
        if(sparse)check(LiveColorPreview.enabled(app)&&seed.color.aes==null)
        val first122=args.getString("first122")=="1"
        if(first122)check(sparse&&args.getString("gpu109")=="1"&&args.getString("stage28")=="1")
        else check(AesPreview25.enabled(app))
        check(RapidPreviewLab.probe==null&&RapidPreviewLab.stageObserver15==null&&!RapidPreviewLab.directDispatch15)
        val id=requireNotNull(args.getString("tag27"))
        check(id.matches(Regex("actual27-[a-f0-9]{12}")))
        check(photo.canonicalFile==File(app.filesDir.canonicalFile,"nlink-gpu-fixtures/z24-koch.jpg"))
        val uri=Uri.fromFile(photo)
        val file=File(app.cacheDir,id+".tsv")
        check(file.createNewFile())
        val log=ConcurrentLinkedQueue<String>()
        var panel:PrivateMonitorDisplay?=null
        lateinit var view:ComposeView
        var target=-1
        var active:StudioImage?=null
        var tools=Rect.Zero
        var history by mutableStateOf(RecipeHistory(seed))
        var draft by mutableStateOf<FinishRecipe?>(null)
        var dragging by mutableStateOf(false)
        val originalClock=RapidPreviewLab.eventNs
        var press=0L
        var down=0L
        var sweep=-1
        var index=-1
        val steps=28
        // DPI here is a property of PrivateMonitorDisplay, never a system change.
        val sliderDp=args.getString("sliderDp27")?.toIntOrNull()?:208
        check(sliderDp in 200..216)
        fun main(block:()->Unit){
            var failure:Throwable?=null
            host.runOnMainSync {try{block()}catch(e:Throwable){failure=e}}
            failure?.let{throw it}
        }
        fun dispatch(action:Int,n:Int){
            main {
                check(target>0&&view.display?.displayId==target&&view.isAttachedToWindow)
                index=n
                val start=SystemClock.uptimeMillis()
                if(action==MotionEvent.ACTION_DOWN)down=start
                val x=tools.left+tools.width*(if(n<0).55f else .11f+.78f*n/steps)
                val y=tools.top+sliderDp*2f
                val ev=MotionEvent.obtain(down,start,action,x,y,0)
                ev.source=InputDevice.SOURCE_TOUCHSCREEN
                try{
                    press=System.nanoTime()
                    check(view.dispatchTouchEvent(ev))
                    log.add("motion\t"+press+"\t"+sweep+"\t"+n+"\t"+action+"\t"+x+"\t"+y)
                }finally{ev.recycle()}
            }
        }
        fun waitSettled(expected:FinishRecipe,after:Long){
            val end=SystemClock.elapsedRealtime()+45000
            while(SystemClock.elapsedRealtime()<end){
                Thread.sleep(40)
                var ready=false
                main{
                    val current=active
                    check(current?.error.isNullOrBlank()){current?.error.orEmpty()}
                    val stamp=current?.frameStamp
                    ready=current!=null&&!current.liveVisible&&!current.rendering&&current.output!=null&&
                        current.cpuOutputRecipe==expected&&stamp!=null&&stamp.route=="full"&&stamp.nowNs>=after
                }
                if(ready){Thread.sleep(180);return}
            }
            error("No settled full preview")
        }
        try {
            if(args.getString("stage28")=="1"){
                RapidPreviewLab.stageObserver15={label,event,now->
                    log.add("stage28\t"+now+"\t"+event+"\t"+label)
                }
            }
            RapidPreviewLab.eventNs=0L
            RapidPreviewLab.probe={f->
                if(f.kind=="gallery"&&f.origin==uri.toString()){
                    val p=f.observedRecipe?.color?.portrait
                    log.add("draw\t"+f.nowNs+"\t"+f.eventNs+"\t"+f.route+"\t"+p?.strength?.toRawBits()+
                        "\t"+p?.steps?.size+"\t"+f.width+"\t"+f.height)
                }
            }
            val began=System.nanoTime()
            main{
                val m=PrivateMonitorDisplay(app){image,at->
                    runCatching{signature(image,at)}.onSuccess{log.add(it)}.onFailure{log.add("bad\t"+at)}
                }
                panel=m
                target=m.displayId
                check(target>0)
                view=ComposeView(m.presenter.context)
                val owner=object:androidx.activity.result.ActivityResultRegistryOwner {
                    override val activityResultRegistry=object:androidx.activity.result.ActivityResultRegistry(){
                        override fun <I,O> onLaunch(requestCode:Int,contract:androidx.activity.result.contract.ActivityResultContract<I,O>,
                            input:I,options:androidx.core.app.ActivityOptionsCompat?)=error("Private test must not launch pickers")
                    }
                }
                view.setContent{
                    CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner){
                        NLinkTheme(darkTheme=true){
                            val r=draft?:history.current
                            val image=rememberPreview(store,uri,r,dragging,fit=true,kind="gallery",allowGrid18=true,
                                previous116=args.getString("z116")=="1",commit117=args.getString("commit117")!="0",
                                inline120=args.getString("inline120")!="0",first122=first122)
                            SideEffect{active=image}
                            Column(Modifier.fillMaxSize()){
                                StudioPreview(image,Modifier.fillMaxWidth().height(380.dp),r,false,history,
                                    {},{},{_,_->},editor=true,
                                    galleryInput=remember { GalleryPhotoInput(GalleryZoom(),false,{},{},{}) })
                                Column(Modifier.fillMaxWidth().onGloballyPositioned{tools=it.boundsInRoot()}){
                                    PortraitControls(uri.toString(),store,r,image.portraitInfo,image.portraitStatus,{layer->
                                        RapidPreviewLab.eventNs=press
                                        check(dragging&&layer!=null&&layer.steps.size==(if(sparse)seed.color.portrait?.steps?.size else 3)&&
                                            layer.analysisKey()==seed.color.portrait?.analysisKey())
                                        draft=r.copy(color=r.color.copy(portrait=layer))
                                        log.add("edit\t"+System.nanoTime()+"\t"+press+"\t"+sweep+"\t"+index+"\t"+layer.strength.toRawBits())
                                    },{start->
                                        RapidPreviewLab.eventNs=press
                                        dragging=start
                                        if(!start){
                                            draft?.let{history=history.edit(it,SystemClock.uptimeMillis())}
                                            draft=null
                                        }
                                        log.add("gesture\t"+System.nanoTime()+"\t"+press+"\t"+sweep+"\t"+start)
                                    },preview=image)
                                }
                            }
                        }
                    }
                }
                m.show(view)
            }
            waitSettled(seed,began)
            main{
                check(tools.width>700f&&tools.top in 754f..766f&&view.isHardwareAccelerated)
                check(view.resources.displayMetrics.density==2f)
                check(active?.input?.editorOffline==false&&active?.input?.rawPreview==null)
                if(sparse){
                    val mode121=active?.lane117?.mode121 ?: if(args.getString("gpu109")=="1")"Z" else "CPU"
                    log.add("mode121\t"+System.nanoTime()+"\t"+id+"\t"+mode121+"\t"+seed.color.portrait?.steps?.size+"\t"+target)
                }
                log.add("ready\t"+System.nanoTime()+"\t"+target+"\t"+tools.top+"\t"+sliderDp)
            }
            for((i,period) in listOf(180,17,33,17).withIndex()){
                if(i>0){
                    val start=System.nanoTime()
                    main{
                        check(!dragging)
                        RapidPreviewLab.eventNs=start
                        history=RecipeHistory(seed)
                    }
                    waitSettled(seed,start)
                }
                sweep=i
                log.add("start\t"+System.nanoTime()+"\t"+sweep+"\t"+period+"\t"+AesStudent.analyses.get())
                dispatch(MotionEvent.ACTION_DOWN,-1)
                Thread.sleep(36)
                dispatch(MotionEvent.ACTION_MOVE,0)
                Thread.sleep(280)
                main{check(dragging&&draft!=null){"Slider did not produce a drag"}}
                for(n in 1..steps){
                    val start=System.nanoTime()
                    dispatch(MotionEvent.ACTION_MOVE,n)
                    val left=period*1_000_000L-(System.nanoTime()-start)
                    if(left>0)Thread.sleep(left/1_000_000,(left%1_000_000).toInt())
                }
                log.add("drain\t"+System.nanoTime()+"\t"+sweep+"\t"+AesStudent.analyses.get())
                Thread.sleep(360)
                dispatch(MotionEvent.ACTION_UP,steps)
                var final:FinishRecipe?=null
                repeat(100){
                    if(final==null){
                        Thread.sleep(10)
                        main{if(!dragging&&draft==null&&history.current!=seed)final=history.current}
                    }
                }
                waitSettled(requireNotNull(final),press)
                log.add("end\t"+System.nanoTime()+"\t"+sweep+"\t"+AesStudent.analyses.get())
            }
            check(log.none{it.startsWith("bad")})
            if(sparse){
                val n=log.count{it.startsWith("draw\t")&&it.contains("\tgpu-portrait109\t")}
                result.putString("portrait109Latches",n.toString())
                result.putString("request123",if(first122)"1" else "0")
                check((n>0)==(args.getString("gpu109")=="1")){"Unexpected sparse GPU latch count $n"}
            }
            result.putString("display27",panel?.summary())
        }finally{
            try{main{try{panel?.close()
                if(sparse && target>0 && panel!=null)log.add("closed121\t"+System.nanoTime()+"\t"+id+"\t"+target)
            } finally{RapidPreviewLab.probe=null;RapidPreviewLab.eventNs=originalClock;RapidPreviewLab.stageObserver15=null}}}
            finally{
                file.writeText(log.joinToString("\n",postfix="\n"))
                result.putString("sha27",MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)})
            }
        }
    }
}
