package com.leavecheck.app.ml

import kotlin.math.exp
import kotlin.math.sqrt

enum class ZoneLabel {
    SAFE_ZONE,
    EXIT_ZONE
}

data class WifiFingerprintSample(
    val id: String,
    val placeId: String,
    val label: ZoneLabel,
    val bssidRssiMap: Map<String, Int>,
    val timestampMs: Long = System.currentTimeMillis()
)

data class FingerprintPrediction(
    val predictedZone: ZoneLabel,
    val exitProbability: Float,
    val safeScore: Float,
    val exitScore: Float,
    val matchedApCount: Int,
    val isModelReady: Boolean
)

/**
 * 端侧轻量级多 Wi-Fi 热点头纹分类器（Weighted k-NN + 高斯核相似度）
 * 专为多 AP 办公区漫游防误触设计：
 * - 在工位、会议室、茶水间走动采集 SAFE_ZONE 样本
 * - 在公司大门外/电梯厅采集 EXIT_ZONE 样本
 * - 端侧实时计算多 BSSID 信号向量欧氏距离，输出平滑后的离场概率 P(EXIT)
 */
class WifiFingerprintClassifier(
    private val kNeighbors: Int = 5,
    private val sigmaDb: Double = 14.0,
    private val missingRssiDbm: Int = -100
) {
    private val samples = mutableListOf<WifiFingerprintSample>()
    private var emaExitProb: Float = 0f

    fun loadSamples(placeSamples: List<WifiFingerprintSample>) {
        samples.clear()
        samples.addAll(placeSamples)
        emaExitProb = 0f
    }

    fun addSample(sample: WifiFingerprintSample) {
        samples.add(sample)
    }

    fun isReady(): Boolean {
        val safeCount = samples.count { it.label == ZoneLabel.SAFE_ZONE }
        val exitCount = samples.count { it.label == ZoneLabel.EXIT_ZONE }
        return safeCount >= 3 && exitCount >= 2
    }

    /**
     * 对当前扫描到的多 AP 信号字典 (BSSID -> RSSI dBm) 进行端侧推理
     */
    fun predict(currentScan: Map<String, Int>, emaAlpha: Float = 0.45f): FingerprintPrediction {
        if (!isReady() || currentScan.isEmpty()) {
            return FingerprintPrediction(
                predictedZone = ZoneLabel.SAFE_ZONE,
                exitProbability = 0f,
                safeScore = 1f,
                exitScore = 0f,
                matchedApCount = 0,
                isModelReady = false
            )
        }

        // 计算当前扫描向量与每个已采集样本的加权欧氏距离
        val scored = samples.map { sample ->
            val allBssids = sample.bssidRssiMap.keys + currentScan.keys
            var sumSq = 0.0
            for (bssid in allBssids) {
                val r1 = currentScan[bssid] ?: missingRssiDbm
                val r2 = sample.bssidRssiMap[bssid] ?: missingRssiDbm
                val diff = (r1 - r2).toDouble()
                sumSq += diff * diff
            }
            val rmsDist = sqrt(sumSq / allBssids.size.coerceAtLeast(1))
            val weight = exp(-(rmsDist * rmsDist) / (2.0 * sigmaDb * sigmaDb))
            Pair(sample.label, weight)
        }.sortedByDescending { it.second }.take(kNeighbors.coerceAtMost(samples.size))

        var safeWeight = 0.0
        var exitWeight = 0.0
        for ((label, w) in scored) {
            if (label == ZoneLabel.SAFE_ZONE) safeWeight += w else exitWeight += w
        }

        val total = (safeWeight + exitWeight).coerceAtLeast(1e-9)
        val rawExitProb = (exitWeight / total).toFloat()

        // EMA 指数滑动平均滤波，防止单次 Wi-Fi 扫描抖动导致误触
        emaExitProb = emaAlpha * rawExitProb + (1f - emaAlpha) * emaExitProb

        val knownBssids = samples.flatMap { it.bssidRssiMap.keys }.toSet()
        val matchedCount = currentScan.keys.count { it in knownBssids }

        return FingerprintPrediction(
            predictedZone = if (emaExitProb >= 0.72f) ZoneLabel.EXIT_ZONE else ZoneLabel.SAFE_ZONE,
            exitProbability = emaExitProb,
            safeScore = 1f - emaExitProb,
            exitScore = emaExitProb,
            matchedApCount = matchedCount,
            isModelReady = true
        )
    }
}
