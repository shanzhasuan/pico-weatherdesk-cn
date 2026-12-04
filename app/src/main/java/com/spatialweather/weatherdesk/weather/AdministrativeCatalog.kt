package com.spatialweather.weatherdesk.weather

import android.content.Context
import org.json.JSONObject

object AdministrativeCatalog {
    @Volatile private var cached: AdministrativeIndex? = null
    fun load(context: Context): AdministrativeIndex = cached ?: synchronized(this) {
        cached ?: decode(context.applicationContext.assets.open("china-administrative-places.json")
            .bufferedReader().use { it.readText() }).also { cached = it }
    }

    private fun decode(text: String): AdministrativeIndex {
        val root = JSONObject(text)
        val ps = root.getJSONArray("provinces")
        val provinces = (0 until ps.length()).map { i ->
            val p = ps.getJSONObject(i); val aliases = p.getJSONArray("aliases")
            AdministrativeProvince(p.getString("code"), p.getString("name"),
                (0 until aliases.length()).map { aliases.getString(it) }, p.getBoolean("isCity"))
        }
        val rows = root.getJSONArray("places")
        val places = (0 until rows.length()).map { i ->
            val p = rows.getJSONObject(i); val aliases = p.getJSONArray("aliases")
            AdministrativePlace(p.getString("code"), p.getString("name"), p.getString("provinceCode"),
                p.getString("province"), p.getString("city"), p.getInt("level"), p.getBoolean("provinceChoice"),
                (0 until aliases.length()).map { aliases.getString(it) },
                if (p.has("latitude")) p.getDouble("latitude") else null,
                if (p.has("longitude")) p.getDouble("longitude") else null)
        }
        return AdministrativeIndex(provinces, places)
    }
}

fun AdministrativePlace.asCity(latitude: Double = this.latitude!!, longitude: Double = this.longitude!!): City {
    val preset = cities.firstOrNull { sameAdministrativeName(it.name, name) &&
        kotlin.math.abs(it.latitude - latitude) < .1 && kotlin.math.abs(it.longitude - longitude) < .1 }
    val region = listOf(province, city).filter { it.isNotBlank() && !sameAdministrativeName(it, name) }.distinct().joinToString(" · ")
    return preset?.copy(name = name, region = region) ?: City("cn$code", name, latitude, longitude, region)
}
