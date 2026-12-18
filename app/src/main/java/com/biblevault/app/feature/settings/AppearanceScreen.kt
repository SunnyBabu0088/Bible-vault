package com.biblevault.app.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.designsystem.theme.ColorTheme
import com.biblevault.app.core.designsystem.theme.ThemeMode
import com.biblevault.app.core.designsystem.theme.ThemeViewModel
import com.biblevault.app.core.designsystem.theme.getColorSchemeForTheme

data class ThemeInfo(
    val theme: ColorTheme,
    val description: String,
    val sampleVerse: String
)

val themeList = listOf(
    ThemeInfo(ColorTheme.BIBLE_CLASSIC, "Parchment & Sacred Gold", "Thy word is a lamp unto my feet"),
    ThemeInfo(ColorTheme.MIDNIGHT, "Obsidian & Sapphire", "The light shineth in darkness"),
    ThemeInfo(ColorTheme.OCEAN, "Coastal Blue & Aquamarine", "Deep calleth unto deep"),
    ThemeInfo(ColorTheme.FOREST, "Evergreen & Living Sage", "He leadeth me beside still waters"),
    ThemeInfo(ColorTheme.ROYAL, "Imperial Purple & Amethyst", "King of kings and Lord of lords"),
    ThemeInfo(ColorTheme.ROSE, "Burgundy & Dusty Rose", "His banner over me was love"),
    ThemeInfo(ColorTheme.SAND, "Monastery Ochre & Bronze", "A voice crying in the wilderness"),
    ThemeInfo(ColorTheme.LAVENDER, "Twilight Iris & Periwinkle", "Peace I leave with you")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    viewModel: ThemeViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {}
) {
    val currentMode by viewModel.themeMode.collectAsState()
    val currentColorTheme by viewModel.colorTheme.collectAsState()
    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (currentMode) {
        ThemeMode.SYSTEM -> isSystemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = {
                    Text(
                        "Appearance & Themes",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // ── Section 1: Theme Mode ──────────────────────────────
            item(span = { GridItemSpan(2) }) {
                Column {
                    Text(
                        text = "THEME MODE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(10.dp))

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        tonalElevation = 1.dp
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                            ThemeRadioRow(
                                title = "Light",
                                icon = Icons.Rounded.LightMode,
                                isSelected = currentMode == ThemeMode.LIGHT,
                                onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            ThemeRadioRow(
                                title = "Dark",
                                icon = Icons.Rounded.DarkMode,
                                isSelected = currentMode == ThemeMode.DARK,
                                onClick = { viewModel.setThemeMode(ThemeMode.DARK) }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            ThemeRadioRow(
                                title = "System Default",
                                icon = Icons.Rounded.SettingsBrightness,
                                isSelected = currentMode == ThemeMode.SYSTEM,
                                onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) }
                            )
                        }
                    }
                }
            }

            // ── Section 2: Color Themes Header ────────────────────
            item(span = { GridItemSpan(2) }) {
                Column(modifier = Modifier.padding(top = 14.dp)) {
                    Text(
                        text = "COLOR THEMES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Choose an accent palette inspired by Christian history, Scripture, and nature.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // ── Section 3: 8 Theme Preview Cards ──────────────────
            items(themeList, key = { it.theme.name }) { themeInfo ->
                ThemePreviewCard(
                    themeInfo = themeInfo,
                    isSelected = currentColorTheme == themeInfo.theme,
                    isDark = isDark,
                    onClick = { viewModel.setColorTheme(themeInfo.theme) }
                )
            }

            // ── Section 4: Bible Reader Scripture Notice ───────────
            item(span = { GridItemSpan(2) }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFFFFFF00).copy(alpha = 0.7f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = Color(0xFF78350F),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Scripture Legibility Guaranteed",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Bible text contrast and the yellow highlight (#FFFF00) remain calm and clear across every theme.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── Theme Mode Selection Row ─────────────────────────────────
@Composable
fun ThemeRadioRow(
    title: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = isSelected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = MaterialTheme.colorScheme.primary
            )
        )
        Spacer(Modifier.width(12.dp))
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ── Theme Preview Card (Chat-app inspired) ───────────────────
@Composable
fun ThemePreviewCard(
    themeInfo: ThemeInfo,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val previewScheme = getColorSchemeForTheme(themeInfo.theme, isDark)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = previewScheme.background,
        border = BorderStroke(
            width = if (isSelected) 2.5.dp else 1.dp,
            color = if (isSelected) previewScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        tonalElevation = if (isSelected) 4.dp else 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            // Preview Header with Aa & Accent Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Aa",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = previewScheme.primary,
                    fontFamily = FontFamily.Serif
                )

                // Accent Dots previewing primary + secondary + tertiary
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(previewScheme.primary)
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(previewScheme.secondary)
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(previewScheme.tertiary)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Embedded Mini Surface showing Scripture Quote
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = previewScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "BibleNova AI",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = previewScheme.primary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = themeInfo.sampleVerse,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = previewScheme.onSurfaceVariant,
                        maxLines = 2,
                        lineHeight = 13.sp
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Bottom Bar: Theme Title & Selection Indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = themeInfo.theme.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = previewScheme.onBackground,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )

                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = previewScheme.primary,
                        modifier = Modifier.size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = previewScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(previewScheme.surfaceVariant)
                    )
                }
            }
        }
    }
}
