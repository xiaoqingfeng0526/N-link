package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe

/** Snapshot the output choice and recipe when the camera reports the new photo. */
data class AutoOutput(
    val jpeg: Boolean, val nef: Boolean, val recipe: FinishRecipe?, val manualCopy: Boolean = false,
    val studioQueue: Boolean = false, val originalDestination: String? = null,
    val originalFolder: String? = null, val preserveOriginal: Boolean = false,
    val captureFingerprint: String? = null, val captureReceipt: String? = null, val captureEpoch: Long? = null,
    val captureInstanceScope:String? = null,
    val delivery:com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11 = com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.LEGACY,
    val pairedDeliveryGroup:String?=null,
    /** A camera-body intake never fails over onto another camera's Wi-Fi handle. */
    val usbSession45:Int?=null,
    /** The pre-188 coarse dedupe key, only for a confirmed USB capture with a stronger receipt. */
    val legacyReceipt188:String?=null,
) {
    /** Unknown attached camera is scoped to this observed generation, never across a restart. */
    internal fun sourceReceipt(sha:String):String = capturePublicationKey(
        captureReceipt ?: captureFingerprint?.let { fp ->
            captureInstanceScope?.let { "$it:$fp" } ?: fp
        },sha)

    enum class Mode(val label: String) { JPEG("仅 JPEG"), NEF("仅 NEF"), BOTH("JPEG + NEF") }

    companion object {
        fun mode(value: String) = Mode.entries.find { it.name == value } ?: Mode.JPEG

        fun plan(files: List<CameraFile>, mode: Mode, recipe: FinishRecipe?): Map<Int, AutoOutput> {
            val pairs = RawJpegPairing.plan(files)
            return buildMap {
                for (file in files) {
                    val raw = file.fileName.endsWith(".nef", ignoreCase = true)
                    val keepNef = raw && mode != Mode.JPEG
                    val keepJpeg = mode != Mode.NEF && (file.format == CameraFileFormat.JPEG ||
                        (raw && file.handle !in pairs.jpegOfRaw))
                    if (keepNef || keepJpeg) put(file.handle,
                        AutoOutput(keepJpeg, keepNef, recipe.takeIf { keepJpeg }))
                }
            }
        }
    }
}


/** The folder is exactly one MediaStore path component under the configured import directory. */
internal fun studioImportFolder(value: String): String? = value.trim().takeIf { name ->
    name.isNotEmpty() && name.length <= 64 && !name.startsWith('.') && !name.endsWith('.') &&
        name.none { it.isISOControl() || it in "/\\:*?<>|" || it == '"' }
}

/** Never terminate the NEF stream early if the unmodified file may be published. */
internal fun AutoOutput?.mayExtractNef45(file:CameraFile, usb:Boolean):Boolean =
    usb && this!=null && jpeg && !nef && !studioQueue && !preserveOriginal &&
        file.fileName.endsWith(".nef",true)

/** Reconnect requires a durable camera + object identity, never just a reused handle.
 * Within the same session, a mode switch still requires matching object metadata. */
internal fun AutoOutput.rebindUsbIntake45(session:Int,epoch:Long,identity:CapturedFile?):AutoOutput? {
    val oldSession=usbSession45 ?: return null
    if(identity==null || captureFingerprint==null || identity.fingerprint!=captureFingerprint)return null
    if((oldSession!=session || captureReceipt!=null) &&
        (captureReceipt==null || identity.durableKey!=captureReceipt))return null
    return copy(usbSession45=session,captureEpoch=epoch)
}
