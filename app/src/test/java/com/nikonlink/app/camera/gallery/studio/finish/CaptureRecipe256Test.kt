package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Target
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class CaptureRecipe256Test {
    @get:Rule val tmp = TemporaryFolder()
    private val storage get() = File(tmp.root, "records")
    private val files get() = File(tmp.root, "files")
    private fun open() = CaptureRecipe256(storage, files)
    private val key = "content://camera/A/001"
    private val raw = "content://camera/A/002"
    private fun sha(s: String) = FinishJson.sha256(s.encodeToByteArray())
    private val a = sha("first")
    private val b = sha("other")
    private fun tagged(i: Int) = FinishRecipe(meta = RecipeMeta("拍摄$i", "freeze", i.toLong()))
    private fun asset(text: String, ext: String) = File(File(files, "finish-assets"), sha(text) + "." + ext)
        .apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun firstSurvivesRequeueResetAndSameUriReplacement() {
        assertFalse(open().has(key))
        assertNull(open().read(key, a))
        assertEquals(tagged(1), open().remember(key, a, tagged(1)))
        assertTrue(open().has(key))
        assertFalse(open().has(raw))
        assertNull(open().read(raw, a))
        assertNull(open().read(key, b))
        assertEquals(tagged(1), open().remember(key, a, FinishRecipe()))
        assertEquals(tagged(2), open().remember(key, b, tagged(2)))
        assertEquals(tagged(1), open().read(key, a))
        assertEquals(tagged(2), open().read(key, b))
    }

    @Test fun originalTicketAndJpegProjectionHaveSeparateSlotsAndSingleParent() {
        open().remember(key, a, tagged(1))
        open().rememberRaw(raw, b, tagged(2), key, a)
        assertEquals(tagged(2), open().read(raw, b))
        assertEquals(tagged(2), open().rememberRaw(raw, b, tagged(3), key, a))
        open().remember(raw, b, tagged(4))
        assertEquals(tagged(4), open().read(raw, b))
        assertEquals(tagged(2), open().readRaw(raw, b, key, a))
        assertNull(open().readRaw(raw, b, key, sha("same name")))
        assertNull(open().readRaw(raw, b, key + "x", a))
        assertThrows(IllegalStateException::class.java) {
            open().rememberRaw(raw, b, tagged(5), key + "x", a)
        }
        assertEquals(tagged(2), open().readRaw(raw, b, key, a))
        assertEquals(tagged(1), open().read(key, a))
    }

    @Test fun invalidIdentityNeverCreatesRecords() {
        assertFalse(open().has(""))
        assertThrows(IllegalArgumentException::class.java) { open().remember(" ", a, tagged(1)) }
        assertThrows(IllegalArgumentException::class.java) { open().remember(key, "1", tagged(1)) }
        assertThrows(IllegalArgumentException::class.java) { open().read(key, a.uppercase()) }
        assertThrows(IllegalArgumentException::class.java) { open().rememberRaw(key, b, tagged(2), key, a) }
        assertThrows(IllegalArgumentException::class.java) { open().rememberRaw(raw, a, tagged(2), key, a) }
        assertFalse(storage.exists())
    }

    @Test fun preservesImageSelectionsRasterCommandsAndPrivateParamsByValue() {
        val map = mutableMapOf("loupeFocusX" to "0.25")
        val face = PortraitLayer("textured", "1", sha("model"), .62f, Target.SELECTED_THIS_IMAGE,
            selectedSource = a, selected = listOf(1), minFacePercent = 4)
        val mask = LocalMask(LocalMaskKind.SKY, exposure = .55f,
            modelTag = "sky.12", raster = LocalRaster.of(2, 1, byteArrayOf(0, 127)))
        val value = tagged(1).copy(color = ColorLayer(aes = AesLook(AesStyle.STEP.wireId, .8f, .9f), portrait = face),
            layout = LayoutLayer(privateParams = map), photoLocal = PhotoLocal(masks = listOf(mask)),
            photoCrop = PhotoCrop(left = .2f, turns = 1),
            automaticMasks = listOf(AutoMaskCommand.from(LocalMask(LocalMaskKind.SUBJECT, exposure = .3f))))
        val expected = value.copy(layout = value.layout.copy(privateParams = map.toMap()))
        val saved = open().remember(key, a, value)
        map.clear()
        assertEquals(expected, saved)
        assertEquals(expected, open().read(key, a))
        assertThrows(IllegalArgumentException::class.java) { open().rememberRaw(raw, b, value, key, a) }
        assertFalse(open().has(raw))
    }

    @Test fun historicalBlockedStateIsPreservedButNeverRestoredAsNoOp() {
        val blocked = tagged(1).copy(color = ColorLayer(reshape = "R48;blocked"))
        val missing = tagged(2).copy(color = ColorLayer(staticBase =
            StaticColorBase("", "", "", 1f, StaticBaseScope.SOURCE, retainedRecord = "unreadable")))
        open().remember(key, a, blocked)
        open().remember(key, b, missing)
        assertEquals(blocked, open().remember(key, a, tagged(3)))
        assertEquals(missing, open().remember(key, b, tagged(4)))
        assertThrows(IllegalArgumentException::class.java) { open().read(key, a) }
        assertThrows(BaseColorUnavailable::class.java) { open().read(key, b) }
    }

    @Test fun sourceScopedBaseDoesNotCrossCaptureOrRawProjection() {
        val ref = StaticColorBase("/not/here.cube", sha("cube"), a, .5f, StaticBaseScope.SOURCE)
        val value = tagged(1).copy(color = ColorLayer(staticBase = ref))
        open().remember(key, a, value)
        assertThrows(BaseColorUnavailable::class.java) { open().read(key, a) }
        assertThrows(IllegalArgumentException::class.java) { open().remember(key, b, value) }
        assertThrows(IllegalArgumentException::class.java) { open().rememberRaw(raw, b, value, key, a) }
        assertNull(open().read(key, b))
        assertFalse(open().has(raw))
    }

    @Test fun concurrentFirstWriterWinsAcrossInstances() {
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(6)
        try {
            val jobs = (1..18).map { i -> pool.submit<FinishRecipe> { gate.await(); open().remember(key, a, tagged(i)) } }
            gate.countDown()
            val values = jobs.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, values.distinct().size)
            assertEquals(values.first(), open().read(key, a))
            assertFalse(storage.walk().any { it.extension == "part" })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun corruptAndMisplacedRecordsCannotBeReadOrSilentlyReplaced() {
        val dir = File(storage, sha(key)).apply { mkdirs() }
        File(dir, "interrupted.part").writeText("partial")
        assertFalse(open().has(key))
        open().remember(key, a, tagged(1))
        val src = File(dir, "$a.auto")
        src.copyTo(File(dir, "$b.auto"))
        src.copyTo(File(dir, "$a.raw"))
        src.copyTo(File(File(storage, sha(raw)), "$a.auto"))
        assertThrows(IllegalStateException::class.java) { open().read(raw, a) }
        assertThrows(IllegalStateException::class.java) { open().read(key, b) }
        assertThrows(IllegalStateException::class.java) { open().readRaw(key, a, raw, b) }
        val bad = src.readText().replace("freeze", "frozen")
        src.writeText(bad)
        assertThrows(IllegalStateException::class.java) { open().read(key, a) }
        assertThrows(IllegalStateException::class.java) { open().remember(key, a, tagged(2)) }
        assertEquals(bad, src.readText())
    }

    @Test fun missingOrSameLengthReplacedLooksAreRejectedUntilRestored() {
        val cube = asset("abc", "cube")
        val np = asset("np3", "np3")
        val color = ColorLayer(source = ColorSource.CUBE, cubePath = cube.path)
        val ref = Np3Ref(np.path, sha("np3"), "style", true)
        open().remember(key, a, FinishRecipe(color = color))
        open().remember(key, b, FinishRecipe(color = ColorLayer(source = ColorSource.NP3, np3 = ref)))
        assertEquals(sha("abc"), open().read(key, a)!!.color.cubeSha256)
        assertEquals(ref, open().read(key, b)!!.color.np3)
        cube.writeText("xyz")
        np.writeText("456")
        assertThrows(Exception::class.java) { open().read(key, a) }
        assertThrows(Exception::class.java) { open().read(key, b) }
        assertTrue(cube.delete())
        assertThrows(Exception::class.java) { open().read(key, a) }
        cube.writeText("abc")
        assertEquals(sha("abc"), open().read(key, a)!!.color.cubeSha256)
    }

    @Test fun replacedStampOrFontDoesNotSilentlyChangeOutput() {
        val stamp = asset("abc", "stamp")
        val font = asset("font", "font")
        val value = tagged(1).copy(marks = MarksLayer(signature = SignatureMark("签名", font.name),
            stamp = StampMark(stamp.name)))
        open().remember(key, a, value)
        assertEquals(value, open().read(key, a))
        stamp.writeText("xyz")
        assertThrows(IllegalStateException::class.java) { open().read(key, a) }
        stamp.writeText("abc")
        font.writeText("face")
        assertThrows(IllegalStateException::class.java) { open().read(key, a) }
    }
}
