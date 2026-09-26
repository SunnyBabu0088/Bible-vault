package com.biblevault.app.core.navigation

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object Bookmarks : Screen("bookmarks")
    object Notes : Screen("notes")
    object Ask : Screen("ask")
    object Study : Screen("study")
    object Appearance : Screen("appearance")
    object Settings : Screen("settings")
}
