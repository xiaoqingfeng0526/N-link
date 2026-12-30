package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class LumenColorTest {
    private val samples = arrayOf(doubleArrayOf(.8,.22,.12), doubleArrayOf(.08,.9,.1),
        doubleArrayOf(.12,.36,.84),doubleArrayOf(.35,.35,.35),doubleArrayOf(.95,.78,.18))
    private val points=listOf(CurvePoint(0f,0f),CurvePoint(.27f,.11f),CurvePoint(.64f,.82f),CurvePoint(1f,1f))
    private fun match(edit:DevelopColor, reference:List<Triple<Double,Double,Double>>) {
        val f = LumenColor(edit)
        samples.zip(reference).forEach { (rgb,value) ->
            val got=f.pixel(rgb[0],rgb[1],rgb[2])
            assertEquals(value.first,got.r,.0008)
            assertEquals(value.second,got.g,.0008)
            assertEquals(value.third,got.b,.0008)
        }
    }
    @Test fun smoothAndChannelCompositionMatchNumpy() {
        val c=LumenCurve(points,true)
        listOf(.17 to .05963745,.39 to .30041530,.83 to .92733682).forEach { (i,x) -> assertEquals(x,c.value(i),.000003) }
        val masks=DevelopCurves(master=points,red=listOf(CurvePoint(0f,0f),CurvePoint(.6f,.42f),CurvePoint(1f,1f)))
        match(DevelopColor(curves=masks),listOf(Triple(.86888760,.08157262,.04169751),Triple(.01963598,.95584148,.03508086),
            Triple(.02846921,.23599024,.93150330),Triple(.13820240,.21644703,.21644703),Triple(.96565908,.90522385,.06362498)))
    }
    @Test fun eightColorHslAndTonedMonochromeMatchNumpyAcrossGamutCorners() {
        val m=DevelopColor().with(MixerColor.RED,DevelopHsl(56f,30f,-24f))
            .with(MixerColor.ORANGE,DevelopHsl(-42f,28f,18f)).with(MixerColor.CYAN,DevelopHsl(-82f,-63f,15f))
        match(m,listOf(Triple(.64863640,.28044674,0.0),Triple(.11606403,.89944029,.09925472),Triple(.09953184,.36707422,.83302361),
            Triple(.35000005,.34999993,.34999999),Triple(.99999994,.76254350,.31807396)))
        val grade=DevelopGrading(DevelopWheel(218f,44f),DevelopWheel(42f,21f),DevelopWheel(322f,37f),22f)
        match(m.copy(monochrome=true,grading=grade),listOf(Triple(.43619055,.39460802,.40318587),Triple(.79091901,.72718018,.74372947),
            Triple(.43386623,.39260405,.40121010),Triple(.37304264,.34046498,.35026920),Triple(.86714387,.80990154,.82814479)))
    }
}