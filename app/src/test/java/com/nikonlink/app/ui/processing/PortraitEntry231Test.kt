@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import java.time.Duration
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import com.nikonlink.app.shared.common.AppSettings
import org.nlink.portrait.Blemish231
import kotlinx.coroutines.cancel


@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest=Config.NONE, sdk=[34], qualifiers="w980dp-h850dp-mdpi", application=android.app.Application::class)
class PortraitEntry231Test {
    class Files231:ContentProvider(){
        val files=mutableMapOf<Uri,File>()
        override fun onCreate()=true
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply{addRow(arrayOf(uri.lastPathSegment))}
        override fun openFile(uri:Uri,mode:String)=ParcelFileDescriptor.open(files.getValue(uri),ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri:Uri)="application/octet-stream"
        override fun insert(uri:Uri,c:ContentValues?):Uri?=error("read-only")
        override fun delete(uri:Uri,s:String?,a:Array<out String>?)=error("read-only")
        override fun update(uri:Uri,c:ContentValues?,s:String?,a:Array<out String>?)=error("read-only")
    }

    @Test fun noModelLeavesBothDirectionsAndSavedRecipeIntact()=checkControls(null)

    @Test fun noAutomaticSubstitutionOnImportError(){
        val ctx=org.robolectric.RuntimeEnvironment.getApplication()
        val provider=Robolectric.setupContentProvider(Files231::class.java,"models231")
        val raw=File(ctx.cacheDir,"broken.onnx").apply{writeBytes(byteArrayOf(1,2,3))}
        val uri=Uri.parse("content://models231/face_blemish.onnx")
        provider.files[uri]=raw
        val epoch=PortraitHost.modelGeneration.value
        val error=runCatching{PortraitLocalInstall.install(ctx,listOf(uri)){} }.exceptionOrNull()
        check(error is IllegalArgumentException && error.message?.contains("新版祛瑕")==true){"unexpected rejection $error"}
        check(PortraitHost.modelGeneration.value==epoch && PortraitLocalInstall.inventory(ctx).isEmpty())
        check(PortraitHost.root(ctx).listFiles()!!.none{it.name.startsWith("model-stage-")})
    }

    @Test fun versionChangeNeedsAnExplicitManualTurn(){
        val old=PortraitBlemish231.choose(null,"blemish_multihead")
        val modern=PortraitBlemish231.choose(old,Blemish231.ID)
        val owner=Any()
        val gate=PortraitGate202 { 3L }.apply{attach(owner)}
        fun r(p:PortraitLayer)=FinishRecipe(color=ColorLayer(portrait=p))
        gate.observe(r(old))
        gate.begin(owner,r(old),false,false).finish(true)
        check(gate.ready(r(old))&&!gate.ready(r(modern)))
        gate.observe(r(modern))
        check(gate.pending.value)
        check(runCatching{gate.begin(owner,r(modern),false,false)}.exceptionOrNull() is PortraitGate202.Pending)
        check(gate.request(r(modern))>0 && gate.request(r(modern))==0L)
        gate.begin(owner,r(modern),false,false).finish(true)
        check(gate.ready(r(modern)) && !gate.ready(r(old)))
    }

