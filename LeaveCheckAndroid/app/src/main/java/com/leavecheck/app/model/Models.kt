package com.leavecheck.app.model

enum class FusionMode(val label: String) {
    SMART("智能融合（防误报）"),
    SENSITIVE_OR("极速灵敏（任一触发）"),
    WIFI_ONLY("仅 Wi-Fi 强弱（室内精准）")
}

enum class PresenceState {
    INSIDE,
    PENDING_LEAVE,
    LEFT
}

data class CheckItem(
    val id: String,
    val name: String,
    val important: Boolean = true,
    var packed: Boolean = false
)

data class PlaceConfig(
    val id: String,
    var name: String,
    var wifiSsid: String,
    var radiusMeters: Int = 60,
    var rssiThresholdDbm: Int = -78,
    var latitude: Double = 0.0,
    var longitude: Double = 0.0,
    var enabled: Boolean = true,
    val items: MutableList<CheckItem> = mutableListOf()
)

data class AppSettings(
    var fusionMode: FusionMode = FusionMode.SMART,
    var debounceSeconds: Int = 5,
    var hysteresisDb: Int = 6
)

data class SensorSnapshot(
    val distanceMeters: Int,
    val currentSsid: String,
    val currentRssiDbm: Int,
    val presenceState: PresenceState,
    val reason: String,
    val countdownRemaining: Int = 0
)
