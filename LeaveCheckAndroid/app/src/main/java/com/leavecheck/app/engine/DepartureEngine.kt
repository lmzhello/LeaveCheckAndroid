package com.leavecheck.app.engine

import android.location.Location
import com.leavecheck.app.model.AppSettings
import com.leavecheck.app.model.FusionMode
import com.leavecheck.app.model.PlaceConfig

data class EvaluationResult(
    val gpsOutside: Boolean,
    val wifiWeak: Boolean,
    val wifiDropped: Boolean,
    val isLeaving: Boolean,
    val isSafelyBack: Boolean,
    val reason: String
)

object DepartureEngine {

    const val DISCONNECTED_RSSI = -100

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Int {
        if (lat1 == 0.0 && lng1 == 0.0) return 0
        val out = FloatArray(1)
        Location.distanceBetween(lat1, lng1, lat2, lng2, out)
        return out[0].toInt().coerceAtLeast(0)
    }

    fun evaluate(
        place: PlaceConfig,
        settings: AppSettings,
        distanceMeters: Int,
        connectedSsid: String,
        currentRssiDbm: Int
    ): EvaluationResult {
        val hasGpsAnchor = place.latitude != 0.0 || place.longitude != 0.0
        val gpsOutside = hasGpsAnchor && distanceMeters > place.radiusMeters

        val normalizedConnected = connectedSsid.trim().removeSurrounding(""")
        val targetSsid = place.wifiSsid.trim().removeSurrounding(""")
        val isTargetWifi = targetSsid.isNotEmpty() && normalizedConnected.equals(targetSsid, ignoreCase = true)

        val effectiveRssi = if (isTargetWifi) currentRssiDbm else DISCONNECTED_RSSI
        val wifiDropped = !isTargetWifi || effectiveRssi <= -95
        val wifiWeak = wifiDropped || effectiveRssi <= place.rssiThresholdDbm
        val wifiRecovered = isTargetWifi && effectiveRssi >= (place.rssiThresholdDbm + settings.hysteresisDb)

        var isLeaving = false
        var reason = "在场安全，双模静默守护中"

        when (settings.fusionMode) {
            FusionMode.SMART -> {
                if (gpsOutside && wifiWeak) {
                    isLeaving = true
                    reason = "GPS 超出围栏 (${distanceMeters}m > ${place.radiusMeters}m) 且 Wi-Fi 信号弱 ($effectiveRssi dBm)"
                } else if (wifiDropped) {
                    isLeaving = true
                    reason = "目标 Wi-Fi「${place.wifiSsid}」已断开连接"
                } else if (gpsOutside) {
                    reason = "GPS 漂移但 Wi-Fi 稳定，已拦截误报"
                }
            }
            FusionMode.SENSITIVE_OR -> {
                if (gpsOutside || wifiWeak) {
                    isLeaving = true
                    reason = when {
                        gpsOutside && wifiWeak -> "GPS 与 Wi-Fi 同时超出安全范围"
                        gpsOutside -> "GPS 已超出围栏 (${distanceMeters}m > ${place.radiusMeters}m)"
                        else -> "Wi-Fi 信号低于阈值 ($effectiveRssi dBm)"
                    }
                }
            }
            FusionMode.WIFI_ONLY -> {
                if (wifiWeak) {
                    isLeaving = true
                    reason = if (wifiDropped) {
                        "目标 Wi-Fi「${place.wifiSsid}」已断开"
                    } else {
                        "Wi-Fi 信号衰减 ($effectiveRssi dBm ≤ ${place.rssiThresholdDbm} dBm)"
                    }
                }
            }
        }

        val isSafelyBack = when (settings.fusionMode) {
            FusionMode.WIFI_ONLY -> wifiRecovered
            FusionMode.SMART -> (!gpsOutside && wifiRecovered) || (!gpsOutside && !wifiDropped && !wifiWeak)
            FusionMode.SENSITIVE_OR -> !gpsOutside && wifiRecovered
        }

        return EvaluationResult(
            gpsOutside = gpsOutside,
            wifiWeak = wifiWeak,
            wifiDropped = wifiDropped,
            isLeaving = isLeaving,
            isSafelyBack = isSafelyBack,
            reason = reason
        )
    }
}
