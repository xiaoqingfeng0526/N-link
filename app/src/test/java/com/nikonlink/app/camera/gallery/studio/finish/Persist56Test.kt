package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class Persist56Test {
    private val base=FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath="/private/look.cube",
        cubeSha256="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738",
        adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
        develop=DevelopColor(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),CurvePoint(.28f,.18f),
            CurvePoint(.72f,.81f),CurvePoint(1f,1f)))).with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)),
        detail=DevelopDetail(clarity=18f,sharpness=22f),finishing=DevelopFinish(vignette=-15f,grain=12f)),
        photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))),
        export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
    private fun oldWire()=wire(base).apply { put("version",1); remove("jpegTone") }
    private val global get()=read(oldWire())
    private fun wire(r:FinishRecipe)=JSONObject(FinishJson.toJson(r).toString())
    private fun id(r:FinishRecipe)=FinishJson.fingerprintSha256(r)
    private fun read(o:JSONObject)=FinishJson.fromJson(o)
    private fun denied(action:()->Unit){ check(runCatching{action()}.exceptionOrNull() is IllegalArgumentException) }
    @Test fun oldRecordAndCanonicalHash(){
        val old=oldWire()
        check(old.getInt("version")==1&&!old.getJSONObject("color").has("jpegTone"))
        check(id(base)=="be9150da62e35db5345b6dd19aa69a3b0ce3c8efe5a5c02e307b50aff4df85b2")
        check(id(read(old))==id(base))
        check(global==base && id(global)==id(base))
        check(old.getInt("version")==1 && !old.has("jpegTone"))
        val fresh=wire(global)
        check(fresh.toString()==wire(base).toString())
        check(fresh.getInt("version")==2 && fresh.getString("jpegTone")=="AUTO_V1")
        check(id(read(fresh))==id(global))
        check(id(global.copy(color=global.color.copy(cubePath="cache-elsewhere")))==id(global))
        check(id(global.copy(meta=global.meta.copy(fingerprint=id(base))))==id(global))
        check(id(base.copy(photoLocal=PhotoLocal()))!=id(global))
    }
    @Test fun rejectUnknownRatherThanGuess(){
        for(x in listOf("GLOBAL_V2","","global_v1",0,false,JSONObject.NULL,JSONObject())){
            val r=wire(global)
            r.getJSONObject("color").put("jpegTone",x)
            denied {read(r)}
            denied {read(wire(global).put("jpegTone",x))}
            denied {FinishJson.readColorLayer(r.getJSONObject("color"))}
        }
        val checks=listOf(wire(global).put("version",3),wire(global).put("version",1),wire(global).put("version",2.01),
            wire(global).put("version","2"),oldWire().put("version",2),wire(global).apply {remove("jpegTone")})
        for(r in checks) check(runCatching {read(r)}.exceptionOrNull() is FinishJson.UnsupportedVersionException)
    }
    @Test fun profileScopeCacheAndManualAuto(){
        val auto=read(wire(global))
        val manual=global.applyTo(base,RecipeScope.COLOR_ONLY)
        check(auto==manual && id(auto)==id(manual))
        check(global.applyTo(base,RecipeScope.LAYOUT_ONLY)==base)
        check(global.applyTo(base,RecipeScope.MARKS_ONLY)==base)
        check(FinishJson.readColorLayer(FinishJson.toJson(global.color))==global.color)
        check(AesPreview25.Key(global,21,7)==AesPreview25.Key(base,21,7))
        check(AesPreview25.Key(global,21,7)!=AesPreview25.Key(global,22,7))
        check(AesPreview25.Key(auto,21,7)==AesPreview25.Key(manual,21,7))
        check(ExportPerf.current()==null)
        for((w,h) in listOf(5504 to 8256,6000 to 4000,4801 to 3051)){
            check(JpegStreaming.wholeJpegGuide(w,h,base,1))
            for(r in listOf(manual,auto)){
                check(GlobalJpeg56.active(r))
                check(JpegStreaming.wholeJpegGuide(w,h,r,1))
                check(!JpegStreaming.wholeJpegGuide(w,h,r,6))
            }
        }
        println("manual and auto: no trace or private flags. one global guide selected on 3 dimensions")
    }
    @Test fun exactJobsAndKnownQuickRestriction(){
        val capture="d".repeat(64)
        fun ticket(r:FinishRecipe,quick:Boolean=false)=CaptureVersions11.id(capture,
            CaptureVersions11.hash(FinishJson.toJson(r).toString()),quick)
        val frozen=ticket(global)
        check(frozen==ticket(base)&&frozen!=ticket(global,true)&&ticket(read(wire(global)))==frozen)
        check(CaptureVersions11.full(frozen))
        val source="content://example/1"
        val stored=com.nikonlink.app.shared.data.PhotoEdit(source,wire(global).toString())
        val manual=com.nikonlink.app.shared.data.StudioJob("manual",source,"A.JPG",1L,stored.recipe,false,0L)
        val snapshot=read(wire(global)).copy(export=global.export.copy(sizeMode=SizeMode.SOURCE))
        val automatic=manual.copy(ticket=frozen,automatic=true,recipe=wire(snapshot).toString())
        check(stored.value()==manual.value() && automatic.value()==manual.value())
        check(id(automatic.value())==id(manual.value()) && id(manual.value())==id(base))
        val quick=automatic.copy(ticket=ticket(global,true),
            recipe=wire(snapshot.copy(export=snapshot.export.copy(sizeMode=SizeMode.SOCIAL))).toString())
        check(!GlobalJpeg56.active(quick.value()))
        val unknown=wire(snapshot)
        unknown.getJSONObject("color").put("jpegTone","GLOBAL_V3")
        denied{ automatic.copy(recipe=unknown.toString()).value() }
        println("same 45MP recipe through PhotoEdit / StudioJob. Distinct full/quick IDs. Quick blocks explicitly.")
    }
    @Test fun rejectIncompatibleAndRespectNeutralAndRaw(){
        val cases=listOf(global.copy(photoCrop=PhotoCrop(turns=1)),global.copy(export=global.export.copy(ultraHdr=true)),
            global.copy(color=global.color.copy(aes=AesLook("flux2_dev"))),
            global.copy(export=global.export.copy(sizeMode=SizeMode.SOCIAL)))
        for(r in cases) check(!GlobalJpeg56.active(r))
        val dormant=global.copy(color=global.color.copy(adjust=Adjust()))
        check(!GlobalJpeg56.active(dormant)&&GlobalJpeg56.active(base))
        check(!JpegStreaming.wholeJpegGuide(10000,10000,global,1))
        check(!JpegStreaming.needsStrips52(1920,1080,global))
    }
    @Test fun ordinaryExportNeedsNoMarkerAndCannotDoubleArm(){
        val t=ExportPerf.Trace("F")
        GlobalJpeg56.schedule(t,base)
        check(t.value("globalGuide15")==1L)
        repeat(2){ GlobalJpeg56.schedule(t,read(wire(global))) }
        for(k in listOf("jpegPersisted56","globalGuide15","jpegGuide27","guideWindow46",
            "guideSchedule51","gamut43","jpegLookSpool17","jpegRepair20","jpegPrefeed21",
            "jpegAhead16","pair50Prepare"))check(t.value(k)==1L){k}
        check(t.value("pair49Depth")==2L)
        val plain=global.copy(color=global.color.copy(source=ColorSource.NONE,cubePath=null,cubeSha256=""))
        val u=ExportPerf.Trace("F")
        GlobalJpeg56.schedule(u,plain)
        check(u.value("globalGuide15")==1L && u.value("jpegLookSpool17")==0L)
        check(FinishRecipe.fresh63().color==ColorLayer())
        check(FinishRecipe.fresh63()==FinishRecipe())
        check(read(wire(FinishRecipe.fresh63()))==FinishRecipe.fresh63())
    }

    @Test fun firstExplicitReexportDoesNotReturnPreviouslyPublishedV1() {
        val db=androidx.room.Room.inMemoryDatabaseBuilder(org.robolectric.RuntimeEnvironment.getApplication(),
            com.nikonlink.app.shared.data.NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            for ((n,name) in listOf("a.JPEG","b.nef","c.jpg","d.jpg").withIndex()) {
                val src="content://sample/$n"
                val json=if(n==3) wire(base).toString() else oldWire().toString()
                val edit=com.nikonlink.app.shared.data.PhotoEdit(src,json,2L,2L,5,true)
                dao.put(edit)
                val old=com.nikonlink.app.shared.data.StudioJob("manual:"+base.manualEpoch48()+":"+src+":2",src,name,2L,json,false,1L,
                    state=if(n==2)"queued" else "done", destination=if(n==2)"" else "content://published/$n")
                dao.insert(old)
                val next=dao.enqueue(src,name,edit.value(),false)
                check(next==dao.enqueue(src,name,base,false))
                check((next.ticket!=old.ticket)==(n==0))
                check(dao.get(src)==edit && dao.job(old.ticket)==old)
                check(next.value()==base)
                if(n==0)check(JSONObject(next.recipe).getInt("version")==2)
                val auto=old.copy(ticket="auto:bytes:$n",automatic=true)
                dao.insert(auto)
                check(dao.enqueueReceipt(src,name,base,true,n.toString())==auto)
            }
        } finally { db.close() }
    }
}
