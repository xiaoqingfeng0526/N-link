@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app.ui.transfer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import org.robolectric.shadows.ShadowDialog
import com.nikonlink.app.camera.gallery.AutoOutput
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.CameraIntakeOrigin
import com.nikonlink.app.camera.gallery.planCameraIntake
import com.nikonlink.app.camera.gallery.UsbIntakeStatus
import com.nikonlink.app.device.usb.UsbConnectionState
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
import com.nikonlink.app.camera.gallery.AlbumSource
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest=Config.NONE, sdk=[34], qualifiers="w420dp-h850dp-mdpi", application=android.app.Application::class)
class GalleryIntake212Test {
    private val fixed = FinishRecipe(meta=RecipeMeta("室外人像"))
    private val initial = IntakeChoice212(false, AutoStudio(source=StudioSource.FIXED, fixed=fixed,
        delivery=AutoDelivery11.BOTH), AutoOutput.Mode.BOTH, null, null)

    @Test fun retainsRecipeAndDefaultStopLeavesAutomaticAlone() {
        for (active in listOf(false,true)) {
            var choice=initial.copy(auto=initial.auto.copy(enabled=active))
            val before=choice
            val events=mutableListOf<String>()
            fun apply(op:IntakeAction212)=change212(choice,op,{choice},
                { events+="usb:$it"; choice=choice.copy(usb=it); null },
                { events+="auto:${it.enabled}"; choice=choice.copy(auto=it) })
            assertNull(apply(IntakeAction212.START))
            assertEquals(before.copy(usb=true,auto=before.auto.copy(enabled=true)),choice)
            assertNull(apply(IntakeAction212.START))
            assertNull(apply(IntakeAction212.STOP))
            assertTrue(choice.auto.enabled)
            assertEquals(if(active)listOf("usb:true","usb:false") else
                listOf("usb:true","auto:true","usb:false"),events)
            assertNull(apply(IntakeAction212.START))
            assertNull(apply(IntakeAction212.STOP_BOTH))
            assertEquals(initial,choice)
        }
    }

    @Test fun noMutationOnBusyStaleOrConflictingChoice() {
        assertEquals("录像中",change212(initial,IntakeAction212.START,{initial},{"录像中"},{error("auto")}))
        fun reject(old:IntakeChoice212,now:IntakeChoice212) =
            assertNotNull(change212(old,IntakeAction212.START,{now},{error("usb")},{error("auto")}))
        reject(initial,initial.copy(usb=true))
        reject(initial,initial.copy(auto=initial.auto.copy(fixed=FinishRecipe())))
        val invalid=initial.copy(auto=initial.auto.copy(output=ExportLayer(pendingOutput154=true)))
        reject(invalid,invalid)
        assertTrue(initial.copy(auto=initial.auto.copy(unresolvedSource197=true)).effect(null).contains("保留原片"))
        assertTrue(initial.copy(auto=initial.auto.copy(source=StudioSource.PREVIOUS)).effect(null).contains("保留原片"))
    }

    @Test fun oldListenerCannotPretendToBeReadyAfterDisconnect() {
        for (link in UsbConnectionState.entries) {
            val label=link212(link,UsbIntakeStatus.LISTENING,false)
            assertEquals(link==UsbConnectionState.CONNECTED,label.contains("监听"))
        }
        assertFalse(link212(UsbConnectionState.CONNECTED,UsbIntakeStatus.LISTENING,true).contains("监听"))
    }

