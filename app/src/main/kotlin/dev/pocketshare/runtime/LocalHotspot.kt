package dev.pocketshare.runtime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** SSID and passphrase that another device needs to join the local-only hotspot. */
data class LocalHotspotInfo(
    val ssid: String?,
    val password: String?,
)

/** Builds a standard Wi-Fi QR payload so another phone's camera can join the hotspot. */
fun wifiQrPayload(
    ssid: String,
    password: String?,
): String =
    if (password.isNullOrEmpty()) {
        "WIFI:T:nopass;S:${escapeWifiQrValue(ssid)};;"
    } else {
        "WIFI:T:WPA;S:${escapeWifiQrValue(ssid)};P:${escapeWifiQrValue(password)};;"
    }

private fun escapeWifiQrValue(value: String): String =
    buildString {
        value.forEach { character ->
            if (character in "\\,;:\"") {
                append('\\')
            }
            append(character)
        }
    }

/** Failure reported by [WifiManager.LocalOnlyHotspotCallback.onFailed]. */
class LocalHotspotException(
    val reason: Int,
) : Exception("Local hotspot failed with reason $reason")

/** Permission that Android requires before an app may start a local-only hotspot. */
object LocalHotspotPermissions {
    fun required(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }

    fun requestPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }

    fun granted(context: Context): Boolean = ContextCompat.checkSelfPermission(context, required()) == PackageManager.PERMISSION_GRANTED
}

/**
 * Owns a single [WifiManager.LocalOnlyHotspotReservation][WifiManager.LocalOnlyHotspotReservation].
 * The hotspot has no internet access; it only lets other devices on the same Wi-Fi reach the
 * local server. Closing the reservation turns the hotspot off.
 */
class LocalHotspot(
    context: Context,
    private val onStopped: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    @SuppressLint("MissingPermission")
    suspend fun start(): Result<LocalHotspotInfo> {
        val manager = wifiManager ?: return Result.failure(IllegalStateException("Wi-Fi is not available"))
        if (!LocalHotspotPermissions.granted(appContext)) {
            return Result.failure(SecurityException("Missing Wi-Fi permission"))
        }
        stop()
        val result =
            withTimeoutOrNull(START_TIMEOUT_MILLIS) {
                suspendCancellableCoroutine { continuation ->
                    val callback =
                        object : WifiManager.LocalOnlyHotspotCallback() {
                            override fun onStarted(newReservation: WifiManager.LocalOnlyHotspotReservation) {
                                if (!continuation.isActive) {
                                    runCatching { newReservation.close() }
                                    return
                                }
                                reservation = newReservation
                                continuation.resume(Result.success(infoOf(newReservation)))
                            }

                            override fun onStopped() {
                                reservation = null
                                onStopped()
                            }

                            override fun onFailed(reason: Int) {
                                if (continuation.isActive) {
                                    continuation.resume(Result.failure(LocalHotspotException(reason)))
                                }
                            }
                        }
                    runCatching {
                        manager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
                    }.onFailure { error ->
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(error))
                        }
                    }
                }
            }
        return result ?: Result.failure(LocalHotspotException(REASON_TIMEOUT))
    }

    fun stop() {
        val current = reservation
        reservation = null
        if (current != null) {
            runCatching { current.close() }
        }
    }

    @Suppress("DEPRECATION")
    private fun infoOf(reservation: WifiManager.LocalOnlyHotspotReservation): LocalHotspotInfo {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = runCatching { reservation.softApConfiguration }.getOrNull()
            val ssid =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    config?.wifiSsid?.toString() ?: config?.ssid
                } else {
                    config?.ssid
                }
            return LocalHotspotInfo(ssid = clean(ssid), password = clean(config?.passphrase))
        }
        val config = runCatching { reservation.wifiConfiguration }.getOrNull()
        return LocalHotspotInfo(
            ssid = clean(config?.SSID),
            password = clean(config?.preSharedKey),
        )
    }

    private fun clean(raw: String?): String? {
        val value = raw?.trim()?.removeSurrounding("\"")?.trim()
        if (value.isNullOrEmpty()) return null
        if (value.startsWith("<unknown", ignoreCase = true)) return null
        return value
    }

    private companion object {
        const val START_TIMEOUT_MILLIS = 10_000L
        const val REASON_TIMEOUT = -1
    }
}
