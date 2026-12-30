package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class IntakePng132Test {
    private val png=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
    private val jpeg=CameraFile(81,"DSC_0801.JPG",19_100,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
    private val raw=CameraFile(82,"DSC_0801.NEF",43_200,0xB103,1,CameraFileFormat.RAW,1734000000000L)
    private fun plan(files:List<CameraFile>,d:AutoDelivery11,mode:AutoOutput.Mode,rc:FinishRecipe=png)=
        planCameraIntake(CameraIntakeOrigin.CAPTURE,files,true,true,mode,rc,"DCIM","camera",delivery=d)
    @Test fun pairedUsesOnlyNefForFullAcrossRetentionModes(){
        for(d in AutoDelivery11.entries)for(m in AutoOutput.Mode.entries){
            val out=plan(listOf(raw,jpeg),d,m).outputs
            val roles=out.filterValues{it.studioQueue}.mapValues{it.value.delivery}
            val want=when(d){
                AutoDelivery11.QUICK -> mapOf(81 to AutoDelivery11.QUICK)
                AutoDelivery11.BOTH -> mapOf(81 to AutoDelivery11.QUICK,82 to AutoDelivery11.FULL)
                else -> mapOf(82 to d)
            }
            assertEquals("$d/$m",want,roles)
            if(d!=AutoDelivery11.QUICK){
                val n=out.getValue(82)
                assertEquals(m!=AutoOutput.Mode.JPEG,n.nef)
                assertFalse(n.mayExtractNef45(raw,true))
                assertEquals(png,n.recipe)
            }
            if(d==AutoDelivery11.BOTH){
                assertNotNull(out.getValue(81).pairedDeliveryGroup)
                assertEquals(out.getValue(81).pairedDeliveryGroup,out.getValue(82).pairedDeliveryGroup)
            }
        }
    }
    @Test fun singleJpegCanOwnOnlyQuickPngRole(){
        for(d in AutoDelivery11.entries)for(m in AutoOutput.Mode.entries){
            val j=plan(listOf(jpeg),d,m).outputs[81]
            if(d==AutoDelivery11.BOTH||d==AutoDelivery11.QUICK){
                assertEquals(AutoDelivery11.QUICK,j?.delivery)
                assertTrue(j?.studioQueue==true)
                assertNull(j?.pairedDeliveryGroup)
            }else{
                assertNull(j?.recipe)
                assertEquals(m!=AutoOutput.Mode.NEF,j?.jpeg==true)
            }
            val n=plan(listOf(raw),d,m).outputs.getValue(82)
            assertEquals(d,n.delivery)
            assertTrue(n.studioQueue)
            assertFalse(n.mayExtractNef45(raw,true))
        }
    }
    @Test fun samePairJpegLegacyAndBackfillUnchanged(){
        val old=plan(listOf(raw,jpeg),AutoDelivery11.LEGACY,AutoOutput.Mode.BOTH,FinishRecipe())
        assertTrue(old.outputs.getValue(81).studioQueue)
        assertNull(old.outputs.getValue(82).recipe)
        val back=planCameraIntake(CameraIntakeOrigin.BACKFILL,listOf(raw,jpeg),true,true,
            AutoOutput.Mode.BOTH,png,"DCIM","camera",delivery=AutoDelivery11.BOTH)
        assertTrue(back.outputs.values.none{it.studioQueue||it.recipe!=null})
        assertTrue(plan(listOf(jpeg.copy(fileName="bad.NEF")),AutoDelivery11.FULL,AutoOutput.Mode.JPEG).files.isEmpty())
    }
    private inner class Camera(d:AutoDelivery11,m:AutoOutput.Mode=AutoOutput.Mode.BOTH):CaptureReadPort{
        override val wire=IntakeWire(IntakeChannel.USB,1)
        var now=1L
        var cfg=UsbChoice45(5,CameraIntakeChoice11(png,d,m,"DCIM"))
        val files=linkedMapOf<Int,CameraFile>()
        val info=mutableListOf<String>()
        val roles=mutableListOf<Pair<Int,AutoDelivery11>>()
        val shots=mutableListOf<AutoOutput>()
        val monitor=UsbIntakeMonitor(wire,this,{now},{cfg},{true},notice={info+=it}){batch,first,valid->
            check(valid())
            val out=planCameraIntake(CameraIntakeOrigin.CAPTURE,batch,true,first.generation!=null,
                first.output.mode,first.output.recipe,first.output.destination,"test",delivery=first.output.delivery)
            out.outputs.forEach{(id,p)->if(p.studioQueue){roles+=id to p.delivery;shots+=p}}
        }
        private fun vec(ids:Collection<Int>)=ByteBuffer.allocate(4+4*ids.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(ids.size).also{b->ids.forEach{b.putInt(it)}}.array()
        override suspend fun storages()=vec(listOf(1))
        override suspend fun objects(storage:Int)=vec(files.keys)
        override suspend fun photo(handle:Int)=files[handle]
        suspend fun scan(delta:Long=1800){now+=delta;monitor.scan()}
        suspend fun accept(f:CameraFile){files[f.handle]=f;scan();scan()}
    }
    @Test fun lateNefRechecksOriginalAndRunsFullOnce()=runBlocking{
        for(m in AutoOutput.Mode.entries)for(d in listOf(AutoDelivery11.FULL,AutoDelivery11.BOTH,AutoDelivery11.LEGACY)){
            val c=Camera(d,m);c.scan();c.accept(jpeg)
            assertTrue(c.info.any{it.contains("PNG")})
            c.cfg=c.cfg.copy(output=c.cfg.output.copy(recipe=FinishRecipe(),destination="Download"))
            c.accept(raw);c.scan()
            val expected=(if(d==AutoDelivery11.BOTH)listOf(81 to AutoDelivery11.QUICK)else emptyList())+
                (82 to if(d==AutoDelivery11.LEGACY)d else AutoDelivery11.FULL)
            assertEquals("$d/$m",expected,c.roles)
            assertEquals(png,c.shots.last().recipe)
            assertEquals("DCIM",c.shots.last().originalDestination)
        }
    }
    @Test fun staleGenerationReusedHandleAndTimeoutCannotAdopt()=runBlocking{
        for(why in 0..2){
            val c=Camera(AutoDelivery11.BOTH);c.scan();c.accept(jpeg)
            when(why){
                0->c.cfg=c.cfg.copy(generation=6)
                1->c.files[81]=jpeg.copy(size=25_600)
                else->c.scan(61000)
            }
            c.accept(raw)
            assertEquals(listOf(81 to AutoDelivery11.QUICK),c.roles)
            assertTrue(c.info.last().contains("图库"))
        }
    }
    @Test fun ambiguousLateNefDoesNotReplayQuickOrTakeOver()=runBlocking{
        val c=Camera(AutoDelivery11.BOTH);c.scan();c.accept(jpeg);c.accept(jpeg.copy(handle=83));c.accept(raw)
        assertEquals(listOf(81 to AutoDelivery11.QUICK,83 to AutoDelivery11.QUICK),c.roles)
        assertTrue(c.info.last().contains("唯一匹配"))
    }
    @Test fun rawFirstKeepsItsEmbeddedQuickAndNoSecondJob()=runBlocking{
        val c=Camera(AutoDelivery11.BOTH);c.scan();c.accept(raw);c.accept(jpeg)
        assertEquals(listOf(82 to AutoDelivery11.BOTH),c.roles)
    }
    private fun batch243(i:Int,nef:Boolean):CameraFile {
        val ref=if(nef)raw else jpeg
        return ref.copy(handle=(if(nef)2000 else 1000)+i,
            fileName="DSC_"+i.toString().padStart(4,'0')+if(nef)".NEF" else ".JPG",
            captureTimeMillis=1734000000000L+i*1000L)
    }
    @Test fun twelveLateNefsRetainOnePngRecipeEach243()=runBlocking {
        for(d in listOf(AutoDelivery11.BOTH,AutoDelivery11.FULL,AutoDelivery11.LEGACY)){
            val c=Camera(d)
            c.scan()
            for(i in 1..12)c.files[1000+i]=batch243(i,false)
            c.scan();c.scan()
            c.cfg=c.cfg.copy(output=c.cfg.output.copy(recipe=FinishRecipe(),destination="Download"))
            for(i in 12 downTo 1)c.files[2000+i]=batch243(i,true)
            repeat(7){c.scan(450)}
            val full=if(d==AutoDelivery11.LEGACY)d else AutoDelivery11.FULL
            val got=c.roles.filter{it.second==full}.map{it.first}.sorted()
            println("late243 $d full=$got quick="+c.roles.count{it.second==AutoDelivery11.QUICK})
            assertEquals((2001..2012).toList(),got)
            assertEquals(if(d==AutoDelivery11.BOTH)12 else 0,c.roles.count{it.second==AutoDelivery11.QUICK})
            assertTrue(c.shots.all{it.recipe==png && it.originalDestination=="DCIM"})
        }
    }
    @Test fun staleBurstCannotTransferAcrossGeneration243()=runBlocking {
        val c=Camera(AutoDelivery11.BOTH)
        c.scan()
        for(i in 1..12)c.files[1000+i]=batch243(i,false)
        c.scan();c.scan()
        c.cfg=c.cfg.copy(generation=7)
        for(i in 1..12)c.files[2000+i]=batch243(i,true)
        repeat(7){c.scan(450)}
        assertEquals((1001..1012).toList(),c.roles.filter{it.second==AutoDelivery11.QUICK}.map{it.first}.sorted())
        assertEquals(12,c.roles.size)
    }
    @Test fun nineDistinctPngChoicesRemainBounded243()=runBlocking {
        val c=Camera(AutoDelivery11.BOTH)
        c.scan()
        for(i in 1..9){
            c.cfg=c.cfg.copy(output=c.cfg.output.copy(destination="DCIM/run$i"))
            c.accept(batch243(i,false))
        }
        for(i in 1..9)c.files[2000+i]=batch243(i,true)
        repeat(7){c.scan(450)}
        assertEquals((2002..2009).toList(),c.roles.filter{it.second==AutoDelivery11.FULL}.map{it.first}.sorted())
        assertEquals(9,c.roles.count{it.second==AutoDelivery11.QUICK})
        assertEquals((2..9).map{"DCIM/run$it"},c.shots.takeLast(8).map{it.originalDestination})
    }
    @Test fun interleavedChoicesAndEqualHashesDoNotMix243()=runBlocking {
        val c=Camera(AutoDelivery11.BOTH)
        c.scan()
        val destinations=listOf("DCIM/Aa","DCIM/BB")
        val cfg=destinations.map{c.cfg.copy(output=c.cfg.output.copy(destination=it))}
        assertNotEquals(cfg[0],cfg[1])
        assertEquals(cfg[0].hashCode(),cfg[1].hashCode())
        for(i in 1..24){
            c.cfg=cfg[i%2].copy(output=cfg[i%2].output.copy(recipe=png.copy()))
            c.files[1000+i]=batch243(i,false)
            c.monitor.signal(com.nikonlink.app.device.ptp.PtpConstants.EVENT_OBJECT_ADDED,listOf(1000+i))
        }
        c.scan();c.scan()
        c.cfg=c.cfg.copy(output=c.cfg.output.copy(destination="DCIM/later"))
        for(i in 24 downTo 1)c.files[2000+i]=batch243(i,true)
        repeat(9){c.scan(400)}
        val full=c.roles.zip(c.shots).filter{it.first.second==AutoDelivery11.FULL}
        assertEquals((2001..2024).toList(),full.map{it.first.first}.sorted())
        assertEquals(48,c.roles.size)
        for((entry,shot)in full)assertEquals(destinations[entry.first%2],shot.originalDestination)
    }
    @Test fun sameChoiceLimitedTo256CurrentSingles243()=runBlocking {
        val c=Camera(AutoDelivery11.BOTH)
        c.scan()
        for(i in 1..257)c.files[1000+i]=batch243(i,false)
        repeat(14){c.scan(400)}
        assertEquals(257,c.roles.size)
        for(i in listOf(1,2,257))c.files[2000+i]=batch243(i,true)
        repeat(5){c.scan(400)}
        assertEquals(listOf(2002,2257),c.roles.filter{it.second==AutoDelivery11.FULL}.map{it.first}.sorted())
        assertEquals(259,c.roles.size)
        assertTrue(c.info.any{it.contains("设置已不可用")})
    }
    @Test fun cardGenerationAndExpiryInvalidateSharedChoices243()=runBlocking {
        for(expire in listOf(true,false)){
            val c=Camera(AutoDelivery11.BOTH)
            c.scan()
            for(i in 1..12)c.files[1000+i]=batch243(i,false)
            c.scan();c.scan()
            if(expire)c.scan(60001) else {
                c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1))
                c.monitor.signal(CaptureAcquisition.STORE_ADDED,listOf(1))
            }
            for(i in 1..12)c.files[2000+i]=batch243(i,true)
            repeat(6){c.scan(400)}
            assertEquals(12,c.roles.size)
            assertTrue(c.roles.all{it.second==AutoDelivery11.QUICK})
        }
    }
}
