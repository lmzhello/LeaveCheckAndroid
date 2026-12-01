package com.leavecheck.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.leavecheck.app.model.AppSettings
import com.leavecheck.app.model.CheckItem
import com.leavecheck.app.ml.WifiFingerprintSample
import com.leavecheck.app.model.PlaceConfig

class PlaceRepository(context: Context) {
    private val prefs = context.getSharedPreferences("leave_check_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun loadPlaces(): MutableList<PlaceConfig> {
        val raw = prefs.getString(KEY_PLACES, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultPlaces()
            savePlaces(defaults)
            return defaults
        }
        return try {
            val type = object : TypeToken<MutableList<PlaceConfig>>() {}.type
            gson.fromJson<MutableList<PlaceConfig>>(raw, type) ?: defaultPlaces()
        } catch (_: Exception) {
            defaultPlaces()
        }
    }

    fun savePlaces(places: List<PlaceConfig>) {
        prefs.edit().putString(KEY_PLACES, gson.toJson(places)).apply()
    }

    fun getActivePlaceId(places: List<PlaceConfig>): String {
        val saved = prefs.getString(KEY_ACTIVE_PLACE_ID, null)
        return if (saved != null && places.any { it.id == saved }) saved else places.first().id
    }

    fun setActivePlaceId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_PLACE_ID, id).apply()
    }

    fun loadSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return try {
            gson.fromJson(raw, AppSettings::class.java) ?: AppSettings()
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, gson.toJson(settings)).apply()
    }

    fun markAllItemsPacked(placeId: String) {
        val places = loadPlaces()
        places.find { it.id == placeId }?.items?.forEach { it.packed = true }
        savePlaces(places)
    }


    fun loadFingerprints(placeId: String): MutableList<WifiFingerprintSample> {
        val raw = prefs.getString("fp_$placeId", null) ?: return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<WifiFingerprintSample>>() {}.type
            gson.fromJson<MutableList<WifiFingerprintSample>>(raw, type) ?: mutableListOf()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveFingerprints(placeId: String, samples: List<WifiFingerprintSample>) {
        prefs.edit().putString("fp_$placeId", gson.toJson(samples)).apply()
    }

    private fun defaultPlaces(): MutableList<PlaceConfig> = mutableListOf(
        PlaceConfig(
            id = "place_home",
            name = "家",
            wifiSsid = "Home_5G",
            radiusMeters = 60,
            rssiThresholdDbm = -78,
            items = mutableListOf(
                CheckItem("i1", "门禁卡 / 钥匙", true, false),
                CheckItem("i2", "充电宝与数据线", true, false),
                CheckItem("i3", "折叠雨伞", false, false)
            )
        ),
        PlaceConfig(
            id = "place_office",
            name = "公司工位",
            wifiSsid = "Corp_WiFi_5G",
            radiusMeters = 80,
            rssiThresholdDbm = -75,
            items = mutableListOf(
                CheckItem("i4", "员工工牌", true, false),
                CheckItem("i5", "笔记本电脑电源", true, false),
                CheckItem("i6", "蓝牙耳机", false, false)
            )
        ),
        PlaceConfig(
            id = "place_gym",
            name = "健身房",
            wifiSsid = "FitClub_Free",
            radiusMeters = 50,
            rssiThresholdDbm = -72,
            items = mutableListOf(
                CheckItem("i7", "归还储物柜手环", true, false),
                CheckItem("i8", "运动水壶", false, false)
            )
        )
    )

    companion object {
        private const val KEY_PLACES = "places_json"
        private const val KEY_ACTIVE_PLACE_ID = "active_place_id"
        private const val KEY_SETTINGS = "settings_json"
    }
}
