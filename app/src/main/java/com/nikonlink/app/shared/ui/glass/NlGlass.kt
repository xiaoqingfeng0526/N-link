package com.nikonlink.app.shared.ui.glass

import android.app.Dialog
import android.content.Context
import android.view.View
import android.view.Window
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nikonlink.app.R

/**
 * 弹窗与 BottomSheet 统一入口（P2-6 已移除玻璃渲染器，统一使用标准 Material 3 主题弹窗）。
 */
object NlGlass {

    fun dialog(context: Context): MaterialAlertDialogBuilder =
        MaterialAlertDialogBuilder(context, R.style.NlDialog)

    /** Keep destructive and cancel actions separated, also when the button bar stacks. */
    fun spaceDeleteActions(dialog: androidx.appcompat.app.AlertDialog) {
        val positive = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE) ?: return
        val negative = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE) ?: return
        val gap = (12 * positive.resources.displayMetrics.density + .5f).toInt()
        val params = positive.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return
        params.marginStart = maxOf(gap, params.marginStart)
        positive.layoutParams = params
        val bar = negative.parent as? android.widget.LinearLayout ?: return
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val vertical = bar.orientation == android.widget.LinearLayout.VERTICAL
            val desired = if (vertical) gap else 0
            if (params.bottomMargin != desired) {
                params.bottomMargin = desired
                positive.layoutParams = params
            }
        }
    }

    fun sheet(context: Context): BottomSheetDialog {
        val sheet = BottomSheetDialog(context)
        sheet.setOnShowListener {
            val panel = sheet.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet,
            ) ?: return@setOnShowListener
            panel.setBackgroundColor(ContextCompat.getColor(context, R.color.surface))
        }
        return sheet
    }

    fun applyTo(dialog: Dialog): Dialog = dialog

    @Suppress("UNUSED_PARAMETER")
    fun applyBlurBehind(window: Window?, context: Context): Boolean = false
}
