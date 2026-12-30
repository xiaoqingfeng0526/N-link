package com.nikonlink.app.ui.component

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup.LayoutParams
import androidx.activity.ComponentDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import top.yukonga.miuix.kmp.basic.Surface as MiSurface
import top.yukonga.miuix.kmp.basic.Text as MiText
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiProgress
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiSpinner
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults as MiProgressDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.nikonlink.app.R
import com.nikonlink.app.ui.theme.NLinkTheme

internal fun showBackgroundAccess(context: Context, enable: Boolean, confirm: () -> Unit, dismissed: () -> Unit = {}) {
    val dialog = ComponentDialog(context)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        setDimAmount(.26f)
    }
    dialog.setContentView(ComposeView(context).apply {
        setContent { NLinkTheme {
            BackgroundAccessPanel(enable, dialog::dismiss) {
                dialog.dismiss()
                confirm()
            }
        } }
    })
    dialog.setCanceledOnTouchOutside(true)
    dialog.setOnDismissListener { dismissed() }
    dialog.show()
    dialog.window?.setLayout(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
}

@Composable
internal fun BackgroundAccessPanel(enable: Boolean, cancel: () -> Unit, confirm: () -> Unit) {
    val c = NLinkTheme.colors
    FieldDialogSurface(Modifier.padding(16.dp).widthIn(max=404.dp).fillMaxWidth().fieldEnter()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
            Icon(painterResource(R.drawable.ic_nav_processing), null,
                Modifier.size(46.dp).background(c.surfaceSunken, CircleShape).padding(10.dp), tint=MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(14.dp))
            FieldDialogTitle(if (enable) "允许后台运行" else "关闭后台运行")
            Spacer(Modifier.height(10.dp))
            MiText(if (enable) "息屏或切换应用后，N-Link 需要在后台保持相机连接，才能继续下载照片。"
                else "请在系统电池设置中找到 N-Link，取消「不优化」或「无限制」。",
                style=MaterialTheme.typography.bodyMedium, fontSize=15.sp, lineHeight=23.sp, color=MaterialTheme.colorScheme.onSurfaceVariant)
            if (enable) Text("暂不开启也可以。以后可在「设置 › 通用设置 › 后台运行」中更改。",
                Modifier.padding(top=8.dp), fontSize=13.sp, lineHeight=20.sp, color=MaterialTheme.colorScheme.onSurface.copy(alpha=.64f))
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                NLinkTonalButton(cancel,Modifier.weight(1f)) { Text(if (enable) "暂不" else "取消") }
                NLinkPrimaryButton(confirm,Modifier.weight(1f)) { Text("去设置") }
            }
        }
    }
}

/** Retain the caller's Android window, lifecycle and gesture ownership. */
@Composable
internal fun FieldDialogSurface(
    modifier:Modifier=Modifier,
    shape:Shape=RoundedCornerShape(30.dp),
    color:Color=MaterialTheme.colorScheme.surfaceContainerLow,
    content:@Composable ()->Unit,
) {
    MiSurface(modifier=modifier,shape=shape,color=color) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,content=content)
    }
}

@Composable
internal fun FieldDialogTitle(label:String, modifier:Modifier=Modifier) {
    MiText(label,modifier,color=MaterialTheme.colorScheme.onSurface,
        style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,
        maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable
internal fun FieldLineProgress(
    modifier:Modifier=Modifier,progress:(()->Float)?=null,
    color:Color=MaterialTheme.colorScheme.primary,trackColor:Color=MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val amount=progress?.invoke()?.takeIf { it.isFinite() }?.coerceIn(0f,1f)
    MiProgress(progress=amount,height=4.dp,
        modifier=if(amount==null) modifier.progressSemantics() else modifier.progressSemantics(amount),
        colors=MiProgressDefaults.progressIndicatorColors(foregroundColor=color,backgroundColor=trackColor))
}

@Composable
internal fun FieldRoundProgress(
    modifier:Modifier=Modifier,progress:(()->Float)?=null,strokeWidth:Dp=2.dp,
    color:Color=MaterialTheme.colorScheme.primary,trackColor:Color=MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val amount=progress?.invoke()?.takeIf { it.isFinite() }?.coerceIn(0f,1f)
    MiSpinner(progress=amount,strokeWidth=strokeWidth,
        modifier=if(amount==null) modifier.progressSemantics() else modifier.progressSemantics(amount),
        colors=MiProgressDefaults.progressIndicatorColors(foregroundColor=color,backgroundColor=trackColor))
}
