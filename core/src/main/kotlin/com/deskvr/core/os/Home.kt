package com.deskvr.core.os

/** Home's sections, the row of buttons above the wall. */
enum class HomeTab(val label: String, val icon: String) {
    FAVORITES("Favorites", "favorite"), ALL("All apps", "grid2x2"), PHONE("Phone", "phone"), PC("PC", "pc"), WEB("Web", "browser"),
    OPEN("Open now", "layouts"), FILES("Files", "folder"), SETTINGS("Settings", "settings");

    val showsApps: Boolean get() = this == FAVORITES || this == ALL || this == PHONE || this == PC || this == WEB
}

/** Which section is showing and what is typed in the search box. Pure state, tested in HomeTest. */
class HomeState {
    var open = false
        private set
    var tab = HomeTab.FAVORITES
        private set
    /** Search text ("" = none). Searching looks through every app, whatever the section. */
    var query = ""
        private set
    /** The search box has the keyboard. */
    var typing = false
        private set
    /** Pinching an app puts it in favourites or takes it out, instead of opening it. */
    var editing = false
        private set

    val searching: Boolean get() = query.isNotEmpty() || typing

    fun open(to: HomeTab = HomeTab.FAVORITES) { open = true; tab = to; query = ""; typing = false; editing = false }
    fun close() { open = false; query = ""; typing = false; editing = false }
    fun choose(t: HomeTab) { tab = t; query = ""; typing = false; if (!t.showsApps) editing = false }
    fun startSearch() { typing = true; if (!tab.showsApps) tab = HomeTab.ALL }
    fun stopTyping() { typing = false }
    fun clearSearch() { query = ""; typing = false }
    fun type(text: String) { query = (query + text.filter { !it.isISOControl() }).take(40) }
    fun backspace() { query = query.dropLast(1) }
    fun toggleEditing() { editing = !editing; if (editing && !tab.showsApps) tab = HomeTab.ALL }

    /** The apps on the wall now. */
    fun apps(all: List<LibraryApp>, favorites: List<String>): List<LibraryApp> = when {
        query.isNotEmpty() -> AppLibrary.search(all, query)
        tab == HomeTab.FAVORITES && !typing -> AppLibrary.favorites(all, favorites)
        tab == HomeTab.PHONE -> all.filter { it.origin == AppOrigin.PHONE || it.id == AppLibrary.PHONE_SCREEN.id || it.id == AppLibrary.PHONE_DESKTOP.id }
        tab == HomeTab.PC -> all.filter { it.origin == AppOrigin.PC || it.id == AppLibrary.PC_SCREENS.id }
        tab == HomeTab.WEB -> all.filter { it.origin == AppOrigin.WEB }
        else -> all
    }
}
