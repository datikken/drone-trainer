package com.dronetrainer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 window width classes. These are the breakpoints Google's adaptive
 * guidance uses (compact phones, medium foldables, expanded tablets/desktop).
 */
enum class WindowWidthClass { Compact, Medium, Expanded, Large }

enum class WindowHeightClass { Compact, Medium, Expanded }

fun windowWidthClass(width: Dp): WindowWidthClass = when {
    width < 600.dp -> WindowWidthClass.Compact
    width < 840.dp -> WindowWidthClass.Medium
    width < 1200.dp -> WindowWidthClass.Expanded
    else -> WindowWidthClass.Large
}

fun windowHeightClass(height: Dp): WindowHeightClass = when {
    height < 480.dp -> WindowHeightClass.Compact
    height < 900.dp -> WindowHeightClass.Medium
    else -> WindowHeightClass.Expanded
}

/** Page margin that grows with the window, as in Material's adaptive layouts. */
fun pagePadding(width: WindowWidthClass): Dp = when (width) {
    WindowWidthClass.Compact -> 12.dp
    WindowWidthClass.Medium -> 16.dp
    WindowWidthClass.Expanded, WindowWidthClass.Large -> 24.dp
}

/** Gap between cards / panes. */
fun paneSpacing(width: WindowWidthClass): Dp = when (width) {
    WindowWidthClass.Compact -> 12.dp
    WindowWidthClass.Medium -> 16.dp
    WindowWidthClass.Expanded, WindowWidthClass.Large -> 20.dp
}

/** Above this width the workbench splits into controls + a persistent log. */
val TwoPaneBreakpoint = 980.dp

/** The single-pane column stops growing past this width so rows stay readable. */
val SinglePaneMaxWidth = 860.dp
