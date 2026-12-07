package com.nazatric.extractxiso.ui

/** The two destinations of the app. */
sealed interface Route {
    data object Main : Route
    data object Settings : Route
}
