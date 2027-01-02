package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

object FinishJson {
    class UnsupportedVersionException(val found: Int) :
        Exception(if (found == FinishRecipe.CURRENT_VERSION || found == JPEG_TONE_WIRE56)
            "配方版本 $found 与 JPEG 光影字段不匹配，请检查配方文件。"
        else "不支持配方版本 $found，当前可读取版本 ${FinishRecipe.CURRENT_VERSION} 和 $JPEG_TONE_WIRE56。")

    private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == optString(key) } ?: fallback

    // Missing fields belong to earlier recipes. A present but unknown
    // discriminator must not silently become NONE or linear development.
    private inline fun <reified T : Enum<T>> JSONObject.colorChoice196(key:String, fallback:T):T {
        if(!has(key))return fallback
        val tag=opt(key)
        return enumValues<T>().firstOrNull { it.name==tag }
            ?: throw IllegalArgumentException("不支持此配方的 $key，请重新选择效果后再出片。")
    }

    private fun JSONObject.number(key: String, fallback: Float, min: Float, max: Float): Float =
        optDouble(key, fallback.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(min, max) ?: fallback

    private fun JSONObject.strings(): Map<String, String> =
        keys().asSequence().filter { opt(it) is String }.associateWith { getString(it) }

    fun fingerprint(recipe: FinishRecipe): String = fingerprintSha256(recipe).take(8)

    internal fun fingerprintSha256(recipe: FinishRecipe): String {
        val color = recipe.color
        val develop = if (color.develop.neutral) DevelopColor() else color.develop
        val fx = color.finishing.let {
            it.copy(midpoint = if (it.vignette == 0f) 50f else it.midpoint,
                feather = if (it.vignette == 0f) 70f else it.feather,
                grainSize = if (it.grain == 0f) 30f else it.grainSize,
                highlightProtection=if(it.vignette>=0f)0f else it.highlightProtection)
        }
        val active = ColorLayer(source = color.source, adjust = color.adjust, crossModel = color.crossModel,
            develop = develop, detail = color.detail, finishing = fx, rawDevelop = color.rawDevelop,
            portrait=color.portrait?.takeIf { it.active },
            reshape=color.reshape,
            skinGuard=color.skinGuard?.takeIf { it.active },
            staticBase=color.staticBase?.takeIf{it.active}?.let{it.copy(path=it.digest.ifBlank{it.path})},
            aes=color.aes?.takeIf{it.active})
        val normalized = when (color.source) {
            ColorSource.NONE -> active
            ColorSource.BUILTIN -> active.copy(filter = color.filter, filterIntensity = color.filterIntensity)
            ColorSource.CUBE -> active.copy(cubePath = color.cubeSha256.ifBlank { color.cubePath })
            ColorSource.NP3 -> active.copy(
                np3 = color.np3?.let { it.copy(path = it.sha256.ifBlank { it.path }, displayName = "") },
                adjust = if (color.np3?.hasCurve == true) color.adjust.copy(brightness = 0f, contrast = 0f)
                    else color.adjust,
            )
        }
        val obj = toJson(recipe.copy(color = normalized))
        obj.remove("meta")
        obj.remove("version")
        return sha256(canonical(obj).toByteArray())
    }

    private fun canonical(value: Any): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") {
            JSONObject.quote(it) + ":" + canonical(value.get(it))
        }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    // Read the v1 envelope without changing stored jobs or their IDs. Any new
    // snapshot uses v2 so earlier readers also select the unified JPEG guide.
    private const val JPEG_TONE_WIRE56 = 2
    private const val JPEG_TONE_TAG = "AUTO_V1"
    fun toJson(value: FinishRecipe): JSONObject = JSONObject().apply {
        require(value.version == FinishRecipe.CURRENT_VERSION)
        put("version", if(value.peopleRevision282!=null) 3 else JPEG_TONE_WIRE56)
        value.peopleRevision282?.let { put("peopleRevision282",it) }
        put("jpegTone", JPEG_TONE_TAG)
        put("color", toJson(value.color))
        put("layout", toJson(value.layout))
        put("marks", toJson(value.marks))
        put("export", toJson(value.export))
        if(value.export.pendingOutput154) put("waitForAutoOutput154", true)
        put("meta", toJson(value.meta))
        if (!value.photoCrop.isIdentity) put("photoCrop", toJson(value.photoCrop))
        if (!value.photoLocal.neutral) put("photoLocal", toJson(value.photoLocal))
        if(value.automaticMasks.isNotEmpty()) put("automaticMasks",toJson(PhotoLocal(masks=value.automaticMasks.map{it.parameters})))
    }

    fun fromJson(obj: JSONObject): FinishRecipe {
        val version = if(obj.has("version"))
            obj.opt("version") as? Int ?: throw UnsupportedVersionException(obj.optInt("version", -1))
        else FinishRecipe.CURRENT_VERSION
        if ((version==3)!=obj.has("peopleRevision282") ||
            (version != FinishRecipe.CURRENT_VERSION && version != JPEG_TONE_WIRE56 && version!=3))
            throw UnsupportedVersionException(version)
        val defaults = FinishRecipe()
        val color = if(obj.has("color")) readColorLayer(obj.getJSONObject("color")) else defaults.color
        if ((version==JPEG_TONE_WIRE56 || version==3)!=obj.has("jpegTone") ||
            (version==JPEG_TONE_WIRE56 && obj.opt("version")!=JPEG_TONE_WIRE56))
            throw UnsupportedVersionException(version)
        if (version == JPEG_TONE_WIRE56 || version==3) {
            require(obj.get("jpegTone") == JPEG_TONE_TAG) { "当前版本不支持此 JPEG 光影算法，请更新后导入。" }
        }
        return FinishRecipe(
            version = FinishRecipe.CURRENT_VERSION,
            peopleRevision282 = if(version==3) obj.opt("peopleRevision282") as? String
                ?: throw IllegalArgumentException("缺少人物档案版本") else null,
            color = color,
            layout = obj.optJSONObject("layout")?.let(::readLayoutLayer) ?: defaults.layout,
            marks = obj.optJSONObject("marks")?.let(::readMarksLayer) ?: defaults.marks,
            export = if(obj.has("waitForAutoOutput154")){
                require(obj.get("waitForAutoOutput154")==true)
                readExportLayer(obj.getJSONObject("export")).copy(pendingOutput154=true)
            } else obj.optJSONObject("export")?.let(::readExportLayer) ?: defaults.export,
            meta = obj.optJSONObject("meta")?.let(::readRecipeMeta) ?: defaults.meta,
            photoCrop = obj.optJSONObject("photoCrop")?.let(::readCrop) ?: defaults.photoCrop,
            photoLocal = obj.optJSONObject("photoLocal")?.let(::readLocal) ?: defaults.photoLocal,
            automaticMasks=obj.optJSONObject("automaticMasks")?.let(::readLocal)?.let { decoded->
                require(decoded.optics.neutral && decoded.repairs.isEmpty())
                decoded.masks.map(::AutoMaskCommand)
            } ?: emptyList(),
        )
    }

    private fun toJson(p:LocalPoint)=JSONArray().put(p.x.toDouble()).put(p.y.toDouble())
    private fun point(v:JSONArray?)=v?.let { LocalPoint(it.getDouble(0).toFloat(),it.getDouble(1).toFloat()) }
    private fun stroke(s:LocalStroke)=JSONObject().put("points",JSONArray(s.points.map(::toJson)))
        .put("radius",s.radius.toDouble()).put("erase",s.erase)
    private fun stroke(s:JSONObject):LocalStroke {
        val a=s.getJSONArray("points"); require(a.length() in 1..256)
        return LocalStroke(List(a.length()){requireNotNull(point(a.getJSONArray(it)))},
            s.number("radius",.045f,.003f,.2f),s.optBoolean("erase"))
    }

    private fun toJson(v:PhotoLocal):JSONObject = JSONObject().apply {
        put("schema",1)
        if(!v.optics.neutral) put("optics",JSONObject().put("distortion",v.optics.distortion.toDouble())
            .put("chromatic",v.optics.chromatic).put("vignette",v.optics.vignette.toDouble()))
        if(v.masks.isNotEmpty()) put("masks",JSONArray(v.masks.map { m -> JSONObject()
            .put("kind",m.kind.name).put("start",toJson(m.start)).put("end",toJson(m.end))
            .put("strokes",JSONArray(m.strokes.map(::stroke))).put("exposure",m.exposure.toDouble())
            .put("feather",m.feather.toDouble()).put("opacity",m.opacity.toDouble()).put("invert",m.invert)
            .put("low",m.low.toDouble()).put("high",m.high.toDouble()).put("falloff",m.falloff.toDouble())
            .put("tolerance",m.tolerance.toDouble()).apply {
                if(!m.enabled)put("enabled",false)
                m.modelTag?.let { put("modelTag",it) }
                listOf("shadows" to m.shadows,"highlights" to m.highlights,"temperature" to m.temperature,
                    "saturation" to m.saturation,"clarity" to m.clarity,"sharpness" to m.sharpness,
                    "contrast" to m.contrast,"whites" to m.whites,"blacks" to m.blacks,"tint" to m.tint,
                    "hue" to m.hue,"texture" to m.texture,"dehaze" to m.dehaze,"denoise" to m.denoise).forEach{(k,v)->
                    if(v!=0f)put(k,v.toDouble())
                }
            }.put("raster",m.raster?.let { JSONObject().put("w",it.w).put("h",it.h).put("data",it.packed) }) }))
        if(v.repairs.isNotEmpty())put("repairs",JSONArray(v.repairs.map { r -> JSONObject()
            .put("kind",r.kind.name).put("stroke",stroke(r.stroke)).put("source",r.source?.let(::toJson))
            .put("feather",r.feather.toDouble()).put("opacity",r.opacity.toDouble()) }))
    }

    private fun readLocal(o:JSONObject):PhotoLocal {
        require(o.getInt("schema")==1){"不支持此局部编辑版本"}
        fun <T> JSONArray?.items(max:Int,read:(JSONObject)->T):List<T> {
            if(this==null)return emptyList()
            require(length()<=max){"局部编辑超出支持范围"}
            return List(length()){read(getJSONObject(it))}
        }
        val optics=o.optJSONObject("optics")?.let { OpticsChoice(it.number("distortion",0f,0f,100f),
            it.optBoolean("chromatic"),it.number("vignette",0f,0f,100f)) } ?: OpticsChoice()
        val masks=o.optJSONArray("masks").items(12) { m ->
            val kind=LocalMaskKind.valueOf(m.getString("kind"))
            val low=m.number("low",50f,0f,100f)
            LocalMask(kind,requireNotNull(point(m.optJSONArray("start"))),requireNotNull(point(m.optJSONArray("end"))),
                m.optJSONArray("strokes").items(64,::stroke),m.number("exposure",0f,-5f,5f),
                m.number("feather",50f,0f,100f),m.number("opacity",100f,0f,100f),m.optBoolean("invert"),
                low,m.number("high",100f,low,100f),m.number("falloff",20f,0f,100f),
                m.optJSONObject("raster")?.let { LocalRaster(it.getInt("w"),it.getInt("h"),it.getString("data")) },
                m.number("tolerance",22f,1f,70f),m.optBoolean("enabled",true),
                m.number("shadows",0f,-100f,100f),m.number("highlights",0f,-100f,100f),
                m.number("temperature",0f,-100f,100f),m.number("saturation",0f,-100f,100f),
                m.number("clarity",0f,-100f,100f),m.number("sharpness",0f,0f,100f),
                m.optString("modelTag").takeIf { it.isNotEmpty() },
                m.number("contrast",0f,-100f,100f),m.number("whites",0f,-100f,100f),m.number("blacks",0f,-100f,100f),
                m.number("tint",0f,-100f,100f),m.number("hue",0f,-100f,100f),m.number("texture",0f,-100f,100f),
                m.number("dehaze",0f,-100f,100f),m.number("denoise",0f,0f,100f))
        }
        val repairs=o.optJSONArray("repairs").items(32) { r -> LocalRepair(LocalRepairKind.valueOf(r.getString("kind")),
            stroke(r.getJSONObject("stroke")),point(r.optJSONArray("source")),
            r.number("feather",50f,0f,100f),r.number("opacity",100f,0f,100f)) }
        return PhotoLocal(optics,masks,repairs)
    }

    private fun toJson(value: PhotoCrop): JSONObject = JSONObject().apply {
        put("schema", 1)
        put("left", value.left.toDouble()); put("top", value.top.toDouble())
        put("right", value.right.toDouble()); put("bottom", value.bottom.toDouble())
        put("turns", value.turns); put("angle", value.straighten.toDouble())
        put("flipX", value.flipX); put("flipY", value.flipY)
        val u=value.perspective
        if(!u.isIdentity) put("perspective",JSONObject().apply {
            put("schema",1);put("constrain",u.constrain)
            put("matrix",JSONArray(u.matrix))
            put("guides",JSONArray().apply {u.guides.forEach {g->
                put(JSONArray(listOf(g.x1.toDouble(),g.y1.toDouble(),g.x2.toDouble(),g.y2.toDouble())))
            }})
        })
    }

    private fun readCrop(o: JSONObject): PhotoCrop {
        require(o.optInt("schema") == 1) { "不支持此裁剪版本" }
        return PhotoCrop(o.number("left", 0f, 0f, 1f), o.number("top", 0f, 0f, 1f),
            o.number("right", 1f, 0f, 1f), o.number("bottom", 1f, 0f, 1f),
            o.optInt("turns").coerceIn(0, 3), o.number("angle", 0f, -45f, 45f),
            o.optBoolean("flipX"), o.optBoolean("flipY"), o.optJSONObject("perspective")?.let { p->
                require(p.optInt("schema")==1) { "不支持此透视版本" }
                val m=p.getJSONArray("matrix")
                require(m.length()==9)
                val matrix=(0..8).map(m::getDouble)
                require(Warp.valid(matrix)!=null)
                val g=p.optJSONArray("guides")
                require((g?.length()?:0)<=4)
                val guides=(0 until (g?.length()?:0)).map { i->
                    val xy=requireNotNull(g).getJSONArray(i)
                    require(xy.length()==4)
                    PerspectiveGuide(xy.getDouble(0).toFloat(),xy.getDouble(1).toFloat(),xy.getDouble(2).toFloat(),xy.getDouble(3).toFloat())
                }
                PhotoPerspective(matrix,guides,p.optBoolean("constrain",true))
            } ?: PhotoPerspective())
    }

    fun toJson(value: RecipeMeta): JSONObject = JSONObject().apply {
        put("displayName", value.displayName)
        put("fingerprint", value.fingerprint)
        put("createdAt", value.createdAt)
    }

    fun readRecipeMeta(obj: JSONObject): RecipeMeta {
        val defaults = RecipeMeta()
        return RecipeMeta(
            displayName = obj.optString("displayName", defaults.displayName),
            fingerprint = obj.optString("fingerprint", defaults.fingerprint),
            createdAt = obj.optLong("createdAt", defaults.createdAt),
        )
    }

    private fun portraitStep(p:PortraitLayer):JSONObject {
        require(!p.combined)
        // A legacy reader must fail closed rather than change the chosen person.
        val schema=if(p.faceStrengths282.isNotEmpty())7 else if(p.projectedMain243) { if(p.anchor183==null)5 else 6 }
            else if(p.anchor183==null)1 else 3
        return JSONObject().put("schema",schema).put("algorithm",p.algorithm)
            .put("revision",p.revision).put("models",p.models).put("strength",p.strength)
            .put("target",p.target.name).apply {
                if(p.nativeTexture)put("nativeTexture",true)
                if(p.selected.isNotEmpty()) {
                    put("source",p.selectedSource)
                    put("selected",JSONArray(p.selected))
                    p.anchor183?.let { put("anchor183",it) }
                    if(schema==7)put("faceStrengths282",JSONArray(p.faceStrengths282))
                }
            }
    }
    private fun readPortraitStep(p:JSONObject):PortraitLayer {
        require(!p.has("minFacePercent") && !p.has("stack")){"请在整个人像组合上设置人脸最小占比"}
        val schema=p.opt("schema")
        val algorithm=p.opt("algorithm") as? String ?: throw IllegalArgumentException("缺少人像效果")
        require(p.opt("revision") is String && p.opt("models") is String && p.opt("strength") is Number &&
            (!p.has("source") || p.opt("source") is String) &&
            (!p.has("nativeTexture") || p.opt("nativeTexture") is Boolean)){"人像参数类型错误"}
        val anchored=schema==3 || schema==6 || schema==7
        require((schema==7)==p.has("faceStrengths282")){"缺少人物独立参数"}
        val levels=if(schema==7) p.getJSONArray("faceStrengths282").let { values ->
            require(values.length() in 1..16)
            List(values.length()){ i ->
                val n=values.opt(i) as? Number ?: throw IllegalArgumentException("人物强度无效")
                require(n.toDouble()>0 && n.toDouble()<=1)
                n.toFloat()
            }
        } else emptyList()
        require(!p.has("steps") && (((schema==1||schema==5)&&!p.has("anchor183")) ||
            (anchored && p.opt("anchor183") is String))){"不支持此人像配方版本"}
        val faces=if(p.has("selected"))p.getJSONArray("selected")else null
        require((faces?.length()?:0)<=16)
        val strength=p.getDouble("strength")
        require(strength in 0.0..1.0 && (strength==0.0 || strength.toFloat()>0f)){"人像效果强度无效"}
        return PortraitLayer(algorithm,p.getString("revision"),p.getString("models"),
            strength.toFloat(),com.nikonlink.portrait.api.Target.valueOf(p.getString("target")),
            p.optString("source"),List(faces?.length()?:0){faces!!.opt(it) as? Int ?: throw IllegalArgumentException("人脸序号无效")},p.optBoolean("nativeTexture",false),
            anchor183=if(anchored)p.getString("anchor183") else null,
            projectedMain243=schema==5||schema==6,faceStrengths282=levels)
    }
    private fun readPortrait(p:JSONObject):PortraitLayer {
        if(p.opt("schema")!=4)return readStack208(p)
        require(p.keys().asSequence().all{it=="schema"||it=="minFacePercent"||it=="stack"}){"人像占比记录混入其他参数"}
        val percent=p.opt("minFacePercent") as? Int ?: throw IllegalArgumentException("人脸最小占比必须为整数")
        require(percent in 0..30){"人脸最小占比必须在 0% 至 30% 之间"}
        return readStack208(p.getJSONObject("stack")).copy(minFacePercent=percent)
    }
    private fun readStack208(p:JSONObject):PortraitLayer {
        if(p.opt("schema")!=2)return readPortraitStep(p)
        require(p.keys().asSequence().all{it=="schema"||it=="steps"}){"不能混合单项和组合人像记录"}
        val a=p.getJSONArray("steps")
        require(a.length() in 2..PortraitLayer.MAX_STEPS282){"人像组合项数无效"}
        val steps=List(a.length()){readPortraitStep(a.getJSONObject(it))}
        require(steps.size<=PortraitLayer.SLOT_COUNT || steps.all { it.personBound282 })
        // Reject corrupt or duplicate slots. Never silently remove the conflicting effect.
        return steps.first().copy(additional=steps.drop(1))
    }

    fun toJson(value: ColorLayer): JSONObject = JSONObject().apply {
        put("source", value.source.name)
        put("filter", value.filter.name)
        put("filterIntensity", value.filterIntensity)
        put("np3", value.np3?.let { toJson(it) })
        put("cubePath", value.cubePath)
        put("cubeSha256", value.cubeSha256)
        put("crossModel", value.crossModel)
        put("adjust", toJson(value.adjust))
        if (value.develop != DevelopColor()) put("develop", toJson(value.develop))
        if (value.rawDevelop != RawDevelopMode.LINEAR) put("rawDevelop",value.rawDevelop.name)
        value.staticBase?.let{a->
            put("staticBase",JSONObject().put("schema",1).put("path",a.path).put("digest",a.digest)
                .put("sourceDigest",a.sourceDigest).put("strength",a.amount).put("scope",a.scope.name)
                .put("migratedDomain",a.migratedDomain).put("retainedRecord",a.retainedRecord))
        }
        value.aes?.let{a->
            // Keep schema 1 byte-identical. Older readers reject schema 2 instead of dropping a layer.
            if(a.isFormer)a.requireSupported()
            if(a.isFormer)put("aes",JSONObject().put("schema",2).put("model",AesLook.LUT_FORMER)
                .put("strength",a.strength))
            else put("aes",JSONObject().put("schema",1).put("style",a.styleId)
                .put("strength",a.strength).put("localStrength",a.localStrength))
        }
        value.reshape?.let { put("reshape48",it) }
        value.skinGuard?.takeIf { it.active }?.let { put("skinGuard",it.toJson()) }
        value.portrait?.takeIf { it.active }?.let { p ->
            val stack=if(!p.combined)portraitStep(p) else
                JSONObject().put("schema",2).put("steps",JSONArray(p.steps.map(::portraitStep)))
            // Keep old hashes and tickets byte-stable. A legacy reader must not ignore
            // the threshold on a new recipe and retouch people the user excluded.
            put("portrait",if(p.minFacePercent==0)stack else JSONObject().put("schema",4)
                .put("minFacePercent",p.minFacePercent).put("stack",stack))
        }
        val detail = value.detail
        if (!detail.neutral) put("detail", JSONObject().put("schema",1)
            .put("dehaze",detail.dehaze).put("clarity",detail.clarity).put("texture",detail.texture)
            .put("sharpness",detail.sharpness).put("denoise",detail.denoise).put("colorNoise",detail.colorNoise))
        val finish = value.finishing
        if (finish != DevelopFinish()) put("finishing", JSONObject().put("schema",1)
            .put("vignette",finish.vignette).put("midpoint",finish.midpoint).put("feather",finish.feather)
            .put("grain",finish.grain).put("grainSize",finish.grainSize).apply{
                if(finish.highlightProtection!=0f)put("highlightProtection",finish.highlightProtection)
                if(finish.bloom!=0f)put("bloom",finish.bloom)
                if(finish.halation!=0f)put("halation",finish.halation)
            })
    }

    // A historical generated LUT may survive as data, never as a callable model.
    // Import it once into the current format. Ambiguous ownership must stay blocked.
    private fun staticLayer196(obj:JSONObject):StaticColorBase? {
        val old=obj.has("adaptive")
        require(!old || !obj.has("staticBase")){"请先选择要保留的底色，不能同时读取新旧底色。"}
        if(!old && !obj.has("staticBase"))return null
        val raw=obj.opt(if(old)"adaptive" else "staticBase")
        val a=raw as? JSONObject
        fun field(key:String)=(a?.opt(key) as? String).orEmpty()
        val path=field("path")
        val digest=field(if(old)"sha" else "digest")
        val source=field(if(old)"photoSha" else "sourceDigest")
        val scope=if(old)when(a?.opt("locked")) {
            null,false->StaticBaseScope.SOURCE
            true->StaticBaseScope.PORTABLE
            else->null
        }else StaticBaseScope.entries.firstOrNull { it.name==field("scope") }
        val strength=(a?.opt("strength") as? Number)?.toDouble()?.takeIf{it in 0.0..1.0}
        val valid=a?.opt("schema")==1 && path.isNotBlank() && StaticColorAssets.digestValid(digest) &&
            scope!=null && (scope==StaticBaseScope.PORTABLE||StaticColorAssets.digestValid(source)) &&
            strength!=null && (if(old) !a.has("scope") && !a.has("migratedDomain")
                else !a.has("locked") && (!a.has("migratedDomain")||a.opt("migratedDomain") is Boolean)) &&
            (!a.has("retainedRecord") || a.opt("retainedRecord") is String)
        val saved=a?.opt("retainedRecord") as? String
        return StaticColorBase(path,digest,source,strength?.toFloat()?:1f,scope?:StaticBaseScope.SOURCE,
            saved?:(raw?.toString()?:"null").takeUnless{valid},old||a?.opt("migratedDomain")==true)
    }

    private fun aesLayer196(obj:JSONObject):AesLook? {
        if(!obj.has("aes"))return null
        val a=obj.getJSONObject("aes")
        val id=a.opt("style") as? String
        fun strength(key:String):Float {
            if(!a.has(key))return 1f
            val value=(a.opt(key) as? Number)?.toDouble()
            require(value!=null && value in 0.0..1.0){"自动调色强度无效"}
            return value.toFloat()
        }
        if(a.opt("schema")==2) {
            require(a.opt("model")==AesLook.LUT_FORMER && !a.has("style") && !a.has("localStrength")){
                "无法识别智能调色模型或参数。"
            }
            return AesLook.former(strength("strength"))
        }
        require(a.opt("schema")==1 && !a.has("model") && id!=null && AesStyle.fromWireId(id)!=null){"此自动调色配方已失效，请重新选择智能调色。"}
        return AesLook(id,strength("strength"),strength("localStrength"))
    }

    fun readColorLayer(obj: JSONObject): ColorLayer {
        require(!obj.has("jpegTone")) { "JPEG 光影版本必须记录在完整配方内，无法识别此色彩层。" }
        val defaults = ColorLayer()
        return ColorLayer(
            source = obj.colorChoice196("source", defaults.source),
            filter = obj.colorChoice196("filter", defaults.filter),
            filterIntensity = obj.number("filterIntensity", defaults.filterIntensity, 0f, 1f),
            np3 = obj.optJSONObject("np3")?.let(::readNp3Ref),
            cubePath = obj.opt("cubePath") as? String,
            cubeSha256 = obj.optString("cubeSha256", defaults.cubeSha256),
            crossModel = obj.optBoolean("crossModel", defaults.crossModel),
            adjust = obj.optJSONObject("adjust")?.let(::readAdjust) ?: defaults.adjust,
            develop = obj.optJSONObject("develop")?.let(::readDevelop) ?: defaults.develop,
            rawDevelop = obj.colorChoice196("rawDevelop",defaults.rawDevelop),
            staticBase=staticLayer196(obj),
            aes=aesLayer196(obj),
            reshape=if(obj.has("reshape48")) (obj.get("reshape48") as? String
                ?: error("塑形参数格式不正确")).also { ReshapeHistory48.decode(it) } else null,
            skinGuard=if(obj.has("skinGuard"))SkinProtection.read(obj.getJSONObject("skinGuard")).takeIf { it.active } else null,
            portrait=if(obj.has("portrait"))readPortrait(requireNotNull(obj.optJSONObject("portrait")){"人像效果记录无效"}) else null,
            detail = obj.optJSONObject("detail")?.let { d ->
                require(d.optInt("schema") == 1) { "不支持此细节版本" }
                fun s(k:String)=d.number(k,0f,-100f,100f)
                fun u(k:String)=d.number(k,0f,0f,100f)
                DevelopDetail(s("dehaze"),s("clarity"),s("texture"),u("sharpness"),u("denoise"),u("colorNoise"))
            } ?: defaults.detail,
            finishing = obj.optJSONObject("finishing")?.let { d ->
                require(d.optInt("schema") == 1) { "不支持此效果版本" }
                DevelopFinish(d.number("vignette",0f,-100f,100f),d.number("midpoint",50f,0f,100f),
                    d.number("feather",70f,0f,100f),d.number("grain",0f,0f,100f),d.number("grainSize",30f,0f,100f),
                    d.number("highlightProtection",0f,0f,100f),d.number("bloom",0f,0f,100f),d.number("halation",0f,0f,100f))
            } ?: defaults.finishing,
        )
    }

    private fun toJson(value: DevelopColor): JSONObject = JSONObject().apply {
        put("schema", 1)
        put("smooth", value.curves.smooth)
        val curves = JSONObject()
        for (c in CurveChannel.entries) if (value.curves[c] != identityCurve)
            curves.put(c.name, JSONArray(value.curves[c].map { JSONArray(listOf(it.x.toDouble(),it.y.toDouble())) }))
        if (curves.length() > 0) put("curves",curves)
        if (value.mixer.any { it != DevelopHsl() })
            put("mixer", JSONArray(value.mixer.map { JSONArray(listOf(it.hue.toDouble(),it.chroma.toDouble(),it.light.toDouble())) }))
        if (value.monochrome) put("monochrome", true)
        if (value.grading != DevelopGrading()) {
            fun values(w:DevelopWheel)=JSONArray(listOf(w.hue.toDouble(),w.strength.toDouble())+
                (if(w.luminance==0f) emptyList() else listOf(w.luminance.toDouble())))
            put("wheels",JSONArray(value.grading.wheels.map(::values)))
            put("balance",value.grading.balance.toDouble())
            if(value.grading.global!=DevelopWheel(0f))put("globalWheel",values(value.grading.global))
            value.grading.blending?.let { put("blending",it.toDouble()) }
        }
    }

    private fun readDevelop(obj: JSONObject): DevelopColor {
        require(obj.optInt("schema") == 1) { "不支持此色彩显影版本" }
        fun v(a: JSONArray,i:Int,default:Float,min:Float,max:Float) =
            a.optDouble(i,default.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(min,max) ?: default
        var curves = DevelopCurves(smooth = obj.optBoolean("smooth",true))
        val modes = obj.optJSONObject("curves")
        for (c in CurveChannel.entries) modes?.optJSONArray(c.name)?.let { array ->
            require(array.length() in 2..64) { "曲线控制点数量无效" }
            val points = List(array.length()) {
                val p = array.getJSONArray(it)
                CurvePoint(v(p,0,0f,0f,1f),v(p,1,0f,0f,1f))
            }
            curves = curves.with(c,points)
        }
        val mixer = obj.optJSONArray("mixer")?.let { items ->
            require(items.length() == 8)
            List(8) { idx ->
                val a=items.getJSONArray(idx)
                DevelopHsl(v(a,0,0f,-100f,100f),v(a,1,0f,-100f,100f),v(a,2,0f,-100f,100f))
            }
        } ?: List(8) { DevelopHsl() }
        var grading = DevelopGrading(balance = obj.number("balance",0f,-100f,100f),
            blending=if(obj.has("blending"))obj.number("blending",50f,0f,100f) else null)
        fun wheel(item:JSONArray,z:DevelopZone)=DevelopWheel(v(item,0,grading[z].hue,0f,360f),
            v(item,1,0f,0f,100f),v(item,2,0f,-100f,100f))
        obj.optJSONArray("wheels")?.let { wheels ->
            require(wheels.length() == 3)
            for (z in DevelopZone.entries.take(3)) grading=grading.with(z,wheel(wheels.getJSONArray(z.ordinal),z))
        }
        obj.optJSONArray("globalWheel")?.let { grading=grading.with(DevelopZone.GLOBAL,wheel(it,DevelopZone.GLOBAL)) }
        return DevelopColor(curves,mixer,obj.optBoolean("monochrome"),grading)
    }

    fun toJson(value: Adjust): JSONObject = JSONObject().apply {
        put("brightness", value.brightness)
        put("contrast", value.contrast)
        put("saturation", value.saturation)
        val a = value.basic
        if (!a.isNeutral) put("basic", JSONObject()
            .put("temperature", a.temperature).put("tint", a.tint).put("ev", a.exposure)
            .put("contrast", a.contrast).put("highlights", a.highlights).put("shadows", a.shadows)
            .put("whites", a.whites).put("blacks", a.blacks).put("saturation", a.saturation)
            .put("vibrance", a.vibrance).put("redGain", a.sample.red).put("greenGain", a.sample.green)
            .put("blueGain", a.sample.blue))
    }

    fun readAdjust(obj: JSONObject): Adjust {
        val defaults = Adjust()
        return Adjust(
            basic = obj.optJSONObject("basic")?.let { a ->
                fun control(key: String) = a.number(key, 0f, -100f, 100f)
                BasicAdjust(control("temperature"), control("tint"), BalanceSample(
                    a.number("redGain", 1f, .125f, 8f), a.number("greenGain", 1f, .125f, 8f),
                    a.number("blueGain", 1f, .125f, 8f)),
                    a.number("ev", 0f, -5f, 5f), control("contrast"), control("highlights"), control("shadows"),
                    control("whites"), control("blacks"), control("saturation"), control("vibrance"))
            } ?: BasicAdjust(),
            brightness = obj.number("brightness", defaults.brightness, -1f, 1f),
            contrast = obj.number("contrast", defaults.contrast, -1f, 1f),
            saturation = obj.number("saturation", defaults.saturation, -1f, 1f),
        )
    }

    fun toJson(value: Np3Ref): JSONObject = JSONObject().apply {
        put("path", value.path)
        put("sha256", value.sha256)
        put("displayName", value.displayName)
        put("hasCurve", value.hasCurve)
    }

    fun readNp3Ref(obj: JSONObject): Np3Ref {
        val defaults = Np3Ref("", "", "", false)
        return Np3Ref(
            path = obj.optString("path", defaults.path),
            sha256 = obj.optString("sha256", defaults.sha256),
            displayName = obj.optString("displayName", defaults.displayName),
            hasCurve = obj.optBoolean("hasCurve", defaults.hasCurve),
        )
    }

    fun toJson(value: LayoutLayer): JSONObject = JSONObject().apply {
        put("formatId", value.formatId)
        put("ratio", value.ratio.name)
        put("tone", value.tone.name)
        put("rounded", value.rounded)
        put("infoLevel", value.infoLevel.name)
        put("privateParams", JSONObject(value.privateParams.toSortedMap()))
    }

    fun readLayoutLayer(obj: JSONObject): LayoutLayer {
        val defaults = LayoutLayer()
        return LayoutLayer(
            formatId = obj.optString("formatId", defaults.formatId),
            ratio = obj.choice("ratio", defaults.ratio),
            tone = obj.choice("tone", defaults.tone),
            rounded = obj.optBoolean("rounded", defaults.rounded),
            infoLevel = obj.choice("infoLevel", defaults.infoLevel),
            privateParams = obj.optJSONObject("privateParams")?.strings().orEmpty(),
        )
    }

    fun toJson(value: MarksLayer): JSONObject = JSONObject().apply {
        put("signature", value.signature?.let { toJson(it) })
        put("watermark", value.watermark?.let { toJson(it) })
        put("stamp", value.stamp?.let { toJson(it) })
        put("exifPlate", value.exifPlate)
    }

    fun readMarksLayer(obj: JSONObject): MarksLayer {
        val defaults = MarksLayer()
        return MarksLayer(
            signature = obj.optJSONObject("signature")?.let(::readSignatureMark),
            watermark = obj.optJSONObject("watermark")?.let(::readWatermarkMark),
            stamp = obj.optJSONObject("stamp")?.let(::readStampMark),
            exifPlate = obj.optBoolean("exifPlate", defaults.exifPlate),
        )
    }

    fun toJson(value: SignatureMark): JSONObject = JSONObject().apply {
        put("text", value.text)
        put("fontId", value.fontId)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("anchor", value.anchor.name)
        put("insetPercent", value.insetPercent)
    }

    fun readSignatureMark(obj: JSONObject): SignatureMark {
        val defaults = SignatureMark()
        return SignatureMark(
            text = obj.optString("text", defaults.text),
            fontId = obj.optString("fontId", defaults.fontId),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            anchor = obj.choice("anchor", defaults.anchor),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
        )
    }

    fun toJson(value: WatermarkMark): JSONObject = JSONObject().apply {
        put("text", value.text)
        put("fontId", value.fontId)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("anchor", value.anchor.name)
        put("insetPercent", value.insetPercent)
        put("shadow", value.shadow)
        put("freeX", value.freeX)
        put("freeY", value.freeY)
    }

    fun readWatermarkMark(obj: JSONObject): WatermarkMark {
        val defaults = WatermarkMark()
        return WatermarkMark(
            text = obj.optString("text", defaults.text),
            fontId = obj.optString("fontId", defaults.fontId),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            anchor = obj.choice("anchor", defaults.anchor),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
            shadow = obj.optBoolean("shadow", defaults.shadow),
            freeX = obj.number("freeX", defaults.freeX, 0f, 1f),
            freeY = obj.number("freeY", defaults.freeY, 0f, 1f),
        )
    }

    fun toJson(value: StampMark): JSONObject = JSONObject().apply {
        put("imageUri", value.imageUri)
        put("anchor", value.anchor.name)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("insetPercent", value.insetPercent)
        put("freeX", value.freeX)
        put("freeY", value.freeY)
    }

    fun readStampMark(obj: JSONObject): StampMark {
        val defaults = StampMark()
        return StampMark(
            imageUri = obj.optString("imageUri", defaults.imageUri),
            anchor = obj.choice("anchor", defaults.anchor),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
            freeX = obj.number("freeX", defaults.freeX, 0f, 1f),
            freeY = obj.number("freeY", defaults.freeY, 0f, 1f),
        )
    }

    fun toJson(value: ExportLayer): JSONObject = JSONObject().apply {
        // Omit the default to preserve the signed recipe and group ID of every old JPEG.
        if(value.format!=StillFormat129.JPEG) put("format",value.format.name)
        put("sizeMode", value.sizeMode.name)
        put("detailMode", value.detailMode.name)
        put("jpegQuality", value.jpegQuality)
        put("stripGps", value.stripGps)
        put("stripSerial", value.stripSerial)
        if (value.toDownloads) put("toDownloads", true)
        if (value.stripCaptureMetadata) put("stripCaptureMetadata", true)
        if(value.ultraHdr){put("ultraHdr",true);if(value.hdrHighlights!=0f)put("hdrHighlights",value.hdrHighlights.toDouble())}
    }

    fun readExportLayer(obj: JSONObject): ExportLayer {
        val defaults = ExportLayer()
        return ExportLayer(
            format = if(!obj.has("format")) defaults.format else when(obj.get("format")) {
                "JPEG" -> StillFormat129.JPEG
                "PNG" -> StillFormat129.PNG
                else -> throw IllegalArgumentException("无法识别导出格式，请重新选择。")
            },
            sizeMode = obj.choice("sizeMode", defaults.sizeMode),
            detailMode = obj.choice("detailMode", defaults.detailMode),
            jpegQuality = obj.optInt("jpegQuality", defaults.jpegQuality).coerceIn(1, 100),
            stripGps = obj.optBoolean("stripGps", defaults.stripGps),
            stripSerial = obj.optBoolean("stripSerial", defaults.stripSerial),
            toDownloads = obj.optBoolean("toDownloads", defaults.toDownloads),
            stripCaptureMetadata = obj.optBoolean("stripCaptureMetadata", defaults.stripCaptureMetadata),
            ultraHdr=obj.optBoolean("ultraHdr"),
            hdrHighlights=obj.number("hdrHighlights",0f,-100f,100f),
        )
    }
}
