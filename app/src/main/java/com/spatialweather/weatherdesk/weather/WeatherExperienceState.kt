package com.spatialweather.weatherdesk.weather

import android.content.Context
import androidx.compose.runtime.*

data class WeatherVisualState(val sun: Boolean, val moon: Boolean, val clouds: Boolean, val rain: Boolean,
    val daylight: Float, val cloudCover: Float, val rainAmount: Float, val night: Boolean)

fun weatherVisualState(weather: Weather?, strength: Float): WeatherVisualState {
    val amount = strength.coerceIn(.2f, 1f)
    val kind = weather?.let { weatherKind(it.code) } ?: WeatherKind.UNKNOWN
    val isDay = weather?.isDay ?: true
    val raining = kind == WeatherKind.RAIN || kind == WeatherKind.STORM
    val cloudy = kind !in listOf(WeatherKind.CLEAR, WeatherKind.UNKNOWN)
    return WeatherVisualState(isDay && kind in listOf(WeatherKind.CLEAR, WeatherKind.PARTLY),
        !isDay && !raining, cloudy, raining,
        (if (!isDay) .035f else if (raining) .25f else if (kind == WeatherKind.CLOUD || kind == WeatherKind.FOG) .5f else 1f) * (.35f + .65f * amount),
        if (!cloudy) 0f else if (kind == WeatherKind.PARTLY) .35f else .95f,
        if (raining) amount else 0f, !isDay)
}

class WeatherExperienceState(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("weather-experience", Context.MODE_PRIVATE)
    var weather by mutableStateOf<Weather?>(null)
    var weatherCached by mutableStateOf(false)
    var strength by mutableFloatStateOf(preferences.getFloat("strength", .6f).coerceIn(.2f, 1f))
    var muted by mutableStateOf(preferences.getBoolean("muted", false))
    var preparing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    fun changeStrength(value: Float) {
        strength = value.coerceIn(.2f, 1f)
        preferences.edit().putFloat("strength", strength).apply()
    }
    fun toggleMute() {
        muted = !muted
        preferences.edit().putBoolean("muted", muted).apply()
    }
    val visual: WeatherVisualState get() = weatherVisualState(weather, strength)
}
