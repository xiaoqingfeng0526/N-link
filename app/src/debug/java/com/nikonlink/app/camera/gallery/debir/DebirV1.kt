package com.nikonlink.app.camera.gallery.debir

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.security.MessageDigest
import com.nikonlink.app.camera.gallery.debir.DebirWindowInbox98 as Inbox

internal fun ByteArray.digest54() = MessageDigest.getInstance("SHA-256").digest(this).hex54()
internal fun ByteArray.hex54() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }

internal fun File.bounded54(limit: Int): ByteArray {
    require(isFile && length() in 1..limit.toLong())
    val data = ByteArray(length().also { require(it in 1..limit.toLong()) }.toInt())
    java.io.DataInputStream(inputStream()).use { it.readFully(data); require(it.read() == -1) }
    return data
}

// Preserve integer lexemes, reject duplicate keys, string coercions and ambiguous numbers.
private data class Num(val text: String)
private typealias Obj = Map<String, Any>
@Suppress("UNCHECKED_CAST")
private fun Any.obj() = this as Obj
private fun doc(bytes: ByteArray): Obj {
    require(bytes.size in 1..262144)
    val j = JsonReader(bytes.decodeToString(throwOnInvalidSequence = true).reader())
    j.strictness = Strictness.STRICT
    fun value(depth: Int): Any {
        require(depth <= 14)
        return when (j.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                j.beginObject()
                val map = mutableMapOf<String, Any>()
                while (j.hasNext()) {
                    val name = j.nextName()
                    require(name !in map && map.size < 128)
                    map[name] = value(depth + 1)
                }
                j.endObject()
                map
            }
            JsonToken.BEGIN_ARRAY -> {
                j.beginArray()
                val a = mutableListOf<Any>()
                while (j.hasNext()) { require(a.size < 256); a.add(value(depth + 1)) }
                j.endArray()
                a
            }
            JsonToken.NULL -> { j.nextNull(); Unit }
            JsonToken.NUMBER -> Num(j.nextString())
            JsonToken.STRING -> j.nextString()
            JsonToken.BOOLEAN -> j.nextBoolean()
            else -> error("Invalid JSON value")
        }
    }
    val root = value(0).obj()
    require(j.peek() == JsonToken.END_DOCUMENT)
    return root
}
private fun Obj.str(k: String) = (getValue(k) as String).also { require(it.isNotBlank()) }
private fun Obj.sha(k: String) = str(k).also { require(Regex("[0-9a-f]{64}").matches(it)) }
private fun Obj.arr(k: String) = (getValue(k) as List<*>).map { requireNotNull(it) }
private fun Obj.rows(k: String) = arr(k).map { it.obj() }.also {
    require(it.map { f -> f.int("index") }.sorted() == listOf(0,1,2,3))
}
private fun Obj.byIndex(k: String) = rows(k).sortedBy { it.int("index") }
private fun Obj.num(k: String) = (getValue(k) as Num).text
private fun Obj.long(k: String) = num(k).toLong()
private fun Obj.int(k: String) = num(k).toInt()
private fun Obj.uid(k: String) = num(k).toULong().also { require(it != 0uL) }
private fun Obj.real(k: String) = num(k).toDouble().also { require(it.isFinite()) }
private fun Obj.same(o: Obj, vararg keys: String) = keys.forEach { require(getValue(it) == o.getValue(it)) { it } }
private fun Obj.binding(session: Long) = Inbox.Binding(session,str("groupId"),long("grant"),long("request"),long("clockId"),uid("mediaEpoch"))

/** App-private snapshot, provided separately by the accepting worker. Never read from a burst.
 * The only built-in authorities are frozen, synthetic laboratory fixtures.
 * A real provider must independently match body, aperture/filter, calibration, original bytes,
 * events, media and restore readback and supply immutable pins. No release/verified state. */
