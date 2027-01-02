package io.github.jlyon9.dekphone

import android.content.Context
import android.content.res.ColorStateList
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
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.slider.TickVisibilityMode
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.appcompat.R as A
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

    /** An app's name and its switch. [extra] goes between them. */
    fun switchRow(label: String, icon: Drawable, on: Boolean, extra: View?, change: (Boolean) -> Unit): View {
        val switch = MaterialSwitch(context).apply {
            contentDescription = label
            isChecked = on
            setOnCheckedChangeListener { _, checked -> change(checked) }
        }
        val name = TextView(context).apply {
            text = label
            setTextAppearance(resolve(M.attr.textAppearanceBodyLarge))
            setTextColor(color(M.attr.colorOnSurface))
            icon.setBounds(0, 0, dp(40), dp(40))
            setCompoundDrawablesRelative(icon, null, null, null)
            compoundDrawablePadding = dp(16)
            asRow()
            setPadding(dp(20), dp(10), dp(8), dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // The switch has the same name.
            setOnClickListener { switch.toggle() }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(20), 0)
            addView(name, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            extra?.let { addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(12) }) }
            addView(switch)
        }
    }

    /** An app's name on the left and its time left on the right. */
    fun ViewGroup.timeRow(app: String, time: String, color: Int) {
        val row = LinearLayout(context)
        row.text(app).layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        row.text(time, color = color).layoutParams =
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(16) }
        addView(row, below(12))
    }

    fun ViewGroup.settingSwitch(label: Int, on: Boolean, top: Int, change: (Boolean) -> Unit) =
        MaterialSwitch(context).also {
            it.setText(label)
            it.setTextAppearance(resolve(M.attr.textAppearanceBodyLarge))
            it.setTextColor(color(M.attr.colorOnSurface))
            it.isChecked = on
            it.setOnCheckedChangeListener { _, checked -> change(checked) }
            addView(it, below(top))
        }

    /** A small button that shows an app's daily limit. */
    fun limitButton(app: String, minutes: Int, action: () -> Unit): View {
        return MaterialButton(context, null, M.attr.materialButtonTonalStyle).apply {
            text = if (minutes > 0) context.getString(R.string.limit_short, minutes) else context.getString(R.string.no_limit)
            contentDescription = "$app, ${context.getString(R.string.limit_about)}, $text"
            if (minutes == 0) {
                backgroundTintList = ColorStateList.valueOf(color(M.attr.colorSurfaceContainerHighest))
                setTextColor(color(M.attr.colorOnSurfaceVariant))
            }
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { action() }
        }
    }

    /** A large number with a slider under it. Returns the slider. */
    fun ViewGroup.minutesSlider(minutes: Int): Slider {
        val number = text("", M.attr.textAppearanceHeadlineMediumEmphasized, A.attr.colorPrimary, top = 8)
        number.gravity = Gravity.CENTER
        val words = { value: Int ->
            if (value == 0) context.getString(R.string.no_limit) else context.getString(R.string.limit_long, value)
        }
        return Slider(context).also {
            it.valueTo = MAX_LIMIT
            it.stepSize = 5f
            it.tickVisibilityMode = TickVisibilityMode.TICK_VISIBILITY_HIDDEN
            it.labelBehavior = LabelFormatter.LABEL_GONE
            it.contentDescription = context.getString(R.string.limit_about)
            it.setLabelFormatter { value -> words(value.toInt()) }
            it.addOnChangeListener { _, value, _ -> number.text = words(value.toInt()) }
            it.value = minutes.toFloat()
            number.text = words(minutes)
            addView(it, below(16))
            text(context.getString(R.string.limit_help), M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant, top = 8)
                .gravity = Gravity.CENTER
        }
    }

    fun ViewGroup.messageField(label: Int, example: Int, words: String): TextInputEditText {
        val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
        layout.hint = context.getString(label)
        layout.placeholderText = context.getString(example)
        val field = TextInputEditText(layout.context)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.setText(words)
        layout.addView(field)
        addView(layout, below(12))
        return field
    }

    /** A setting with its value under it. */
    fun valueRow(label: Int, value: String, action: () -> Unit): View = column().apply {
        text(context.getString(label))
        text(value, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(72)
        setPadding(dp(20), dp(10), dp(20), dp(10))
        setBackgroundResource(resolve(android.R.attr.selectableItemBackground))
        setOnClickListener { action() }
    }

    /** A setting with a switch, and a description under its name. */
    fun toggleRow(label: Int, about: Int, on: Boolean, change: (Boolean) -> Unit): View {
        val switch = MaterialSwitch(context).apply {
            contentDescription = context.getString(label)
            isChecked = on
            setOnCheckedChangeListener { _, checked -> change(checked) }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            val words = column()
            words.text(context.getString(label)).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            words.text(context.getString(about), M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
            addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(16) })
            addView(switch)
            setBackgroundResource(resolve(android.R.attr.selectableItemBackground))
            setOnClickListener { switch.toggle() }
        }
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

    private companion object {
        const val MAX_LIMIT = 180f
    }
}
