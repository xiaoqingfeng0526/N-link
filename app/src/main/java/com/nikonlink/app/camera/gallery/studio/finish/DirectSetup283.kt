package com.nikonlink.app.camera.gallery.studio.finish

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Only an explicit tap starts downloads. One worker survives configuration changes. */
internal object DirectSetup283 {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private data class Status(val running:Boolean=false,val message:String="",val percent:Int=0,val done:Boolean=false)
    private val status=MutableStateFlow(Status())
    private var job:Job?=null
    private var deferred=false

    fun firstLaunch(host:ComponentActivity) {
        if(!DirectModels283.enabled || deferred || DirectModels283.complete(host))return
        host.window.decorView.post {
            if(!host.isFinishing && !host.isDestroyed && !DirectModels283.complete(host))show(host)
        }
    }

    fun show(host:ComponentActivity) {
        if(!DirectModels283.enabled || host.isFinishing || host.isDestroyed)return
        val app=host.applicationContext
        val padding=(24*host.resources.displayMetrics.density).toInt()
        val text=TextView(host).apply { textSize=15f }
        val bar=ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal)
        val panel=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(padding,padding/2,padding,padding/2)
            addView(text)
            addView(bar)
        }
        val dialog=AlertDialog.Builder(host).setTitle("准备离线 AI 模型").setView(panel)
            .setPositiveButton("连接并下载",null).setNegativeButton("稍后",null).create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnCancelListener { deferred=true }
        dialog.show()
        val start=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val later=dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        later.setOnClickListener {
            if(status.value.running)job?.cancel()
            deferred=true
            dialog.dismiss()
        }
        start.setOnClickListener {
            if(status.value.done) { dialog.dismiss();return@setOnClickListener }
            if(job?.isCompleted==false)return@setOnClickListener
            status.value=Status(true,"检查已下载的模型")
            job=scope.launch {
                try {
                    DirectModels283.install(app){label,n,total->
                        status.value=Status(true,label,(n*100/total).toInt())
                    }
                    status.value=Status(message="模型已就绪，可离线使用。手动停用的项目保持原状。",done=true)
                }catch(e:CancellationException){
                    status.value=Status(message="已暂停，下次会跳过已校验文件。")
                    throw e
                }catch(e:Exception) {
                    status.value=Status(message=if(e is java.io.IOException && e.message?.contains(" · ")==true)
                        e.message!! else "未能完成安装，请检查网络和可用空间后重试。")
                }
            }
        }
        if(status.value.done)status.value=Status()
        val observer=host.lifecycleScope.launch {
            try {
                status.collect { s ->
                    text.text=when {
                        s.running->s.message+"\n"+s.percent+"%"
                        s.message.isNotEmpty()->s.message
                        else->"将从 GitHub、Hugging Face 和 Google MediaPipe 下载 22 个模型，约 370 MB。请预留 750 MB 空间。\n\n照片不会上传。请遵守各上游模型的使用条款，面部解析限非商业研究。\n\n也可稍后在设置的「AI 模型管理」继续。"
                    }
                    bar.visibility=if(s.running)android.view.View.VISIBLE else android.view.View.GONE
                    bar.progress=s.percent
                    start.isEnabled=!s.running
                    start.text=when {s.done->"完成";s.running->"准备中";s.message.isNotEmpty()->"重试";else->"连接并下载"}
                    later.text=if(s.running)"暂停" else "稍后"
                    later.visibility=if(s.done)android.view.View.GONE else android.view.View.VISIBLE
                    dialog.setCancelable(!s.running)
                }
            }finally{ if(dialog.isShowing)dialog.dismiss() }
        }
        dialog.setOnDismissListener { observer.cancel() }
    }
}