internal object DebirV1 {
    // Reject known synthetic active rasters even if renamed, re-padded and re-labelled.
    private val syntheticRasters = setOf(
        "02bbc50f9c9dcbcc2fd749ca7a453ff1db1c5d9ced7c21b044c78bc04991bccd",
        "0a682e48e9f620f68576a255ad81cc4bd6d8ef9458a7bccbba34a70d45de4c15",
        "1c9eb81d7b0dd9e733b6984afdd5390d977a9e2357978948c7b4a45b2f2cf5cb",
        "1e06a322cb8497c4ad66f8a93fa5a5083e3b61ba4b494c8cc4463206ac51e764",
        "208d288740d061f0cfbf51cd304413cca4cb7663e9d51cefb8e3a748a986bf92",
        "219fa9f0997b8809820fb21bf31d7c8e934c78633fd9b22ad6cc520462c799ff",
        "51eee347ac3e26bf4b0853fbee8c136ac775d2e2825c46a9d702d5671fb56b49",
        "54160c898c377e2ad90947bdb6b3d33e1c3532e864a48aa8aa13551e8430a228",
        "55b2f57adbfba50a1538aed1def7870f95f53b3c5a3f4c2ba7a1903bac7affc1",
        "583dba91ff223fbc441d9786e53e63231d78ce3386fa1efbbada1a11cdab9911",
        "6e003faf85ca2a67cda82218a4fb9d3eb35849d637143c7864f347d9eefa9095",
        "6ea29f293af26af3b3f23842e99f02bb8083c599619d36b4c158f49dac7f0fd2",
        "7501123d41c5891212e7c8200baf408a9789ca6644685c0541234b8b6d7f2059",
        "7dfeb84a2d234b446326a9d1f32d860aca234713ef7178440b08dae14d6da619",
        "83ab011935845e2fe2949fa5edfc1f377bd60ade1c2d344421a49417013f61d5",
        "88d77423b678939563555e70a05f08961eba2b1a2c26326cea7884b5b1e35f0b",
        "99f8171d2d92dd8d7bcfc2998fd21df3c4374f797ce7f19e7c3a73993c8c2b50",
        "9db78fb6ada3fcdee95153b9cd189dee8b9be8fc241a1db1ee87a7bc126df46e",
        "a1d1e47a212b8b4c8c2dd1ace2f26f1234cb05f1c65a52405e95cadbcdc3a4f6",
        "acdeb70b8bb851e0aa4ca1f1673e204adf6f1ac949286348c0659f4d371596c7",
        "b26b5a53ca4ebc07dfcc5e84ef4a9c191d646c8b1669a541a58220f8c901b55f",
        "c33ef9026b382f36c19d310496dbd147b3ec1cfcfdd899dc4b8feac6079b7b44",
        "c9427d744cd76d25a3084e678ab404b77e8337f3ce26cea9ac5a75e67d66c7fa",
        "e65bc55c919bfe8942063db25c559df5041832df489b1fdf61b282ea9cbdda82",
        "f1f243b6ede3b90d153e0ff98095cdf748b098faa0c9fa13accdb5590546e8fd",
    )
    enum class Origin { SYNTHETIC_ONLY, CAPTURE_REVIEW, UNKNOWN }
    enum class Compensation { FIXED_LINK_ONLY, MEASURED_UNCALIBRATED }
    data class Event(val ticket: Long, val event: ULong, val objectId: ULong,
                     val original: String, val decoded: String, val active: String)
    data class Accepted(
        val binding: Inbox.Binding, val origin: Origin, val calibration: String,
        val manifestSha: String, val provenanceSha: String, val events: List<Event>,
        val readyFor: (Inbox.Binding) -> Boolean,
    )
    data class Item(val record: Inbox.Record, val event: Event, val file: String,
                    val shutter: Int, val conversion: Int, val nativeBytes: Long,
                    val below: List<Int>, val saturated: List<Int>)
    data class Batch(val binding: Inbox.Binding, val origin: Origin, val mode: Inbox.Mode,
                     val ordered: List<Item>, val order: List<Int>, val groupSha: String,
                     val calibration: String, val compensation: Compensation) {
        val products get() = ordered.map { it.record.effectiveGain?.times(it.record.frame.exposureNs) }
    }

