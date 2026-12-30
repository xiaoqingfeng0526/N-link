package com.nikonlink.app

import android.net.Uri
import android.os.Bundle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Target
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.delay

/** Only a known public fixture, in the dedicated test package. */
internal object KochQueue24 {
    const val sourceSha="11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1"
    const val outputSha="d2318801445e7887d1a6fe0cf205bb54a6b7d9dd42e8b172a5e4ac97b946882d"
    fun recipe(store:FinishStore):FinishRecipe {
        check(BuildConfig.DEBUG && store.context.packageName=="com.nikonlink.app.p12raw42051")
        val algorithms=PortraitHost.algorithms.associateBy{it.id}
        fun step(id:String,strength:Float)=algorithms.getValue(id).let{
            PortraitLayer(it.id,it.revision,it.modelPackSha256,strength,Target.MAIN_FACE)
        }
        val group=requireNotNull(PortraitLayer.combine(listOf(
            step("face_skin_unify",.72f),step("blemish_multihead",.85f),step("textured",.55f))))
        val recipe=FinishRecipe(color=ColorLayer(portrait=group),export=ExportLayer(sizeMode=SizeMode.SOURCE))
        check(AutoStudio(enabled=true,output=recipe.export).recipe(recipe,null)==recipe)
        return recipe
    }

    /** Second instrumentation process, after the original queue runner is gone. */
    suspend fun replay(store:FinishStore,args:Bundle,sha:(InputStream)->String):String {
        val frozen=recipe(store)
        check(args.getString("private11")=="photo-no-monitor")
        val pid=android.os.Process.myPid()
        val previous=requireNotNull(args.getString("kochPid24")).toInt()
        check(previous>0 && previous!=pid)
        val receipt=requireNotNull(args.getString("kochReceipt24"))
        require(receipt.matches(Regex("[0-9a-f]{64}")))
        val ticket="auto:bytes:$receipt"
        val prior=checkNotNull(store.studio.job(ticket))
        check(prior.automatic && prior.state=="done" && prior.value()==frozen)
        check(prior.name.matches(Regex("G2-[0-9]{13}-0[.]JPG")))
        check(prior.destination==args.getString("kochDst24") &&
            prior.destination.matches(Regex("content://media/external/file/[1-9][0-9]*")))
        val original=File(store.context.noBackupFilesDir,"capture-source-v11/$receipt/origin.jpg")
        val expected=File(store.context.noBackupFilesDir.canonicalFile,"capture-source-v11/$receipt/origin.jpg")
        check(original.canonicalFile==expected && original.isFile){"Private journal path differs from the expected application root"}
        check(sha(original.inputStream())==sourceSha){"Private fixture digest mismatch"}
        val uri=listOf(original,expected).map{Uri.fromFile(it)}
            .firstOrNull{prior.source==StudioPhoto(it,prior.name).source}
            ?:error("Frozen source identity differs from the receipt")
        fun read()=sha(checkNotNull(store.context.contentResolver.openInputStream(Uri.parse(prior.destination))))
        val before=read()
        check(before==args.getString("kochHash24"))
        val edit=store.studio.get(prior.source)
        // A new recipe must not replace the already frozen ticket on redelivery.
        store.acceptAutomatic(uri,prior.name,FinishRecipe(),receipt)
        delay(800L)
        check(store.studio.job(ticket)==prior && store.studio.get(prior.source)==edit)
        check(read()==before && sha(original.inputStream())==sourceSha)
        return "KOCH24 COLD PASS oldPid=$previous newPid=$pid ticket=$ticket dst="+prior.destination+
            " sha=$before match="+(before==outputSha)+" fingerprint="+FinishJson.fingerprintSha256(prior.value())
    }
}
