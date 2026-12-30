package com.nikonlink.app.shared.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nikonlink.app.R

/** The framework ListView owns click, focus, scrolling and dismissal; the whole row is its target. */
internal fun MaterialAlertDialogBuilder.optionButtons(
    labels: Array<out CharSequence>,
    cancelRow: Boolean = false,
    onSelect: (android.content.DialogInterface, Int) -> Unit,
): MaterialAlertDialogBuilder {
    val rows = object : BaseAdapter() {
        override fun getCount() = labels.size + if (cancelRow) 1 else 0
        override fun getItem(position: Int) = labels.getOrNull(position) ?: "取消"
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? OptionRow ?: OptionRow(parent.context)
            row.bind(getItem(position).toString(), position == labels.size)
            return row
        }
    }
    return setAdapter(rows) { dialog, index ->
        if (index < labels.size) onSelect(dialog, index)
    }
}

internal class OptionRow(context: Context) : FrameLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private val primary = context.getColor(R.color.text_primary)
    private val secondary = context.getColor(R.color.text_secondary)
    private val title = TextView(context).apply {
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(primary)
    }
    private val detail = TextView(context).apply {
        textSize = 13f
        setTextColor(secondary)
        setPadding(0, dp(3), 0, 0)
    }
    private val arrow = TextView(context).apply {
        text = "›"
        textSize = 24f
        setTextColor(secondary)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        setPadding(dp(20), dp(4), dp(20), dp(4))
        val surface = context.getColor(R.color.surface)
        val outline = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(surface)
            setStroke(dp(1), ColorUtils.blendARGB(surface, primary, .52f))
        }
        val row = LinearLayout(context).apply {
            minimumHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 42)),
                outline, null)
            isDuplicateParentStateEnabled = true
        }
        row.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(title, LinearLayout.LayoutParams(-1, -2))
            addView(detail, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(arrow)
        addView(row, LayoutParams(-1, -2))
    }

    fun bind(label: String, cancel: Boolean) {
        title.text = label.substringBefore('\n')
        title.gravity = if (cancel) Gravity.CENTER else Gravity.START
        detail.text = label.substringAfter('\n', "")
        detail.visibility = if (detail.text.isEmpty()) GONE else VISIBLE
        arrow.visibility = if (cancel) GONE else VISIBLE
    }
}
