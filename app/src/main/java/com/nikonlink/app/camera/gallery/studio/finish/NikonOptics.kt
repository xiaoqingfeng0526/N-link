package com.nikonlink.app.camera.gallery.studio.finish

import android.content.res.AssetManager
import androidx.exifinterface.media.ExifInterface
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.math.*

data class OpticsChoice(val distortion:Float=0f,val chromatic:Boolean=false,val vignette:Float=0f) {
    init { require(distortion.isFinite()&&distortion in 0f..100f && vignette.isFinite()&&vignette in 0f..100f) }
    val neutral get()=distortion==0f&&!chromatic&&vignette==0f
}

internal data class OpticsCalibration(val maker:String,val model:String,val focal:Double,
    val aperture:Double?,val crop:Double,val cx:Double,val cy:Double,
    val distortion:List<Double>?,val chromatic:List<List<Double>>?,val vignette:List<Double>?) {
    val label get()=maker+" "+model
}

internal data class OpticsFacts(val maker:String,val body:String,val lens:String,val focal:Double?,val aperture:Double?,
                                val subjectDistance:Double?) {
    companion object {
        fun read(exif:ExifInterface?) = exif?.let { x ->
            fun text(k:String)=x.getAttribute(k).orEmpty().trim()
            fun number(k:String)=x.getAttributeDouble(k,0.0).takeIf { it.isFinite() && it>0 }
            OpticsFacts(text(ExifInterface.TAG_MAKE),text(ExifInterface.TAG_MODEL),
                text(ExifInterface.TAG_LENS_MODEL),number(ExifInterface.TAG_FOCAL_LENGTH),
                number(ExifInterface.TAG_F_NUMBER),number(ExifInterface.TAG_SUBJECT_DISTANCE))
        }
    }
}

/** Nikon subset of the database LumenRAW ships; tables remain attributed under Lensfun CC BY-SA 3.0. */
internal object NikonOptics {
    @Volatile private var manager:AssetManager?=null
    @Volatile private var db:Database?=null
    @Synchronized fun register(assets:AssetManager) {
        if(manager!==assets){manager=assets;db=null}
    }
    private val names=listOf("mil-nikon.xml","slr-nikon.xml","compact-nikon.xml")
    private fun compact(s:String)=s.lowercase(Locale.ROOT).filter { it in 'a'..'z'||it in '0'..'9' }
    private fun nikon(s:String)=compact(s).startsWith("nikon")
    private fun body(s:String)=compact(s).removePrefix("nikon")
    private fun lens(s:String)=compact(s).removePrefix("nikon")
    private fun Element.children(name:String):List<Element> {
        val n=childNodes
        return List(n.length){n.item(it)}.mapNotNull{it as? Element}.filter{it.tagName==name}
    }
    private fun Element.content(name:String)=children(name).firstOrNull()?.textContent?.trim().orEmpty()
    private fun Element.attribute(name:String,default:Double?=null)=getAttribute(name).toDoubleOrNull()?.takeIf { it.isFinite() } ?: default
    private data class Camera(val body:String,val mount:String,val crop:Double)
    private data class Entry(val f:Double,val kind:String,val values:List<Double>)
    private data class Vignette(val f:Double,val aperture:Double,val distance:Double,val v:List<Double>)
    private data class Lens(val maker:String,val model:String,val modelAliases:Set<String>,val mounts:Set<String>,val crop:Double,
        val aspect:Double,val cx:Double,val cy:Double,val distortion:List<Entry>,val chromatic:List<Entry>,val vignette:List<Vignette>,
        val minF:Double,val maxF:Double)
    private data class Database(val cameras:List<Camera>,val lenses:List<Lens>,val mounts:Map<String,Set<String>>)

