package com.nikonlink.app.capture

internal data class MoviePresentation(
    val body:BodyMovieState=BodyMovieState.UNKNOWN,
    val pending:MovieCommand?=null,
    val acknowledged:MovieCommand?=null,
    val needsReadback:Boolean=false,
) {
    val actualRecording get()=body==BodyMovieState.RECORDING
    val busy get()=pending!=null||needsReadback||body==BodyMovieState.WRITING_CARD
    val offersStop get()=body==BodyMovieState.RECORDING ||
        body==BodyMovieState.UNKNOWN&&acknowledged==MovieCommand.START
    fun status():String = when {
        pending==MovieCommand.START -> "正在发送开始请求"
        pending==MovieCommand.STOP -> "正在发送停止请求"
        body==BodyMovieState.WRITING_CARD -> "机身写卡"
        body==BodyMovieState.RECORDING -> "机身录制中"
        body==BodyMovieState.STOPPED && !needsReadback -> "机身已停止"
        needsReadback -> "发送结果未确认，请在机身核对"
        acknowledged==MovieCommand.START -> "开始请求已接受 · 机身状态未知"
        acknowledged==MovieCommand.STOP -> "停止请求已接受 · 机身状态未知"
        else -> "机身录像状态未知"
    }
    fun actionText() = when {
        busy -> "录像状态待确认"
        offersStop -> "向机身请求停止录像"
        else -> "向机身请求开始录像"
    }
}
