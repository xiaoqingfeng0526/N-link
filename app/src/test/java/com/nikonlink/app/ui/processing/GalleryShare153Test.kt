package com.nikonlink.app.ui.processing

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GalleryShare153Test {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val privateDir get() = File(ctx.cacheDir,"share")
    private fun files() = privateDir.listFiles().orEmpty().map { it.name }.toSet()
    private fun sample(format: StillFormat129): File {
        val file=File.createTempFile("rendered-", ".tmp",ctx.cacheDir)
        val bitmap=Bitmap.createBitmap(53,31,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff12bc34.toInt())
        val codec=if(format==StillFormat129.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        file.outputStream().use { assertTrue(bitmap.compress(codec,94,it)) }
        bitmap.recycle()
        return file
    }

    // AndroidX 1.15.0 appends '/' when comparing canonical roots, unlike the
    // Windows host. Only the file-to-URI adapter differs in that environment.
    private fun chooser(format: StillFormat129, file: File, check: () -> Unit): Intent {
        if (File.separatorChar == '/') return GalleryShare153.chooser(ctx,format,file,check)
        return GalleryShare153.prepare(ctx,format,file,{ output ->
            assertEquals(privateDir.canonicalFile,output.canonicalFile.parentFile)
            val authority=ctx.packageName+".fileprovider"
            Uri.Builder().scheme("content").authority(authority)
                .appendPath("share").appendPath(output.name).build()
        },check)
    }

    @Suppress("DEPRECATION")
    @Test fun providerOnlyExposesShareDirectory() {
        val info=requireNotNull(ctx.packageManager.resolveContentProvider(ctx.packageName+".fileprovider",
            android.content.pm.PackageManager.GET_META_DATA))
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        val xml=requireNotNull(info.loadXmlMetaData(ctx.packageManager,"android.support.FILE_PROVIDER_PATHS"))
        val entries=mutableListOf<String>()
        try {
            while(xml.next()!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if(xml.eventType==org.xmlpull.v1.XmlPullParser.START_TAG && xml.depth>1)
                    entries+=xml.name+" "+xml.getAttributeValue(null,"name")+" "+xml.getAttributeValue(null,"path")
            }
        } finally { xml.close() }
        assertEquals(listOf("cache-path share share/"), entries)
    }

    @Suppress("DEPRECATION")
    private fun roundTrip(format:StillFormat129, suffix:String, mime:String) {
        val input=sample(format)
        val reference=input.readBytes()
        val picker=chooser(format,input){}
        assertFalse(input.exists())
        assertEquals(Intent.ACTION_CHOOSER,picker.action)
        val send=requireNotNull(picker.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND,send.action)
        assertEquals(mime,send.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,send.flags)
        val uri=requireNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(uri,send.clipData!!.getItemAt(0).uri)
        assertTrue(send.clipData!!.description.hasMimeType(mime))
        assertEquals("content",uri.scheme)
        assertEquals(ctx.packageName+".fileprovider",uri.authority)
        val name=requireNotNull(uri.lastPathSegment)
        assertTrue(name.startsWith("gallery-share-") && name.endsWith(suffix))
        val file=File(privateDir,name)
        try {
            assertArrayEquals(reference,file.readBytes())
            val decoded=requireNotNull(BitmapFactory.decodeFile(file.path))
            assertEquals(53,decoded.width)
            assertEquals(31,decoded.height)
            decoded.recycle()
        } finally { file.delete() }
    }

    @Test fun pngBytesAndReadOnlyChooserStayPng() = roundTrip(StillFormat129.PNG,".png","image/png")
    @Test fun jpegBytesAndReadOnlyChooserStayJpeg() = roundTrip(StillFormat129.JPEG,".jpg","image/jpeg")

    @Test fun failedProviderDoesNotLeakRenderedFile() {
        val old=files()
        val input=sample(StillFormat129.PNG)
        assertThrows(IllegalArgumentException::class.java){
            GalleryShare153.prepare(ctx,StillFormat129.PNG,input,{throw IllegalArgumentException("no provider")}){}
        }
        assertFalse(input.exists())
        assertEquals(old,files())
    }

    @Test fun noRenameAcrossFormatsAndNoPartialOutput() {
        val old=files()
        for(format in StillFormat129.entries) {
            val input=sample(format)
            val wrong=StillFormat129.entries.first { it!=format }
            assertThrows(IllegalStateException::class.java) { GalleryShare153.chooser(ctx,wrong,input){} }
            assertFalse(input.exists())
            assertEquals(old,files())
        }
    }

    @Test fun cancellationBeforeOrAfterStagingKeepsEarlierShare() {
        val keeper=File.createTempFile("gallery-share-",".png",privateDir.apply{mkdirs()})
        try {
            val old=files()
            for(stop in 1..3) {
                val input=sample(StillFormat129.PNG)
                var checks=0
                assertThrows(CancellationException::class.java) {
                    chooser(StillFormat129.PNG,input) {
                        if(++checks==stop)throw CancellationException()
                    }
                }
                assertFalse(input.exists())
                assertEquals(old,files())
            }
        } finally { keeper.delete() }
    }

    @Test fun pngCannotUseJpegSizeFallback() {
        val recipe=FinishRecipe()
        val png=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
        val rotated=GalleryExportInput(6064,4040,6,jpeg=true)
        val estimated=estimateGalleryPixels(rotated,recipe,png,560L shl 20)
        assertTrue(estimated.strict && estimated.constrained)
        assertEquals(4040,estimated.width)
        assertEquals(6064,estimated.height)
        assertTrue(estimated.blockedBy!!.contains("NEF"))
        val raw=rotated.copy(raw=true,jpeg=false)
        val social=estimateGalleryPixels(raw,recipe,png.copy(sizeMode=SizeMode.SOCIAL),560L shl 20)
        assertTrue(social.strict && social.constrained)
        assertTrue(social.blockedBy!!.contains("原尺寸"))
    }
}
