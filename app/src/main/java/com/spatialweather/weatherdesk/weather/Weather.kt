package com.spatialweather.weatherdesk.weather

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

data class City(val id: String, val name: String, val latitude: Double, val longitude: Double, val region: String = "")
val cities = listOf(
    City("beijing", "北京", 39.9042, 116.4074),
    City("shanghai", "上海", 31.2304, 121.4737),
    City("shenzhen", "深圳", 22.5431, 114.0579),
    City("chengdu", "成都", 30.5728, 104.0668),
    City("hangzhou", "杭州", 30.2741, 120.1551),
    City("sanya", "三亚", 18.2528, 109.5119),
)

enum class WeatherKind { CLEAR, PARTLY, CLOUD, FOG, RAIN, SNOW, STORM, UNKNOWN }
fun weatherKind(code: Int): WeatherKind = when (code) {
    0 -> WeatherKind.CLEAR
    1, 2 -> WeatherKind.PARTLY
    3 -> WeatherKind.CLOUD
    45, 48 -> WeatherKind.FOG
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherKind.RAIN
    71, 73, 75, 77, 85, 86 -> WeatherKind.SNOW
    95, 96, 99 -> WeatherKind.STORM
    else -> WeatherKind.UNKNOWN
}
fun weatherLabel(code: Int): String = when (code) {
    0 -> "晴"
    1 -> "大部晴朗"
    2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51, 53, 55 -> "毛毛雨"
    56, 57, 66, 67 -> "冻雨"
    61 -> "小雨"
    63 -> "中雨"
    65 -> "大雨"
    80, 81, 82 -> "阵雨"
    71 -> "小雪"
    73 -> "中雪"
    75 -> "大雪"
    77, 85, 86 -> "阵雪"
    95 -> "雷雨"
    96, 99 -> "雷雨伴冰雹"
    else -> "天气暂未识别"
}

data class Forecast(val date: LocalDate, val code: Int, val high: Double, val low: Double, val rainChance: Int?)
data class Weather(
    val city: City, val dataTime: String, val fetchedAt: String,
    val temperature: Double, val apparent: Double, val humidity: Int,
    val wind: Double, val isDay: Boolean, val code: Int, val days: List<Forecast>,
)
data class WeatherResult(val weather: Weather?, val cached: Boolean, val failed: Boolean)

/** Open-Meteo forecast/model data, with independent persistent caches for each city. */
class WeatherRepository(context: Context) {
    var selectionWasReset: Boolean = false
        private set
    private val appContext = context.applicationContext
    private val preferences = context.applicationContext.getSharedPreferences("weather", Context.MODE_PRIVATE)
    fun selectedCity(): City {
        val saved = runCatching {
        preferences.getString("selectedCity", null)?.let { value ->
            val json = JSONObject(value)
            City(json.getString("id"), json.getString("name"), json.getDouble("latitude"),
                json.getDouble("longitude"), json.optString("region"))
        }
        }.getOrNull() ?: cities.firstOrNull { it.id == preferences.getString("city", "beijing") } ?: cities.first()
        if (cities.any { it.id == saved.id } || saved.id.startsWith("twGeo")) return saved
        val index = AdministrativeCatalog.load(appContext)
        val place = if (saved.id.startsWith("cn")) index.places.firstOrNull { "cn${it.code}" == saved.id }
            else index.savedSelection(saved.name, saved.region)
        val corrected = if (place != null) {
            val referenceLat = place.latitude
            val referenceLon = place.longitude
            if (referenceLat != null && referenceLon != null &&
                (kotlin.math.abs(referenceLat - saved.latitude) > .3 || kotlin.math.abs(referenceLon - saved.longitude) > .3)) null
            else saved.copy(name = place.name,
                region = listOf(place.province, place.city).filter { it.isNotBlank() && !sameAdministrativeName(it, place.name) }.distinct().joinToString(" · "))
        } else null
        val selected = corrected ?: cities.first()
        selectionWasReset = corrected == null
        if (selected != saved) selectCity(selected)
        return selected
    }
    fun selectCity(city: City) {
        preferences.edit().putString("city", city.id).putString("selectedCity", JSONObject()
            .put("id", city.id).put("name", city.name).put("latitude", city.latitude)
            .put("longitude", city.longitude).put("region", city.region).toString()).apply()
    }

    fun cached(city: City): Weather? = runCatching {
        val value = preferences.getString("cache.${city.id}", null) ?: return null
        val envelope = JSONObject(value)
        decode(city, envelope.getJSONObject("response"), envelope.getString("fetchedAt"))
    }.getOrNull()

    fun fetch(city: City): WeatherResult {
        val url = URL("https://api.open-meteo.com/v1/forecast?latitude=${city.latitude}&longitude=${city.longitude}" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=Asia%2FShanghai&wind_speed_unit=ms&forecast_days=5")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("Accept", "application/json")
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            val bytes = connection.inputStream.use { stream ->
                val value = stream.readNBytes(1_048_576)
                check(value.size < 1_048_576) { "Weather response is too large" }
                value
            }
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val fetchedAt = Instant.now().toString()
            val weather = decode(city, json, fetchedAt)
            preferences.edit().putString("cache.${city.id}", JSONObject()
                .put("response", json).put("fetchedAt", fetchedAt).toString()).apply()
            Log.i("WeatherDesk", "weather ready city=${city.id} dataTime=${weather.dataTime} days=${weather.days.size} source=Open-Meteo")
            return WeatherResult(weather, cached = false, failed = false)
        } catch (e: Exception) {
            Log.w("WeatherDesk", "weather request failed city=${city.id} type=${e.javaClass.simpleName}")
            return WeatherResult(cached(city), cached = true, failed = true)
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(city: City, json: JSONObject, fetchedAt: String): Weather {
        val current = json.getJSONObject("current")
        check(json.getJSONObject("current_units").getString("wind_speed_10m") == "m/s")
        val daily = json.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val days = (0 until minOf(5, dates.length())).map { i ->
            val rain = daily.optJSONArray("precipitation_probability_max")
            Forecast(LocalDate.parse(dates.getString(i)), daily.getJSONArray("weather_code").getInt(i),
                daily.getJSONArray("temperature_2m_max").getDouble(i), daily.getJSONArray("temperature_2m_min").getDouble(i),
                if (rain == null || rain.isNull(i)) null else rain.getInt(i))
        }
        check(days.size == 5) { "Incomplete forecast" }
        return Weather(city, current.getString("time"), fetchedAt,
            current.getDouble("temperature_2m"), current.getDouble("apparent_temperature"),
            current.getInt("relative_humidity_2m"), current.getDouble("wind_speed_10m"),
            current.getInt("is_day") == 1, current.getInt("weather_code"), days)
    }
}

fun temperature(value: Double): String = String.format(Locale.CHINA, "%.0f°", value)
fun wind(value: Double): String = String.format(Locale.CHINA, "%.1f m/s", value)
