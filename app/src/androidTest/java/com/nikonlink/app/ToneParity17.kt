package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.ComposeView
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.processing.RecipeHistory
import com.nikonlink.app.ui.processing.StudioImage
import com.nikonlink.app.ui.processing.StudioPreview
import com.nikonlink.app.ui.processing.rememberPreview
import com.nikonlink.app.ui.theme.NLinkTheme
import java.io.File
import java.security.MessageDigest

/** Private display, app-owned fixtures only. No global input, gallery writes or screenshots. */
internal object ToneParity17 {
    /** Test-only capture of this Presentation's private, fully composited display.
     * The hidden TextureView is a matchParentSize sibling of the Canvas photo.
     * Two different synchronization marks are drawn OUTSIDE the measured photo. */
    private class CanvasProof18 {
        lateinit var root:ComposeView
        private class Ticket(val seq:Int,val rect:android.graphics.Rect,val local:android.graphics.Rect,
                             val owner:StudioImage,val recipe:FinishRecipe,val expected:Bitmap){
            val top=if(seq==1)android.graphics.Color.MAGENTA else android.graphics.Color.GREEN
            val bottom=if(seq==1)android.graphics.Color.CYAN else android.graphics.Color.RED
            val ready=java.util.concurrent.CountDownLatch(1)
            @Volatile var failure:Throwable?=null
            @Volatile var frame:Bitmap?=null
            @Volatile var drawNs=0L
            @Volatile var receivedNs=0L
            @Volatile var surfaceNs=0L
            @Volatile var stride=0
            fun valid(im:StudioImage)=im===owner && im.output===expected && im.cpuOutputRecipe==recipe &&
                im.recipe==recipe && !im.liveVisible && !im.rendering && !im.dragging && im.error.isEmpty()
        }
        private var signal by mutableStateOf<Ticket?>(null)
        private val waiting=java.util.concurrent.atomic.AtomicReference<Ticket?>()

        fun marks(modifier:Modifier,im:StudioImage)=modifier.drawWithContent {
            drawContent()
            val t=signal
            if(t!=null && t.valid(im)){
                val r=t.local
                val block=androidx.compose.ui.geometry.Size(16f,16f)
                drawRect(androidx.compose.ui.graphics.Color(t.top),
                    androidx.compose.ui.geometry.Offset(r.left.toFloat(),r.top-16f),block)
                drawRect(androidx.compose.ui.graphics.Color(t.bottom),
                    androidx.compose.ui.geometry.Offset(r.right-16f,r.bottom.toFloat()),block)
                if(t.drawNs==0L)t.drawNs=System.nanoTime()
            }
        }

        fun frame(im:android.media.Image,whenNs:Long){
            val t=waiting.get()?:return
            if(t.drawNs==0L || whenNs<t.drawNs)return
            try {
                val w=im.width;val h=im.height
                check(w==780&&h==1688&&im.format==android.graphics.PixelFormat.RGBA_8888)
                check(im.cropRect==android.graphics.Rect(0,0,w,h))
                val p=im.planes.single()
                val b=p.buffer.duplicate()
                val start=b.position()
                check(p.pixelStride==4 && p.rowStride>=4*w && b.remaining()>=(h-1)*p.rowStride+4*w)
                fun matches(x:Int,y:Int,c:Int):Boolean {
                    val index=start+y*p.rowStride+x*4
                    return (0..2).all{ch->
                        kotlin.math.abs((b.get(index+ch).toInt() and 255)-((c ushr (16-8*ch)) and 255))<=8
                    }
                }
                val q=t.rect
                for(i in listOf(1,8,14))for(j in listOf(1,8,14)){
                    if(!matches(q.left+i,q.top-16+j,t.top) ||
                        !matches(q.right-16+i,q.bottom+j,t.bottom))return
                }
                // Only copy the validated private image. Never retain an ImageReader plane.
                val rgb=IntArray(w*h)
                val row=ByteArray(w*4)
                for(y in 0 until h){
                    b.position(start+y*p.rowStride)
                    b.get(row,0,w*4)
                    for(x in 0 until w){
                        val k=x*4
                        if(y in q.top until q.bottom && x in q.left until q.right)
                            check((row[k+3].toInt() and 255)==255){"nonopaque photo"}
                        rgb[y*w+x]=android.graphics.Color.rgb(row[k].toInt() and 255,
                            row[k+1].toInt() and 255,row[k+2].toInt() and 255)
                    }
                }
                t.frame=Bitmap.createBitmap(rgb,w,h,Bitmap.Config.ARGB_8888)
                t.receivedNs=whenNs;t.surfaceNs=im.timestamp;t.stride=p.rowStride
            }catch(f:Throwable){t.failure=f}
            if(waiting.compareAndSet(t,null))t.ready.countDown()
        }

