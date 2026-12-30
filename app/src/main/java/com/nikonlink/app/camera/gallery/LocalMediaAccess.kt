package com.nikonlink.app.camera.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** A selected-photos grant enables MediaStore itself to filter results. Never broadens grants or
 * saves a permanent permission decision. Both the UI and the actual query use this gate. */
internal object LocalMediaAccess {
    fun granted(context:Context,name:String)=ContextCompat.checkSelfPermission(context,name)==PackageManager.PERMISSION_GRANTED
    fun selected(context:Context):Boolean=Build.VERSION.SDK_INT>=34&&
        granted(context,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    fun hasFullPhotoAccess(context:Context):Boolean=Build.VERSION.SDK_INT>=33&&granted(context,Manifest.permission.READ_MEDIA_IMAGES)
    fun canList(context:Context):Boolean=when {
        Build.VERSION.SDK_INT>=33 -> hasFullPhotoAccess(context)||
            granted(context,Manifest.permission.READ_MEDIA_VIDEO)|| selected(context)
        else -> granted(context,Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}
