package com.leavecheck.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.leavecheck.app.R
import com.leavecheck.app.data.PlaceRepository
import com.leavecheck.app.engine.DepartureEngine
import com.leavecheck.app.ml.WifiFingerprintClassifier
import com.leavecheck.app.ml.ZoneLabel
import com.leavecheck.app.model.PresenceState
import com.leavecheck.app.ui.MainActivity

class DepartureMonitorService : Service(), LocationListener {

    private lateinit var repository: PlaceRepository
    private lateinit var locationManager: LocationManager
    private lateinit var wifiManager: WifiManager
    private lateinit var notificationManager: NotificationManager

    private val handler = Handler(Looper.getMainLooper())
    private var lastLocation: Location? = null
    private var presenceState: PresenceState = PresenceState.INSIDE
    private var pendingCounterSec: Int = 0
    private val mlClassifier = WifiFingerprintClassifier()

    private val pollRunnable = object : Runnable {
        override fun run() {
            evaluateCurrentSensors()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = PlaceRepository(this)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        startForeground(FG_NOTIFICATION_ID, buildGuardNotification("正在双模守护中..."))
        startLocationUpdates()
        handler.removeCallbacks(pollRunnable)
        handler.post(pollRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(pollRunnable)
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startLocationUpdates() {
        val fineGranted = ActivityCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) return

        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 4000L, 5f, this)
                lastLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 5f, this)
                if (lastLocation == null) {
                    lastLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                }
            }
        } catch (_: SecurityException) {
        }
    }

    override fun onLocationChanged(location: Location) {
        lastLocation = location
        evaluateCurrentSensors()
    }

    @Deprecated("Deprecated in Android API")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun readWifiInfo(): Pair<String, Int> {
        return try {
            @Suppress("DEPRECATION")
            val info = wifiManager.connectionInfo
            val ssid = info?.ssid?.removeSurrounding(""") ?: ""
            val rssi = if (ssid.isNotEmpty() && ssid != "<unknown ssid>") info.rssi else DepartureEngine.DISCONNECTED_RSSI
            Pair(if (ssid == "<unknown ssid>") "未连接" else ssid, rssi)
        } catch (_: Exception) {
            Pair("未连接", DepartureEngine.DISCONNECTED_RSSI)
        }
    }


    private fun readMultiApScanMap(): Map<String, Int> {
        val fineGranted = ActivityCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) return emptyMap()
        return try {
            val results = wifiManager.scanResults ?: emptyList()
            results.associate { it.BSSID to it.level }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun evaluateCurrentSensors() {
        val places = repository.loadPlaces()
        val activeId = repository.getActivePlaceId(places)
        val place = places.find { it.id == activeId } ?: return
        val settings = repository.loadSettings()

        val (ssid, rssi) = readWifiInfo()
        val distance = lastLocation?.let {
            DepartureEngine.distanceMeters(place.latitude, place.longitude, it.latitude, it.longitude)
        } ?: 0

        if (!place.enabled) {
            presenceState = PresenceState.INSIDE
            pendingCounterSec = 0
            broadcastTelemetry(distance, ssid, rssi, "已暂停该地点监测")
            return
        }

        val res = DepartureEngine.evaluate(place, settings, distance, ssid, rssi)
        val fpSamples = repository.loadFingerprints(place.id)
        mlClassifier.loadSamples(fpSamples)
        val mlPred = if (mlClassifier.isReady()) {
            mlClassifier.predict(readMultiApScanMap())
        } else null
        val finalIsLeaving = if (mlPred != null && mlPred.isModelReady) {
            mlPred.predictedZone == ZoneLabel.EXIT_ZONE
        } else {
            res.isLeaving
        }
        val finalIsSafelyBack = if (mlPred != null && mlPred.isModelReady) {
            mlPred.exitProbability < 0.35f
        } else {
            res.isSafelyBack
        }
        val finalReason = if (mlPred != null && mlPred.isModelReady) {
            val pct = (mlPred.exitProbability * 100).toInt()
            if (finalIsLeaving) "端侧多AP指纹模型判定已出门外 (置信度 $pct%)"
            else "办公区多AP漫游中 · 模型确认仍在安全区 (出门概率 $pct%)"
        } else {
            res.reason
        }

        if (finalIsLeaving) {
            when (presenceState) {
                PresenceState.INSIDE -> {
                    presenceState = PresenceState.PENDING_LEAVE
                    pendingCounterSec = settings.debounceSeconds
                }
                PresenceState.PENDING_LEAVE -> {
                    pendingCounterSec = (pendingCounterSec - (POLL_INTERVAL_MS / 1000).toInt()).coerceAtLeast(0)
                    if (pendingCounterSec == 0) {
                        presenceState = PresenceState.LEFT
                        val unpacked = place.items.filter { !it.packed }
                        if (unpacked.isNotEmpty()) {
                            sendDepartureAlertNotification(place.id, place.name, finalReason, unpacked.map { it.name })
                        }
                    }
                }
                PresenceState.LEFT -> Unit
            }
        } else if (finalIsSafelyBack) {
            presenceState = PresenceState.INSIDE
            pendingCounterSec = 0
        }

        val summary = "「${place.name}」距离 ${distance}m · Wi-Fi: $ssid (${if (rssi <= -95) "断开" else "$rssi dBm"})"
        notificationManager.notify(FG_NOTIFICATION_ID, buildGuardNotification(summary))
        broadcastTelemetry(distance, ssid, rssi, finalReason)
    }

    private fun broadcastTelemetry(distance: Int, ssid: String, rssi: Int, reason: String) {
        val intent = Intent(ACTION_TELEMETRY).apply {
            setPackage(packageName)
            putExtra(EXTRA_DISTANCE, distance)
            putExtra(EXTRA_SSID, ssid)
            putExtra(EXTRA_RSSI, rssi)
            putExtra(EXTRA_STATE, presenceState.name)
            putExtra(EXTRA_REASON, reason)
            putExtra(EXTRA_COUNTDOWN, pendingCounterSec)
        }
        sendBroadcast(intent)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val guardChannel = NotificationChannel(
                CHANNEL_GUARD,
                "后台防遗落守护",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持定位与 Wi-Fi 信号强度监测在后台稳定运行"
            }

            val alertChannel = NotificationChannel(
                CHANNEL_ALERT,
                "离场防遗落强提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "检测到离开地点且仍有未确认物品时推送强提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 150, 300)
            }

            notificationManager.createNotificationChannel(guardChannel)
            notificationManager.createNotificationChannel(alertChannel)
        }
    }

    private fun buildGuardNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_GUARD)
            .setSmallIcon(R.drawable.ic_radar_notif)
            .setContentTitle("带齐了吗 · 双模守护中")
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun sendDepartureAlertNotification(
        placeId: String,
        placeName: String,
        reason: String,
        unpackedNames: List<String>
    ) {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val packedIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_MARK_ALL_PACKED
            putExtra(NotificationActionReceiver.EXTRA_PLACE_ID, placeId)
        }
        val packedPending = PendingIntent.getBroadcast(
            this,
            2,
            packedIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val itemSummary = unpackedNames.joinToString("、")
        val notif = NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_radar_notif)
            .setContentTitle("正在离开「$placeName」，别落下东西！")
            .setContentText("待检查：$itemSummary")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("待检查物品：$itemSummary
触发依据：$reason")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .addAction(0, "全部带齐", packedPending)
            .build()

        notificationManager.notify(ALERT_NOTIFICATION_ID, notif)
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        const val ACTION_STOP = "com.leavecheck.app.STOP_MONITOR"
        const val ACTION_TELEMETRY = "com.leavecheck.app.TELEMETRY"
        const val EXTRA_DISTANCE = "extra_distance"
        const val EXTRA_SSID = "extra_ssid"
        const val EXTRA_RSSI = "extra_rssi"
        const val EXTRA_STATE = "extra_state"
        const val EXTRA_REASON = "extra_reason"
        const val EXTRA_COUNTDOWN = "extra_countdown"

        const val CHANNEL_GUARD = "leavecheck_guard_channel"
        const val CHANNEL_ALERT = "leavecheck_alert_channel"
        const val FG_NOTIFICATION_ID = 1001
        const val ALERT_NOTIFICATION_ID = 2001
        private const val POLL_INTERVAL_MS = 2000L
    }
}