    internal fun checkControls(assets:Map<String,File>?) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val decor = activity.window.decorView
        val main = Shadows.shadowOf(Looper.getMainLooper())
        val frame = Bitmap.createBitmap(980,850,Bitmap.Config.ARGB_8888)
        val ctx=activity.application
        val store=FinishStore(ctx,AppSettings(ctx))
        val old=PortraitBlemish231.choose(null,"blemish_multihead").copy(strength=.61f,minFacePercent=8)
        val modern=PortraitBlemish231.choose(old,Blemish231.ID)
        var active by mutableStateOf(old)
        val edits=mutableListOf<PortraitLayer>()
        lateinit var root:RootForTest
        try {
            activity.setContent(parent=engine) {
                root=LocalView.current as RootForTest
                MaterialTheme {
                    Column {
                        PortraitControls("gallery-A",store,FinishRecipe(color=ColorLayer(portrait=active)),null,null,
                            { next-> active=checkNotNull(next);edits.add(active) },{})
                    }
                }
            }
            fun step(n:Int=6) {
                repeat(n) {
                    Snapshot.sendApplyNotifications()
                    main.idleFor(Duration.ofMillis(36))
                    frames.sendFrame(SystemClock.uptimeMillis()*1_000_000L)
                    decor.measure(View.MeasureSpec.makeMeasureSpec(980,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(850,View.MeasureSpec.EXACTLY))
                    decor.layout(0,0,980,850)
                    decor.draw(Canvas(frame))
                }
            }
            fun nodes():List<SemanticsNode>{
                val all=mutableListOf<SemanticsNode>()
                fun add(n:SemanticsNode){all.add(n);n.children.forEach{add(it)}}
                add(root.semanticsOwner.unmergedRootSemanticsNode)
                return all
            }
            fun texts(n:SemanticsNode)=n.config.getOrNull(SemanticsProperties.Text).orEmpty().map{it.text}
            fun tap(label:String){
                val rect=nodes().first{label in texts(it)}.boundsInWindow
                check(rect.width>0&&rect.height>0){"not visible $label"}
                val t=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                    val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,rect.center.x,rect.center.y,0)
                    event.source=InputDevice.SOURCE_TOUCHSCREEN
                    try{activity.dispatchTouchEvent(event)}finally{event.recycle()}
                    step(2)
                }
            }
            fun until(test:()->Boolean){
                repeat(150){
                    step(1)
                    if(test())return
                    Thread.sleep(5L)
                }
                error("Unexpected controls: "+nodes().flatMap{ texts(it) })
            }
            step()
            check(nodes().any{"导入人像模型" in texts(it)})
            tap("新版祛瑕")
            until{nodes().any{n-> texts(n).any{"face_blemish.onnx" in it}}}
            check(active==old && edits.isEmpty())
            if(assets==null){
                active=modern
                step()
                tap("祛瑕")
                until{nodes().any{n-> texts(n).any{"blemish_multihead.onnx" in it}}}
                check(active==modern && edits.isEmpty())
                return
            }
            val provider=Robolectric.setupContentProvider(Files231::class.java,"models231")
            val modelUris=assets.map{(name,file)->
                Uri.parse("content://models231/"+name).also{provider.files[it]=file}
            }
            check(PortraitLocalInstall.install(ctx,modelUris){}==assets.size)
            val inventory=PortraitLocalInstall.inventory(ctx).toMap()
            check(inventory["blemish_multihead"]==13853901L && inventory[Blemish231.ID]==Blemish231.BYTES.toLong()){"inventory="+inventory}
            val changed=File(ctx.cacheDir,"mutated231").apply {
                writeBytes(assets.getValue("face_blemish.onnx").readBytes().also{it[91]=it[91].inc()})
            }
            val same=Uri.parse("content://models231/bad/face_blemish.onnx")
            provider.files[same]=changed
            val epoch=PortraitHost.modelGeneration.value
            val refused=runCatching{PortraitLocalInstall.install(ctx,listOf(same)){} }.exceptionOrNull()
            check(refused is IllegalArgumentException && refused.message?.contains("完整性")==true)
            check(PortraitHost.modelGeneration.value==epoch)
            val root=PortraitHost.root(ctx)
            for((name,file) in assets)check(File(root,name).readBytes().contentEquals(file.readBytes()))
            check(root.listFiles()!!.none{it.name.startsWith("model-stage-")})
            println("controls231 corruptEqualLengthRefused=true shaAllFourIntact=true")
            step()
            check(active==old && edits.isEmpty())
            tap("新版祛瑕")
            until{active==modern}
            check(edits.single()==modern)
            step()
            val sync=nodes().flatMap{ texts(it) }.single{it.endsWith("用于自动出片")}
            tap(sync)
            until{store.recipe.value.color.portrait==modern}
            tap("祛瑕")
            until{active==old}
            check(edits==listOf(modern,old))
            check(store.recipe.value.color.portrait==modern)
            PortraitLocalInstall.delete(ctx,Blemish231.ID)
            step()
            check(PortraitLocalInstall.inventory(ctx).toMap()["blemish_multihead"]==13853901L)
            tap("新版祛瑕")
            until{nodes().any{n-> texts(n).any{"face_blemish.onnx" in it}}}
            check(edits==listOf(modern,old) && active==old && store.recipe.value.color.portrait==modern)
            check(runCatching{PortraitHost.preflight(ctx,modern)}.exceptionOrNull() is PortraitHost.Unavailable)
            PortraitHost.preflight(ctx,old)
            println("controls231 verified importBoth="+assets.size+" edits="+edits.map{it.algorithm}+" auto="+store.recipe.value.color.portrait?.algorithm+" missingNewPreserved=true")
        } finally {
            store.editorScope.cancel()
            store.pipeline.shutdown()
            engine.cancel()
            host.pause().stop().destroy()
            frame.recycle()
        }
    }
}
