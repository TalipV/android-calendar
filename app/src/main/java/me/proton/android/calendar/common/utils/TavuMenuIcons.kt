package me.proton.android.calendar.common.utils

import android.content.Context
import android.content.res.ColorStateList
import android.view.MenuItem
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.MenuItemCompat
import me.proton.android.calendar.R
import me.proton.android.calendar.common.utils.AndroidUtils.getColorFromAttr

/**
 * TAVU: every popup menu shows an icon in front of each entry, tinted like the menu text (so dark and
 * light icons both fit the theme).
 */
fun MenuItem.tavuIcon(context: Context, @DrawableRes icon: Int): MenuItem {
    setIcon(ContextCompat.getDrawable(context, icon))
    MenuItemCompat.setIconTintList(this, ColorStateList.valueOf(context.getColorFromAttr(R.attr.proton_text_norm)))
    return this
}

/** TAVU: shows the icons set with [tavuIcon] (popup menus hide them by default). */
fun PopupMenu.tavuShowIcons(): PopupMenu {
    setForceShowIcon(true)
    return this
}
