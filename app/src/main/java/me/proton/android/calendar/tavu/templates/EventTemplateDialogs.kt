package me.proton.android.calendar.tavu.templates

import android.content.Context
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.proton.android.calendar.R

/** TAVU: the dialogs around event templates. */
object EventTemplateDialogs {

    /**
     * Lists the templates; a "/" in a name makes folders that open and close in the same list.
     */
    fun showPicker(context: Context, onPick: (EventTemplate) -> Unit) {
        val templates = EventTemplateStore.all(context)
        if (templates.isEmpty()) {
            Toast.makeText(context, R.string.tavu_template_none, Toast.LENGTH_LONG).show()
            return
        }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: AlertDialog
        fillTree(list, templates, mutableSetOf()) { template ->
            dialog.dismiss()
            onPick(template)
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tavu_template_pick_title)
            .setView(ScrollView(context).apply { addView(list) })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Fills [list] with the templates as a tree: folders first, then templates, alphabetically; a tap
     * on a folder opens or closes it.
     *
     * @param open paths of the open folders (kept by the caller)
     */
    fun fillTree(list: LinearLayout, templates: List<EventTemplate>, open: MutableSet<String>, onPick: (EventTemplate) -> Unit) {
        val context = list.context
        val root = TemplateFolder.of(templates)
        fun render() {
            list.removeAllViews()
            fun addFolder(folder: TemplateFolder, depth: Int) {
                folder.folders.forEach { child ->
                    val isOpen = child.path in open
                    list.addView(row(context, (if (isOpen) "▾  " else "▸  ") + child.name, depth, bold = true) {
                        if (!open.remove(child.path)) open.add(child.path)
                        render()
                    })
                    if (isOpen) addFolder(child, depth + 1)
                }
                folder.templates.forEach { (label, template) ->
                    list.addView(row(context, label, depth, bold = false) { onPick(template) })
                }
            }
            addFolder(root, 0)
        }
        render()
    }

    private fun row(context: Context, text: String, depth: Int, bold: Boolean, onClick: () -> Unit) =
        TextView(context).apply {
            this.text = text
            setTextAppearance(if (bold) R.style.Text_Default_Strong else R.style.Text_Default)
            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            setPadding(context.dp(24) + depth * context.dp(20), context.dp(14), context.dp(24), context.dp(14))
            setOnClickListener { onClick() }
        }

    private fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

/** TAVU: the templates as a tree of folders, from the "/" in their names. */
internal class TemplateFolder(val name: String, val path: String) {

    val folders = mutableListOf<TemplateFolder>()

    /** Shown name (last part) and template. */
    val templates = mutableListOf<Pair<String, EventTemplate>>()

    companion object {

        fun of(templates: List<EventTemplate>): TemplateFolder {
            val root = TemplateFolder("", "")
            templates.forEach { template ->
                val parts = template.name.split("/")
                var folder = root
                parts.dropLast(1).forEach { part ->
                    val path = if (folder.path.isEmpty()) part else folder.path + "/" + part
                    folder = folder.folders.firstOrNull { it.name == part }
                        ?: TemplateFolder(part, path).also { folder.folders.add(it) }
                }
                folder.templates.add(parts.last() to template)
            }
            root.sort()
            return root
        }
    }

    private fun sort() {
        folders.sortBy { it.name.lowercase() }
        templates.sortBy { it.first.lowercase() }
        folders.forEach { it.sort() }
    }
}
