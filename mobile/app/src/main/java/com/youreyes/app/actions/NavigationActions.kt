package com.youreyes.app.actions

import android.app.NotificationManager
import android.os.Build
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import com.youreyes.app.service.WalkingLocationService
import java.util.UUID

private const val MAPS_PACKAGE = "com.google.android.apps.maps"

/**
 * `navigation_start`: open Google Maps walking navigation to the destination.
 *
 * An address without coordinates is geocoded so the result can report real
 * coordinates; if that fails Maps still navigates by address and lat/lng are null.
 */
class NavigationStartHandler : ActionHandler {
    override fun execute(context: Context?, paramsJson: String): ActionExecutionResult {
        if (context == null) return failure("NAVIGATION_START_FAILED", "No context available")
        val json = runCatching { JSONObject(paramsJson) }.getOrElse {
            return failure("NAVIGATION_START_FAILED", "Invalid navigation_start params: ${it.message}")
        }
        val destination = json.optJSONObject("destination")
        if (json.optString("provider") == "self") {
            val id = json.optString("navigation_id")
            val target = destination ?: return failure("INVALID_DESTINATION", "Missing destination")
            if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) {
                return failure("NAVIGATION_START_FAILED", "Invalid navigation ID")
            }
            if (!hasPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION)) {
                return failure("LOCATION_PERMISSION_DENIED", "Precise location is required")
            }
            val issuedAt = json.optLong("navigation_issued_at_ms")
            if (issuedAt <= 0 || !WalkingLocationService.start(context, id, issuedAt)) {
                return failure("CURRENT_LOCATION_UNAVAILABLE", "Could not start foreground GPS")
            }
            return success(
                "navigation_id" to id,
                "navigation_state" to "navigating",
                "travel_mode" to "walking",
                "destination" to mapOf(
                    "address" to (target.optString("address").takeIf { !target.isNull("address") } ?: JSONObject.NULL),
                    "lat" to (target.optDouble("lat").takeIf { it.isFinite() } ?: JSONObject.NULL),
                    "lng" to (target.optDouble("lng").takeIf { it.isFinite() } ?: JSONObject.NULL),
                ),
            )
        }
        val target = NavigationUrls.target(destination)
            ?: return failure("INVALID_DESTINATION", "destination needs an address or lat/lng")
        val place = ResolvedPlace.from(context, destination)
            ?: return failure("INVALID_DESTINATION", "destination needs an address or lat/lng")

        val mapsUrl = json.optString("maps_url").takeIf { it.isNotBlank() } ?: NavigationUrls.webUrl(target)
        val mapsInstalled = context.packageManager.getLaunchIntentForPackage(MAPS_PACKAGE) != null
        val openIntent = if (mapsInstalled) {
            Intent(Intent.ACTION_VIEW, Uri.parse(NavigationUrls.appUri(target))).setPackage(MAPS_PACKAGE)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(mapsUrl))
        }
        val navigationId = "nav-${UUID.randomUUID().toString().take(8)}"
        val address = place.address ?: target
        // Open Maps straight away (full-screen intent: opens by itself when the screen is off or locked) so its
        // turn-by-turn voice starts without the blind user having to find and tap a notification.
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() || !canOpen(context, openIntent) ||
            !canOpenByItself(Build.VERSION.SDK_INT, fullScreenAllowed)
        ) {
            return failure("NAVIGATION_PROVIDER_ERROR", "Could not open Google Maps")
        }
        launchUiIntent(context, openIntent, "Chỉ đường tới $address", "Google Maps, đi bộ")

        ActionSessions(context).put(
            ActionSessions.NAVIGATION, navigationId, JSONObject().put("state", "navigating")
        )
        return success(
            "navigation_id" to navigationId,
            "navigation_state" to "navigating",
            "travel_mode" to "walking",
            "destination" to place.toMap(),
        )
    }
}

/**
 * `navigation_stop`: end a session started by [NavigationStartHandler].
 *
 * Maps runs as a separate app, so guidance on screen is not force-closed; the
 * session is marked stopped and later stops for it are refused.
 */
class NavigationStopHandler : ActionHandler {
    override fun execute(context: Context?, paramsJson: String): ActionExecutionResult {
        if (context == null) return failure("NAVIGATION_STOP_FAILED", "No context available")
        val navigationId = runCatching { JSONObject(paramsJson).optString("navigation_id") }
            .getOrDefault("").trim()
        if (WalkingLocationService.stop(context, navigationId)) {
            return success("navigation_id" to navigationId, "navigation_state" to "stopped")
        }
        val sessions = ActionSessions(context)
        val session = sessions.get(ActionSessions.NAVIGATION, navigationId)
            ?: return failure("NAVIGATION_NOT_FOUND", "No navigation '$navigationId' on this phone")
        if (session.optString("state") == "stopped") {
            return failure("NAVIGATION_ALREADY_STOPPED", "Navigation '$navigationId' is already stopped")
        }
        sessions.put(ActionSessions.NAVIGATION, navigationId, session.put("state", "stopped"))
        return success("navigation_id" to navigationId, "navigation_state" to "stopped")
    }
}

/** Without full-screen alerts Android only posts a notification, which a blind user never sees. */
internal fun canOpenByItself(sdk: Int, fullScreenAllowed: Boolean): Boolean = sdk < 34 || fullScreenAllowed