    fun fixture(bytes: ByteArray, id: String, session: Long): Accepted {
        require(bytes.digest54() in setOf(
            "441893fc358bb917d9bd7f2809b98d9cfcb5c7d4f4de1dd067cbf03289d1f9c2",
            "c93967ee8cf6bdb706df724121d4b2f52341ebea31f747ef08604685971bebc3"))
        val registry = doc(bytes)
        require(registry["synthetic"] == true && registry["purpose"] == "SYNTHETIC_ONLY")
        val a = registry.arr("groups").map { it.obj() }.single { it["groupId"] == id }
        val b = a.binding(session)
        val events = a.byIndex("frames").map {
            Event(it.long("ticket"),it.uid("eventId"),it.uid("objectId"),it.sha("nativeSha256"),
                it.sha("decodedSha256"),it.sha("activeSha256"))
        }
        val restore = a["restore"]?.obj()
        return Accepted(b,Origin.SYNTHETIC_ONLY,a.str("calibrationId"),a.sha("manifestSha256"),
            a.sha("provenanceSha256"),events) {
            it == b && restore != null && restore.getValue("original") == restore.getValue("readback")
        }
    }

    fun match(mb: ByteArray, pb: ByteArray, local: Accepted): Batch {
        val b = local.binding
        require(local.origin != Origin.UNKNOWN && local.events.size == 4)
        val sim = local.origin == Origin.SYNTHETIC_ONLY
        val m = doc(mb)
        val p = doc(pb)
        val r = p.getValue("receipt").obj()
        val phone = p.getValue("phone").obj()
        require(m["schema"] == "nlink-debir-input-v1" && r.binding(b.session) == b)
        require(listOf(m,r,phone).all { it["synthetic"] == sim })
        require(phone["status"] == (if (sim) "SYNTHETIC" else "CAPTURE_PENDING"))
        require(r.str("calibrationId") == local.calibration && r["restored"] == true && r["result"] == "NEEDS_RAW")
        require(r.int("referenceIndex") == 0 && phone.int("referenceIndex") == 0)
        if (!sim) {
            require(!b.groupId.contains("SIM",true) && b.groupId.toULong() > 0uL)
            require(!local.calibration.contains("SIM",true) && "restore" in r)
            require(r.real("apertureFNumber") > 0 && r.str("filterState").isNotEmpty())
        }
        for (o in listOf(m,r,p,phone)) {
            if ("referenceIndex" in o) require(o.int("referenceIndex") == 0)
            if ("synthetic" in o) require(o["synthetic"] == sim)
            if ("purpose" in o) require(o["purpose"] == local.origin.name)
            for (key in listOf("groupId","grant","request","mediaEpoch","clockId","calibrationId"))
                if (key in o) o.same(r,key)
        }
        val mode = when (r.str("mode")) {
            "fixed" -> Inbox.Mode.FIXED
            "compensated" -> Inbox.Mode.COMPENSATED
            else -> error("mode")
        }
        val receipt = r.byIndex("frames")
        val sources = p.byIndex("sources")
        val decoded = p.byIndex("decoded")
        val reports = phone.byIndex("frames")
        val rows = m.rows("frames")
        val ordered = rows.sortedBy { it.int("index") }.mapIndexed { i,f ->
            val e = receipt[i]
            if ("group" in r) {
                val numeric = r.uid("group").toString()
                require(b.groupId == if (sim) "SIM-$numeric" else numeric)
            }
            for (key in listOf("grant","request","mediaEpoch","clockId","calibrationId","groupId")) {
                if (key in e) e.same(r,key)
                if (key in f) f.same(r,key)
            }
            if ("referenceIndex" in f) require(f.int("referenceIndex") == 0)
            val s = sources[i]
            val d = decoded[i]
            val z = reports[i]
            f.same(r,"groupId")
            e.same(r,"clockId")
            e.same(f,"iso","timestampNs","exposureNs")
            s.same(e,"ticket","eventId","objectId","bytes","storage")
            s.same(r,"mediaEpoch","calibrationId","groupId")
            s.same(f,"levels","cropOrigin","width","height")
            d.same(s,"nativeSha256")
            d.same(f,"sourceSha256")
            z.same(f,"file","sourceSha256","timestampNs","exposureNs","iso","strideBytes","cropOrigin","validBits")
            require(e["effectiveGain"] == f["effectiveGain"] && z["effectiveGain"]?.takeUnless { it === Unit } == f["effectiveGain"])
            require(e["metadataVerified"] == true && e["writeComplete"] == true)
            require(s["sourceKind"] == "owned-file" && s["linear"] == true)
            val ev = Event(e.long("ticket"),e.uid("eventId"),e.uid("objectId"),s.sha("nativeSha256"),
                f.sha("sourceSha256"),z.sha("activeSha256"))
            require(ev == local.events[i] && (sim || ev.active !in syntheticRasters))
            val bytes = e.long("bytes")
            require(bytes > 0 && f.str("file") == "$i.u16le" && f.str("storage") == "U16LE")
            when (s.str("storage")) {
                "U16LE" -> {
                    s.same(f,"cfa","exifOrientation","strideBytes","validBits")
                    require(ev.original == ev.decoded && bytes == z.long("fileBytes"))
                }
                "NEF" -> require(e.long("nominalNs") > 0 && d.getValue("decoder").obj().isNotEmpty())
                else -> error("storage")
            }
            val levels = f.arr("levels").map { v ->
                DebirFrame.Level(v.obj().real("black").toFloat(),v.obj().real("white").toFloat())
            }
            val frame = DebirFrame(b.groupId,i,ev.decoded,f.long("timestampNs"),f.long("exposureNs"),
                f.int("iso"),f.int("width"),f.int("height"),f.str("cfa"),f.int("exifOrientation"),levels)
            val end = Math.addExact(frame.timestampNs,frame.exposureNs)
            if ("restore" in r || "endNs" in e || "closedAtNs" in e)
                require(e.long("endNs") == end && e.long("closedAtNs") >= end)
            val xy = f.arr("cropOrigin").map { (it as Num).text.toInt() }
            require(xy.size == 2 && xy.all { it >= 0 && it%2 == 0 })
            val seq = if ("nativeSequence" in e) e.long("nativeSequence") else null
            if ("nativeSequence" in s) s.same(e,"nativeSequence")
            val rec = Inbox.Record(b,ev.ticket,ev.event,ev.objectId,frame,xy[0],xy[1],f.int("validBits"),
                f.int("strideBytes"),z.long("fileBytes"),"U16LE",if ("effectiveGain" in f) f.real("effectiveGain") else null,seq)
            val counts = d.arr("levelCounts").map { it.obj() }
            require(counts.map { it.str("channel") } == listOf("R","Gr","Gb","B"))
            require(e.int("shutterId") > 0 && e.int("conversionGainId") > 0)
            Item(rec,ev,f.str("file"),e.int("shutterId"),e.int("conversionGainId"),bytes,
                counts.map { it.int("belowBlack") },counts.map { it.int("atOrAboveWhite") })
        }
        require(ordered.map { it.event.original }.distinct().size == 4)
        require(ordered.map { it.event.active }.distinct().size == 4)
        DebirBurst(ordered.map { it.record.frame })
        if ("restore" in r) {
            val t = r.getValue("restore").obj()
            require(r["timestampUnit"] == "ns" && t.getValue("original") == t.getValue("readback"))
            require(t.long("ticket") > ordered.maxOf { it.event.ticket })
            require(t.long("confirmedAtNs") >= receipt.maxOf { it.long("closedAtNs") })
        }
        require(mb.digest54() == local.manifestSha && pb.digest54() == local.provenanceSha) { "unbound metadata" }
        return Batch(b,local.origin,mode,ordered,rows.map { it.int("index") },phone.sha("activeGroupSha256"),
            local.calibration,if (mode == Inbox.Mode.FIXED) Compensation.FIXED_LINK_ONLY else Compensation.MEASURED_UNCALIBRATED)
    }
}