    @Test fun noLegacyJpegJobForNefOnlyUntilExplicitFullChoice() {
        val raw=CameraFile(82,"DSC_0801.NEF",43_200,0xB103,1,CameraFileFormat.RAW,1734000000000L)
        val jpg=CameraFile(81,"DSC_0801.JPG",19_100,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
        for (isPng in listOf(false,true)) for (mode in AutoOutput.Mode.entries) for (d in AutoDelivery11.entries) {
            val output=ExportLayer(sizeMode=SizeMode.SOURCE,format=if(isPng) StillFormat129.PNG else StillFormat129.JPEG)
            var plan=initial.copy(auto=initial.auto.copy(enabled=true,delivery=d,output=output),format=mode)
            fun jobs(files:List<CameraFile>)=planCameraIntake(CameraIntakeOrigin.CAPTURE,files,true,true,
                mode,plan.auto.recipe(FinishRecipe(),null),"DCIM","usb:test",delivery=plan.auto.delivery).outputs
            val rawAlone=jobs(listOf(raw)); val both=jobs(listOf(raw,jpg))
            assertEquals(plan.needsFull213,rawAlone.values.none { it.studioQueue })
            assertEquals(plan.needsFull213,both.values.none { it.studioQueue })
            if(!plan.needsFull213) {
                assertNotNull(change212(plan,IntakeAction212.START_FULL,{plan},{error("usb")},{error("auto")}))
                continue
            }
            assertTrue(jobs(listOf(jpg)).isEmpty())
            assertTrue(rawAlone.getValue(82).nef)
            assertNotNull(change212(plan,IntakeAction212.START,{plan},{error("usb")},{error("auto")}))
            val snapshot=plan
            fun confirm()=change212(plan,IntakeAction212.START_FULL,{plan},{plan=plan.copy(usb=it);null},
                {plan=plan.copy(auto=it)})
            assertNull(confirm())
            assertEquals(snapshot.copy(usb=true,auto=snapshot.auto.copy(delivery=AutoDelivery11.FULL)),plan)
            for (files in listOf(listOf(raw),listOf(raw,jpg))) {
                val selected=jobs(files).values.single { it.studioQueue }
                assertEquals(AutoDelivery11.FULL,selected.delivery)
                assertTrue(selected.nef)
                assertEquals(fixed.meta,selected.recipe!!.meta)
            }
            assertTrue(plan.auto.enabled)
        }
    }

    @Test fun ordinaryGalleryEntryUsesConfirmationAndSurvivesSwitchToCard() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val decor = activity.window.decorView
        val main = Shadows.shadowOf(Looper.getMainLooper())
        val frame = Bitmap.createBitmap(420,850,Bitmap.Config.ARGB_8888)

        val arrivals = MutableSharedFlow<Int>()
        var state by mutableStateOf(TransferUiState(activeAlbum=AlbumSource.LOCAL))
        var choice by mutableStateOf(initial)
        val calls=mutableListOf<IntakeAction212>()
        var dialogOpen by mutableStateOf(false)
        fun dialog()=ShadowDialog.getLatestDialog()?.takeIf{it.isShowing}?.window?.decorView
        fun render(n:Int){
            repeat(n){
                Snapshot.sendApplyNotifications()
                main.idleFor(Duration.ofMillis(36))
                frames.sendFrame(SystemClock.uptimeMillis()*1000000L)
                listOfNotNull(decor,dialog()).forEach { v->
                    v.measure(View.MeasureSpec.makeMeasureSpec(420,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(850,View.MeasureSpec.EXACTLY))
                    v.layout(0,0,420,850)
                    v.draw(Canvas(frame))
                }
            }
        }
        fun view(v:View):RootForTest?{
            if(v is RootForTest)return v
            if(v is ViewGroup)for(i in 0 until v.childCount)view(v.getChildAt(i))?.let{return it}
            return null
        }
        fun nodes(n:SemanticsNode):List<SemanticsNode> = listOf(n)+n.children.flatMap{nodes(it)}
        fun labels(n:SemanticsNode)=n.config.getOrNull(SemanticsProperties.Text).orEmpty().map{it.text}+n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        fun items()=nodes(checkNotNull(view(dialog()?:decor)).semanticsOwner.unmergedRootSemanticsNode)
        fun has(label:String)=items().any{label in labels(it)}
        fun tap(label:String){
            val base=dialog()?:decor
            val items=nodes(checkNotNull(view(base)).semanticsOwner.unmergedRootSemanticsNode)
            val r=checkNotNull(items.firstOrNull{label in labels(it)}){"missing "+label}.boundsInWindow
            assertTrue(r.width>0 && r.height>0)
            val start=SystemClock.uptimeMillis()
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,r.center.x,r.center.y,0)
                event.source=InputDevice.SOURCE_TOUCHSCREEN
                try { check(base.dispatchTouchEvent(event)) } finally{event.recycle()}
                render(1)
            }
            render(8)
        }
        try {
            activity.setContent(parent=engine) {
                NLinkTheme {
                    TransferScreen(state,{null},arrivals,{_,_,_->},{},{},{},{},{},{},{},
                        {_,_->},{},{},{},{},{},{},{},onClickDelete={},
                        intake212={
                            IntakeChip212(choice.usb,choice.auto.enabled,"等待 USB 相机"){dialogOpen=true}
                            if(dialogOpen) IntakeDialog212(choice,null,"等待 USB 相机",null,false,{dialogOpen=false}){
                                calls+=it
                                dialogOpen=false
                                assertNull(change212(choice,it,{choice},{choice=choice.copy(usb=it);null},
                                    {a->choice=choice.copy(auto=a)}))
                            }
                        })
                }
            }
            render(12)
            tap("仅收片")
            assertTrue(items().flatMap{labels(it)}.any{it.contains("室外人像")})
            tap("取消")
            assertTrue(calls.isEmpty())
            tap("仅收片")
            tap("同时开启")
            assertTrue(choice.usb && choice.auto.enabled)
            state=state.copy(activeAlbum=AlbumSource.CAMERA)
            render(8)
            tap("仅收片 · 等待 USB 相机")
            tap("关闭仅收片")
            assertFalse(choice.usb)
            assertTrue(choice.auto.enabled)
            assertEquals(listOf(IntakeAction212.START,IntakeAction212.STOP),calls)
            choice=initial.copy(format=AutoOutput.Mode.NEF,auto=initial.auto.copy(delivery=AutoDelivery11.LEGACY))
            render(8)
            tap("仅收片")
            assertTrue(has("启用高画质并收片"))
            assertFalse(has("同时开启"))
            tap("取消")
            assertEquals(AutoDelivery11.LEGACY,choice.auto.delivery)
            assertFalse(choice.usb || choice.auto.enabled)
            tap("仅收片")
            tap("启用高画质并收片")
            assertTrue(choice.usb && choice.auto.enabled)
            assertEquals(AutoDelivery11.FULL,choice.auto.delivery)
            assertEquals(AutoOutput.Mode.NEF,choice.format)
            state=state.copy(multiSelectMode=true)
            render(8)
            assertFalse(has("仅收片"))
            state=state.copy(multiSelectMode=false,studioPick=true)
            render(8)
            assertFalse(has("仅收片"))
        } finally {
            engine.cancel()
            host.pause().stop().destroy()
            frame.recycle()
        }
    }
}
