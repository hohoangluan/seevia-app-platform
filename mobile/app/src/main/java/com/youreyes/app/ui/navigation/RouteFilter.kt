package com.youreyes.app.ui.navigation

/**
 * Which screens an intent extra may open. `MainActivity` is exported, so any app can send it a
 * route string; only the ones notifications really use get through, everything else is ignored.
 */
object RouteFilter {
    /** Only account and care destinations can be opened from a notification. */
    fun accept(route: String?): String? = when (route) {
        Routes.AUTH, Routes.CARE -> route
        else -> null
    }
}