    @Synchronized private fun load():Database? {
        db?.let { return it }
        val assets=manager ?: return null
        return parse { assets.open("lumen/lensfun/"+it) }.also { db=it }
    }
    private fun parse(open:(String)->java.io.InputStream):Database {
        val maker=DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences=false }
        val cameras=ArrayList<Camera>(); val lenses=ArrayList<Lens>(); val mounts=HashMap<String,Set<String>>()
        for(file in names) open(file).use { input ->
            val xml=input.bufferedReader(Charsets.UTF_8).readText()
                .removePrefix("<!DOCTYPE lensdatabase SYSTEM \"lensfun-database.dtd\">")
            // Shipped source is pinned; never resolve an external DTD (also works on Android's DOM).
            require(!xml.contains("<!DOCTYPE",true)&&!xml.contains("<!ENTITY",true))
            val root=maker.newDocumentBuilder().parse(xml.byteInputStream()).documentElement
            root.children("mount").forEach { m ->
                val name=m.content("name")
                if(name.isNotBlank()) mounts[name]=(mounts[name] ?: emptySet()) + m.children("compat").map{it.textContent.trim()}
            }
            for(cam in root.children("camera")) {
                if(!nikon(cam.content("maker"))) continue
                val mount=cam.content("mount")
                val crop=cam.content("cropfactor").toDoubleOrNull()?.takeIf{it in .5..10.0} ?: continue
                cam.children("model").forEach { cameras.add(Camera(body(it.textContent.trim()),mount,crop)) }
            }
            for(x in root.children("lens")) {
                val makerName=x.content("maker")
                val main=x.content("model")
                if(main.isEmpty()||makerName.isEmpty())continue
                if(x.content("type").let {it.isNotBlank()&&it!="rectilinear"}) continue
                val cal=x.children("calibration").firstOrNull() ?: continue
                val mount=x.children("mount").map{it.textContent.trim()}.toSet()
                val crop=x.content("cropfactor").toDoubleOrNull()?.takeIf{it in .5..10.0} ?: continue
                val aspect=textAspect(x.content("aspect-ratio"))
                val center=x.children("center").firstOrNull()
                val distortion=cal.children("distortion").mapNotNull { d ->
                    val f=d.attribute("focal")?.takeIf{it>0} ?: return@mapNotNull null
                    val model=d.getAttribute("model")
                    val keys=when(model){"poly3"->listOf("k1");"poly5"->listOf("k1","k2");"ptlens"->listOf("a","b","c");else->return@mapNotNull null}
                    Entry(f,model,keys.map{d.attribute(it,0.0)!!})
                }.sortedBy{it.f}
                val chromatic=cal.children("tca").mapNotNull { d ->
                    val f=d.attribute("focal")?.takeIf{it>0} ?: return@mapNotNull null
                    val model=d.getAttribute("model")
                    val v=when(model){
                        "linear"->listOf(d.attribute("kr",1.0)!!,d.attribute("kb",1.0)!!,0.0,0.0,0.0,0.0)
                        "poly3"->listOf("vr","vb","cr","cb","br","bb").mapIndexed { i,k ->d.attribute(k,if(i<2)1.0 else 0.0)!!}
                        else->return@mapNotNull null
                    }
                    Entry(f,"poly3",v)
                }.sortedBy{it.f}
                val vig=cal.children("vignetting").mapNotNull { d ->
                    if(d.getAttribute("model")!="pa") return@mapNotNull null
                    val f=d.attribute("focal")?.takeIf{it>0} ?: return@mapNotNull null
                    val a=d.attribute("aperture")?.takeIf{it>0} ?: return@mapNotNull null
                    val distance=d.attribute("distance")?.takeIf{it>0} ?: 1000.0
                    Vignette(f,a,distance,listOf("k1","k2","k3").map{d.attribute(it,0.0)!!})
                }
                val f=distortion.map{it.f}+chromatic.map{it.f}+vig.map{it.f}
                if(f.isEmpty()) continue
                val focal=x.children("focal").firstOrNull()
                val low=focal?.attribute("min") ?: focal?.attribute("value") ?: f.min()
                val high=focal?.attribute("max") ?: focal?.attribute("value") ?: f.max()
                lenses.add(Lens(makerName,main,x.children("model").map{lens(it.textContent)}.toSet(),mount,
                    crop,aspect,center?.attribute("x",0.0) ?: 0.0,center?.attribute("y",0.0) ?: 0.0,
                    distortion,chromatic,vig,low,high))
            }
        }
        return Database(cameras,lenses,mounts)
    }
    private fun textAspect(s:String):Double {
        val a=s.split(':')
        if(a.size==2) {
            val x=a[0].toDoubleOrNull();val y=a[1].toDoubleOrNull()
            if(x!=null&&y!=null&&x>0&&y>0) return max(x,y)/min(x,y)
        }
        return s.toDoubleOrNull()?.takeIf{it in 1.0..4.0} ?: 1.5
    }
    private fun interpolate(entries:List<Entry>,f:Double,scaled:(Int)->Boolean):Pair<String,List<Double>>? {
        if(entries.isEmpty()) return null
        val kind=entries.first().kind
        val x=entries.filter{it.kind==kind}.distinctBy{it.f}
        val size=x.first().values.size
        val out=List(size){ j ->
            fun v(i:Int)=x[i].values[j]*(if(scaled(j)) x[i].f else 1.0)
            val y=when {
                f<=x.first().f->v(0)
                f>=x.last().f->v(x.lastIndex)
                else->{
                    val i=x.indexOfLast { it.f<=f }
                    val a=v(i);val b=v(i+1)
                    val m0=if(i>0)(b-v(i-1))/2 else b-a
                    val m1=if(i+2<x.size)(v(i+2)-a)/2 else b-a
                    val t=(f-x[i].f)/(x[i+1].f-x[i].f);val t2=t*t;val t3=t2*t
                    (2*t3-3*t2+1)*a+(t3-2*t2+t)*m0+(-2*t3+3*t2)*b+(t3-t2)*m1
                }
            }
            y/(if(scaled(j)) f else 1.0)
        }
        return kind to out
    }
    fun find(facts:OpticsFacts?):OpticsCalibration? {
        if(facts==null||!nikon(facts.maker)||facts.body.isBlank()||facts.lens.isBlank())return null
        return find(facts,runCatching { load() }.getOrNull() ?: return null)
    }
    internal fun verifyBundled(facts:OpticsFacts,open:(String)->java.io.InputStream):OpticsCalibration? =
        find(facts,parse(open))
    private fun find(facts:OpticsFacts,d:Database):OpticsCalibration? {
        if(!nikon(facts.maker))return null
        val cam=d.cameras.filter{it.body==body(facts.body)}.distinct().singleOrNull() ?: return null
        val accepted=(d.mounts[cam.mount] ?: emptySet())+cam.mount
        val calibrated=d.lenses.filter{lens(facts.lens) in it.modelAliases&&it.mounts.any{m->m in accepted}}
            .singleOrNull() ?: return null
        if(cam.crop/calibrated.crop<.96)return null
        val f=facts.focal ?: calibrated.minF.takeIf { abs(calibrated.minF-calibrated.maxF)<=1e-3*it } ?: return null
        if(f<calibrated.minF*.96||f>calibrated.maxF*1.04)return null
        val k=calibrated.crop*hypot(calibrated.aspect,1.0)/cam.crop
        val q=calibrated.crop/cam.crop
        val distortion=interpolate(calibrated.distortion,f){true}?.let { (mode,v) ->
            if(mode=="poly5") listOf(0.0,v[0]*k*k,0.0,v[1]*k.pow(4))
            else {
                val a=if(mode=="ptlens")v[0] else 0.0
                val b=if(mode=="ptlens")v[1] else v[0]
                val c=if(mode=="ptlens")v[2] else 0.0
                val d0=1-a-b-c
                if(abs(d0)>.2)listOf(c*k/d0.pow(2),b*k*k/d0.pow(3),a*k.pow(3)/d0.pow(4),0.0) else null
            }
        }
        val tca=interpolate(calibrated.chromatic,f){it>1}?.second?.let {
            listOf(listOf(it[0],it[2]*k,it[4]*k*k),listOf(it[1],it[3]*k,it[5]*k*k))
        }
        val a=facts.aperture
        val targetDistance=facts.subjectDistance ?: 1000.0
        var nearest=Double.POSITIVE_INFINITY
        var denominator=0.0
        val v=DoubleArray(3)
        if(a!=null) for(vi in calibrated.vignette) {
            val f0=if(calibrated.minF==calibrated.maxF)0.0 else (vi.f-f)/(calibrated.maxF-calibrated.minF)
            val aperture=4/vi.aperture-4/a
            val distance=.1/vi.distance-.1/targetDistance
            val gap=sqrt(f0*f0+aperture*aperture+distance*distance)
            if(gap<1e-4) {
                nearest=0.0;denominator=1.0
                for(i in 0..2) v[i]=vi.v[i]
                break
            }
            nearest=min(nearest,gap)
            val wt=gap.pow(-3.5)
            denominator+=wt
            for(i in 0..2) v[i]+=vi.v[i]*wt
        }
        val vignette=if(nearest<=1&&denominator>0) List(3){v[it]/denominator*q.pow(2+2*it)} else null
        if(distortion==null&&tca==null&&vignette==null)return null
        return OpticsCalibration(calibrated.maker,calibrated.model,f,a,cam.crop,calibrated.cx,calibrated.cy,distortion,tca,vignette)
    }
}