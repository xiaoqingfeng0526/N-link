package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore.MediaColumns as M
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Focus235Test {
    private class Media:ContentProvider() {
        val records=linkedMapOf<Long,ContentValues>()
        val bytes=linkedMapOf<Long,java.io.ByteArrayOutputStream>()
        override fun onCreate()=true
        override fun getType(u:Uri)="image/jpeg"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?):MatrixCursor {
            val c=MatrixCursor(p!!)
            val id=u.lastPathSegment?.toLongOrNull()
            records.filter { (key,r) -> if(id!=null)key==id else r.getAsString(M.DISPLAY_NAME)==a?.firstOrNull() }
                .forEach { (_,r) -> c.addRow(p.map { k -> r.get(k) }) }
            return c
        }
        override fun insert(u:Uri,v:ContentValues?):Uri {
            val id=56L+records.size
            val dest=android.content.ContentUris.withAppendedId(u,id)
            records[id]=ContentValues(v!!).apply { put(M._ID,id);put(M.OWNER_PACKAGE_NAME,context!!.packageName) }
            val out=java.io.ByteArrayOutputStream()
            bytes[id]=out
            with(org.robolectric.Shadows.shadowOf(context!!.contentResolver)) {
                registerOutputStream(dest,out)
                registerInputStreamSupplier(dest) {out.toByteArray().inputStream()}
            }
            return dest
        }
        override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            val row=records.getValue(u.lastPathSegment!!.toLong())
            check(row.getAsInteger(M.IS_PENDING)==1)
            row.putAll(v!!)
            return 1
        }
        override fun delete(u:Uri,s:String?,a:Array<out String>?):Int=error("Unexpected deletion")
    }

    // Hold the existing progress wake owner to model an async collector in its
    // scheduling gap. Actual intake, journal, Room, publication and projection run.
    @Test fun twoSimilarCapturesManualFocusRetryAndReentry()=runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        val media=Media()
        media.attachInfo(app,android.content.pm.ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val wake=FinishStore::class.java.getDeclaredField("progressWake49").apply { isAccessible=true }.get(store)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply { isAccessible=true }.get(store) as Mutex
        val held=FinishStore.Wake49::class.java.getDeclaredField("owner").apply {isAccessible=true}.get(wake) as AtomicBoolean
        lock.lock()
        check(held.compareAndSet(false,true))
        try {
            val index=GalleryAliases235(this)
            index.project(store,emptyMap()){}
            val journal=(1..2).map { i ->
                val input=File(app.cacheDir,"$i.JPG").apply{writeBytes(ByteArray(8192){(it+i).toByte()})}
                store.prepareCaptureSource(input,"DSC_0001.JPG",FinishRecipe(),true,"dcim",1L,
                    {it},{},AutoDelivery11.FULL)
            }
            val outputs=journal.map{entry->store.acceptCapturedSource(entry){}}
            val room=store.studio.pendingProgress47()
            val seen=FinishProgress47.state.value.items.filter{it.state=="queued"}
            println("214 projected="+seen.size+" queued="+room.size+" unique="+room.map{it.source}.toSet().size+" public="+outputs.map{it.uri})
            assertEquals(2,room.size)
            assertEquals(2,media.records.size)
            assertEquals(2,room.map { it.source }.toSet().size)
            assertEquals(room.map{it.ticket},seen.map{it.ticket})
            assertEquals(room.map{it.source},seen.map{it.source})
            for((i,entry) in journal.withIndex()) {
                assertArrayEquals(entry.source.readBytes(),media.bytes.values.elementAt(i).toByteArray())
                val own=Uri.fromFile(entry.source)
                assertEquals(outputs[i].uri,store.captureJpeg47(own))
                assertEquals(sourceUri(outputs[i].uri.toString()),store.captureAlias214(own.toString()))
                assertNull(store.captureAlias214(entry.name))
            }
            val keys=journal.map{Uri.fromFile(it.source).toString()}
            val pub=outputs.map{Uri.parse(sourceUri(it.uri.toString()))}
            val reads=java.util.concurrent.atomic.AtomicInteger()
            var replaced=false
            pub.forEachIndexed { i,uri ->
                val bytes=journal[i].source.readBytes()
                org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri){
                    reads.incrementAndGet()
                    (if(i==0 && replaced)bytes.reversedArray()else bytes).inputStream()
                }
            }
            fun tickets()=store.studio.pendingProgress47().groupBy({it.source},{it.ticket})
            var map=emptyMap<String,String>()
            index.project(store,tickets()){ map=it }
            assertEquals(keys[0],map[pub[0].toString()])
            assertEquals(keys[1],map[pub[1].toString()])
            assertEquals(0,reads.get())
            store.toggleFilm()
            store.seedFilm(emptyList(),StudioPhoto(Uri.parse(keys[1])))
            store.prioritizeViewed92(keys[1],room[1].ticket)
            withTimeout(3000L){while(store.nextForView92(emptyList())?.ticket!=room[1].ticket)delay(20)}
            store.arrive(Uri.parse("content://media/external/images/media/888"),"DSC_0001.JPG")
            assertEquals(keys[1],store.film.value.current)
            assertTrue(store.film.value.paused)
            assertEquals(1,store.film.value.unseen)
            assertEquals(room[1].ticket,store.nextForView92(emptyList())?.ticket)
            replaced=true
            val cold=GalleryAliases235(this)
            var first=true
            cold.project(store,tickets()) {
                if(first){
                    assertEquals(keys.toSet(),it.keys)
                    first=false
                }
                map=it
            }
            assertNull(map[pub[0].toString()])
            assertEquals(keys[1],map[pub[1].toString()])
            assertEquals(2,reads.get())
            repeat(3){n->
                cold.project(store,tickets()+("content://media/external/file/9$n" to listOf("new$n"))) { map=it }
            }
            assertEquals(2,reads.get())
            store.studio.failed(room.first().ticket,"retry required")
            cold.project(store,tickets()){ map=it }
            assertNull(map[keys[0]])
            assertNull(map[pub[0].toString()])
            assertEquals(keys[1],map[pub[1].toString()])
            replaced=false
            store.studio.retry(room.first().ticket)
            cold.project(store,tickets()){ map=it }
            assertEquals(keys[0],map[pub[0].toString()])
            assertEquals(keys[1],map[pub[1].toString()])
            assertEquals(3,reads.get())
            assertEquals(room[1].ticket,store.nextForView92(emptyList())?.ticket)
            println("FOCUS235 sharedName=2 hot=0 cold=2 arrivals=0 retry=1 selected="+store.film.value.current+" unseen="+store.film.value.unseen)
        } finally {
            held.set(false)
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock()
            db.close()
            FinishProgress47.reconcile(emptyList(),true)
        }
    }
}
