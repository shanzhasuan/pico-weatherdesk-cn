package com.spatialweather.weatherdesk.content

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.spatialweather.weatherdesk.weather.*

@Composable
fun WeatherAtmosphereSummary(weather: Weather?, state: WeatherExperienceState?, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WeatherText("此刻氛围", fontSize = 26.sp, color = Color.White)
        val description = when {
            state?.preparing == true -> "正在加载天空与云层…"
            state?.error != null -> "动态天气暂未就绪"
            weather == null -> "等待所选城市的天气"
            weatherKind(weather.code) == WeatherKind.SNOW -> "雪天 · 周围以阴云呈现"
            weatherKind(weather.code) == WeatherKind.FOG -> "有雾 · 周围以云层呈现"
            weatherKind(weather.code) in listOf(WeatherKind.RAIN, WeatherKind.STORM) -> "周围雨幕与雨声"
            !weather.isDay -> "夜色与月光"
            weatherKind(weather.code) == WeatherKind.CLEAR -> "太阳与日光"
            weatherKind(weather.code) == WeatherKind.PARTLY -> "日光与流动云层"
            else -> "周围流动的云层"
        }
        WeatherText(description, fontSize = 22.sp, color = Color(0xFFD0E5F5))
        if (state != null) {
            WeatherText("效果强度 ${(state.strength * 100).toInt()}%", fontSize = 22.sp, color = Color(0xFFD0E5F5))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Color.White)
                Button(onClick = { state.changeStrength(state.strength - .2f) }, enabled = state.strength > .21f, colors = colors) { Text("减弱", fontSize = 24.sp) }
                Button(onClick = { state.changeStrength(state.strength + .2f) }, enabled = state.strength < .99f, colors = colors) { Text("增强", fontSize = 24.sp) }
            }
        }
    }
}
