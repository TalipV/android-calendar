package me.proton.android.calendar.tavu.templates

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.appcompat.widget.TooltipCompat
import androidx.navigation.fragment.findNavController
import dagger.hilt.android.AndroidEntryPoint
import me.proton.android.calendar.R
import me.proton.android.calendar.common.Navigation
import me.proton.android.calendar.databinding.TavuFragmentEventTemplatesBinding
import me.proton.android.calendar.presentation.main.fragment.BaseDialogFragment
import me.proton.android.calendar.common.utils.tavuIcon
import me.proton.android.calendar.common.utils.tavuShowIcons

/**
 * TAVU: "Event templates" page of the settings: all templates (folders from "/" open and close in
 * the list); a tap opens the template editor. The "..." menu imports and exports them as a file.
 */
@AndroidEntryPoint
class EventTemplatesFragment : BaseDialogFragment<TavuFragmentEventTemplatesBinding>() {

    override val TAG = "TavuEventTemplatesFragment"
    override val layoutResourceId = R.layout.tavu_fragment_event_templates
    override val navigateUp = false
    override val isScrollable = false

    private val openFolders = mutableSetOf<String>()

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@registerForActivityResult
        val context = context ?: return@registerForActivityResult
        val written = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(EventTemplateStore.export(context).toByteArray()) }
        }.isSuccess
        Toast.makeText(context, if (written) R.string.tavu_template_exported else R.string.tavu_template_file_error, Toast.LENGTH_LONG).show()
    }

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        val context = context ?: return@registerForActivityResult
        val count = runCatching {
            context.contentResolver.openInputStream(uri)?.use { EventTemplateStore.import(context, it.readBytes().decodeToString()) }
        }.getOrNull()
        if (count == null) {
            Toast.makeText(context, R.string.tavu_template_file_error, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, resources.getQuantityString(R.plurals.tavu_template_imported, count, count), Toast.LENGTH_LONG).show()
            if (view != null) showList()
        }
    }

    override fun getViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
        TavuFragmentEventTemplatesBinding.inflate(inflater, container, false)

    override fun onToolbarCreated(toolbar: Toolbar) {
        toolbar.findViewById<TextView>(R.id.dialog_toolbar_title).text = getString(R.string.tavu_templates)
        val menuButton = layoutInflater.inflate(R.layout.toolbar_action_button, dialogToolbarContent, false)
        with(menuButton.findViewById<ImageButton>(R.id.imageButton)) {
            setImageResource(R.drawable.ic_proton_three_dots_vertical)
            contentDescription = getString(R.string.tavu_templates_more)
            TooltipCompat.setTooltipText(menuButton, contentDescription)
        }
        menuButton.setOnClickListener { anchor ->
            PopupMenu(requireContext(), anchor).apply {
                menu.add(Menu.NONE, MENU_IMPORT, 0, R.string.tavu_template_import).tavuIcon(requireContext(), R.drawable.tavu_ic_import)
                menu.add(Menu.NONE, MENU_EXPORT, 1, R.string.tavu_template_export).tavuIcon(requireContext(), R.drawable.tavu_ic_export)
                tavuShowIcons()
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        MENU_IMPORT -> importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                        else -> exportFile.launch("calendar-templates.json")
                    }
                    true
                }
            }.show()
        }
        toolbar.findViewById<ViewGroup>(R.id.dialog_toolbar_content).addView(menuButton)
    }

    override fun onBackPressedCustom() {
        close()
    }

    override fun onNavigationIconClicked(): Boolean {
        close()
        return true
    }

    private fun close() {
        if (!findNavController().navigateUp()) dismiss()
    }

    override fun onResume() {
        super.onResume()
        showList() // also after the template editor
    }

    private fun showList() {
        val templates = EventTemplateStore.all(requireContext())
        binding.textEmpty.visibility = if (templates.isEmpty()) View.VISIBLE else View.GONE
        EventTemplateDialogs.fillTree(binding.listTemplates, templates, openFolders) { template ->
            findNavController().navigate(Navigation.Deeplink.toTemplateEdit(template.name))
        }
    }

    private companion object {

        const val MENU_IMPORT = 1
        const val MENU_EXPORT = 2
    }
}
