package com.leavecheck.app.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.leavecheck.app.R
import com.leavecheck.app.data.PlaceRepository
import com.leavecheck.app.databinding.ActivityMainBinding
import com.leavecheck.app.databinding.DialogAddPlaceBinding
import com.leavecheck.app.databinding.DialogSettingsBinding
import com.leavecheck.app.model.AppSettings
import com.leavecheck.app.model.CheckItem
import com.leavecheck.app.model.FusionMode
import com.leavecheck.app.model.PlaceConfig
import com.leavecheck.app.service.DepartureMonitorService

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: PlaceRepository
    private lateinit var adapter: ItemAdapter

    private var places: MutableList<PlaceConfig> = mutableListOf()
    private var activePlaceId: String = ""
    private var settings: AppSettings = AppSettings()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineOk) {
            startGuardService()
        } else {
            Toast.makeText(this, "需要定位权限才能读取 GPS 与当前 Wi-Fi 信号", Toast.LENGTH_LONG).show()
        }
    }

    private val telemetryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dist = intent.getIntExtra(DepartureMonitorService.EXTRA_DISTANCE, 0)
            val ssid = intent.getStringExtra(DepartureMonitorService.EXTRA_SSID) ?: "未连接"
            val rssi = intent.getIntExtra(DepartureMonitorService.EXTRA_RSSI, -100)
            val reason = intent.getStringExtra(DepartureMonitorService.EXTRA_REASON) ?: ""
            val countdown = intent.getIntExtra(DepartureMonitorService.EXTRA_COUNTDOWN, 0)

            val rssiText = if (rssi <= -95) "已断开" else "$rssi dBm"
            binding.tvLiveTelemetry.text = "GPS 距离 ${dist}m · Wi-Fi: $ssid ($rssiText)"
            binding.tvStatusDesc.text = if (countdown > 0) "防抖确认中 (${countdown}s)：$reason" else reason
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = PlaceRepository(this)
        places = repository.loadPlaces()
        activePlaceId = repository.getActivePlaceId(places)
        settings = repository.loadSettings()

        setupRecycler()
        setupListeners()
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        places = repository.loadPlaces()
        renderAll()
        val filter = IntentFilter(DepartureMonitorService.ACTION_TELEMETRY)
        ContextCompat.registerReceiver(
            this, telemetryReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(telemetryReceiver)
        } catch (_: Exception) {
        }
    }

    private fun setupRecycler() {
        adapter = ItemAdapter(
            onTogglePacked = { item, packed ->
                item.packed = packed
                repository.savePlaces(places)
                renderItems()
            },
            onDeleteItem = { item ->
                getActivePlace().items.removeAll { it.id == item.id }
                repository.savePlaces(places)
                renderItems()
            }
        )
        binding.rvItems.layoutManager = LinearLayoutManager(this)
        binding.rvItems.adapter = adapter
    }

    private fun setupListeners() {
        binding.btnToggleService.setOnClickListener {
            if (DepartureMonitorService.isRunning) {
                val stopIntent = Intent(this, DepartureMonitorService::class.java).apply {
                    action = DepartureMonitorService.ACTION_STOP
                }
                startService(stopIntent)
                binding.btnToggleService.text = "开启后台守护"
                binding.tvStatusTitle.text = "守护未开启"
                binding.tvStatusDesc.text = "点击右上角按钮启动 GPS + Wi-Fi 后台离场监测"
            } else {
                requestPermissionsAndStart()
            }
        }

        binding.btnAddPlace.setOnClickListener { showPlaceDialog(null) }
        binding.btnEditPlace.setOnClickListener { showPlaceDialog(getActivePlace()) }
        binding.btnStrategy.setOnClickListener { showSettingsDialog() }
        binding.btnTrainFingerprint.setOnClickListener {
            val place = getActivePlace()
            val intent = Intent(this, FingerprintTrainActivity::class.java).apply {
                putExtra(FingerprintTrainActivity.EXTRA_PLACE_ID, place.id)
                putExtra(FingerprintTrainActivity.EXTRA_PLACE_NAME, place.name)
            }
            startActivity(intent)
        }

        binding.btnAddItem.setOnClickListener {
            val text = binding.etNewItem.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return@setOnClickListener
            val place = getActivePlace()
            place.items.add(0, CheckItem("i_${System.currentTimeMillis()}", text, true, false))
            repository.savePlaces(places)
            binding.etNewItem.text?.clear()
            renderItems()
        }

        binding.btnResetItems.setOnClickListener {
            getActivePlace().items.forEach { it.packed = false }
            repository.savePlaces(places)
            renderItems()
            Toast.makeText(this, "已重置当前地点物品勾选状态", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getActivePlace(): PlaceConfig =
        places.find { it.id == activePlaceId } ?: places.first()

    private fun renderAll() {
        renderPlaceChips()
        renderItems()
        updateServiceButton()
    }

    private fun updateServiceButton() {
        if (DepartureMonitorService.isRunning) {
            binding.btnToggleService.text = "停止守护"
            binding.tvStatusTitle.text = "双模守护中 · ${getActivePlace().name}"
        } else {
            binding.btnToggleService.text = "开启后台守护"
            binding.tvStatusTitle.text = "待机中 · ${getActivePlace().name}"
            binding.tvStatusDesc.text = "策略：${settings.fusionMode.label} · 防抖 ${settings.debounceSeconds}s"
        }
    }

    private fun renderPlaceChips() {
        binding.chipGroupPlaces.removeAllViews()
        places.forEach { place ->
            val chip = Chip(this).apply {
                text = place.name
                isCheckable = true
                isChecked = place.id == activePlaceId
                setOnClickListener {
                    activePlaceId = place.id
                    repository.setActivePlaceId(place.id)
                    renderAll()
                }
            }
            binding.chipGroupPlaces.addView(chip)
        }
    }

    private fun renderItems() {
        val place = getActivePlace()
        val unpacked = place.items.count { !it.packed }
        binding.tvPlaceHeader.text = "「${place.name}」离场必带清单（$unpacked 件待确认）"
        binding.tvPlaceMeta.text = "Wi-Fi: ${place.wifiSsid} · 围栏 ${place.radiusMeters}m · 阈值 ${place.rssiThresholdDbm} dBm"
        adapter.submitList(place.items.toList())
    }

    private fun requestPermissionsAndStart() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startGuardService()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startGuardService() {
        val intent = Intent(this, DepartureMonitorService::class.java)
        ContextCompat.startForegroundService(this, intent)
        binding.btnToggleService.text = "停止守护"
        binding.tvStatusTitle.text = "双模守护中 · ${getActivePlace().name}"
        Toast.makeText(this, "后台双模离场守护已启动", Toast.LENGTH_SHORT).show()
    }

    private fun showPlaceDialog(editing: PlaceConfig?) {
        val dialogBinding = DialogAddPlaceBinding.inflate(layoutInflater)
        if (editing != null) {
            dialogBinding.etPlaceName.setText(editing.name)
            dialogBinding.etWifiSsid.setText(editing.wifiSsid)
            dialogBinding.etRadius.setText(editing.radiusMeters.toString())
            dialogBinding.etRssi.setText(editing.rssiThresholdDbm.toString())
            if (editing.latitude != 0.0) {
                dialogBinding.tvCoords.text = "已绑定坐标：%.5f, %.5f".format(editing.latitude, editing.longitude)
            }
        }

        var capturedLat = editing?.latitude ?: 0.0
        var capturedLng = editing?.longitude ?: 0.0

        dialogBinding.btnGrabCurrentEnv.setOnClickListener {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val ssid = wm.connectionInfo?.ssid?.removeSurrounding(""").orEmpty()
            if (ssid.isNotEmpty() && ssid != "<unknown ssid>") {
                dialogBinding.etWifiSsid.setText(ssid)
            }
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                if (loc != null) {
                    capturedLat = loc.latitude
                    capturedLng = loc.longitude
                    dialogBinding.tvCoords.text = "已获取当前坐标：%.5f, %.5f".format(capturedLat, capturedLng)
                } else {
                    Toast.makeText(this, "暂未获取到缓存 GPS，请稍后重试", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "请先授予位置权限以获取当前坐标与 Wi-Fi", Toast.LENGTH_SHORT).show()
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (editing == null) "添加常去地点" else "编辑「${editing.name}」")
            .setView(dialogBinding.root)
            .setPositiveButton("保存") { _, _ ->
                val name = dialogBinding.etPlaceName.text?.toString()?.trim().orEmpty()
                val ssid = dialogBinding.etWifiSsid.text?.toString()?.trim().orEmpty()
                val radius = dialogBinding.etRadius.text?.toString()?.toIntOrNull()?.coerceIn(15, 300) ?: 60
                val rssi = dialogBinding.etRssi.text?.toString()?.toIntOrNull()?.coerceIn(-95, -50) ?: -78
                if (name.isEmpty() || ssid.isEmpty()) return@setPositiveButton

                if (editing != null) {
                    editing.name = name
                    editing.wifiSsid = ssid
                    editing.radiusMeters = radius
                    editing.rssiThresholdDbm = rssi
                    editing.latitude = capturedLat
                    editing.longitude = capturedLng
                } else {
                    val created = PlaceConfig(
                        id = "place_${System.currentTimeMillis()}",
                        name = name,
                        wifiSsid = ssid,
                        radiusMeters = radius,
                        rssiThresholdDbm = rssi,
                        latitude = capturedLat,
                        longitude = capturedLng
                    )
                    places.add(created)
                    activePlaceId = created.id
                    repository.setActivePlaceId(created.id)
                }
                repository.savePlaces(places)
                renderAll()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSettingsDialog() {
        val dialogBinding = DialogSettingsBinding.inflate(layoutInflater)
        when (settings.fusionMode) {
            FusionMode.SMART -> dialogBinding.rbSmart.isChecked = true
            FusionMode.SENSITIVE_OR -> dialogBinding.rbOr.isChecked = true
            FusionMode.WIFI_ONLY -> dialogBinding.rbWifiOnly.isChecked = true
        }
        dialogBinding.etDebounce.setText(settings.debounceSeconds.toString())

        MaterialAlertDialogBuilder(this)
            .setTitle("双模判定策略")
            .setView(dialogBinding.root)
            .setPositiveButton("应用") { _, _ ->
                settings.fusionMode = when {
                    dialogBinding.rbOr.isChecked -> FusionMode.SENSITIVE_OR
                    dialogBinding.rbWifiOnly.isChecked -> FusionMode.WIFI_ONLY
                    else -> FusionMode.SMART
                }
                settings.debounceSeconds = dialogBinding.etDebounce.text?.toString()?.toIntOrNull()?.coerceIn(2, 30) ?: 5
                repository.saveSettings(settings)
                updateServiceButton()
                Toast.makeText(this, "已更新融合判定策略", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
