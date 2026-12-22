package com.alfred.app.access

/** One thing on the screen that Alfred can see, in plain data so it can be described without Android. */
data class ScreenElement(
    val label: String,
    /** button, input, text, image, switch, list or item. */
    val role: String,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    /** For switches and check boxes; null when not applicable. */
    val checked: Boolean? = null,
    val focused: Boolean = false,
)

/** What is on the screen, as text the model reads, plus a fingerprint to tell whether it changed. */
data class ScreenView(val text: String, val fingerprint: Int) {
    val readable: Boolean get() = text.isNotBlank()
}

object ScreenText {
    /** The role word for an Android class name such as android.widget.EditText. */
    fun roleOf(className: String?, editable: Boolean, checkable: Boolean, scrollable: Boolean): String {
        val name = className?.substringAfterLast('.') ?: ""
        return when {
            editable || name.contains("EditText") -> "input"
            checkable || name.contains("Switch") || name.contains("CheckBox") || name.contains("Toggle") -> "switch"
            name.contains("Button") -> "button"
            name.contains("ImageView") || name.contains("Image") -> "image"
            name.contains("RecyclerView") || name.contains("ListView") || name.contains("ScrollView") || scrollable -> "list"
            name.contains("TextView") -> "text"
            else -> "item"
        }
    }

    private fun clean(s: String) = s.replace('\n', ' ').replace('"', '\'').trim().take(80)

    fun line(index: Int, e: ScreenElement): String {
        val flags = ArrayList<String>()
        if (e.clickable) flags.add("tap")
        if (e.editable) flags.add("type")
        if (e.scrollable) flags.add("scroll")
        when (e.checked) {
            true -> flags.add("on")
            false -> flags.add("off")
            null -> Unit
        }
        if (e.focused) flags.add("focused")
        val tail = if (flags.isEmpty()) "" else " (" + flags.joinToString(", ") + ")"
        return "[$index] ${e.role} \"${clean(e.label)}\"$tail"
    }

    /** One line per element, numbered in order, cut off at [maxChars]. */
    fun format(elements: List<ScreenElement>, maxChars: Int = 12_000): ScreenView {
        val sb = StringBuilder()
        for ((i, e) in elements.withIndex()) {
            val line = line(i, e)
            if (sb.length + line.length + 1 > maxChars) {
                sb.append("... (more elements not shown, scroll to reach them)")
                break
            }
            sb.append(line).append('\n')
        }
        val text = sb.toString().trimEnd()
        return ScreenView(text, text.hashCode())
    }
}
