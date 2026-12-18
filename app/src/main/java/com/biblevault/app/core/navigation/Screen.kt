package com.biblevault.app.core.navigation

sealed class Screen(val route: String) {
    object Splash : Screen("splash")
    object Home : Screen("home")
    object Bookmarks : Screen("bookmarks")
    object Notes : Screen("notes")
    object Ask : Screen("ask")
    object Study : Screen("study")
    object Appearance : Screen("appearance")
    object Settings : Screen("settings")
    object Upgrade : Screen("upgrade")
}
