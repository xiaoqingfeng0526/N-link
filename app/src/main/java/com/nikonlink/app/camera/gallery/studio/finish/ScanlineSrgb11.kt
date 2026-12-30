package com.nikonlink.app.camera.gallery.studio.finish

/** Capture the write policy before a JPEG encoder is handed to its dedicated worker. */
internal object ScanlineSrgb11 {
    private val policy=ThreadLocal<Boolean>()
    fun active()=policy.get()==true
    fun <T> run(normalized:Boolean,render:()->T):T {
        val old=policy.get()
        policy.set(normalized)
        try { return render() } finally {
            if(old==null)policy.remove() else policy.set(old)
        }
    }
}
