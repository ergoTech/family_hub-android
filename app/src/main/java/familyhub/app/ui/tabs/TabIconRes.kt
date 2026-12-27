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
        "attention" to R.drawable.ic_lucide_attention,
        "banknote" to R.drawable.ic_lucide_banknote,
        "bell" to R.drawable.ic_lucide_bell,
        "bolt" to R.drawable.ic_lucide_bolt,
        "book" to R.drawable.ic_lucide_book,
        "calendar" to R.drawable.ic_lucide_calendar,
        "car" to R.drawable.ic_lucide_car,
        "cart" to R.drawable.ic_lucide_cart,
        "chart" to R.drawable.ic_lucide_chart,
        "checklist" to R.drawable.ic_lucide_checklist,
        "checkmark" to R.drawable.ic_lucide_checkmark,
        "clock" to R.drawable.ic_lucide_clock,
        "copy" to R.drawable.ic_lucide_copy,
        "creditcard" to R.drawable.ic_lucide_creditcard,
        "disconnect" to R.drawable.ic_lucide_disconnect,
        "doc" to R.drawable.ic_lucide_doc,
        "done" to R.drawable.ic_lucide_done,
        "download" to R.drawable.ic_lucide_download,
        "dumbbell" to R.drawable.ic_lucide_dumbbell,
        "eye" to R.drawable.ic_lucide_eye,
        "faceid" to R.drawable.ic_lucide_faceid,
        "failed" to R.drawable.ic_lucide_failed,
        "file" to R.drawable.ic_lucide_file,
        "file-archive" to R.drawable.ic_lucide_file_archive,
        "file-audio" to R.drawable.ic_lucide_file_audio,
        "file-doc" to R.drawable.ic_lucide_file_doc,
        "file-image" to R.drawable.ic_lucide_file_image,
        "file-pdf" to R.drawable.ic_lucide_file_pdf,
        "file-sheet" to R.drawable.ic_lucide_file_sheet,
        "file-text" to R.drawable.ic_lucide_file_text,
        "file-video" to R.drawable.ic_lucide_file_video,
        "folder" to R.drawable.ic_lucide_folder,
        "fork" to R.drawable.ic_lucide_fork,
        "gear" to R.drawable.ic_lucide_gear,
        "globe" to R.drawable.ic_lucide_globe,
        "heart" to R.drawable.ic_lucide_heart,
        "house" to R.drawable.ic_lucide_house,
        "key" to R.drawable.ic_lucide_key,
        "laptop" to R.drawable.ic_lucide_laptop,
        "leaf" to R.drawable.ic_lucide_leaf,
        "link" to R.drawable.ic_lucide_link,
        "list" to R.drawable.ic_lucide_list,
        "mail" to R.drawable.ic_lucide_mail,
        "map" to R.drawable.ic_lucide_map,
        "message" to R.drawable.ic_lucide_message,
        "moon" to R.drawable.ic_lucide_moon,
        "pause" to R.drawable.ic_lucide_pause,
        "pawprint" to R.drawable.ic_lucide_pawprint,
        "pencil" to R.drawable.ic_lucide_pencil,
        "people" to R.drawable.ic_lucide_people,
        "person" to R.drawable.ic_lucide_person,
        "phone" to R.drawable.ic_lucide_phone,
        "photo" to R.drawable.ic_lucide_photo,
        "pill" to R.drawable.ic_lucide_pill,
        "pin" to R.drawable.ic_lucide_pin,
        "play" to R.drawable.ic_lucide_play,
        "plus" to R.drawable.ic_lucide_plus,
        "power" to R.drawable.ic_lucide_power,
        "qrcode" to R.drawable.ic_lucide_qrcode,
        "reset" to R.drawable.ic_lucide_reset,
        "school" to R.drawable.ic_lucide_school,
        "screen" to R.drawable.ic_lucide_screen,
        "server" to R.drawable.ic_lucide_server,
        "share" to R.drawable.ic_lucide_share,
        "skipped" to R.drawable.ic_lucide_skipped,
        "star" to R.drawable.ic_lucide_star,
        "trash" to R.drawable.ic_lucide_trash,
        "waiting" to R.drawable.ic_lucide_waiting,
        "wallet" to R.drawable.ic_lucide_wallet,
    )

    /** The drawable of [name]; null for a name this app does not know. */
    @DrawableRes
    fun of(name: String): Int? = drawables[name]

    /** The drawable of [name], or the neutral one. */
    @DrawableRes
    fun orNeutral(name: String): Int = drawables[name] ?: UNKNOWN
}
