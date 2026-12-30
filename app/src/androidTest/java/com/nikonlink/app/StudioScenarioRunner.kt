package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import com.nikonlink.app.camera.liveview.LiveViewFragment
import com.nikonlink.app.ui.liveview.LiveViewUiState
import com.nikonlink.app.ui.liveview.LiveViewParamSheetUi
import kotlinx.coroutines.flow.MutableStateFlow
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.settings.ProcessingFragment
import kotlinx.coroutines.delay
import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.security.MessageDigest

/** Native instrumentation: only the test APK can inject two saved-original arrivals. */
class StudioScenarioRunner : Instrumentation() {
    private var mode = "run"
    private var sampleUri: String? = null
    private var perfArgs=Bundle()

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("mode") ?: "run"
        perfArgs=arguments ?: Bundle()
        sampleUri = arguments?.getString("sample")
        start()
    }

    override fun onStart() {
        val bundle = Bundle()
        try {
            if (mode == "shutter") {
                val result = shutterSheet()
                bundle.putString("stream", "\\nNLINK50 verified: $result\\n")
                finish(Activity.RESULT_OK,bundle)
                return
            }
            // No Activity is launched on any display by these test-only modes.
            if(mode in setOf("virtual-probe","virtual-perf-queue","virtual-queue-interrupt","virtual-queue-recover")){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val graph=(targetContext.applicationContext as dagger.hilt.internal.GeneratedComponentManager<*>).generatedComponent()
                fun <T> instance(name:String,type:Class<T>):T{
                    val field=graph.javaClass.getDeclaredField(name).apply{isAccessible=true}
                    val provider=field.get(graph) as javax.inject.Provider<*>
                    return type.cast(provider.get())!!
                }
                val store=instance("finishStoreProvider",FinishStore::class.java)
                val out=if(mode=="virtual-queue-interrupt"||mode=="virtual-queue-recover"){
                    runBlocking {if(mode=="virtual-queue-recover")store.resumeJobs(); queueRecovery(store,mode=="virtual-queue-recover")}
                }else{
                    lateinit var display:PrivateMonitorDisplay
                    runOnMainSync {display=PrivateMonitorDisplay(targetContext)}
                    try{
                        val screen=ScreenMonitor(display)
                        if(mode=="virtual-probe"){
                            runBlocking {MonitorReplayDevice.sustained(store.context.cacheDir,440,trackExportPressure=false,screen=screen)}
                            "VIRTUAL PROBE PASS "+screen.summary()
                        }else{
                            val transfer=instance("provideTransferManagerProvider",TransferManager::class.java)
                            runBlocking {PerfQueueScenarios.run(transfer,store,perfArgs,screen)}
                        }
                    }finally{runOnMainSync {display.close()}}
                }
                bundle.putString("stream",out)
                finish(Activity.RESULT_OK,bundle)
                return
            }
            val intent = Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    if(mode in listOf("queue-interrupt","queue-recover"))Intent.FLAG_ACTIVITY_CLEAR_TASK else 0)
                .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_PROCESSING)
            val host = startActivitySync(intent) as MainActivity
            waitForIdleSync()
            var processing: ProcessingFragment? = null
            runOnMainSync { processing = host.supportFragmentManager.findFragmentByTag("processing") as ProcessingFragment }
            val store = checkNotNull(processing).store
            if(mode=="queue-interrupt"||mode=="queue-recover"){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")) { "requires isolated app" }
                val proof=runBlocking {
                    if(mode=="queue-recover")store.resumeJobs()
                    queueRecovery(store,mode=="queue-recover")
                }
                bundle.putString("stream",proof)
                finish(Activity.RESULT_OK,bundle)
                return
            }
            if(mode=="mask-auto"){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")) { "requires isolated app" }
                val result=runBlocking { AutoMaskScenario.run(transferManager(host),store,perfArgs.getString("maskEdge")?.toInt()) }
                bundle.putString("stream",result)
                finish(Activity.RESULT_OK,bundle)
                return
            }
            if(mode=="physical-monitor-idle"){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val screen=ScreenMonitor(host)
                runBlocking { MonitorReplayDevice.sustained(store.context.cacheDir,
                    perfArgs.getString("monitorFrames")?.toIntOrNull()?:1240,trackExportPressure=true,screen=screen) }
                bundle.putString("stream","PHYSICAL MONITOR IDLE PASS "+screen.summary())
                finish(Activity.RESULT_OK,bundle)
                return
            }
            if(mode=="perf-queue"){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")) { "requires isolated app" }
                val result=runBlocking { PerfQueueScenarios.run(transferManager(host),store,perfArgs,if(perfArgs.getString("screen")=="1")ScreenMonitor(host) else null) }
                bundle.putString("stream",result)
                finish(Activity.RESULT_OK,bundle)
                return
            }
            if(mode=="raw-auto"){
                val result=runBlocking{rawAuto(store,Uri.parse(requireNotNull(sampleUri)))}
                bundle.putString("stream","\nNLINK50 verified RAW auto: "+result+"\n")
                finish(Activity.RESULT_OK,bundle)
                return
            }
            if (mode in listOf("intake", "intake-resume", "source-setup", "b06-order", "b06-edge-resume", "b05-order")) {
                val result = runBlocking {
                    when (mode) {
                        "source-setup" -> setupSources(store)
                        "b06-order", "b06-edge-resume" -> B06IntakeScenarios.run(transferManager(host), store,
                            mode == "b06-edge-resume") { transfer, task, tag -> publishEdge(store, transfer, task, tag) }
                        "b05-order" -> B05IntakeControl.run(transferManager(host), store)
                        else -> intake(host, store, mode == "intake-resume")
                    }
                }
                bundle.putString("stream", "\nNLINK50 verified: $result\n")
                finish(Activity.RESULT_OK,bundle)
                return
            }
            val info = targetContext.getSharedPreferences("nlink50_instrumentation", 0)
            val previousAuto = store.autoStudio.value
            val previousActive = store.recipe.value
            val previousDraft = store.sampleDraft.value
            val first = previousActive.copy(layout = LayoutLayer(), marks = MarksLayer(),
                color = ColorLayer(adjust = Adjust(basic = BasicAdjust(temperature = 35f, exposure = .5f))))
            val second = first.copy(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(temperature = 71f, exposure = .8f))))
            val result = runBlocking {
                suspend fun done(source: String): com.nikonlink.app.shared.data.StudioJob = withTimeout(30_000) {
                    while (true) {
                        val current = store.studio.job("auto:$source")
                        if (current?.state == "done") return@withTimeout current
                        check(current?.state != "failed") { "Persisted job failed: " + current?.failure }
                        delay(100)
                    }
                    error("unreachable")
                }
                if (mode == "resume") {
                    val source = checkNotNull(info.getString("a", null))
                    val destination = checkNotNull(info.getString("d", null))
                    val j = done(source)
                    check(j.destination == destination)
                    delay(800)
                    check(store.studio.job(j.ticket)?.destination == destination)
                    "restart: same persisted ticket and destination $destination; no pending duplicate"
                } else {
                    val a = original("SAME.JPG", 1)
                    val b = original("SAME.JPG", 2)
                    val aid = sourceUri(a.toString())
                    val bid = sourceUri(b.toString())
                    check(aid != bid)
                    val oldA = hash(a); val oldB = hash(b)
                    try {
                        store.configureAuto(previousAuto.copy(enabled = true, source = StudioSource.CURRENT,
                            output = ExportLayer()))
                        store.applyDraft(first)
                        val aSnapshot = checkNotNull(store.automaticRecipe())
                        store.arrive(a, "SAME.JPG")
                        store.acceptAutomatic(a, "SAME.JPG", aSnapshot)
                        store.applyDraft(second)
                        val bSnapshot = checkNotNull(store.automaticRecipe())
                        store.arrive(b, "SAME.JPG")
                        store.acceptAutomatic(b, "SAME.JPG", bSnapshot)
                        store.acceptAutomatic(a, "SAME.JPG", bSnapshot)
                        val outA = done(aid)
                        val outB = done(bid)
                        check(outA.value().color.adjust.basic.temperature == 35f)
                        check(outB.value().color.adjust.basic.temperature == 71f)
                        check(hash(a) == oldA && hash(b) == oldB) { "Original changed" }
                        val uriA = Uri.parse(outA.destination)
                        val uriB = Uri.parse(outB.destination)
                        check(decoded(uriA) && decoded(uriB))
                        check(hash(uriA) != oldA && hash(uriB) != oldB)
                        val reEdit = store.originalFor(StudioPhoto(uriA))
                        check(reEdit.source == aid)
                        val before = store.studio.get(aid)?.revision ?: error("No per-photo edit")
                        store.studio.save(aid, second)
                        check(store.studio.get(aid)?.revision == before + 1)
                        check(store.studio.get(aid)?.pending == true)
                        check(store.studio.get(bid)?.pending == false)
                        check(info.edit().putString("a",aid).putString("d",outA.destination).commit())
                        "two real JPEG inputs; original SHA preserved; outputs decode; 35/71 snapshot; version-71 edit still pending; source link " +
                            "$aid -> ${outA.destination}, $bid -> ${outB.destination}"
                    } finally {
                        store.save(previousActive)
                        store.saveDraft(previousDraft)
                        store.configureAuto(previousAuto)
                    }
                }
            }
            bundle.putString("stream", "\nNLINK50 verified: $result\n")
            finish(Activity.RESULT_OK,bundle)
        } catch (e: Throwable) {
            bundle.putString("stream", "\nNLINK50 failed: ${e.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED,bundle)
        }
    }

    private suspend fun queueRecovery(store:FinishStore,restart:Boolean):String {
        val prefs=targetContext.getSharedPreferences("nlink50_active_queue_proof",0)
        val pid=android.os.Process.myPid()
        if(restart){
            val source=checkNotNull(prefs.getString("source",null))
            val ticket=checkNotNull(prefs.getString("ticket",null))
            val initialPid=prefs.getInt("originPid",0)
            val saved=prefs.getString("published",null)
            check(initialPid>0&&pid!=initialPid){"not a cold recovery"}
            val done=withTimeout(30_000) {
                while(true){
                    val j=checkNotNull(store.studio.job(ticket))
                    check(j.state!="failed"){j.failure}
                    if(j.state=="done")return@withTimeout j
                    delay(100)
                }
                error("unreachable")
            }
            check(done.value().color.adjust.basic.temperature==35f&&done.automatic)
            check(hash(Uri.parse(source))==prefs.getString("originalHash",null))
            val resulting=Uri.parse(done.destination)
            check(decoded(resulting)&&hash(resulting)!=hash(Uri.parse(source)))
            if(saved!=null)check(done.destination==saved){"replay changed the destination"}
            check(prefs.edit().putString("published",done.destination).commit())
            return "QUEUE RECOVERY PASS unfinished durable job resumed on new pid $initialPid -> $pid; snapshot=35; "+
                "original SHA unchanged; destination="+done.destination+" replay="+(saved!=null)
        }
        val source=original("P0-queue-cold-"+System.currentTimeMillis()+".jpg",3)
        val ticket="auto:"+sourceUri(source.toString())
        val digest=hash(source)
        val entered=kotlinx.coroutines.CompletableDeferred<Unit>()
        val hold=java.util.concurrent.CountDownLatch(1)
        store.exportPerfFixture={candidate ->
            if(candidate==ticket){
                entered.complete(Unit)
                check(hold.await(75,java.util.concurrent.TimeUnit.SECONDS)){"test did not terminate controlled process"}
            }
            null
        }
        val snapshot=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(temperature=35f))))
        store.acceptAutomatic(source,"P0-queue-cold.jpg",snapshot)
        withTimeout(8_000){entered.await()}
        val row=checkNotNull(store.studio.job(ticket))
        check(row.state=="running"&&row.destination.isBlank()&&row.value().color.adjust.basic.temperature==35f){
            "queue sentinel state="+row.state+" destination="+row.destination+" expected running before publication"
        }
        check(prefs.edit().clear().putString("source",source.toString()).putString("ticket",ticket)
            .putInt("originPid",pid).putString("originalHash",digest).commit())
        // The instrumentation host now returns while the worker is gated
        // after the publishing call commits RUNNING. Android finishes the isolated process.
        return "QUEUE INTERRUPT PASS pid=$pid state="+row.state+" before MediaStore publication; originalSHA="+digest
    }

    private suspend fun rawAuto(store:FinishStore,uri:Uri):String {
        require(uri.scheme=="content" || uri.scheme=="file" && java.io.File(requireNotNull(uri.path)).canonicalFile.parentFile==targetContext.cacheDir.canonicalFile)
        val previousAuto=store.autoStudio.value
        val previousActive=store.recipe.value
        val previousDraft=store.sampleDraft.value
        val original=hash(uri)
        check(original=="1b67d15817dbd4143a1f1089e2f09e319a2a2327c124e2643284509dd7621030") { "wrong fixture source SHA "+original }
        // Unknown physical transport: start at the actual handed-in local-original/auto-pipeline boundary.
        val name="NLINK50-public-Z6II-4160.NEF"
        val a=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=.6f)),
            rawDevelop=RawDevelopMode.CAMERA_REFERENCE,detail=DevelopDetail(texture=25f,sharpness=33f)),
            export=ExportLayer(sizeMode=SizeMode.SOURCE))
        try {
            store.configureAuto(previousAuto.copy(enabled=true,source=StudioSource.CURRENT,output=a.export))
            store.applyDraft(a)
            val snap=requireNotNull(store.automaticRecipe())
            check(snap.color.rawDevelop==RawDevelopMode.CAMERA_REFERENCE)
            store.arrive(uri,name)
            store.acceptAutomatic(uri,name,snap)
            val id=sourceUri(uri.toString())
            val task=withTimeout(100_000L) {
                while(true){
                    val j=store.studio.job("auto:"+id)
                    if(j?.state=="done")return@withTimeout requireNotNull(j)
                    check(j?.state!="failed") {"RAW studio failed: "+j?.failure}
                    delay(180)
                }
                error("unreachable")
            }
            val out=Uri.parse(task.destination)
            val resolver=targetContext.contentResolver
            val dimensions=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            checkNotNull(resolver.openInputStream(out)).use {BitmapFactory.decodeStream(it,null,dimensions)}
            check(dimensions.outWidth==6064&&dimensions.outHeight==4040) {"RAW size was "+dimensions.outWidth+" x "+dimensions.outHeight}
            check(hash(uri)==original){"camera original mutated"}
            return "Bayer public NEF SHA "+original+" => "+out+" 6064x4040 JPEG SHA "+hash(out)
        }finally{store.save(previousActive);store.saveDraft(previousDraft);store.configureAuto(previousAuto)}
    }

    private suspend fun setupSources(store: FinishStore): String {
        val a = FinishRecipe(color = ColorLayer(source = ColorSource.BUILTIN, filter = BuiltinFilter.MONO_SILVER))
        val f = a.copy(color = a.color.copy(filter = BuiltinFilter.EDITORIAL_VIVID))
        val prev = a.copy(color = a.color.copy(filter = BuiltinFilter.WARM_FILM))
        val draft = a.copy(color = a.color.copy(filter = BuiltinFilter.COOL_CYAN))
        val seed = original("B05-preview-history.JPG", 1)
        store.acceptAutomatic(seed, "B05-preview-history.JPG", prev)
        withTimeout(15_000) {
            while (store.studio.job("auto:" + sourceUri(seed.toString()))?.state != "done") delay(100)
        }
        store.save(a)
        store.savePreset("B05-Vivid", f)
        store.configureAuto(AutoStudio(enabled = true, source = StudioSource.CURRENT))
        store.saveDraft(draft)
        store.saveSampleUri(Uri.parse(requireNotNull(sampleUri)))
        // Instrumentation can be killed when finish() returns. Force preceding apply() writes to disk.
        check(store.context.getSharedPreferences("studio", 0).edit().putBoolean("b05_setup_written", true).commit())
        return "source fixture: current mono; fixed vivid; previous successfully output warm; preserved draft cool"
    }

    private fun transferManager(host: MainActivity): TransferManager {
        lateinit var transfer: TransferManager
        runOnMainSync {
            val gallery = host.supportFragmentManager.findFragmentByTag("transfer") as TransferFragment
            val vm = androidx.lifecycle.ViewModelProvider(gallery)[TransferViewModel::class.java]
            transfer = TransferViewModel::class.java.getDeclaredField("transferManager").let {
                it.isAccessible = true
                it.get(vm) as TransferManager
            }
        }
        return transfer
    }

    private suspend fun intake(host: MainActivity, store: FinishStore, restarted: Boolean): String {
        val transfer = transferManager(host)
        var wire = 7600
        fun port(files: List<CameraFile>) = FakeIntakePort(++wire, mapOf(1 to files))
        val old = (1..25).map {
            CameraFile(760_000 + it, "B05-OLD-$it.JPG", 8192L, 0x3801, 1, CameraFileFormat.JPEG, 12L)
        }
        val new = (26..27).map {
            CameraFile(760_000 + it, "B05-NEW-$it.JPG", 16384L, 0x3801, 1, CameraFileFormat.JPEG, 2L)
        }
        val previous = store.autoStudio.value
        val previousDownload = store.settings.autoDownload
        val output = ExportLayer(jpegQuality=86)
        val warm = FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(temperature=35f))))
        val cool = warm.copy(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(temperature=71f))))
        val info = targetContext.getSharedPreferences("nlink50_instrumentation", 0)
        val camera = if (restarted) checkNotNull(info.getString("intakeCamera", null))
            else "B06-instrumentation-camera-" + System.currentTimeMillis()
        val trace=mutableListOf<String>()
        try {
            if (restarted) {
                store.configureAuto(previous.copy(enabled=true))
                store.settings.autoDownload=false
                transfer.pause();delay(140)
                val fixture=port(old)
                val session=checkNotNull(transfer.bindIntake(fixture))
                transfer.refreshCaptureIntake(session,fixture)
                fixture.card(1,old+new)
                new.forEach { transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(it.handle)) }
                transfer.processCaptureIntake(session,fixture,camera)
                check(transfer.queue.value.isEmpty()) { "durable duplicate admitted on restart" }
                return "Android restarted: two explicitly replayed capture receipts did not enter the real transfer queue"
            }
            val oldRecipe = store.recipe.value
            try {
                for (download in listOf(false,true)) for (studio in listOf(false,true)) {
                    transfer.cancelAll(); delay(150); transfer.pause(); delay(150)
                    store.settings.autoDownload=download
                    store.save(warm)
                    store.configureAuto(AutoStudio(enabled=studio, output=output))
                    val fixture=port(old)
                    val session=checkNotNull(transfer.bindIntake(fixture))
                    transfer.refreshCaptureIntake(session,fixture)
                    transfer.enqueueCameraIntake(CameraIntakeOrigin.BACKFILL,old,camera)
                    val history=transfer.queue.value
                    check(history.size==if(download)20 else 0)
                    check(history.none { it.automatic?.studioQueue==true || it.automatic?.recipe!=null })
                    fixture.card(1,old+new.first())
                    transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(new.first().handle))
                    transfer.processCaptureIntake(session,fixture,camera)
                    store.save(cool)
                    fixture.card(1,old+new)
                    transfer.receiveCaptureSignal(session,PtpConstants.EVENT_CAPTURE_COMPLETE)
                    transfer.processCaptureIntake(session,fixture,camera)
                    new.forEach { transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(it.handle)) }
                    transfer.processCaptureIntake(session,fixture,camera)
                    val reconnectFixture=port(old+new)
                    val reconnect=checkNotNull(transfer.bindIntake(reconnectFixture))
                    transfer.refreshCaptureIntake(reconnect,reconnectFixture)
                    new.forEach { transfer.receiveCaptureSignal(reconnect,PtpConstants.EVENT_OBJECT_ADDED,listOf(it.handle)) }
                    transfer.processCaptureIntake(reconnect,reconnectFixture,camera)
                    val all=transfer.queue.value
                    val captures=all.filter { it.automatic?.captureFingerprint!=null }
                    val exports=all.filter { it.automatic?.studioQueue==true }
                    check(captures.size==if(download||studio)2 else 0)
                    check(exports.size==if(studio)2 else 0)
                    if(studio) check(exports.map { it.automatic!!.recipe!!.color.adjust.basic.temperature }==listOf(35f,71f))
                    check(all.none { it.file in old && it.automatic?.studioQueue==true })
                    trace += "download=$download studio=$studio queued="+all.map { it.file.handle }+
                        " studio="+exports.map { it.file.handle }+" reconnect/event replay=no additional transfers"
                }
                // Fixture substitutes only camera bytes after actual queue admission. Publish through same durable worker.
                val tasks=transfer.queue.value.filter { it.automatic?.studioQueue==true }
                val album = mutableListOf<String>()
                for ((index, task) in tasks.withIndex()) {
                    val plan = requireNotNull(task.automatic)
                    val encoded=original(task.file.fileName,index+4)
                    val temp = java.io.File.createTempFile("b06-camera-object", ".jpg", targetContext.cacheDir)
                    try {
                        checkNotNull(targetContext.contentResolver.openInputStream(encoded)).use { input ->
                            temp.outputStream().use { input.copyTo(it) }
                        }
                        // Distinct run IDs produce uniquely identifiable camera bytes; trailing JPEG bytes
                        // stand in for camera EXIF serials and never affect the photograph.
                        temp.appendBytes(camera.toByteArray())
                        val identity = MessageDigest.getInstance("SHA-256").digest(temp.readBytes())
                            .joinToString("") { "%02x".format(it.toInt() and 255) }
                        val saved = transfer.saveAutomatic(temp, task.file, task.file.fileName, plan)
                            as TransferManager.SaveOutcome.Saved
                        val ticket = "auto:bytes:" + capturePublicationKey(plan.captureFingerprint, identity)
                        val rendered=withTimeout(20_000) {
                            while (true) {
                                val job = store.studio.job(ticket)
                                check(job?.state != "failed") { "intake publication failed: " + job?.failure }
                                if (job?.state == "done") return@withTimeout job
                                delay(100)
                            }
                            error("unreachable")
                        }
                        check(hash(Uri.parse(saved.path)) == identity)
                        check(decoded(Uri.parse(rendered.destination)))
                        check(rendered.value().color.adjust.basic.temperature == if (index == 0) 35f else 71f)
                        val replay = transfer.saveAutomatic(temp, task.file, task.file.fileName, plan.copy(recipe=warm))
                            as TransferManager.SaveOutcome.Saved
                        check(replay.path != saved.path)
                        delay(350)
                        check(store.studio.job(ticket)?.destination == rendered.destination)
                        transfer.markCaptureReceipt(plan.captureReceipt)
                        album += "$ticket unchanged after duplicate => ${rendered.destination}"
                    } finally { temp.delete() }
                }
                check(info.edit().putString("intakeCamera",camera).commit())
                check(store.context.getSharedPreferences("capture_intake_receipts",0).edit()
                    .putBoolean("instrumentation_flush",true).commit())
                return "actual TransferManager route & queue fixture (25 old, 2 new):\n"+trace.joinToString("\n")+
                    "\nonly the two admitted capture plans rendered JPEGs; persisted their successful receipts\n"+album.joinToString("\n")
            } finally { store.save(oldRecipe) }
        } finally {
            transfer.cancelAll()
            store.configureAuto(previous)
            store.settings.autoDownload=previousDownload
        }
    }

    private suspend fun publishEdge(store: FinishStore, transfer: TransferManager,
        task: TransferTask, scope: String): String {
        val plan=requireNotNull(task.automatic)
        val input=original(task.file.fileName,if(scope.endsWith("-early"))7 else 8)
        val temp=java.io.File.createTempFile("b06-edge",".jpg",targetContext.cacheDir)
        try {
            checkNotNull(targetContext.contentResolver.openInputStream(input)).use { incoming ->
                temp.outputStream().use { incoming.copyTo(it) }
            }
            temp.appendBytes(scope.toByteArray())
            val identity=MessageDigest.getInstance("SHA-256").digest(temp.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val saved=transfer.saveAutomatic(temp,task.file,task.file.fileName,plan)
                as TransferManager.SaveOutcome.Saved
            val ticket="auto:bytes:"+capturePublicationKey(plan.captureFingerprint, identity)
            val job=withTimeout(20_000) {
                while (true) {
                    val curr=store.studio.job(ticket)
                    check(curr?.state!="failed") { "edge save failure " + curr?.failure }
                    if(curr?.state=="done")return@withTimeout curr
                    delay(80)
                }
                error("unreachable")
            }
            check(hash(Uri.parse(saved.path))==identity)
            check(decoded(Uri.parse(job.destination)) && hash(Uri.parse(job.destination)) != identity)
            check(job.value().color.adjust.basic.temperature==35f)
            transfer.markCaptureReceipt(requireNotNull(plan.captureReceipt))
            return "B06 EDGE JPEG ${scope.substringAfterLast('-')} | ${saved.path} => ${job.destination} | ${job.ticket}"
        } finally {temp.delete()}
    }

    private fun shutterSheet(): String {
        val intent = Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_REMOTE)
        val host = startActivitySync(intent) as MainActivity
        waitForIdleSync()
        check(host.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        lateinit var live: LiveViewFragment
        runOnMainSync {
            live = host.supportFragmentManager.findFragmentByTag("shooting") as LiveViewFragment
        }
        fun search(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) search(node.getChild(i), label)?.let { return it }
            return null
        }
        fun click(label: String) {
            repeat(16) {
                var node = search(uiAutomation.rootInActiveWindow, label)
                while (node != null) {
                    if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    node = node.parent
                }
                Thread.sleep(160)
            }
            error("Cannot click '$label'")
        }
        click("展开控制侧边栏")
        @Suppress("UNCHECKED_CAST")
        val model = LiveViewFragment::class.java.getDeclaredField("uiState").let {
            it.isAccessible = true
            it.get(live) as MutableStateFlow<LiveViewUiState>
        }
        // Only seed the camera results; close is the real production UI callback.
        runOnMainSync {
            model.value = model.value.copy(shutterEnabled = true,
                activeSheet = LiveViewParamSheetUi("快门", "1/125", listOf("1/60", "1/125", "1/250"), 1))
        }
        Thread.sleep(500)
        fun capture(name: String) {
            val image = checkNotNull(uiAutomation.takeScreenshot())
            val file = java.io.File(targetContext.cacheDir, name)
            try { check(file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }) }
            finally { image.recycle() }
        }
        capture("NLINK50-shutter-open.png")
        click("关闭参数面板")
        Thread.sleep(400)
        check(model.value.activeSheet == null)
        runOnMainSync { check(!live.isHidden) }
        capture("NLINK50-shutter-closed.png")
        return "seeded connected shutter data; production close button cleared sheet; shooting fragment stayed visible"
    }

    private fun original(name: String, index: Int): Uri {
        val resolver=targetContext.contentResolver
        val dest=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/N-Link/NLINK50-test-${System.currentTimeMillis()}-$index")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }))
        val width=640; val height=480
        val pixels=IntArray(width*height){ i -> android.graphics.Color.rgb((i%width)*180/width, 43*index, 185-index*40) }
        val bmp=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
        try { check(checkNotNull(resolver.openOutputStream(dest)).use { bmp.compress(Bitmap.CompressFormat.JPEG,95,it) }) }
        finally { bmp.recycle() }
        check(resolver.update(dest, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)==1)
        return dest
    }

    private fun decoded(uri: Uri): Boolean {
        val bmp=targetContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return false
        return (bmp.width > 0 && bmp.height > 0).also { bmp.recycle() }
    }

    private fun hash(uri: Uri): String {
        val digest=MessageDigest.getInstance("SHA-256")
        checkNotNull(targetContext.contentResolver.openInputStream(uri)).use { io ->
            val bytes=ByteArray(16*1024)
            while(true) { val n=io.read(bytes); if(n<0) break; digest.update(bytes,0,n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

