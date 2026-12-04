package com.spatialweather.weatherdesk

import com.spatialweather.weatherdesk.content.WeatherDeskStage
import com.spatialweather.weatherdesk.weather.WeatherExperienceState
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope

fun mainApp(scope: SpatialAppScope, experience: WeatherExperienceState) =
    with(scope) {
        DefaultStage {
            PicoTheme { WeatherDeskStage(experience) }
        }
    }
