package com.routewise.app.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.routewise.app.domain.LatLon
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The position of the phone, asked once; needs the location permission, which the caller has checked.
 * A fresh fix is asked from every enabled provider (network first, it is fast indoors) with a time limit each; when none
 * answers, the newest position the phone already knows is used. Null: no position at all (location switched off).
 */
object LocationFinder {
    private const val FIX_TIMEOUT_MS = 8_000L

    suspend fun current(context: Context): LatLon? {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val enabled = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { isEnabled(manager, it) }
        for (provider in enabled) {
            val fresh = withTimeoutOrNull(FIX_TIMEOUT_MS) { fix(context, manager, provider) }
            if (fresh != null) return fresh
        }
        return lastKnown(manager)
    }

    private fun isEnabled(manager: LocationManager, provider: String): Boolean = try {
        manager.isProviderEnabled(provider)
    } catch (e: Exception) {
        false
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(manager: LocationManager): LatLon? {
        val newest = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (e: Exception) {
                    null
                }
            }
            .maxByOrNull(Location::getTime)
        return newest?.let { LatLon(it.latitude, it.longitude) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fix(context: Context, manager: LocationManager, provider: String): LatLon? =
        suspendCancellableCoroutine { continuation ->
            val cancel = CancellationSignal()
            continuation.invokeOnCancellation { cancel.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(manager, provider, cancel, ContextCompat.getMainExecutor(context)) { location ->
                    if (continuation.isActive) continuation.resume(location?.let { LatLon(it.latitude, it.longitude) })
                }
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}
