package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * LightCraft 265248c86fa3267709aea45633d0d135331e180c,
 * crates/pipeline/src/colorops.rs:136–139 (wheel), 252–265 (grade).
 * MIT, Copyright (c) 2026 ArtCraft Team and the LightCraft contributors.
 * Android adaptation enters/leaves the shared D65 OKLab domain from linear sRGB;
 * LightCraft enters/leaves it from linear Rec.2020. Existing sRGB gamut policy stays.
 * Recipes that do not use an extended control retain the original Lumen wheel math.
 */
internal class LightCraftGrade(recipe:DevelopGrading,srgbHue:(Double)->Double) {
    private data class Wheel(val a:Double,val b:Double,val l:Double)
    private val wheels=(recipe.wheels+recipe.global).map {
        val angle=srgbHue(it.hue.toDouble())*PI/180
        val sat=it.strength/100.0*.09
        Wheel(sat*cos(angle),sat*sin(angle),it.luminance/100.0*.12)
    }
    private val mid=.5-recipe.balance/100.0*.25
    private val width=.15+(recipe.blending?:50f)/100.0*.5
    private fun smooth(a:Double,b:Double,x:Double):Double {
        val q=((x-a)/(b-a)).coerceIn(0.0,1.0)
        return q*q*(3-2*q)
    }
    internal fun gpuCoefficients():FloatArray = FloatArray(14).also { b ->
        b[0]=mid.toFloat(); b[1]=width.toFloat()
        wheels.forEachIndexed { i,w -> b[2+3*i]=w.l.toFloat();b[3+3*i]=w.a.toFloat();b[4+3*i]=w.b.toFloat() }
    }
    internal fun apply(l:Double,a:Double,b:Double):BasicTone.Lab {
        val shadow=1-smooth(mid-width,mid+width*.25,l)
        val high=smooth(mid-width*.25,mid+width,l)
        val middle=(1-shadow-high).coerceAtLeast(0.0)
        val s=wheels[0];val m=wheels[1];val h=wheels[2];val g=wheels[3]
        return BasicTone.Lab(l+s.l*shadow+m.l*middle+h.l*high+g.l,
            a+s.a*shadow+m.a*middle+h.a*high+g.a,
            b+s.b*shadow+m.b*middle+h.b*high+g.b)
    }
}
