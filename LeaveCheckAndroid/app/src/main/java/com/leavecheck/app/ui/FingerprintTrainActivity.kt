package com.leavecheck.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.leavecheck.app.data.PlaceRepository
import com.leavecheck.app.databinding.ActivityFingerprintTrainBinding
import com.leavecheck.app.ml.WifiFingerprintClassifier
import com.leavecheck.app.ml.WifiFingerprintSample
import com.leavecheck.app.ml.ZoneLabel

class FingerprintTrainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFingerprintTrainBinding
    private lateinit var repository: PlaceRepository
    private lateinit var wifiManager: WifiManager

    private val classifier = WifiFingerprintClassifier()
    private val handler = Handler(Looper.getMainLooper())

    private var placeId: String = ""
    private var placeName: String = "办公区"
    private var samples: MutableList<WifiFingerprintSample> = mutableListOf()
    private var isWalkRecordingSafe: Boolean = false
    private var latestScanMap: Map<String, Int> = emptyMap()

    private val scanTicker = object : Runnable {
        override fun run() {
            refreshWifiScan()
            if (isWalkRecordingSafe && latestScanMap.isNotEmpty()) {
                captureSample(ZoneLabel.SAFE_ZONE, silent = true)
            }
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFingerprintTrainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = PlaceRepository(this)
        wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

        placeId = intent.getStringExtra(EXTRA_PLACE_ID).orEmpty()
        placeName = intent.getStringExtra(EXTRA_PLACE_NAME) ?: "办公区"
        binding.tvTrainTitle.text = "「$placeName」指纹学习"

        samples = repository.loadFingerprints(placeId)
        classifier.loadSamples(samples)

        setupListeners()
        updateCountersAndPrediction()
    }

    override fun onResume() {
        super.onResume()
        handler.post(scanTicker)
    }

    override fun onPause() {
        super.onPause()
        isWalkRecordingSafe = false
        binding.btnWalkRecordSafe.text = "开始边走边录"
        handler.removeCallbacks(scanTicker)
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnWalkRecordSafe.setOnClickListener {
            isWalkRecordingSafe = !isWalkRecordingSafe
            binding.btnWalkRecordSafe.text = if (isWalkRecordingSafe) "停止走动录制…" else "开始边走边录"
            Toast.makeText(
                this,
                if (isWalkRecordingSafe) "已开启边走边录，请在办公区内走动" else "已停止走动录制",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnSnapSafe.setOnClickListener {
            captureSample(ZoneLabel.SAFE_ZONE, silent = false)
        }

        binding.btnSnapExit.setOnClickListener {
            if (isWalkRecordingSafe) {
                isWalkRecordingSafe = false
                binding.btnWalkRecordSafe.text = "开始边走边录"
            }
            captureSample(ZoneLabel.EXIT_ZONE, silent = false)
        }

        binding.btnResetFp.setOnClickListener {
            samples.clear()
            repository.saveFingerprints(placeId, samples)
            classifier.loadSamples(samples)
            updateCountersAndPrediction()
            Toast.makeText(this, "已清空该地点的全部 Wi-Fi 指纹样本", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshWifiScan() {
        val granted = ActivityCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!granted) {
            binding.tvLiveScanSummary.text = "请先在首页授予精准位置权限，才能读取多路由器信号"
            binding.tvApVectorList.text = "未获得定位权限"
            return
        }

        try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
            val results = wifiManager.scanResults
                ?.filter { !it.BSSID.isNullOrBlank() }
                ?.sortedByDescending { it.level }
                .orEmpty()

            latestScanMap = results.associate { it.BSSID to it.level }
            binding.tvLiveScanSummary.text = "当前捕捉到 ${results.size} 个周围 Wi-Fi 信号点（每 2 秒刷新）"

            val top5 = results.take(5)
            binding.tvApVectorList.text = if (top5.isEmpty()) {
                "暂未扫描到可用 Wi-Fi，请确认手机 Wi-Fi 开关已打开"
            } else {
                top5.joinToString("
") { ap ->
                    val name = if (ap.SSID.isNullOrBlank()) "<隐藏网络>" else ap.SSID
                    "%s  [%s]  %d dBm".format(name, ap.BSSID.takeLast(8), ap.level)
                }
            }
        } catch (_: Exception) {
            binding.tvLiveScanSummary.text = "读取 Wi-Fi 列表受限，请检查定位开关"
        }

        updateCountersAndPrediction()
    }

    private fun captureSample(label: ZoneLabel, silent: Boolean) {
        if (latestScanMap.isEmpty()) {
            if (!silent) Toast.makeText(this, "当前未扫描到 Wi-Fi 信号，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        val sample = WifiFingerprintSample(
            id = "fp_${System.currentTimeMillis()}",
            placeId = placeId,
            label = label,
            bssidRssiMap = latestScanMap
        )
        samples.add(sample)
        repository.saveFingerprints(placeId, samples)
        classifier.addSample(sample)
        updateCountersAndPrediction()
        if (!silent) {
            val tag = if (label == ZoneLabel.SAFE_ZONE) "办公区安全" else "门外边界"
            Toast.makeText(this, "已采集 1 条「$tag」指纹（含 ${latestScanMap.size} 个 AP）", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateCountersAndPrediction() {
        val safeCount = samples.count { it.label == ZoneLabel.SAFE_ZONE }
        val exitCount = samples.count { it.label == ZoneLabel.EXIT_ZONE }
        binding.tvSafeCount.text = "已采 $safeCount 条"
        binding.tvExitCount.text = "已采 $exitCount 条"

        if (!classifier.isReady()) {
            val needSafe = (3 - safeCount).coerceAtLeast(0)
            val needExit = (2 - exitCount).coerceAtLeast(0)
            binding.tvModelState.text = "还需 $needSafe 条办公区 + $needExit 条门外样本即可启用"
            binding.tvExitProb.text = "待激活"
            binding.pbExitProb.progress = 0
            return
        }

        val pred = classifier.predict(latestScanMap)
        val pct = (pred.exitProbability * 100).toInt().coerceIn(0, 100)
        binding.pbExitProb.progress = pct
        binding.tvExitProb.text = "$pct%"
        binding.tvModelState.text = if (pred.predictedZone == ZoneLabel.EXIT_ZONE) {
            "端侧验证：已出大门外 · 将触发提醒"
        } else {
            "端侧验证：仍在办公区内 · 不会误触"
        }
    }

    companion object {
        const val EXTRA_PLACE_ID = "extra_place_id"
        const val EXTRA_PLACE_NAME = "extra_place_name"
    }
}
