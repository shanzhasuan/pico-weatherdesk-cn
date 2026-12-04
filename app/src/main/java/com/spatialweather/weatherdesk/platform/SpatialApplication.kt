package com.spatialweather.weatherdesk.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.spatialweather.weatherdesk.mainApp
import com.spatialweather.weatherdesk.weather.WeatherExperienceState

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val experience = WeatherExperienceState(this)
        launch { mainApp(this, experience) }
    }
}
