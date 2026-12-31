package io.github.jlyon9.dekphone

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.R as M

/** Builds the Material views that Dek's screens are made of. */
class Ui(private val context: Context) {
    fun dp(size: Int) = (size * context.resources.displayMetrics.density).toInt()

    fun color(attr: Int) = MaterialColors.getColor(context, attr, "Missing color")

    fun column(padding: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    fun ViewGroup.text(
        words: String,
        style: Int = M.attr.textAppearanceBodyLarge,
        color: Int = M.attr.colorOnSurface,
        top: Int = 0,
    ) = TextView(context).also {
        it.text = words
        it.setTextAppearance(resolve(style))
        it.setTextColor(color(color))
        addView(it, below(top))
    }

    fun ViewGroup.button(
        label: Int,
        style: Int = M.attr.materialButtonStyle,
        top: Int = 16,
        action: () -> Unit,
    ) = MaterialButton(context, null, style).also {
        it.setText(label)
        it.minHeight = dp(56)
        it.setOnClickListener { action() }
        addView(it, below(top))
    }

    fun ViewGroup.card(color: Int, top: Int = 0, fill: LinearLayout.() -> Unit) =
        addView(surface(color, ShapeAppearanceModel().withCornerSize(dp(28).toFloat()), column(24).apply(fill)), below(top))

    /** Rows that share one rounded outline, with a small gap between them. */
    fun ViewGroup.group(rows: List<View>) = rows.forEachIndexed { i, row ->
        val top = dp(if (i == 0) 20 else 4).toFloat()
        val bottom = dp(if (i == rows.lastIndex) 20 else 4).toFloat()
        val shape = ShapeAppearanceModel.builder()
            .setTopLeftCorner(CornerFamily.ROUNDED, top).setTopRightCorner(CornerFamily.ROUNDED, top)
            .setBottomLeftCorner(CornerFamily.ROUNDED, bottom).setBottomRightCorner(CornerFamily.ROUNDED, bottom)
            .build()
        addView(surface(M.attr.colorSurfaceContainer, shape, row), below(if (i == 0) 12 else 2))
    }

    fun switchRow(label: String, icon: Drawable, on: Boolean, change: (Boolean) -> Unit) =
        MaterialSwitch(context).apply {
            text = label
            setTextAppearance(resolve(M.attr.textAppearanceBodyLarge))
            setTextColor(color(M.attr.colorOnSurface))
            icon.setBounds(0, 0, dp(40), dp(40))
            setCompoundDrawablesRelative(icon, null, null, null)
            compoundDrawablePadding = dp(16)
            asRow()
            isChecked = on
            setOnCheckedChangeListener { _, checked -> change(checked) }
        }

    fun actionRow(label: Int, color: Int = M.attr.colorOnSurface, action: () -> Unit) =
        TextView(context).apply {
            setText(label)
            setTextAppearance(resolve(M.attr.textAppearanceBodyLarge))
            setTextColor(color(color))
            asRow()
            setOnClickListener { action() }
        }

    fun dialogFields() = column().apply { setPadding(dp(24), dp(4), dp(24), 0) }

    fun ViewGroup.pinField(label: Int): TextInputEditText {
        val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
        layout.hint = context.getString(label)
        layout.typeface = Typeface.DEFAULT
        val field = TextInputEditText(layout.context)
        field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        field.typeface = Typeface.DEFAULT // Android uses a typewriter font for PINs.
        layout.addView(field)
        addView(layout, below(12))
        return field
    }

    private fun TextView.asRow() {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(64)
        setPadding(dp(20), dp(10), dp(20), dp(10))
        setBackgroundResource(resolve(android.R.attr.selectableItemBackground))
    }

    private fun surface(color: Int, shape: ShapeAppearanceModel, content: View) =
        MaterialCardView(context, null, M.attr.materialCardViewFilledStyle).apply {
            setCardBackgroundColor(color(color))
            shapeAppearanceModel = shape
            addView(content, MATCH_PARENT, WRAP_CONTENT)
        }

    private fun below(top: Int) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun resolve(attr: Int) = TypedValue().also { context.theme.resolveAttribute(attr, it, true) }.resourceId
}
