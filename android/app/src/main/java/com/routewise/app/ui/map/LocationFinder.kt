package com.routewise.app.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.routewise.app.domain.LatLon
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** The position of the phone, asked once; needs the location permission, which the caller has checked. */
object LocationFinder {
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): LatLon? = suspendCancellableCoroutine { continuation ->
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull {
            try {
                manager?.isProviderEnabled(it) == true
            } catch (e: Exception) {
                false
            }
        }
        if (manager == null || provider == null) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        val cancel = CancellationSignal()
        continuation.invokeOnCancellation { cancel.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(manager, provider, cancel, ContextCompat.getMainExecutor(context)) { location ->
                if (continuation.isActive) continuation.resume(location?.let { LatLon(it.latitude, it.longitude) })
            }
        } catch (e: SecurityException) {
            if (continuation.isActive) continuation.resume(null)
        }
    }
}
