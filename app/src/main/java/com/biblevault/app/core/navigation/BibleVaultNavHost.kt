package com.biblevault.app.core.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.biblevault.app.feature.ask.AskScreen
import com.biblevault.app.feature.bible.BibleReaderDestination
import com.biblevault.app.feature.bible.BibleViewModel
import com.biblevault.app.feature.bookmarks.BookmarksScreen
import com.biblevault.app.feature.home.HomeScreen
import com.biblevault.app.feature.notes.NotesScreen
import com.biblevault.app.feature.settings.AppearanceScreen
import com.biblevault.app.feature.settings.SettingsScreen
import com.biblevault.app.feature.study.StudyScreen

sealed class BottomNavItem(val screen: Screen, val icon: ImageVector, val label: String) {
    object Home : BottomNavItem(Screen.Home, Icons.Rounded.Home, "Home")
    object Bookmarks : BottomNavItem(Screen.Bookmarks, Icons.Rounded.Bookmark, "Bookmarks")
    object Notes : BottomNavItem(Screen.Notes, Icons.Rounded.EditNote, "Notes")
    object Ask : BottomNavItem(Screen.Ask, Icons.Rounded.AutoAwesome, "Ask")
    object Study : BottomNavItem(Screen.Study, Icons.AutoMirrored.Rounded.MenuBook, "Study")
}

val bottomNavItems = listOf(
    BottomNavItem.Home,
    BottomNavItem.Bookmarks,
    BottomNavItem.Notes,
    BottomNavItem.Ask,
    BottomNavItem.Study
)

val BrandGradient = Brush.horizontalGradient(
    listOf(
        Color(0xFFFF3218),
        Color(0xFFFF641F),
        Color(0xFFFF9A32),
        Color(0xFFFFD04A)
    )
)

@Composable
fun BibleVaultApp() {
    val navController = rememberNavController()
    val bibleViewModel: BibleViewModel = hiltViewModel()
    var pendingAskVerse by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = navBackStackEntry?.destination
            val currentRoute = currentDestination?.route

            // Keep bottom bar visible on top-level tabs, hide on sub-screens like Appearance
            val isTopLevel = currentRoute in bottomNavItems.map { it.screen.route }

            if (isTopLevel) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                        tonalElevation = 6.dp,
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            val totalWidth = maxWidth
                            val count = bottomNavItems.size
                            val tabWidth = totalWidth / count
                            val selectedIndex = bottomNavItems.indexOfFirst { item ->
                                currentDestination?.hierarchy?.any { it.route == item.screen.route } == true
                            }.let { if (it == -1) 0 else it }

                            // Active background pill smoothly glides across tabs (380ms)
                            val animatedIndex by animateFloatAsState(
                                targetValue = selectedIndex.toFloat(),
                                animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
                                label = "pillTravel"
                            )

                            // Smooth travelling active pill (fixed 52dp height)
                            Box(
                                modifier = Modifier
                                    .offset(x = tabWidth * animatedIndex)
                                    .width(tabWidth)
                                    .height(52.dp)
                                    .padding(horizontal = 2.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    )
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp),
                                horizontalArrangement = Arrangement.SpaceAround,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                bottomNavItems.forEachIndexed { index, item ->
                                    val isSelected = index == selectedIndex

                                    val scaleAnim by animateFloatAsState(
                                        targetValue = if (isSelected) 1.05f else 1.0f,
                                        animationSpec = tween(350, easing = FastOutSlowInEasing),
                                        label = "scaleAnim"
                                    )

                                    val alphaAnim by animateFloatAsState(
                                        targetValue = if (isSelected) 1.0f else 0.65f,
                                        animationSpec = tween(350, easing = FastOutSlowInEasing),
                                        label = "alphaAnim"
                                    )

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) {
                                                navController.navigate(item.screen.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                            .scale(scaleAnim),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                imageVector = item.icon,
                                                contentDescription = item.label,
                                                tint = if (isSelected) Color(0xFFFF641F) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alphaAnim),
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = item.label,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 10.5.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    letterSpacing = (-0.1).sp
                                                ),
                                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alphaAnim),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            enterTransition = {
                fadeIn(animationSpec = tween(520, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.985f, animationSpec = tween(520, easing = FastOutSlowInEasing)) +
                        slideInVertically(initialOffsetY = { 16 }, animationSpec = tween(520, easing = FastOutSlowInEasing))
            },
            exitTransition = {
                fadeOut(animationSpec = tween(400, easing = FastOutSlowInEasing)) +
                        scaleOut(targetScale = 0.985f, animationSpec = tween(400, easing = FastOutSlowInEasing))
            },
            popEnterTransition = {
                fadeIn(animationSpec = tween(520, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.985f, animationSpec = tween(520, easing = FastOutSlowInEasing))
            },
            popExitTransition = {
                fadeOut(animationSpec = tween(400, easing = FastOutSlowInEasing)) +
                        scaleOut(targetScale = 0.985f, animationSpec = tween(400, easing = FastOutSlowInEasing)) +
                        slideOutVertically(targetOffsetY = { 16 }, animationSpec = tween(400, easing = FastOutSlowInEasing))
            }
        ) {
            composable(Screen.Home.route) {
                HomeScreen(
                    viewModel = bibleViewModel,
                    onNavigateToAskVerse = { verse ->
                        pendingAskVerse = "${verse.bookId} ${verse.chapterNumber}:${verse.verseNumber}"
                        navController.navigate(Screen.Ask.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onNavigateToAppearance = {
                        navController.navigate(Screen.Appearance.route)
                    },
                    onNavigateToSettings = {
                        navController.navigate(Screen.Settings.route)
                    }
                )
            }
            composable(Screen.Bookmarks.route) {
                BookmarksScreen(onNavigateToVerse = { dest ->
                    bibleViewModel.jumpToVerse(dest)
                    navController.navigate(Screen.Home.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                })
            }
            composable(Screen.Notes.route) {
                NotesScreen(onNavigateToVerse = { dest ->
                    bibleViewModel.jumpToVerse(dest)
                    navController.navigate(Screen.Home.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                })
            }
            composable(Screen.Ask.route) {
                AskScreen(
                    initialContextVerse = pendingAskVerse,
                    onNavigateToVerseRef = { bookId, chapter, verse ->
                        bibleViewModel.jumpToVerse(BibleReaderDestination(bookId, chapter, verse))
                        navController.navigate(Screen.Home.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
            composable(Screen.Study.route) {
                StudyScreen(
                    bibleViewModel = bibleViewModel,
                    onNavigateToVerse = { dest ->
                        bibleViewModel.jumpToVerse(dest)
                        navController.navigate(Screen.Home.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onNavigateToTab = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onNavigateToAppearance = {
                        navController.navigate(Screen.Appearance.route)
                    },
                    onNavigateToSettings = {
                        navController.navigate(Screen.Settings.route)
                    }
                )
            }
            composable(
                route = Screen.Appearance.route,
                enterTransition = {
                    slideInHorizontally(tween(450, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(450))
                },
                popExitTransition = {
                    slideOutHorizontally(tween(380, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(380))
                }
            ) {
                AppearanceScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(
                route = Screen.Settings.route,
                enterTransition = {
                    slideInHorizontally(tween(450, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(450))
                },
                popExitTransition = {
                    slideOutHorizontally(tween(380, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(380))
                }
            ) {
                SettingsScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onNavigateToAppearance = { navController.navigate(Screen.Appearance.route) }
                )
            }
        }
    }
}
