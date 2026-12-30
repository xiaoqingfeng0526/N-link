package com.nikonlink.app.camera.liveview

internal enum class FocusIntent(val move:Boolean,val drive:Boolean) {
    MOVE_ONLY(true,false), DRIVE_ONLY(false,true), MOVE_AND_DRIVE(true,true)
}

internal data class FocusReceipt(val area:LvCmdResult?=null,val drive:LvCmdResult?=null,
    val stale:Boolean=false,val timedOut:Boolean=false) {
    fun accepted(intent:FocusIntent)=!stale&&!timedOut&&(!intent.move||area?.isOk==true)&&(!intent.drive||drive?.isOk==true)
}

internal suspend fun focusTransaction(intent:FocusIntent,current:()->Boolean,move:suspend ()->LvCmdResult,
    settle:suspend ()->Unit,drive:suspend ()->LvCmdResult):FocusReceipt {
    if(!current())return FocusReceipt(stale=true)
    val area=if(intent.move)move()else null
    if(!current())return FocusReceipt(area,stale=true)
    if(!intent.drive||intent.move&&area?.isOk!=true)return FocusReceipt(area)
    if(intent.move)settle()
    if(!current())return FocusReceipt(area,stale=true)
    val sent=drive()
    return FocusReceipt(area,sent,stale=!current())
}
