package me.proton.android.calendar.tavu.templates

import android.content.Context
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.EditText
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
        val root = TemplateFolder.of(templates)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val open = mutableSetOf<String>()
        lateinit var dialog: AlertDialog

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
                    list.addView(row(context, label, depth, bold = false) {
                        dialog.dismiss()
                        onPick(template)
                    })
                }
            }
            addFolder(root, 0)
        }
        render()

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tavu_template_pick_title)
            .setView(ScrollView(context).apply { addView(list) })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** All templates by name, to edit, rename or delete them, and export / import. */
    fun showManager(context: Context, actions: ManagerActions) {
        val templates = EventTemplateStore.all(context)
        val names = templates.map { it.name }.toTypedArray()
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tavu_templates)
            .apply {
                if (names.isEmpty()) setMessage(R.string.tavu_template_none)
                else setItems(names) { _, index -> showTemplateActions(context, names[index], actions) }
            }
            .setNeutralButton(R.string.tavu_template_import) { _, _ -> actions.onImport() }
            .setNegativeButton(R.string.tavu_template_export) { _, _ -> actions.onExport() }
            .setPositiveButton(R.string.tavu_template_close, null)
            .show()
        // "Import" and "Export" together on the left, "Close" alone on the right
        val importButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        val exportButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        val bar = importButton?.parent as? ViewGroup ?: return
        if (exportButton?.parent === bar) {
            bar.removeView(exportButton)
            bar.addView(exportButton, bar.indexOfChild(importButton) + 1)
        }
    }

    /** What the template list of the settings can start. */
    interface ManagerActions {
        fun onEdit(name: String)
        fun onExport()
        fun onImport()
    }

    private fun showTemplateActions(context: Context, name: String, actions: ManagerActions) {
        val reopen = { showManager(context, actions) }
        val items = arrayOf(
            context.getString(R.string.tavu_template_edit),
            context.getString(R.string.tavu_template_rename),
            context.getString(R.string.tavu_template_delete)
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> actions.onEdit(name)
                    1 -> showRename(context, name, reopen)
                    else -> MaterialAlertDialogBuilder(context)
                        .setMessage(context.getString(R.string.tavu_template_delete_confirm, name))
                        .setPositiveButton(R.string.tavu_template_delete) { _, _ ->
                            EventTemplateStore.delete(context, name)
                            reopen()
                        }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> reopen() }
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> reopen() }
            .show()
    }

    private fun showRename(context: Context, name: String, done: () -> Unit) {
        val padding = context.dp(20)
        val input = EditText(context).apply {
            setText(name)
            setSelection(text.length)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tavu_template_rename)
            .setView(LinearLayout(context).apply {
                setPadding(padding, context.dp(8), padding, 0)
                addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
            .setPositiveButton(R.string.tavu_template_save_button) { _, _ ->
                val newName = EventTemplate.normaliseName(input.text.toString())
                when {
                    newName.isEmpty() || newName == name -> Unit
                    EventTemplateStore.find(context, newName) != null ->
                        Toast.makeText(context, R.string.tavu_template_name_taken, Toast.LENGTH_LONG).show()
                    else -> EventTemplateStore.rename(context, name, newName)
                }
                done()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
            .show()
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
