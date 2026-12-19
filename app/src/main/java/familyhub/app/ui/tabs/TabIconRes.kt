package familyhub.app.ui.tabs

import androidx.annotation.DrawableRes
import familyhub.app.R

/**
 * The icon of a module's tab: the lucide icon `fh:docs/snippets/tab-icons.json` names for each of the contract's icon names
 * (`contract.TabIcons`), as a vector drawable made by `tools/lucide2android.py`. A name a newer hub sends, which this app
 * does not know, is drawn as the neutral module icon. A test keeps this table equal to the contract's list.
 */
object TabIconRes {
    /** The icon of a tab whose name this app does not know (the iOS `rectangle.grid.1x2`). */
    @DrawableRes
    val UNKNOWN: Int = R.drawable.ic_tab_module

    /** Name → drawable, for every name of the contract. */
    val drawables: Map<String, Int> = mapOf(
        "airplane" to R.drawable.ic_lucide_airplane,
        "alarm" to R.drawable.ic_lucide_alarm,
        "banknote" to R.drawable.ic_lucide_banknote,
        "bell" to R.drawable.ic_lucide_bell,
        "bolt" to R.drawable.ic_lucide_bolt,
        "book" to R.drawable.ic_lucide_book,
        "calendar" to R.drawable.ic_lucide_calendar,
        "car" to R.drawable.ic_lucide_car,
        "cart" to R.drawable.ic_lucide_cart,
        "chart" to R.drawable.ic_lucide_chart,
        "checklist" to R.drawable.ic_lucide_checklist,
        "clock" to R.drawable.ic_lucide_clock,
        "creditcard" to R.drawable.ic_lucide_creditcard,
        "doc" to R.drawable.ic_lucide_doc,
        "dumbbell" to R.drawable.ic_lucide_dumbbell,
        "folder" to R.drawable.ic_lucide_folder,
        "fork" to R.drawable.ic_lucide_fork,
        "gear" to R.drawable.ic_lucide_gear,
        "heart" to R.drawable.ic_lucide_heart,
        "house" to R.drawable.ic_lucide_house,
        "leaf" to R.drawable.ic_lucide_leaf,
        "list" to R.drawable.ic_lucide_list,
        "mail" to R.drawable.ic_lucide_mail,
        "map" to R.drawable.ic_lucide_map,
        "message" to R.drawable.ic_lucide_message,
        "pawprint" to R.drawable.ic_lucide_pawprint,
        "people" to R.drawable.ic_lucide_people,
        "person" to R.drawable.ic_lucide_person,
        "phone" to R.drawable.ic_lucide_phone,
        "photo" to R.drawable.ic_lucide_photo,
        "pill" to R.drawable.ic_lucide_pill,
        "school" to R.drawable.ic_lucide_school,
        "star" to R.drawable.ic_lucide_star,
        "wallet" to R.drawable.ic_lucide_wallet,
    )

    /** The drawable of [name]; null for a name this app does not know. */
    @DrawableRes
    fun of(name: String): Int? = drawables[name]

    /** The drawable of [name], or the neutral one. */
    @DrawableRes
    fun orNeutral(name: String): Int = drawables[name] ?: UNKNOWN
}
