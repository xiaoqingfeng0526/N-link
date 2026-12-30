package com.nikonlink.app.camera.gallery
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiscardParts132Test {
    @get:Rule val tmp=TemporaryFolder()
    @Test fun cleanupUsesOnlyDetachedTasksEvenWhenQueueAlreadyHasNewFiles(){
        val dir=tmp.newFolder("transfer")
        val image=CameraFile(14,"a.nef",15,0x3800,1)
        fun filled(f:File)=f.apply{writeText("not empty")}
        val old=filled(usbTicketFile46(dir,null))
        val usb=TransferTask(image,TransferTaskStatus.PENDING,old,automatic=AutoOutput(true,true,null,usbSession45=2))
        val other=filled(usbTicketFile46(dir,null))
        val outside=filled(usbTicketFile46(tmp.root,null))
        val prefix=File.createTempFile("next_",".part",dir)
        val newer=File.createTempFile("next_",".part",dir)
        val bad=filled(File(dir,"unrelated"))
        val legacy=filled(File(dir,"tmp_14.bin"))
        val otherLegacy=filled(File(dir,"tmp_16.bin"))
        val regular=usb.copy(automatic=null,tempFile=legacy)
        discardParts132(dir,listOf(usb,regular,usb.copy(tempFile=bad),usb.copy(tempFile=outside),
            regular.copy(tempFile=otherLegacy)),listOf(prefix))
        check(listOf(old,prefix,legacy).none{it.exists()})
        check(listOf(other,newer,outside,bad,otherLegacy).all{it.isFile})
    }
}