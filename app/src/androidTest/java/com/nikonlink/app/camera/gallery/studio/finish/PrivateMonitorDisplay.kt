package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A private app-owned presentation, never a mirrored/captured default display. */
internal class PrivateMonitorDisplay(
    private val app:Context,
    private val onFrame:((android.media.Image, Long)->Unit)?=null
) : AutoCloseable {
    init { check(Looper.myLooper()==Looper.getMainLooper()) }
    private val thread=HandlerThread("nlink-own-display-surface").apply{start()}
    private val images=ImageReader.newInstance(780,1688,PixelFormat.RGBA_8888,3)
    private val frames=AtomicInteger()
    private val signatures=ConcurrentHashMap.newKeySet<Int>()
    private val owner=object:SavedStateRegistryOwner,ViewModelStoreOwner {
        private val state=LifecycleRegistry(this)
        override val lifecycle:Lifecycle get()=state
        override val viewModelStore=ViewModelStore()
        private val saved=SavedStateRegistryController.create(this)
        override val savedStateRegistry get()=saved.savedStateRegistry
        fun start(){
            saved.performAttach();saved.performRestore(null)
            state.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            state.handleLifecycleEvent(Lifecycle.Event.ON_START)
            state.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        fun destroy(){
            state.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            state.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            state.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            viewModelStore.clear()
        }
    }
    private val display=try {
        val manager=app.getSystemService(DisplayManager::class.java)!!
        images.setOnImageAvailableListener({reader->
            reader.acquireLatestImage()?.use { im ->
                onFrame?.invoke(im,System.nanoTime())
                val plane=im.planes.firstOrNull()?:return@use
                val b=plane.buffer
                var hash=1
                for(y in 140..1540 step 50)for(x in 90..690 step 27){
                    val i=y*plane.rowStride+x*plane.pixelStride
                    if(i+2<b.limit()) hash=31*hash+(b.get(i).toInt() and 255)+
                        (b.get(i+1).toInt() and 255)*3+(b.get(i+2).toInt() and 255)*11
                }
                signatures.add(hash)
                frames.incrementAndGet()
            }
        },Handler(thread.looper))
        checkNotNull(manager.createVirtualDisplay("NLinkLab-own-monitor",780,1688,320,images.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION))
    }catch(e:Throwable){images.close();thread.quitSafely();throw e}
    val displayId get()=display.display.displayId
    val presenter=Presentation(app,display.display)
    init {
        check(displayId!=Display.DEFAULT_DISPLAY&&(display.display.flags and Display.FLAG_PRIVATE)!=0)
        check(presenter.display.displayId==displayId)
        owner.start()
    }
    fun show(view:ComposeView){
        check(Looper.myLooper()==Looper.getMainLooper())
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.setViewTreeViewModelStoreOwner(owner)
        presenter.setContentView(view)
        val window=checkNotNull(presenter.window)
        if(onFrame!=null)window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        presenter.show()
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
        check(presenter.display.displayId==displayId)
    }
    override fun close(){
        check(Looper.myLooper()==Looper.getMainLooper())
        if(presenter.isShowing)presenter.dismiss()
        owner.destroy()
        images.setOnImageAvailableListener(null,null)
        display.release()
        images.close()
        thread.quitSafely()
    }
    fun summary()="displayId="+displayId+" default=0 mirrored=false ownSurfaceFrames="+frames.get()+
        " ownSurfaceFingerprints="+signatures.size
}

