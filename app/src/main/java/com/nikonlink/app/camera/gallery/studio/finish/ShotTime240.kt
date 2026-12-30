package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Per automatic render only. Reuse metadata already read by the encoder.
 * Never keep a source URI, serial number, person ID, mask, landmarks or EXIF object. */
internal class ShotProfile244 {
    private var source:String?=null
    private var faces=-1
    fun setSource(make:String?,model:String?,width:Int,height:Int) {
        if(source!=null || model.isNullOrBlank() || width !in 1..100000 || height !in 1..100000)return
        fun clean(v:String?)=v.orEmpty().take(128).trim().uppercase(Locale.ROOT)
        source=FinishJson.sha256(listOf(clean(make),clean(model),minOf(width,height),maxOf(width,height))
            .joinToString("\u0000").toByteArray())
    }
    fun read(exif:ExifInterface?) {
        if(exif==null || source!=null)return
        try {
            fun dim(t:String)=exif.getAttributeInt(t,0)
            val x=dim(ExifInterface.TAG_PIXEL_X_DIMENSION)
            val y=dim(ExifInterface.TAG_PIXEL_Y_DIMENSION)
            val usePixel=x in 1..100000 && y in 1..100000
            setSource(exif.getAttribute(ExifInterface.TAG_MAKE),exif.getAttribute(ExifInterface.TAG_MODEL),
                if(usePixel)x else dim(ExifInterface.TAG_IMAGE_WIDTH),
                if(usePixel)y else dim(ExifInterface.TAG_IMAGE_LENGTH))
        } catch(_:RuntimeException) { /* Optional observations must not affect exports. */ }
    }
    fun observedFaces(count:Int) { if(count>=0)faces=count.coerceAtMost(2) }
    fun cohort(wantsPortrait:Boolean):String {
        val kind=if(!wantsPortrait)"x" else when(faces){0->"0";1->"1";2->"2";else->"u"}
        return kind+(source?:"-")
    }
}

/** Small local history. No camera IDs, paths, pictures or serialized recipes. */
internal class ShotTime240(private val context: Context) {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private val prefs by lazy { context.getSharedPreferences("local-shot-estimates-240", Context.MODE_PRIVATE) }
    private val key by lazy {
        // New APKs can change the renderer, so don't present estimates from an older install.
        val stamp = context.packageManager.getPackageInfo(context.packageName,0).lastUpdateTime
        "times-v2-$stamp"
    }

    private data class Sample(val id:String,val input:String,val small:Int,val large:Int,val ms:Long,val cohort:String) {
        fun encode() = listOf(id,input,small,large,ms,cohort).joinToString(",")
    }

    private fun read(): List<Sample> = prefs.getString(key,null)?.takeIf { it.length<=8192 }
        ?.lineSequence()?.take(48)?.mapNotNull { line ->
            val a=line.split(',')
            if(a.size!=6 || !a[5].matches(Regex("legacy|[x012u](-|[a-f0-9]{64})")) || !a[0].matches(Regex("[a-f0-9]{64}")) || a[1] !in setOf("NEF","JPEG","PNG","NEF内嵌JPEG")) return@mapNotNull null
            val x=a[2].toIntOrNull() ?: return@mapNotNull null
            val y=a[3].toIntOrNull() ?: return@mapNotNull null
            val t=a[4].toLongOrNull() ?: return@mapNotNull null
            if(x in 1..y && y<=100000 && t in 1..86400000L) Sample(a[0],a[1],x,y,t,a[5]) else null
        }?.toList().orEmpty()

    private fun id(recipe:FinishRecipe,quick:Boolean) =
        FinishJson.sha256(((if(quick)"quick|" else "still|")+FinishJson.fingerprintSha256(recipe)).toByteArray())

    // Called off the UI thread after a newly rendered auto ticket reaches the gallery.
    @Synchronized fun saved(recipe:FinishRecipe,quick:Boolean,name:String,w:Int,h:Int,ms:Long,embedded:Boolean=false,
                            profile244:ShotProfile244?=null) {
        if(w !in 1..100000 || h !in 1..100000 || ms !in 1..86400000L)return
        val input=when(name.substringAfterLast('.', "").lowercase(Locale.ROOT)){
            "nef"->if(quick && embedded)"NEF内嵌JPEG" else "NEF"
            "jpg","jpeg"->"JPEG"
            "png"->"PNG"
            else->return
        }
        val row=Sample(id(recipe,quick),input,minOf(w,h),maxOf(w,h),ms,
            profile244?.cohort(recipe.color.portrait?.active==true)?:"legacy")
        val all=(listOf(row)+read()).take(48)
        prefs.edit().clear().putString(key,all.joinToString("\n"){ it.encode() }).apply()
        revision.value++
    }

    @Synchronized fun forecast(recipe:FinishRecipe,delivery:AutoDelivery11):String {
        val rows=read()
        fun part(quick:Boolean?):String {
            val r=if(quick==null)recipe else recipe.copy(export=recipe.export.copy(
                sizeMode=if(quick)SizeMode.SOCIAL else SizeMode.SOURCE,
                format=if(quick)StillFormat129.JPEG else recipe.export.format,
                ultraHdr=recipe.export.ultraHdr && !quick))
            val id=id(r,quick==true)
            val ref=rows.firstOrNull { it.id==id } ?: return "待首张完成"
            // Unknown source or face workload supplies one observation only. Do not pool different images.
            val limit=if(ref.cohort.endsWith("-") || ref.cohort.startsWith("u"))1 else 5
            val times=rows.filter { it.id==id && it.input==ref.input && it.small==ref.small &&
                it.large==ref.large && it.cohort==ref.cohort }.take(limit).map { it.ms }.sorted()
            val med=(times[times.size/2]+times[(times.size-1)/2])/2.0
            val seconds=if(med<100) "少于 0.1 秒" else String.format(Locale.ROOT,"约 %.1f 秒", med/1000.0)
            val size=String.format(Locale.ROOT,"%.1f MP",ref.small.toLong()*ref.large/1e6)
            val work=when(ref.cohort.first()){
                '0'->" · 无有效脸"
                '1'->" · 单脸"
                '2'->" · 多脸"
                else->""
            }
            return "$seconds · ${ref.input} → $size$work · 近 ${times.size} 张"
        }
        return when(delivery) {
            AutoDelivery11.LEGACY -> part(null)
            AutoDelivery11.QUICK -> part(true)
            AutoDelivery11.FULL -> part(false)
            AutoDelivery11.BOTH -> "快速 ${part(true)}\n高画质 ${part(false)}"
        }
    }
}
