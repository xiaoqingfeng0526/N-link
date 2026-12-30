package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.provider.DocumentsContract
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE, sdk=[34], application=android.app.Application::class)
class LookFolder197Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val pref=ctx.getSharedPreferences("look-library",Context.MODE_PRIVATE)
    private fun library()=FinishStore(ctx,AppSettings(ctx)).library
    private fun tree(id:String)=DocumentsContract.buildTreeDocumentUri("test.looks",id)
    @Test fun retiredLayerDoesNotHideHealthyNeighboursOrGetRewrittenByOtherImports()=runBlocking {
        TestTree().register(ctx)
        library().importTree(tree("root")) {}
        val data=JSONArray(pref.getString("folders","[]"))
        val folder=data.getJSONObject(0)
        val clean=folder.getJSONArray("groups").getJSONObject(0).getJSONArray("looks")
        val damaged=JSONObject().put("name","retired")
            .put("color",JSONObject().put("source","RETIRED"))
        clean.put(damaged)
        folder.put("unrecognized-key","preserve")
        data.put("unreadable-folder")
        pref.edit().putString("folders",data.toString()).apply()
        val library=library()
        assertEquals(4,library.folders.value.single().count)
        library.importTree(tree("second")) {}
        assertEquals(2,library.folders.value.size)
        library.remove(library.folders.value.first())
        assertEquals(data.toString(),pref.getString("folders",""))
        assertEquals(4,library().folders.value.single().count)
    }
    @Test fun malformedContainerBlocksImportInsteadOfOverwritingExistingFolders()=runBlocking {
        TestTree().register(ctx)
        pref.edit().putString("folders","[{bad").apply()
        val failed=runCatching { library().importTree(tree("root")) {} }
        assertTrue(failed.exceptionOrNull()?.message.orEmpty().contains("未覆盖"))
        assertEquals("[{bad",pref.getString("folders",""))
    }
    @Test fun corruptedGroupDoesNotHideHealthyCategoriesOrOverwriteData()=runBlocking {
        TestTree().register(ctx)
        library().importTree(tree("root")) {}
        val data=JSONArray(pref.getString("folders","[]"))
        val groups=data.getJSONObject(0).getJSONArray("groups")
        val valid=groups.getJSONObject(0).getJSONArray("looks")
        groups.put("broken")
        groups.put(JSONObject().put("key","broken").put("looks",1))
        groups.put(JSONObject().put("looks",valid))
        groups.put(JSONObject().put("key",JSONObject.NULL).put("looks",valid))
        pref.edit().putString("folders",data.toString()).apply()
        val fresh=library()
        assertEquals(4,fresh.folders.value.singleOrNull()?.count ?: 0)
        fresh.importTree(tree("second")) {}
        fresh.remove(fresh.folders.value.first())
        assertEquals(data.toString(),pref.getString("folders",null))
        assertEquals(4,library().folders.value.single().count)
    }
    @Test fun repeatedCategoryCannotReplaceASelectionOrHideUnrelatedGroups()=runBlocking {
        TestTree().register(ctx)
        val initial=library()
        initial.importTree(tree("root")) {}
        initial.select(initial.folders.value.single(), "film")
        val data=JSONArray(pref.getString("folders","[]"))
        val groups=data.getJSONObject(0).getJSONArray("groups")
        val other=(0 until groups.length()).map { groups.getJSONObject(it) }
            .first { it.getString("key")=="travel" }
        groups.put(JSONObject().put("key","film").put("looks",other.getJSONArray("looks")))
        val original=data.toString()
        pref.edit().putString("folders",original).apply()
        val reopened=library()
        val remaining=reopened.folders.value.single()
        assertEquals(setOf("", "travel", "film / mono"),remaining.groups.keys)
        assertEquals(3,remaining.count)
        assertEquals(FolderSelection(),reopened.selection.value)
        assertEquals(original,pref.getString("folders",null))
        reopened.importTree(tree("second")) {}
        reopened.remove(reopened.folders.value.first())
        assertEquals(original,pref.getString("folders",null))
        assertEquals(3,library().folders.value.single().count)
    }

    @Test fun duplicateFolderIdCannotBeSelectedReplacedOrRemovedByStaleHandle()=runBlocking {
        TestTree().register(ctx)
        val stale=library()
        stale.importTree(tree("root")) {}
        val root=stale.folders.value.single()
        stale.importTree(tree("second")) {}
        stale.select(root)
        val data=JSONArray(pref.getString("folders","[]"))
        data.put(JSONObject().put("id",root.id).put("groups","bad"))
        val original=data.toString()
        pref.edit().putString("folders",original).apply()
        val reopened=library()
        assertEquals(1,reopened.folders.value.singleOrNull()?.count)
        assertEquals(FolderSelection(),reopened.selection.value)
        reopened.select(root)
        assertEquals(FolderSelection(),reopened.selection.value)
        stale.remove(root)
        assertTrue(runCatching { reopened.importTree(tree("root")) {} }.isFailure)
        assertEquals(original,pref.getString("folders",null))
        reopened.select(reopened.folders.value.single())
        assertEquals(1,library().folders.value.single().count)
    }
}
