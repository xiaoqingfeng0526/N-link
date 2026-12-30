package org.nlink.portrait

internal fun snapshotPatch199(p:PortraitCore.Patch):PortraitCore.Patch {
    val a=p.face
    val face=Faces.Region(android.graphics.Rect(a.rect),a.alpha.copyOf(),a.conf,a.id)
    face.lostWrinkleSupport53=a.lostWrinkleSupport53
    return PortraitCore.Patch(face,p.delta.copyOf()).also{it.blemishHeads=p.blemishHeads?.copyOf()}
}
