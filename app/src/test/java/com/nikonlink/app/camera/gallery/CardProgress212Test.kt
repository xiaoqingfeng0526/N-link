package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class CardProgress212Test {
    private val visit = ManualEpoch186(IntakeWire(IntakeChannel.USB, 11), 12, 13)
    private val photo = CameraFile(42, "DSC_0001.NEF", 102400L, 0xb103, 65537,
        CameraFileFormat.RAW, 1734004800000L, captureProof158 = "123:20241212T120000.101")
    private fun row(f: CameraFile = photo) =
        TransferTask(f, TransferTaskStatus.PENDING, row191 = CardRow212(visit))

    @Test fun immutableVisitRowAndKeyOnCopyButNotNewTicket() {
        val first = row()
        val snap = first.copy()
        val second = row()
        assertSame(first.file, snap.file)
        assertTrue(first.sameRow191(snap))
        assertEquals(first.rowKey212(), snap.rowKey212())
        assertFalse(first.sameRow191(second))
        assertNotEquals(first.rowKey212(), second.rowKey212())
        assertTrue(snap.current212(visit))
        assertFalse(snap.current212(null))
        assertFalse(snap.current212(visit.copy(camera = 14)))
        assertFalse(snap.current212(visit.copy(card = 16)))
        assertFalse(snap.current212(visit.copy(wire = IntakeWire(IntakeChannel.WIFI, 11))))
        assertFalse(snap.current212(visit.copy(wire = IntakeWire(IntakeChannel.USB, 12))))
        assertFalse(TransferTask(photo, TransferTaskStatus.PENDING).current212(visit))
        val automatic = AutoOutput(false, true, null, usbSession45 = 11, captureEpoch = 12)
        assertTrue(snap.copy(automatic = automatic).current212(visit))
        assertFalse(snap.copy(automatic = automatic.copy(usbSession45 = 12)).current212(visit))
        assertFalse(snap.copy(automatic = automatic.copy(captureEpoch = 13)).current212(visit))
    }

    @Test fun sameHandleAndNameDifferentCardOrExposureNeverBinds() {
        val task = row()
        val others = listOf(photo.copy(storageId = 65538), photo.copy(fileName = "OTHER.NEF"),
            photo.copy(handle = 7), photo.copy(size = 0), photo.copy(format = CameraFileFormat.JPEG),
            photo.copy(captureTimeMillis = null), photo.copy(captureTimeMillis = 1734004801000L),
            photo.copy(captureProof158 = "123:20241212T120000.102"))
        val one = CardProgress212(listOf(task), visit)
        assertSame(task, one.find(photo.copy(rating = 3, protectionStatus = 1, pairedJpegHandle = 41)))
        for (other in others) {
            assertNull(one.find(other))
            val duplicate = row(other)
            val paired = CardProgress212(listOf(task, duplicate), visit)
            assertSame(duplicate, paired.find(other))
            assertSame(task, paired.find(photo))
        }
        val newer = row(others.last())
        val ambiguous = CardProgress212(listOf(task, newer), visit)
        assertNull(ambiguous.find(photo.copy(captureProof158 = null)))
        assertNull(CardProgress212(listOf(task), visit.copy(card = 14)).find(photo))
        assertNull(CardProgress212(listOf(task), null).find(photo))
    }

    @Test fun retryCancellationAndPauseNeverInheritOldPercentage() {
        val pending = row()
        val transfer = pending.copy(status = TransferTaskStatus.DOWNLOADING)
        val signal = TransferState.Downloading(photo, 9, 10, stagedBytes = 200000)
        assertEquals(Download212("正在下载", 90, false), transfer.download212(signal))
        assertEquals(Download212("正在排队", null, true), pending.download212(signal))
        assertEquals(Download212("已暂停", null, false), pending.download212(TransferState.Paused))
        assertEquals(Download212("已暂停", null, false), transfer.download212(TransferState.Paused))
        for (status in listOf(TransferTaskStatus.FAILED, TransferTaskStatus.CANCELLED, TransferTaskStatus.COMPLETED)) {
            val end = transfer.copy(status = status)
            assertNull(end.download212(signal))
            assertNull(CardProgress212(listOf(end), visit).find(photo))
        }
        assertNull(transfer.download212(signal.copy(file = photo.copy()))?.percent)
        assertNull(transfer.download212(signal.copy(file = photo.copy(storageId = 22)))?.percent)
        assertEquals("正在保存", transfer.download212(signal.copy(processing = true))?.text)
        val saved = transfer.copy(status = TransferTaskStatus.COMPLETED, outputPath = "content://media/external/file/88")
        val committing = saved.copy(status = TransferTaskStatus.DOWNLOADING)
        for (tick in listOf(signal, signal.copy(file = photo.copy(handle = 2)),
            TransferState.Completed(photo), TransferState.Idle)) {
            assertEquals(Download212("正在保存", null, true), committing.download212(tick))
        }
        assertEquals(Download212("已暂停", null, false), committing.download212(TransferState.Paused))
        assertEquals("正在排队", committing.copy(status = TransferTaskStatus.PENDING).download212(signal)?.text)
        assertSame(saved, CardProgress212(listOf(saved), visit).find(photo))
        assertNull(saved.download212(signal))
    }

    @Test fun unknownByteCountNeverDisplaysAnInventedPercentage() {
        val transfer = row().copy(status = TransferTaskStatus.DOWNLOADING)
        fun pct(r: Long, t: Long) = transfer.download212(TransferState.Downloading(photo, r, t))?.percent
        assertNull(pct(-1, 10))
        assertNull(pct(8, 7))
        assertNull(pct(0, 0))
        assertNull(pct(555, 0xffffffffL))
        assertEquals(0, pct(0, 100))
        assertEquals(33, pct(1, 3))
        assertEquals(99, pct(Long.MAX_VALUE - 1L, Long.MAX_VALUE))
        assertEquals(100, pct(Long.MAX_VALUE, Long.MAX_VALUE))
    }
}
