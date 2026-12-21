package com.zhuli.assistant.platform.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 位置快照（只读最近一次已知位置）。
 *
 * - 需要 ACCESS_FINE/COARSE_LOCATION，未授权返回空；
 * - 只取最近一次已知位置（GPS/网络/被动），不开启连续定位、不后台轮询；
 * - 不做地理围栏调度（那属于后续能力）。
 */
data class LocationSnapshot(
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val provider: String?,
    val timeMillis: Long?,
) {
    companion object {
        val EMPTY = LocationSnapshot(null, null, null, null, null)
    }
}

class LocationReader(private val context: Context) {

    fun lastKnownLocation(): LocationSnapshot {
        return try {
            if (!hasLocationPermission()) return LocationSnapshot.EMPTY
            val manager = context.getSystemService(LocationManager::class.java)
                ?: return LocationSnapshot.EMPTY
            val enabledProviders = manager.getProviders(true)

            // 优先级：GPS > 网络 > 被动；只取“最近一次已知位置”。
            for (provider in listOf("gps", "network", "passive")) {
                if (provider !in enabledProviders) continue
                val location = lastLocationFor(manager, provider) ?: continue
                if (location != null) {
                    return LocationSnapshot(
                        latitude = if (location.hasAccuracy()) location.latitude else null,
                        longitude = if (location.hasAccuracy()) location.longitude else null,
                        accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                        provider = location.provider ?: provider,
                        timeMillis = location.time,
                    )
                }
            }
            LocationSnapshot.EMPTY
        } catch (_: Throwable) {
            LocationSnapshot.EMPTY
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @Suppress("DEPRECATION")
    private fun lastLocationFor(manager: LocationManager, provider: String): Location? {
        return try {
            manager.getLastKnownLocation(provider)
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        }
    }
}