        fun measure(host:Instrumentation,panel:PrivateMonitorDisplay,active:()->StudioImage?,
                    target:FinishRecipe,original:Bitmap,report:File,save:(String,Bitmap)->Unit){
            fun actualRect(im:StudioImage):Pair<android.graphics.Rect,android.graphics.Rect>{
                val id=panel.displayId
                check(id>0&&panel.presenter.isShowing&&panel.presenter.display.displayId==id)
                check((panel.presenter.display.flags and android.view.Display.FLAG_PRIVATE)!=0)
                val tv=checkNotNull(im.liveTarget).display
                check(root.display.displayId==id&&tv.display.displayId==id&&tv.isAvailable)
                fun position(v:android.view.View):IntArray=IntArray(2).also{v.getLocationOnScreen(it)}
                fun offset(v:android.view.View):IntArray=IntArray(2).also{v.getLocationInWindow(it)}
                val a=position(tv);val b=position(root)
                val aw=offset(tv);val bw=offset(root)
                check(a[0]-b[0]==aw[0]-bw[0]&&a[1]-b[1]==aw[1]-bw[1])
                val outer=android.graphics.Rect(a[0],a[1],a[0]+tv.width,a[1]+tv.height)
                val local=android.graphics.Rect(outer).apply{this.offset(-b[0],-b[1])}
                check(local.left>=0 && local.top>=16 && local.right<=root.width && local.bottom+16<=root.height)
                check(outer.left>=0 && outer.top>=16 && outer.right<=780 && outer.bottom+16<=1688)
                check(tv.width==780 && tv.height==(if(original.width>original.height)520 else 1170))
                return outer to local
            }
            fun main18(op:()->Unit){
                var failure:Throwable?=null
                host.runOnMainSync{try{op()}catch(t:Throwable){failure=t}}
                failure?.let{throw it}
            }
            var first:Bitmap?=null
            var lastNs=0L
            try {
                for(seq in 1..2){
                    lateinit var t:Ticket
                    main18{
                        val owner=checkNotNull(active())
                        val rects=actualRect(owner)
                        val image=checkNotNull(owner.output)
                        check(image.sameAs(original))
                        t=Ticket(seq,rects.first,rects.second,owner,target,image)
                        check(t.valid(owner))
                        check(waiting.compareAndSet(null,t))
                        signal=t
                        root.postInvalidateOnAnimation()
                    }
                    check(t.ready.await(5,java.util.concurrent.TimeUnit.SECONDS)){"no verified private display image seq=$seq drawNs="+t.drawNs}
                    t.failure?.let{throw it}
                    val surface=checkNotNull(t.frame)
                    try{
                        main18{
                            val im=checkNotNull(active())
                            check(t.valid(im) && actualRect(im)==(t.rect to t.local))
                        }
                        check(t.drawNs>lastNs&&t.receivedNs>=t.drawNs)
                        lastNs=t.receivedNs
                        val r=t.rect
                        val photo=Bitmap.createBitmap(surface,r.left,r.top,r.width(),r.height())
                        save("canvas-window-$seq",surface)
                        try{
                            if(seq==1) {
                                first=photo
                                save("canvas-photo",photo)
                            }else check(checkNotNull(first).sameAs(photo)){"unstable private composition"}
                            report.appendText(listOf("canvas18",seq,panel.displayId,r.left,r.top,r.width(),r.height(),
                                t.local.left,t.local.top,t.stride,t.drawNs,t.receivedNs,t.surfaceNs,
                                FinishJson.fingerprintSha256(target)).joinToString("\t")+"\n")
                        }finally{if(seq==2)photo.recycle()}
                    }finally{surface.recycle()}
                }
            }finally{waiting.set(null);main18{signal=null};first?.recycle()}
        }
    }
    private fun verify(f:File,pin:String) {
        check(f.canonicalFile==File(checkNotNull(f.parentFile).canonicalFile,f.name) &&
            java.nio.file.Files.isRegularFile(f.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
        val sha=MessageDigest.getInstance("SHA-256")
        f.inputStream().use { stream->
            val b=ByteArray(131072)
            while(true){val n=stream.read(b);if(n<0)break;sha.update(b,0,n)}
        }
        check(sha.digest().joinToString(""){"%02x".format(it)}==pin)
    }
    // Keep the production source and the worker's input alive. prepare() and render()
    // own their slices, so never hand them the editor bitmap, even for a single strip.
    private fun sameRaster(dir:File,source:Bitmap,expected:Bitmap,recipe:FinishRecipe) {
        val w=source.width
        val h=source.height
        check(expected.width==w && expected.height==h)
        for(rows in listOf(64,96)){
            val a=IntArray(w*rows); val b=IntArray(w*rows)
            var changed=0L;var max=0
            fun slice(y:Int,end:Int):Bitmap{
                source.getPixels(a,0,w,0,y,w,end-y)
                return Bitmap.createBitmap(a,w,end-y,Bitmap.Config.ARGB_8888)
            }
            GuidedBandTone(recipe.color).use { t->
                val guide=t.prepare(w,h,rows,{},::slice)
                for(y in 0 until h step rows){
                    val n=minOf(h-y,rows)
                    val src=slice(y,y+n)
                    val dst=t.render(src,y,guide,w,h)
                    expected.getPixels(a,0,w,0,y,w,n)
                    dst.getPixels(b,0,w,0,0,w,n)
                    for(i in 0 until w*n)if(a[i]!=b[i]){
                        changed++
                        for(k in 0..16 step 8)max=maxOf(max,kotlin.math.abs(((a[i] ushr k) and 255)-((b[i] ushr k) and 255)))
                    }
                    if(src!==dst)src.recycle()
                    dst.recycle()
                }
            }
            File(dir,"report.tsv").appendText("same\t$rows\t${w*h}\t$changed\t$max\n")
        }
    }

    /** Area average 4x4 from the actual encoder stream. Both approved fixtures divide
     * evenly. Bound memory to 3/16 of the source raster plus a few scanlines. */
    private fun stream(dir:File,io:FinishIo,src:File,recipe:FinishRecipe,name:String,mp:String,rows:Int) {
        val w=if(mp=="45")5504 else 6000
        val h=if(mp=="45")8256 else 4000
        val row=IntArray(w/4*3)
        val compact=ByteArray(row.size)
        val raw=File(dir,"$name-$rows.rgb")
        val sha=MessageDigest.getInstance("SHA-256")
        val scratch=ByteArray(w*3)
        var y=0
        raw.outputStream().buffered().use { bytes->
            val meter=ExportPerf.Trace("F",scanline={p,width,count->
                check(width==w && y+count<=h)
                for(j in 0 until count){
                    var k=0
                    for(x in 0 until w){
                        val c=p[j*w+x]
                        val a=(x shr 2)*3
                        val r=(c ushr 16) and 255
                        val g=(c ushr 8) and 255
                        val b=c and 255
                        row[a]+=r;row[a+1]+=g;row[a+2]+=b
                        scratch[k++]=r.toByte();scratch[k++]=g.toByte();scratch[k++]=b.toByte()
                    }
                    sha.update(scratch)
                    if(++y%4==0){
                        for(i in row.indices)compact[i]=((row[i]+8) shr 4).toByte()
                        bytes.write(compact)
                        row.fill(0)
                    }
                }
            }, bandRows=rows)
            if(name=="full")meter.count("globalGuide15",1)
            val jpeg=ExportPerf.record(meter){
                io.renderJpeg(Uri.fromFile(src),src.name,recipe,null,{error(it)},{})
            }
            check(jpeg.canonicalFile!=src.canonicalFile)
            try {
                val digest=sha.digest().joinToString(""){"%02x".format(it)}
                File(dir,"$name-$rows.trace").writeText(meter.describe())
                File(dir,"report.tsv").appendText("source\t$name\t$rows\t$y\t$digest\t${FinishJson.fingerprintSha256(recipe)}\n")
                check(y==h && meter.value("jpegGlobalGuideActive")==1L &&
                    meter.value("jpegGlobalGuideBuilds")==1L && meter.value("guideLookPixels")==w.toLong()*h)
                if(rows==96)jpeg.copyTo(File(dir,"$name.jpg"))
            }finally {jpeg.delete()}
        }
    }
    fun run(host:Instrumentation,args:Bundle,result:Bundle,store:FinishStore) {
        val ctx=host.targetContext
        check(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 && ctx.packageName=="com.nikonlink.app.p12raw42051")
        check(Build.MODEL=="TB324ZC" && Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true))
        val tag=requireNotNull(args.getString("parity17"))
        require(Regex("parity17-[0-9a-f]{12}").matches(tag))
        val mp=requireNotNull(args.getString("mp17"))
        require(mp=="24"||mp=="45")
        val src=File(ctx.filesDir,"nlink-gpu-fixtures/r09-nasa-real$mp.jpg")
        verify(src,if(mp=="24")"15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279" else "7b5dc7bf7ab98c436947709ba67e65beadd6e3b86903e9ff862c18fbe8d0ef6c")
        val cube=File(src.parentFile,"slay-04-film.cube")
        val pin="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738"
        verify(cube,pin)
        val dir=File(ctx.cacheDir,tag)
        check(dir.mkdir())
        val report=File(dir,"report.tsv")
        val base=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val guide=base.copy(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(highlights=-65f,shadows=65f))))
        val color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,cubeSha256=pin,
            adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
            develop=DevelopColor(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),CurvePoint(.28f,.18f),CurvePoint(.72f,.81f),CurvePoint(1f,1f))))
                .with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)),
            detail=DevelopDetail(clarity=18f,sharpness=22f),finishing=DevelopFinish(vignette=-15f,grain=12f))
        val full=base.copy(color=color,photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
        val cases=linkedMapOf("base" to base,"guide" to guide,"full" to full)
        val mode18=args.getString("grid18").orEmpty()
        val canvas18=if(args.getString("canvas18")=="1")CanvasProof18() else null
        val old18=mode18=="old"
        if(canvas18!=null) {
            require(mode18 in listOf("old","prime","fit"))
            check(!EditorGrid18.enabled(ctx) && !EditorFit18.enabled(ctx))
        }else require(mode18 in listOf("","prime","cold","pin","legacy","fit"))
        val fit18=mode18=="fit"
        val run18=mode18.isNotEmpty()
        val work18=if(run18){
            check(!EditorGrid18.probe)
            check(store.io.editorProxy.enabled && EditorProxyLab.aliasResult==null)
            val root=File(ctx.cacheDir,"share")
            root.mkdirs()
            val file=File(root,tag+"-public.jpg")
            check(!file.exists() && root.canonicalFile==File(ctx.cacheDir.canonicalFile,"share"))
            src.copyTo(file,overwrite=false)
        }else null
        val uri=if(work18==null)Uri.fromFile(src) else androidx.core.content.FileProvider.getUriForFile(
            ctx,ctx.packageName+".fileprovider",work18)
        val kind18=if(run18)"gallery" else "parity17"
        val io18=store.io
        val proxy18=io18.editorProxy
        fun aliasPublished18(uri:Uri,legacy:Boolean):Boolean {
            val alias=MessageDigest.getInstance("SHA-256").digest(uri.normalizeScheme().toString().toByteArray())
                .joinToString(""){"%02x".format(it)}
            val prefs=ctx.getSharedPreferences("p5-editor-proxy-v1",android.content.Context.MODE_PRIVATE)
            val last=prefs.getString("last:"+alias,null)?:return false
            return last.split(":").size==(if(legacy)3 else 4)
        }
        fun checked18(legacy:Boolean):FinishIo.Decoded {
            val trial=if(legacy)null else EditorGrid18()
            val hit=proxy18.open(uri,checkNotNull(work18).name,base,{},trial){
                error("grid18 cache miss or invalid record")
            }
            try{
                check((trial?.display!=null)!=legacy)
                return hit
            }finally{trial?.discard()}
        }
        val dm=checkNotNull(ctx.getSystemService(DisplayManager::class.java))
        var active:StudioImage?=null
        var display:PrivateMonitorDisplay?=null
        var requested by mutableStateOf(base)
        var drag by mutableStateOf(false)
        var seen:FinishRecipe?=null
        var route=""
        var id=-1
        fun main(action:()->Unit){
            var error:Throwable?=null
            host.runOnMainSync{try{action()}catch(e:Throwable){error=e}}
            error?.let{throw it}
        }
        fun save(name:String,bitmap:Bitmap){
            File(dir,"$name.png").outputStream().buffered().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        check(RapidPreviewLab.probe==null)
        val grain23=args.getString("grain23")
        require(grain23==null || (grain23 in listOf("0","1") && canvas18!=null))
        check(!GrainGrid23.probe)
        try{
            if(grain23!=null) {
                GrainGrid23.probe=grain23=="1"
                check(GrainGrid23.enabled(ctx)==(grain23=="1"))
            }
            if(run18){
                if(old18){
                    check(!EditorGrid18.enabled(ctx)&& !EditorFit18.enabled(ctx))
                }else if(fit18){
                    EditorFit18.probe=true
                    check(EditorFit18.enabled(ctx))
                }else{
                    EditorGrid18.probe=true
                    check(EditorGrid18.enabled(ctx))
                }
                report.appendText("process18\t"+android.os.Process.myPid()+"\t"+mode18+"\n")

            }
            main{
                RapidPreviewLab.probe={frame->
                    if(frame.kind==kind18 && frame.origin==uri.toString()){
                        seen=frame.observedRecipe;route=frame.route
                    }
                }
                val panel=PrivateMonitorDisplay(ctx){im,ns->canvas18?.frame(im,ns)}
                display=panel
                id=panel.displayId
                check(id>0)
                val view=ComposeView(panel.presenter.context)
                if(canvas18!=null)canvas18.root=view
                view.setContent{
                    NLinkTheme(darkTheme=true){
                        val recipe=requested
                        val image=rememberPreview(store,uri,recipe,drag,kind=kind18,allowGrid18=run18)
                        SideEffect{active=image}
                        val mod=Modifier.fillMaxSize()
                        StudioPreview(image,canvas18?.marks(mod,image)?:mod,recipe,false,RecipeHistory(recipe),{}, {}, {_,_->},editor=true)
                    }
                }
                panel.show(view)
            }
            for((name,recipe) in cases){
                var prior=0L
                if(name!="base"){
                    main{
                        prior=active?.lastLatch?:0L
                        drag=true
                        requested=recipe
                    }
                    Thread.sleep(300)
                    main{drag=false;seen=null;prior=active?.lastLatch?:0L}
                }
                val until=SystemClock.elapsedRealtime()+30000L
                var capture:Bitmap?=null
                var kind=""
                while(capture==null && SystemClock.elapsedRealtime()<until){
                    Thread.sleep(80)
                    main{
                        val im=active?:return@main
                        check(im.error.isEmpty()){im.error}
                        if(im.dragging||im.recipe!=recipe||im.rendering)return@main
                        if(im.liveVisible){
                            if(im.lastLatch<=prior||seen!=recipe)return@main
                            val tv=im.liveTarget?.display?:return@main
                            check(tv.isAvailable && tv.display.displayId==id)
                            capture=tv.bitmap
                            kind="texture-$route"
                        }else if(im.cpuOutputRecipe==recipe){
                            capture=im.output?.copy(Bitmap.Config.ARGB_8888,false)
                            kind="bitmap"
                        }
                    }
                }
                val frame=checkNotNull(capture){"$name no visible frame route=$route live=${active?.liveVisible} seen=${seen==recipe} latch=${active?.lastLatch} prior=$prior"}
                save("$name-visible",frame)
                val input=checkNotNull(active?.input)
                if(canvas18!=null && name=="full"){
                    check(kind=="bitmap")
                    canvas18.measure(host,checkNotNull(display),{active},recipe,frame,report,::save)
                }
                if(grain23!=null && name=="full"){
                    val shown=active?.display18?.let{input.copy(bitmap=it)} ?: input
                    val lattice=checkNotNull(GrainGrid23.select(shown,recipe,frame)){
                        "grain23 geometry rejected: "+shown.photo.filename+" "+shown.sourceWidth+"x"+shown.sourceHeight+
                            " orientation="+shown.originalOrientation+" tier="+shown.limit+" flags="+shown.bitmap.colorSpace
                    }
                    check(lattice.width==(if(mp=="24")640 else 427) && lattice.height==(if(mp=="24")427 else 640))
                    fun sameAsFrame(candidate:Boolean):Boolean =
                        store.io.PreviewLayers(shown,false,grain23=candidate).use{worker->
                            val reference23=worker.render(recipe,false,true)
                            try{frame.sameAs(reference23)}finally{reference23.recycle()}
                        }
                    val oldMatches=sameAsFrame(false)
                    val newMatches=sameAsFrame(true)
                    check(oldMatches!=newMatches && newMatches==(grain23=="1")){"Unexpected grain worker route"}
                    report.appendText("grain23\t"+grain23+"\t"+lattice.width+"x"+lattice.height+
                        "\tlegacy="+oldMatches+"\tcandidate="+newMatches+"\n")
                }
                if(old18){
                    check(active?.fitSampling18==null && active?.display18==null)
                    check(!input.editorOffline&&input.editorSourceSha!=null)
                    report.appendText("old18\t$name\t"+input.editorSourceSha+"\n")
                }else if(fit18){
                    val uv=checkNotNull(active?.fitSampling18)
                    check(active?.display18==null && !input.editorOffline && input.editorSourceSha!=null)
                    val old=io18.previewSource(Uri.fromFile(src),src.name,recipe)
                    try{check(input.bitmap.sameAs(old.bitmap))}finally{old.bitmap.recycle()}
                    if(name!="full")check(kind.startsWith("texture-") && frame.width<input.bitmap.width && frame.height<input.bitmap.height)
                    report.appendText("fit18\t$name\t$kind\t"+uv.first+"\t"+uv.second+"\t"+input.editorSourceSha+"\n")
                }else if(run18){
                    val show=checkNotNull(active?.display18)
                    val hit18=checkNotNull(active).gridHit18
                    if(mode18=="cold")check(hit18)
                    report.appendText("cache18\t$name\t$hit18\n")
                    val old=io18.previewSource(Uri.fromFile(src),src.name,recipe)
                    val aligned=io18.probeEditorProxyTier(Uri.fromFile(src),src.name,1280,alignGrid17=true)
                    try{
                        check(input.bitmap.sameAs(old.bitmap) && show.sameAs(aligned.bitmap))
                        check(input.sourceWidth==old.sourceWidth && input.sourceHeight==old.sourceHeight &&
                            input.originalOrientation==old.originalOrientation && input.photo.exif==old.photo.exif)
                        check(input.editorSourceSha!=null && !input.editorOffline)
                        report.appendText("planes18\t$name\tlegacy=1\tgrid=1\t"+input.editorSourceSha+"\n")
                    }finally{old.bitmap.recycle();aligned.bitmap.recycle()}
                }
                store.io.PreviewLayers(input,false).use{worker->
                    val b=worker.render(recipe,false,true)
                    save("$name-proxy",b)
                    if(name=="guide")sameRaster(dir,input.bitmap,b,recipe)
                    report.appendText("$name\t$kind\t${frame.width}x${frame.height}\t${b.width}x${b.height}\t${active?.lastLatch}\n")
                }
                frame.recycle()
            }
            if(run18){
                val file=checkNotNull(work18)
                val baseline=checkNotNull(active?.input)
                // Only this run's private copy may be pinned or removed.
                if(mode18=="legacy")io18.editorPreviewSource(uri,file.name,base){}.bitmap.recycle()
                val legacy=mode18=="legacy" || fit18 || old18
                val deadline=SystemClock.elapsedRealtime()+15000
                while(!aliasPublished18(uri,legacy) && SystemClock.elapsedRealtime()<deadline)Thread.sleep(100)
                check(aliasPublished18(uri,legacy))
                val hit=checked18(legacy)
                try{check(hit.bitmap.sameAs(baseline.bitmap) && hit.editorSourceSha==baseline.editorSourceSha)}
                finally{hit.bitmap.recycle()}
                if(mode18=="pin"||mode18=="legacy"){
                    proxy18.setPinned(uri,true)
                    check(proxy18.pinStatus(uri)==EditorProxyStore.Pin.AVAILABLE)
                    check(file.delete())
                    val trial=EditorGrid18()
                    val kept=io18.editorPreviewSource(uri,file.name,base,trial){}
                    try{
                        check(trial.display==null && kept.editorOffline && kept.bitmap.sameAs(baseline.bitmap))
                        check(kept.editorSourceSha==baseline.editorSourceSha)
                        check(runCatching{proxy18.requirePinnedOriginal(uri){}}.isFailure)
                        report.appendText("pin18\t"+mode18+"\toffline=1\toriginalRequired=1\n")
                    }finally{kept.bitmap.recycle()}
                }
            }
        }finally{
            GrainGrid23.probe=false
            if(fit18)EditorFit18.probe=false
            if(run18)EditorGrid18.probe=false
            main{try{display?.close()}finally{RapidPreviewLab.probe=null}}
            repeat(40){if(id>0&&dm.getDisplay(id)!=null)Thread.sleep(25)}
            check(id>0&&dm.getDisplay(id)==null)
            result.putBoolean("parity17Removed",true)
            if(work18!=null){
                if((mode18=="pin"||mode18=="legacy") && proxy18.pinStatus(uri)!=EditorProxyStore.Pin.OFF)proxy18.setPinned(uri,false)
                if(work18.exists())check(work18.delete())
            }
        }
        if(args.getString("grid17")=="1"){
            val test=Bitmap.createBitmap(137,93,Bitmap.Config.ARGB_8888)
            for(y in 0 until test.height)for(x in 0 until test.width)
                test.setPixel(x,y,android.graphics.Color.rgb(x*255/136,y*255/92,(x+y)*255/228))
            val expected=Bitmap.createScaledBitmap(test,79,54,true)
            for(o in 1..8){
                val a=com.nikonlink.app.camera.gallery.PhotoOrientation.alignedPreview(test,o,79f/137f)
                val b=com.nikonlink.app.camera.gallery.PhotoOrientation.apply(expected,o)
                check(a.width==b.width && a.height==b.height)
                var maxDiff=0
                for(y in 0 until a.height)for(x in 0 until a.width){
                    val ac=a.getPixel(x,y)
                    val bc=b.getPixel(x,y)
                    for(c in 0..2)maxDiff=maxOf(maxDiff,kotlin.math.abs(((ac ushr (8*c))and 255)-((bc ushr (8*c))and 255)))
                }
                report.appendText("orientation\t$o\t${a.width}x${a.height}\t$maxDiff\n")
                a.recycle()
                if(b!==expected)b.recycle()
            }
            expected.recycle()
            test.recycle()
            for(edge in intArrayOf(1280,2560)){
                val start=SystemClock.elapsedRealtime()
                val tier=store.io.probeEditorProxyTier(uri,src.name,edge,alignGrid17=true)
                val dur=SystemClock.elapsedRealtime()-start
                try{
                    store.io.PreviewLayers(tier,false).use{worker->
                        for((name,recipe) in cases){
                            val renderStart=SystemClock.elapsedRealtime()
                            val b=worker.render(recipe,false,true)
                            val render=SystemClock.elapsedRealtime()-renderStart
                            check(maxOf(b.width,b.height)==edge)
                            save("$name-grid$edge",b)
                            report.appendText("grid\t$name\t${b.width}x${b.height}\t$dur\t$render\n")
                        }
                    }
                }finally{if(!tier.bitmap.isRecycled)tier.bitmap.recycle()}
            }
        }
        if(args.getString("tier17")=="1"){
            // Independent post-capture probe. Never feed this second render into the displayed view.
            val t=SystemClock.elapsedRealtime()
            val tier=store.io.probeEditorProxyTier(uri,src.name,2560)
            val dur=SystemClock.elapsedRealtime()-t
            try{
                store.io.PreviewLayers(tier,false).use{worker->
                    for((name,recipe) in cases){
                        val start=SystemClock.elapsedRealtime()
                        val b=worker.render(recipe,false,true)
                        val render=SystemClock.elapsedRealtime()-start
                        check(maxOf(b.width,b.height)==2560)
                        save("$name-tier",b)
                        report.appendText("tier\t$name\t${b.width}x${b.height}\t$dur\t$render\n")
                    }
                }
            }finally{if(!tier.bitmap.isRecycled)tier.bitmap.recycle()}
        }
        if(args.getString("export17")=="1"){
            stream(dir,store.io,src,guide,"guide",mp,96)
            stream(dir,store.io,src,full,"full",mp,96)
            stream(dir,store.io,src,full,"full",mp,64)
        }
        result.putString("parity17",tag)
    }
}
